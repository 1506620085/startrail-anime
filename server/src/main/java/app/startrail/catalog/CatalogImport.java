package app.startrail.catalog;

import java.text.Normalizer;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Profile({"api","worker"})
class CatalogImport {
    private final JdbcTemplate db;
    private final BangumiClient api;
    private final TransactionTemplate tx;
    private record Request(long id,boolean supplement,boolean deferParts){}
    private final ConcurrentMap<Request,CompletableFuture<Long>> pending=new ConcurrentHashMap<>();
    private final Semaphore slots=new Semaphore(2);
    CatalogImport(JdbcTemplate db,BangumiClient api,TransactionTemplate tx){
        this.db=db;
        this.api=api;
        this.tx=tx;
    }

    static String text(String s){return s==null?"":s.strip();}
    static String normalize(String s){
        return Normalizer.normalize(text(s),Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }
    static LocalDate date(String value){
        if(value==null || !value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))return null;
        try{
            LocalDate day=LocalDate.parse(value);
            return day.getYear()>0?day:null;
        }catch(DateTimeException e){return null;}
    }
    private Long existing(long id){
        return db.query("SELECT id,visible FROM subjects WHERE bangumi_id=?",(rs,n)->{
            if(!rs.getBoolean(2))throw CatalogProblem.missing();
            return rs.getLong(1);
        },id).stream().findFirst().orElse(null);
    }
    long load(long id){
        return load(id,false);
    }
    long load(long id,boolean supplement){
        return load(id,supplement,false);
    }
    long load(long id,boolean supplement,boolean deferParts){
        Long local=existing(id);
        if(!supplement&&local!=null)return local;
        var future=new CompletableFuture<Long>();
        var request=new Request(id,supplement,deferParts);
        var active=pending.putIfAbsent(request,future);
        if(active!=null){
            try{return active.join();}
            catch(CompletionException ex){
                if(ex.getCause() instanceof CatalogProblem p)throw p;
                throw CatalogProblem.upstream();
            }
        }
        try{
            // Another request may have committed and left pending after our initial read.
            Long committed=existing(id);
            if(!supplement&&committed!=null){
                future.complete(committed);
                return committed;
            }
            if(!slots.tryAcquire())throw new CatalogProblem(429,"IMPORT_BUSY","已有作品正在导入，请稍后重试");
            try{
                // Existing titles only need the subject endpoint. Missing episode pages
                // must not prevent a title correction or replace existing watch links.
                var snapshot=committed==null&&!deferParts?api.snapshot(id):null;
                var entry=snapshot==null?api.entry(id):snapshot.entry();
                Long result=tx.execute(status->{
                    Long resultId=mergeEntry(entry,supplement);
                    if(resultId==null)throw CatalogProblem.missing();
                    if(snapshot!=null){
                        parts(resultId,snapshot.parts());
                        links(resultId,id,snapshot.links());
                    }
                    return resultId;
                });
                future.complete(result);
                return result;
            }finally{slots.release();}
        }catch(RuntimeException ex){
            future.completeExceptionally(ex);
            if(ex instanceof CatalogProblem problem&&"RESTRICTED".equals(problem.code))hideRestricted(db,id);
            throw ex;
        }finally{pending.remove(request,future);}
    }

    Long refresh(BangumiClient.Entry entry){
        return mergeEntry(entry,false);
    }

    static void hideRestricted(JdbcTemplate db,long source){
        db.update("""
            WITH hide AS (
                UPDATE subjects SET visible=false WHERE bangumi_id=? AND visible
            ), hide_previews AS (
                UPDATE subject_relations SET preview_hidden=true,preview_name=NULL,preview_cn=NULL
                WHERE target_bangumi_id=? AND NOT preview_hidden
            )
            DELETE FROM search_cache WHERE items @> jsonb_build_array(jsonb_build_object('bangumiId',?::bigint))
            """,source,source,source);
    }

    private Long mergeEntry(BangumiClient.Entry s,boolean supplement){
        if(text(s.name_cn()).isEmpty() && text(s.name()).isEmpty())throw CatalogProblem.upstream();
        var ids=db.queryForList("""
            INSERT INTO subjects AS current(bangumi_id,name_cn,original_name,summary,platform,premiere,planned,
                source_total,api_observed_at,supplemented_cn,supplemented_original,supplemented_summary)
            SELECT ?,?,?,?,?,?,?,?,now(),?,?,?
            WHERE NOT EXISTS(SELECT FROM catalog_overrides WHERE kind='subject' AND source_id=?)
            ON CONFLICT(bangumi_id) DO UPDATE SET
                name_cn=CASE WHEN current.supplemented_cn AND NOT excluded.supplemented_cn THEN current.name_cn
                    ELSE coalesce(nullif(excluded.name_cn,''),current.name_cn) END,
                original_name=CASE WHEN current.supplemented_original AND NOT excluded.supplemented_original THEN current.original_name
                    ELSE coalesce(nullif(excluded.original_name,''),current.original_name) END,
                summary=CASE WHEN current.supplemented_summary AND NOT excluded.supplemented_summary THEN current.summary
                    ELSE coalesce(nullif(excluded.summary,''),current.summary) END,
                platform=coalesce(nullif(excluded.platform,''),current.platform),
                premiere=coalesce(excluded.premiere,current.premiere),
                planned=coalesce(excluded.planned,current.planned),
                source_total=coalesce(nullif(excluded.source_total,0),current.source_total),
                supplemented_cn=current.supplemented_cn OR excluded.supplemented_cn,
                supplemented_original=current.supplemented_original OR excluded.supplemented_original,
                supplemented_summary=current.supplemented_summary OR excluded.supplemented_summary,
                api_observed_at=now(),synced_at=now()
            WHERE current.visible RETURNING id
            """,Long.class,s.id(),text(s.name_cn()),text(s.name()),text(s.summary()),text(s.platform()),date(s.date()),
            s.eps()!=null&&s.eps()>0?s.eps():null,s.total_episodes()!=null&&s.total_episodes()>=0?s.total_episodes():null,
            supplement&&!text(s.name_cn()).isEmpty(),supplement&&!text(s.name()).isEmpty(),
            supplement&&!text(s.summary()).isEmpty(),s.id());
        if(ids.isEmpty())return null;
        long id=ids.getFirst();
        app.startrail.media.PosterSources.remember(db,s.id(),s.posterUrl());
        if(s.rating()!=null&&s.rating().score()!=null&&s.rating().score()>0&&s.rating().score()<=10)
            db.update("""
                INSERT INTO subject_stats(subject_id,score,ranking,voters,api_observed_at) VALUES (?,?,?,?,now())
                ON CONFLICT(subject_id) DO UPDATE SET score=excluded.score,
                    ranking=coalesce(excluded.ranking,subject_stats.ranking),
                    voters=coalesce(excluded.voters,subject_stats.voters),api_observed_at=now(),synced_at=now()
                """,id,s.rating().score(),s.rating().rank()!=null&&s.rating().rank()>0?s.rating().rank():null,
                    s.rating().total()!=null&&s.rating().total()>0?s.rating().total():null);
        index(id,s);
        return id;
    }

    private void index(long id,BangumiClient.Entry s){
        var regions=new ArrayList<String>();
        if(s.infobox()!=null)for(var field:s.infobox()){
            if(field==null||field.key()==null||!Classification.regionKey(field.key()))continue;
            if(field.value() instanceof String value)regions.add(value);
            if(field.value() instanceof List<?> list)for(Object item:list){
                if(item instanceof Map<?,?> pair&&pair.get("v") instanceof String v)regions.add(v);
                if(item instanceof String v)regions.add(v);
            }
        }
        var labels=new HashSet<String>();
        if(s.tags()!=null)for(var tag:s.tags())if(tag!=null)labels.add(text(tag.name()));
        var meta=s.meta_tags()==null?List.<String>of():s.meta_tags().stream().filter(Objects::nonNull).toList();
        var facets=Classification.derive(regions,meta,labels);
        db.update("UPDATE subjects SET facets=?::jsonb WHERE id=? AND archive_hash IS NULL",
            Classification.JSON.writeValueAsString(facets),id);
        var names=new LinkedHashSet<String>();
        names.add(s.name_cn());
        names.add(s.name());
        if(s.infobox()!=null)for(var field:s.infobox()){
            if(field==null||!"别名".equals(field.key()))continue;
            if(field.value() instanceof String name)names.add(name);
            if(field.value() instanceof List<?> aliases)for(Object alias:aliases){
                if(alias instanceof Map<?,?> pair&&pair.get("v") instanceof String name)names.add(name);
                if(alias instanceof String name)names.add(name);
            }
        }
        for(String name:names)if(!text(name).isEmpty()&&name.length()<=512)
            db.update("INSERT INTO subject_names(subject_id,normalized,name) VALUES (?,?,?) ON CONFLICT(subject_id,normalized) DO UPDATE SET from_archive=false WHERE subject_names.from_archive",
                id,normalize(name),text(name));
        if(s.tags()!=null)for(var tag:s.tags()){
            if(tag!=null&&!text(tag.name()).isEmpty()&&tag.name().length()<=120)
                db.update("INSERT INTO subject_tags(subject_id,normalized,tag) VALUES (?,?,?) ON CONFLICT(subject_id,normalized) DO UPDATE SET from_archive=false WHERE subject_tags.from_archive",
                    id,normalize(tag.name()),text(tag.name()));
        }
    }

    void parts(long id,List<BangumiClient.Part> parts){
        if(!parts.isEmpty())db.batchUpdate("""
            INSERT INTO episodes(bangumi_episode_id,subject_id,category,sort,name_cn,original_name,airdate,api_observed_at)
            VALUES (?,?,0,?,?,?,?,now())
            ON CONFLICT(bangumi_episode_id) DO UPDATE SET
                sort=excluded.sort,category=0,name_cn=coalesce(nullif(excluded.name_cn,''),episodes.name_cn),
                original_name=coalesce(nullif(excluded.original_name,''),episodes.original_name),
                airdate=coalesce(excluded.airdate,episodes.airdate),api_observed_at=now()
            WHERE episodes.subject_id=excluded.subject_id AND NOT EXISTS(
                SELECT FROM catalog_overrides o WHERE o.kind='episode' AND o.source_id=excluded.bangumi_episode_id)
            """,parts,200,(ps,p)->{
                ps.setLong(1,p.id());
                ps.setLong(2,id);
                ps.setBigDecimal(3,p.sort());
                ps.setString(4,text(p.name_cn()));
                ps.setString(5,text(p.name()));
                ps.setObject(6,date(p.airdate()));
            });
        if(!parts.isEmpty()){
            var ids=parts.stream().map(BangumiClient.Part::id).toList();
            var local=new HashSet<>(db.queryForList("SELECT bangumi_episode_id FROM episodes WHERE subject_id=?",Long.class,id));
            if(!local.containsAll(ids))throw CatalogProblem.upstream();
        }
        db.update("UPDATE subjects SET episodes_checked_at=now(),synced_at=now() WHERE id=?",id);
    }

    void links(long id,long source,BangumiClient.Link[] links){
        var restricted=new HashSet<Long>();
        for(var link:links){
            if(link==null||link.id()<1||link.type()<1)throw CatalogProblem.upstream();
            if(Boolean.TRUE.equals(link.nsfw()))restricted.add(link.id());
        }
        // Retire only the previous API snapshot. Preserve Archive-only links.
        db.update("""
            UPDATE subject_relations SET preview_hidden=true,preview_name=NULL,preview_cn=NULL
            WHERE subject_id=? AND api_observed_at IS NOT NULL AND NOT preview_hidden
            """,id);
        int position=0;
        for(var link:links){
            if(link.type()!=2||link.id()==source)continue;
            boolean hidden=restricted.contains(link.id());
            boolean allowed=!hidden&&Boolean.FALSE.equals(link.nsfw());
            db.update("""
                INSERT INTO subject_relations(subject_id,target_bangumi_id,relation,position,api_observed_at,
                    preview_name,preview_cn,preview_hidden)
                VALUES (?,?,?,?,now(),?,?,?) ON CONFLICT(subject_id,target_bangumi_id,relation)
                DO UPDATE SET position=excluded.position,api_observed_at=now(),
                    preview_name=excluded.preview_name,preview_cn=excluded.preview_cn,preview_hidden=excluded.preview_hidden
                """,id,link.id(),text(link.relation()),position++,allowed?text(link.name()):null,
                    allowed?text(link.name_cn()):null,hidden);
        }
        db.update("UPDATE subjects SET relations_checked_at=now(),synced_at=now() WHERE id=?",id);
    }
}
