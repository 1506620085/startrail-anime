package app.startrail.catalog;

import app.startrail.identity.IdentityService.Account;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("api")
@RequestMapping("/api/v1")
public class CalendarController {
    public record Showing(long subjectId,String title,String poster,long episodeId,BigDecimal sort,
                          String episodeTitle,LocalDate airdate,OffsetDateTime syncedAt){}
    public record Schedule(List<Showing> items,Long nextCursor,LocalDate today,OffsetDateTime archiveAt){}
    private final JdbcTemplate db;
    private final Clock clock;
    public CalendarController(JdbcTemplate db,Clock clock){this.db=db;this.clock=clock;}

    public Schedule calendar(LocalDate from,LocalDate to,boolean undated,long cursor){
        return list(null,from,to,undated,cursor,"","");
    }
    @GetMapping("/calendar")
    public Schedule calendar(@RequestParam LocalDate from,@RequestParam LocalDate to,
                             @RequestParam(defaultValue="false") boolean undated,
                             @RequestParam(defaultValue="0") long cursor,
                             @RequestParam(defaultValue="") String region,@RequestParam(defaultValue="") String platform){
        return list(null,from,to,undated,cursor,region,platform);
    }
    @GetMapping("/me/calendar")
    public Schedule personal(@AuthenticationPrincipal Account user,@RequestParam LocalDate from,@RequestParam LocalDate to,
                             @RequestParam(defaultValue="false") boolean undated,
                             @RequestParam(defaultValue="0") long cursor){
        return list(user.id(),from,to,undated,cursor,"","");
    }
    private Schedule list(UUID user,LocalDate from,LocalDate to,boolean undated,long cursor,String region,String platform){
        if(cursor<0||from.getYear()<1800||to.getYear()>9999||to.isBefore(from)||to.isAfter(from.plusDays(6)))
            throw CatalogProblem.bad();
        LocalDate today=LocalDate.now(clock);
        List<Object> args=new ArrayList<>();
        String sql="""
            SELECT s.id,s.bangumi_id,coalesce(nullif(s.name_cn,''),s.original_name) AS title,
               e.id AS episode_id,e.sort,coalesce(nullif(e.name_cn,''),nullif(e.original_name,''),'标题待公布') AS episode_title,
               e.airdate,s.synced_at
            FROM episodes e JOIN subjects s ON e.subject_id=s.id
            """;
        if(user!=null){
            sql+=" JOIN library_progress(?,?,NULL) p ON p.subject_id=s.id AND p.state IN ('WATCHING','PLANNED')";
            args.add(user);
            args.add(today);
        }
        sql+=" WHERE s.visible AND e.active AND e.category=0 ";
        if(!region.isBlank()){
            Classification.check(region,Classification.GROUPS);
            sql+=" AND jsonb_exists_any(s.facets->'groups',string_to_array(?,',')) ";
            args.add(region);
        }
        if(!platform.isBlank()){
            Classification.check(platform,Classification.PLATFORMS);
            sql+=" AND "+Classification.PLATFORM_SQL+" = ANY(string_to_array(?,',')) ";
            args.add(platform);
        }
        if(undated)sql+="AND e.airdate IS NULL AND e.id>? ORDER BY e.id LIMIT 101";
        else{
            sql+="AND e.airdate BETWEEN ? AND ? ";
            args.add(from);args.add(to);
            if(cursor>0){
                sql+="AND (e.airdate,e.id)>(SELECT airdate,id FROM episodes WHERE id=? AND airdate BETWEEN ? AND ?) ";
                args.add(cursor);args.add(from);args.add(to);
            }
            sql+="ORDER BY e.airdate,e.id LIMIT 101";
        }
        if(undated)args.add(cursor);
        var rows=db.query(sql,(rs,n)->new Showing(rs.getLong("id"),rs.getString("title"),
            "/api/v1/media/bangumi/subjects/"+rs.getLong("bangumi_id")+"/poster",
            rs.getLong("episode_id"),rs.getBigDecimal("sort"),rs.getString("episode_title"),
            rs.getObject("airdate",LocalDate.class),rs.getObject("synced_at",OffsetDateTime.class)),args.toArray());
        var stamp=db.queryForObject("SELECT source_time FROM archive_head WHERE singleton",OffsetDateTime.class);
        return new Schedule(rows.stream().limit(100).toList(),rows.size()>100?rows.get(99).episodeId():null,today,stamp);
    }
}
