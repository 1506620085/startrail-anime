package app.startrail.library;

import java.time.*;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import app.startrail.library.LibraryQueries.Progress;

@Service
@Profile("api")
@Transactional
public class LibraryService {
    public record Change(Long version,Boolean favorite,Boolean plannedWatch,Boolean whole,Boolean confirmClear){}
    public record Note(Long version,String body){}
    public record Result(Progress progress,long resultVersion,List<Long> added){}
    private record Batch(long subject,long version,long resultVersion,List<Long> added){}

    private final JdbcTemplate db;
    private final LibraryQueries reads;
    private final Clock clock;
    public LibraryService(JdbcTemplate db,LibraryQueries reads,Clock clock){
        this.db=db;
        this.reads=reads;
        this.clock=clock;
    }

    private Progress lock(UUID user,long id,LocalDate day){
        if(db.queryForList("SELECT id FROM subjects WHERE id=? AND visible FOR SHARE",Long.class,id).isEmpty())
            throw LibraryProblem.missing();
        db.update("INSERT INTO library_entries(user_id,subject_id) VALUES (?,?) ON CONFLICT DO NOTHING",user,id);
        db.queryForObject("SELECT version FROM library_entries WHERE user_id=? AND subject_id=? FOR UPDATE",Long.class,user,id);
        return reads.summary(user,id,day);
    }
    private static void check(Long expected,long actual){
        if(expected==null||expected<0)throw LibraryProblem.invalid();
        if(expected!=actual)throw LibraryProblem.conflict();
    }
    private Result current(Progress p){return new Result(p,p.version(),List.of());}
    private Progress advance(UUID user,long id,LocalDate day,boolean watch){
        db.update("""
            UPDATE library_entries SET version=version+1,updated_at=clock_timestamp(),
                last_watch_at=CASE WHEN ? THEN clock_timestamp() ELSE last_watch_at END
            WHERE user_id=? AND subject_id=?
            """,watch,user,id);
        return reads.summary(user,id,day);
    }

    public Result change(UUID user,long id,Change c){
        if((c.favorite()!=null?1:0)+(c.plannedWatch()!=null?1:0)+(c.whole()!=null?1:0)!=1)
            throw LibraryProblem.invalid();
        var day=LocalDate.now(clock);
        Progress p=lock(user,id,day);
        check(c.version(),p.version());
        boolean watch=false;
        if(c.favorite()!=null){
            if(p.favorite()==c.favorite())return current(p);
            db.update("UPDATE library_entries SET favorite=? WHERE user_id=? AND subject_id=?",c.favorite(),user,id);
        }else if(c.plannedWatch()!=null){
            boolean clearing=c.plannedWatch()&&(p.watched()>0||p.whole());
            if(clearing){
                if(!Boolean.TRUE.equals(c.confirmClear()))
                    throw LibraryProblem.rule("改回待看前请确认清空观看进度");
                db.update("DELETE FROM episode_watches WHERE user_id=? AND subject_id=?",user,id);
                db.update("""
                    UPDATE library_entries SET whole=false,whole_listed=NULL,whole_planned=NULL,last_watch_at=NULL
                    WHERE user_id=? AND subject_id=?
                    """,user,id);
            }else if(p.plannedWatch()==c.plannedWatch())return current(p);
            db.update("UPDATE library_entries SET planned_watch=? WHERE user_id=? AND subject_id=?",c.plannedWatch(),user,id);
        }else{
            if(p.whole()==c.whole())return current(p);
            if(c.whole()&&!p.canWhole())throw LibraryProblem.rule("仅可为缺集或资料不完整且没有已知未来放送的旧番确认整部已看");
            db.update("""
                UPDATE library_entries SET whole=?,whole_listed=?,whole_planned=CASE WHEN ? THEN
                    (SELECT planned FROM subjects WHERE id=?) ELSE NULL END
                WHERE user_id=? AND subject_id=?
                """,c.whole(),c.whole()?p.listed():null,c.whole(),id,user,id);
            watch=true;
        }
        return current(advance(user,id,day,watch));
    }

    public Result episode(UUID user,long id,long episodeId,long version,boolean watched){
        var day=LocalDate.now(clock);
        var p=lock(user,id,day);
        var rows=db.query("""
            SELECT airdate FROM episodes WHERE id=? AND subject_id=? AND active AND category=0 FOR SHARE
            """,(rs,n)->rs.getObject(1,LocalDate.class),episodeId,id);
        if(rows.isEmpty())throw LibraryProblem.missing();
        boolean existing=Boolean.TRUE.equals(db.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM episode_watches WHERE user_id=? AND episode_id=?)",Boolean.class,user,episodeId));
        if(version<0)throw LibraryProblem.invalid();
        if(existing==watched)return current(p);
        check(version,p.version());
        if(p.whole())throw LibraryProblem.rule("请先撤销整部已看，再调整逐集记录");
        if(watched){
            if(rows.getFirst()!=null&&rows.getFirst().isAfter(day))throw LibraryProblem.rule("该集尚未放送");
            db.update("INSERT INTO episode_watches(user_id,subject_id,episode_id) VALUES (?,?,?)",user,id,episodeId);
        }else{
            db.update("DELETE FROM episode_watches WHERE user_id=? AND subject_id=? AND episode_id=?",user,id,episodeId);
        }
        return current(advance(user,id,day,true));
    }

    public Result catchUp(UUID user,long id,long version,UUID key){
        if(key==null||version<0)throw LibraryProblem.invalid();
        var day=LocalDate.now(clock);
        var p=lock(user,id,day);
        db.update("DELETE FROM idempotency_records WHERE user_id=? AND expires_at<=now()",user);
        var previous=db.query("""
            SELECT subject_id,requested_version,result_version,added FROM idempotency_records
            WHERE user_id=? AND operation='catch-up' AND request_key=?
            """,(rs,n)->new Batch(rs.getLong(1),rs.getLong(2),rs.getLong(3),
                Arrays.asList((Long[])rs.getArray(4).getArray())),user,key);
        if(!previous.isEmpty()){
            Batch old=previous.getFirst();
            if(old.subject()!=id||old.version()!=version)throw LibraryProblem.conflict();
            return new Result(p,old.resultVersion(),old.added());
        }
        check(version,p.version());
        if(p.whole())throw LibraryProblem.rule("已确认整部已看，请先撤销整部标记");
        var added=db.query("""
            INSERT INTO episode_watches(user_id,subject_id,episode_id)
            SELECT ?,subject_id,id FROM episodes WHERE subject_id=? AND active AND category=0 AND airdate<=?
            ORDER BY sort,id ON CONFLICT DO NOTHING RETURNING episode_id
            """,(rs,n)->rs.getLong(1),user,id,day);
        var after=added.isEmpty()?p:advance(user,id,day,true);
        int written=db.update(con->{
            var ps=con.prepareStatement("""
                INSERT INTO idempotency_records(user_id,operation,request_key,subject_id,requested_version,result_version,added)
                VALUES (?,'catch-up',?,?,?,?,?) ON CONFLICT DO NOTHING
                """);
            ps.setObject(1,user);
            ps.setObject(2,key);
            ps.setLong(3,id);
            ps.setLong(4,version);
            ps.setLong(5,after.version());
            ps.setArray(6,con.createArrayOf("bigint",added.toArray()));
            return ps;
        });
        if(written==0)throw LibraryProblem.conflict();
        return new Result(after,after.version(),added);
    }

    public Result review(UUID user,long id,Note note,boolean delete){
        var day=LocalDate.now(clock);
        var p=lock(user,id,day);
        check(note.version(),p.reviewVersion());
        if(delete){
            if(!p.hasReview())return current(p);
            db.update("DELETE FROM reviews WHERE user_id=? AND subject_id=?",user,id);
        }else{
            if(!p.hasReview()&&p.watched()==0&&!p.whole())throw LibraryProblem.rule("看过至少一集后才能写观后感");
            String body=note.body();
            if(body==null||body.isBlank()||body.indexOf(0)>=0||body.codePointCount(0,body.length())>5000)
                throw LibraryProblem.rule("请输入 1 至 5000 字的观后感");
            db.update("""
                INSERT INTO reviews(user_id,subject_id,body,version) VALUES (?,?,?,?)
                ON CONFLICT(user_id,subject_id) DO UPDATE SET body=excluded.body,version=excluded.version,updated_at=now()
                """,user,id,body,p.reviewVersion()+1);
        }
        // Preserve the revision after deletion so an old editor cannot recreate a deleted note.
        db.update("UPDATE library_entries SET review_version=review_version+1 WHERE user_id=? AND subject_id=?",user,id);
        return current(advance(user,id,day,false));
    }
}
