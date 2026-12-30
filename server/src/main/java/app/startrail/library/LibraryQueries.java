package app.startrail.library;

import app.startrail.catalog.CatalogController.Card;
import app.startrail.catalog.CatalogController.Episode;
import java.sql.*;
import java.time.*;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.*;

@Repository
@Profile("api")
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
public class LibraryQueries {
    public record Progress(long subjectId, long version, String state, boolean favorite, boolean plannedWatch,
                           boolean whole, int listed, int aired, int watched, Episode next,
                           boolean needsCheck, boolean canWhole, boolean hasReview, long reviewVersion){}
    public record Personal(Progress progress, List<Long> watchedIds, String review){}
    public record Item(Card subject, Progress progress, String excerpt, OffsetDateTime updatedAt){}
    public record Page(List<Item> items,String nextCursor){}
    public record Counts(long all,long favorites,long planned,long watching,long done,long reviews){}
    public record Flag(long subjectId,boolean favorite,long version){}
    public record Release(long subjectId,String title,String poster,Episode episode){}
    public record Home(List<Item> watching,List<Release> upcoming){}
    public enum Tab { ALL, FAVORITES, PLANNED, WATCHING, DONE, REVIEWS }

    private final JdbcTemplate db;
    private final Clock clock;
    public LibraryQueries(JdbcTemplate db,Clock clock){
        this.db=db;
        this.clock=clock;
    }
    private static final String ACTIVE="(p.favorite OR p.state<>'NONE' OR p.has_review)";
    private static final String DETAILS="""
        SELECT p.*, e.sort,e.airdate,coalesce(nullif(e.name_cn,''),nullif(e.original_name,''),'标题待公布') AS next_title,
               s.bangumi_id,s.name_cn,s.original_name,s.platform,s.premiere,s.planned,st.score::double precision AS score
        FROM library_progress(?, ?, ?) p
        JOIN subjects s ON s.id=p.subject_id
        LEFT JOIN subject_stats st ON st.subject_id=s.id
        LEFT JOIN episodes e ON e.id=p.next_id
        """;

    private static Episode episode(ResultSet rs) throws SQLException {
        long id=rs.getLong("next_id");
        return rs.wasNull()?null:new Episode(id,rs.getBigDecimal("sort"),rs.getString("next_title"),
            rs.getObject("airdate",LocalDate.class));
    }
    private static Progress progress(ResultSet rs) throws SQLException {
        return new Progress(rs.getLong("subject_id"),rs.getLong("version"),rs.getString("state"),
            rs.getBoolean("favorite"),rs.getBoolean("planned_watch"),rs.getBoolean("whole"),
            rs.getInt("listed"),rs.getInt("aired"),rs.getInt("watched"),episode(rs),rs.getBoolean("needs_check"),
            rs.getBoolean("can_whole"),rs.getBoolean("has_review"),rs.getLong("review_version"));
    }
    private static String poster(long id){return "/api/v1/media/bangumi/subjects/"+id+"/poster";}
    private static Item item(ResultSet rs,int index) throws SQLException {
        long id=rs.getLong("bangumi_id");
        String cn=rs.getString("name_cn"),original=rs.getString("original_name");
        var card=new Card(rs.getLong("subject_id"),id,cn.isBlank()?original:cn,original,
            rs.getString("platform"),rs.getObject("premiere",LocalDate.class),rs.getObject("planned",Integer.class),
            rs.getObject("score",Double.class),poster(id),null);
        return new Item(card,progress(rs),rs.getString("excerpt"),rs.getObject("updated_at",OffsetDateTime.class));
    }

    public Progress summary(UUID user,long id,LocalDate day){
        var rows=db.query(DETAILS,(rs,n)->progress(rs),user,day,id);
        if(rows.isEmpty())throw LibraryProblem.missing();
        return rows.getFirst();
    }

    public Personal detail(UUID user,long id){
        Progress p=summary(user,id,LocalDate.now(clock));
        var ids=db.queryForList("""
            SELECT w.episode_id FROM episode_watches w JOIN episodes e ON w.episode_id=e.id
            WHERE w.user_id=? AND w.subject_id=? AND e.active AND e.category=0 ORDER BY e.sort,e.id
            """,Long.class,user,id);
        String body=p.hasReview()?db.queryForObject(
            "SELECT body FROM reviews WHERE user_id=? AND subject_id=?",String.class,user,id):null;
        return new Personal(p,ids,body);
    }

    public List<Flag> flags(UUID user,List<Long> ids){
        if(ids.isEmpty()||ids.size()>100||ids.stream().anyMatch(Objects::isNull))throw LibraryProblem.invalid();
        String params=String.join(",",Collections.nCopies(ids.size(),"?"));
        List<Object> args=new ArrayList<>();
        args.add(user);
        args.addAll(ids);
        return db.query("""
            SELECT s.id,coalesce(l.favorite,false),coalesce(l.version,0)
            FROM subjects s LEFT JOIN library_entries l ON l.subject_id=s.id AND l.user_id=?
            WHERE s.visible AND s.id IN (
            """+params+")",(rs,n)->new Flag(rs.getLong(1),rs.getBoolean(2),rs.getLong(3)),args.toArray());
    }

    public Counts counts(UUID user){
        return db.queryForObject("""
            SELECT count(*),count(*) FILTER(WHERE favorite),count(*) FILTER(WHERE state='PLANNED'),
                count(*) FILTER(WHERE state='WATCHING'),count(*) FILTER(WHERE state='DONE'),
                count(*) FILTER(WHERE has_review)
            FROM library_progress(?,?,NULL) p WHERE
            """+ACTIVE,(rs,n)->new Counts(rs.getLong(1),rs.getLong(2),rs.getLong(3),
                rs.getLong(4),rs.getLong(5),rs.getLong(6)),user,LocalDate.now(clock));
    }

    public Page list(UUID user,Tab tab,String cursor,int limit){
        if(limit<1||limit>100)throw LibraryProblem.invalid();
        String condition=switch(tab){
            case ALL -> ACTIVE;
            case FAVORITES -> "p.favorite";
            case REVIEWS -> "p.has_review";
            case PLANNED,WATCHING,DONE -> "p.state='"+tab.name()+"'";
        };
        String sql="SELECT p.*,left(r.body,140) AS excerpt FROM ("+DETAILS+") p "+
            "LEFT JOIN reviews r ON r.user_id=? AND r.subject_id=p.subject_id AND ? WHERE "+condition;
        List<Object> args=new ArrayList<>(Arrays.asList(user,LocalDate.now(clock),null,user,tab==Tab.REVIEWS));
        if(cursor!=null){
            String[] pair=cursor.split("_",-1);
            if(pair.length!=2)throw LibraryProblem.invalid();
            try{
                args.add(OffsetDateTime.parse(pair[0]));
                args.add(Long.parseLong(pair[1]));
            }catch(DateTimeException|NumberFormatException e){throw LibraryProblem.invalid();}
            sql+=" AND (p.updated_at,p.subject_id)<(?,?)";
        }
        args.add(limit+1);
        var rows=db.query(sql+" ORDER BY p.updated_at DESC,p.subject_id DESC LIMIT ?",LibraryQueries::item,args.toArray());
        if(rows.size()<=limit)return new Page(rows,null);
        var last=rows.get(limit-1);
        return new Page(rows.subList(0,limit),last.updatedAt().toInstant()+"_"+last.subject().id());
    }

    public Home home(UUID user){
        var today=LocalDate.now(clock);
        var watching=db.query("SELECT p.*,NULL::text AS excerpt FROM ("+DETAILS+") p "+
            "WHERE p.state='WATCHING' ORDER BY p.next_id IS NULL,p.last_watch_at DESC NULLS LAST,p.subject_id DESC LIMIT 8",
            LibraryQueries::item,user,today,null);
        var upcoming=db.query("""
            SELECT s.id,s.bangumi_id,coalesce(nullif(s.name_cn,''),s.original_name) AS title,
                e.id AS next_id,e.sort,e.airdate,coalesce(nullif(e.name_cn,''),nullif(e.original_name,''),'标题待公布') AS next_title
            FROM library_progress(?,?,NULL) p JOIN subjects s ON s.id=p.subject_id
            JOIN LATERAL (
                SELECT * FROM episodes WHERE subject_id=p.subject_id AND active AND category=0 AND airdate>?
                ORDER BY airdate,sort,id LIMIT 1
            ) e ON true
            WHERE p.state IN ('WATCHING','PLANNED')
            ORDER BY e.airdate,e.sort,e.id LIMIT 8
            """,(rs,n)->new Release(rs.getLong("id"),rs.getString("title"),poster(rs.getLong("bangumi_id")),episode(rs)),
            user,today,today);
        return new Home(watching,upcoming);
    }
}
