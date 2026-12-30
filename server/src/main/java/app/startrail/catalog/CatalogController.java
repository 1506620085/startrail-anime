package app.startrail.catalog;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import app.startrail.sync.SyncQueue;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import static app.startrail.catalog.CatalogImport.*;

@RestController
@Profile("api")
@RequestMapping("/api/v1")
public class CatalogController {
    private final SubjectMapper subjects;
    private final JdbcTemplate db;
    private final SearchCache searchCache;
    private final CatalogImport imports;
    private final Clock clock;
    private final SyncQueue queue;
    private final boolean sync;
    public CatalogController(SubjectMapper subjects,JdbcTemplate db,SearchCache searchCache,CatalogImport imports,Clock clock,
        SyncQueue queue,@Value("${startrail.sync.enabled:false}") boolean sync,
        @Value("${LIVE_SYNC_ENABLED:true}") boolean live){
        this.subjects=subjects;
        this.db=db;
        this.searchCache=searchCache;
        this.imports=imports;
        this.clock=clock;
        this.queue=queue;
        this.sync=sync&&live;
    }

    public record Page<T>(List<T> items,Long nextCursor){}
    public record Card(long id,long bangumiId,String title,String originalName,String platform,LocalDate premiere,
                       Integer planned,Double score,String poster,String relation){}
    public record Episode(long id,BigDecimal sort,String title,LocalDate airdate){}
    public record Detail(Card subject,String summary,List<String> tags,List<String> aliases,int listed,int aired,Episode next,
                         LocalDate asOf,OffsetDateTime syncedAt,Classification.Facets facets,String airing,
                         boolean refreshQueued,List<Match> pendingRelations){}
    public record Match(long bangumiId,String title,String originalName,LocalDate premiere,Long localId){}
    public record SearchPage(List<Match> items,Long nextCursor,boolean cached,boolean stale,Instant fetchedAt){}
    public record Source(Long bangumiId,Boolean supplement){}
    public record Imported(long id){}

    private static final String SCORE="(SELECT score FROM subject_stats WHERE subject_id=subjects.id) AS score";
    private static final String[] FIELDS={"id","bangumi_id","name_cn","original_name","platform","premiere","planned",SCORE};
    private Card card(Subject s){
        return new Card(s.id,s.bangumiId,s.nameCn.isBlank()?s.originalName:s.nameCn,s.originalName,s.platform,
            s.premiere,s.planned,s.score,"/api/v1/media/bangumi/subjects/"+s.bangumiId+"/poster",s.relation);
    }
    private Subject visible(long id){
        var s=subjects.selectOne(new QueryWrapper<Subject>().select("subjects.*",SCORE)
            .eq("id",id).eq("visible",true));
        if(s==null)throw CatalogProblem.missing();
        return s;
    }
    private static void paging(Long cursor,int limit){
        if((cursor!=null&&cursor<=0)||limit<1||limit>100)throw CatalogProblem.bad();
    }
    public Page<Card> list(String q,Integer year,boolean continuing,Integer quarter,String tag,String platform,Long cursor,int limit){
        return list(q,year,continuing,quarter,tag,platform,cursor,limit,"","","","","",false,"");
    }
    @GetMapping("/subjects")
    public Page<Card> list(@RequestParam(defaultValue="") String q,@RequestParam(required=false) Integer year,
            @RequestParam(defaultValue="false") boolean continuing,
            @RequestParam(required=false) Integer quarter,@RequestParam(defaultValue="") String tag,
            @RequestParam(defaultValue="") String platform,@RequestParam(required=false) Long cursor,
            @RequestParam(defaultValue="24") int limit,
            @RequestParam(defaultValue="") String region,@RequestParam(defaultValue="") String genre,
            @RequestParam(defaultValue="") String audience,@RequestParam(defaultValue="") String origin,
            @RequestParam(defaultValue="") String form,@RequestParam(defaultValue="false") boolean preferChinese,
            @RequestParam(defaultValue="") String airing){
        paging(cursor,limit);
        if(continuing&&quarter==null||q.length()>120||tag.length()>120||platform.length()>40||
            (year!=null&&(year<1800||year>9998))||
            (quarter!=null&&(quarter<1||quarter>4||year==null)))throw CatalogProblem.bad();
        var query=new RankedSubjects();
        query.select(FIELDS).eq("visible",true);
        if(!airing.isBlank()){
            if(!Classification.AIRING.contains(airing))throw CatalogProblem.bad();
            query.apply("catalog_airing(id,{0})={1}",LocalDate.now(clock),airing);
        }
        String keyword=normalize(q);
        if(!keyword.isBlank())query.and(w->{
            w.exists("""
                SELECT 1 FROM subject_names n WHERE n.subject_id=subjects.id
                  AND (strpos(n.normalized,{0})>0 OR strpos(replace(n.normalized,' ',''),{1})>0)
                """,keyword,keyword.replace(" ",""));
            if(keyword.matches("[0-9]{1,18}"))w.or().eq("bangumi_id",Long.valueOf(keyword));
        });
        if(!tag.isBlank())query.exists("SELECT 1 FROM subject_tags t WHERE t.subject_id=subjects.id AND t.normalized={0}",normalize(tag));
        if(!platform.isBlank())query.apply(Classification.PLATFORM_SQL+" = ANY(string_to_array({0},','))",platform);
        if(!region.isBlank()){
            Classification.check(region,Classification.GROUPS);
            query.apply("jsonb_exists_any(facets->'groups',string_to_array({0},','))",region);
        }
        for(var filter:Map.of("genres",genre,"audiences",audience,"origins",origin,"forms",form).entrySet()){
            if(!filter.getValue().isBlank()){
                if(filter.getValue().length()>30)throw CatalogProblem.bad();
                query.apply("facets @> jsonb_build_object('"+filter.getKey()+"', jsonb_build_array({0}::text))",filter.getValue());
            }
        }
        if(year!=null){
            LocalDate from=LocalDate.of(year,quarter==null?1:quarter*3-2,1);
            var end=from.plusMonths(quarter==null?12:3);
            if(continuing)query.lt("premiere",from).exists(
                "SELECT 1 FROM episodes e WHERE e.subject_id=subjects.id AND e.active AND e.category=0 AND e.airdate>={0} AND e.airdate<{1}",from,end);
            else query.ge("premiere",from).lt("premiere",end);
        }
        query.rank(keyword,preferChinese,cursor);
        var rows=subjects.selectList(query.last("LIMIT "+(limit+1)));
        return new Page<>(rows.stream().limit(limit).map(this::card).toList(),rows.size()>limit?rows.get(limit-1).id:null);
    }

    private static final String PARTS="""
        SELECT id,sort,coalesce(nullif(name_cn,''),nullif(original_name,''),'标题待公布') AS title,airdate
        FROM episodes WHERE subject_id=? AND active AND category=0
        """;
    private static final org.springframework.jdbc.core.RowMapper<Episode> EPISODE=(rs,n)->
        new Episode(rs.getLong(1),rs.getBigDecimal(2),rs.getString(3),rs.getObject(4,LocalDate.class));

    @GetMapping("/subjects/{id}")
    public Detail detail(@PathVariable long id){
        var s=visible(id);
        var today=LocalDate.now(clock);
        boolean queued=false;
        if(sync)try{
            queued=queue.visit(s.bangumiId,today);
        }catch(DataAccessException unavailable){
            org.slf4j.LoggerFactory.getLogger(CatalogController.class).warn("Refresh enqueue failed for {}",s.bangumiId);
        }
        final boolean refreshing=queued;
        var pending=db.query("""
            SELECT DISTINCT ON (r.target_bangumi_id) r.target_bangumi_id,
                   coalesce(nullif(r.preview_cn,''),nullif(r.preview_name,''),'关联动画 #'||r.target_bangumi_id),
                   coalesce(r.preview_name,'')
            FROM subject_relations r WHERE r.subject_id=? AND r.api_observed_at IS NOT NULL
              AND NOT r.preview_hidden AND (r.archive_missing_since IS NULL OR r.api_observed_at>r.archive_missing_since)
              AND NOT EXISTS(SELECT FROM subjects s WHERE s.bangumi_id=r.target_bangumi_id)
            ORDER BY r.target_bangumi_id, r.position
            """,(rs,n)->new Match(rs.getLong(1),rs.getString(2),rs.getString(3),null,null),id);
        var tags=db.queryForList("SELECT tag FROM subject_tags WHERE subject_id=? ORDER BY normalized",String.class,id);
        var aliases=db.queryForList("""
            SELECT name FROM subject_names WHERE subject_id=? AND normalized NOT IN (?,?) ORDER BY normalized
            """,String.class,id,normalize(s.nameCn),normalize(s.originalName));
        var next=db.query(PARTS+" AND airdate>? ORDER BY airdate,sort,id LIMIT 1",EPISODE,id,today);
        String airing=db.queryForObject("SELECT catalog_airing(?,?)",String.class,id,today);
        return db.queryForObject("""
            SELECT count(*),count(*) FILTER(WHERE airdate<=?) FROM episodes
            WHERE subject_id=? AND active AND category=0
            """,(rs,n)->new Detail(card(s),s.summary,tags,aliases,rs.getInt(1),rs.getInt(2),
                next.isEmpty()?null:next.getFirst(),today,s.syncedAt,Classification.JSON.readValue(s.facets,Classification.Facets.class),
                airing,refreshing,pending),today,id);
    }
    @GetMapping("/subjects/{id}/episodes")
    public Page<Episode> episodes(@PathVariable long id,@RequestParam(required=false) Long cursor,
                                  @RequestParam(defaultValue="24") int limit){
        paging(cursor,limit);
        visible(id);
        String order=" ORDER BY sort,id LIMIT ?";
        var rows=cursor==null?db.query(PARTS+order,EPISODE,id,limit+1):
            db.query(PARTS+" AND (sort,id)>(SELECT sort,id FROM episodes WHERE subject_id=? AND id=? AND category=0 AND active)"+order,
                EPISODE,id,id,cursor,limit+1);
        return new Page<>(rows.stream().limit(limit).toList(),rows.size()>limit?rows.get(limit-1).id():null);
    }
    @GetMapping("/subjects/{id}/relations")
    public List<Card> links(@PathVariable long id){
        visible(id);
        return db.query("""
            SELECT s.id,s.bangumi_id,coalesce(nullif(s.name_cn,''),s.original_name),s.original_name,
                s.platform,s.premiere,s.planned,st.score::double precision,r.relation
            FROM subject_relations r JOIN subjects s ON s.bangumi_id=r.target_bangumi_id AND s.visible
            LEFT JOIN subject_stats st ON st.subject_id=s.id
            WHERE r.subject_id=? AND NOT r.preview_hidden AND (r.archive_missing_since IS NULL OR r.api_observed_at>r.archive_missing_since)
              AND (r.api_observed_at IS NOT NULL OR NOT EXISTS(
                SELECT FROM subject_relations x WHERE x.subject_id=r.subject_id AND x.target_bangumi_id=r.target_bangumi_id
                  AND x.api_observed_at IS NOT NULL AND (x.archive_missing_since IS NULL OR x.api_observed_at>x.archive_missing_since)))
            ORDER BY r.position,s.id
            """,(rs,n)->new Card(rs.getLong(1),rs.getLong(2),rs.getString(3),rs.getString(4),rs.getString(5),
                rs.getObject(6,LocalDate.class),rs.getObject(7,Integer.class),rs.getObject(8,Double.class),
                "/api/v1/media/bangumi/subjects/"+rs.getLong(2)+"/poster",rs.getString(9)),id);
    }

    @GetMapping("/search/bangumi")
    public SearchPage search(@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="0") int cursor,
                             @RequestParam(defaultValue="false") boolean refresh){
        return searchCache.find(q,cursor,refresh);
    }

    @PostMapping("/imports/bangumi")
    public Imported load(@RequestBody Source source){
        if(source.bangumiId()==null||source.bangumiId()<1)throw CatalogProblem.bad();
        boolean supplement=Boolean.TRUE.equals(source.supplement());
        boolean deferParts=sync&&supplement;
        long id=imports.load(source.bangumiId(),supplement,deferParts);
        if(deferParts)queue.visit(source.bangumiId(),LocalDate.now(clock));
        return new Imported(id);
    }
}
