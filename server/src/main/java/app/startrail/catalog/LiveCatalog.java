package app.startrail.catalog;

import app.startrail.sync.SyncQueue;
import app.startrail.sync.SyncQueue.Job;
import java.time.*;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import static app.startrail.catalog.CatalogImport.*;

@Service
@Profile("worker")
public class LiveCatalog {
    private final BangumiClient api;
    private final CatalogImport imports;
    private final SyncQueue jobs;
    private final JdbcTemplate db;
    public LiveCatalog(BangumiClient api,CatalogImport imports,SyncQueue jobs,JdbcTemplate db){
        this.api=api;this.imports=imports;this.jobs=jobs;this.db=db;
    }

    public void discover(Job job){
        LocalDate start=LocalDate.parse(job.target());
        int offset=job.cursor();
        Integer expected=job.expected();
        while(expected==null||offset<expected){
            var page=api.season(start,offset);
            if(expected!=null&&!expected.equals(page.total()))throw new IllegalStateException("TOTAL_CHANGED");
            expected=page.total();
            int next=offset+page.data().size();
            jobs.guarded(job,()->{
                for(var item:page.data()){
                    var day=date(item.date());
                    if(item.id()<=0||item.type()!=2||day==null||day.isBefore(start)||!day.isBefore(start.plusMonths(3)))
                        throw new IllegalArgumentException("WINDOW_MISMATCH");
                    if(Boolean.TRUE.equals(item.nsfw()))hideRestricted(db,item.id());
                    if(BangumiClient.allowed(item))app.startrail.media.PosterSources.remember(db,item.id(),item.posterUrl());
                    if(db.update("""
                        INSERT INTO discovery_items(job_id,bangumi_id,allowed) VALUES (?,?,?) ON CONFLICT DO NOTHING
                        """,job.id(),item.id(),BangumiClient.allowed(item))!=1)
                        throw new IllegalStateException("DUPLICATE_PAGE");
                }
                return db.update("UPDATE sync_jobs SET cursor_pos=?,expected=? WHERE id=?",next,page.total(),job.id());
            });
            offset=next;
        }
        jobs.finish(job,()->{
            if(!Objects.equals(db.queryForObject("SELECT count(*) FROM discovery_items WHERE job_id=?",Integer.class,job.id()),
                    db.queryForObject("SELECT expected FROM sync_jobs WHERE id=?",Integer.class,job.id())))
                throw new IllegalStateException("INCOMPLETE_WINDOW");
            db.update("""
                INSERT INTO sync_jobs(kind,target,window_key,priority)
                SELECT 'REFRESH',i.bangumi_id::text,'discovery-'||j.window_key,CASE WHEN s.id IS NULL THEN 3 ELSE 5 END
                FROM discovery_items i JOIN sync_jobs j ON j.id=i.job_id
                LEFT JOIN subjects s ON s.bangumi_id=i.bangumi_id
                WHERE i.job_id=? AND i.allowed AND (s.id IS NULL OR (s.visible AND
                    (s.api_observed_at IS NULL OR s.api_observed_at<now()-CASE
                        WHEN s.premiere>=date_trunc('quarter',now() AT TIME ZONE 'Asia/Shanghai')+interval '3 months'
                        THEN interval '3 days' ELSE interval '20 hours' END)))
                  AND NOT EXISTS(SELECT FROM catalog_overrides WHERE kind='subject' AND source_id=i.bangumi_id)
                ON CONFLICT DO NOTHING
                """,job.id());
            db.update("DELETE FROM discovery_items WHERE job_id=?",job.id());
        });
    }

    public void refresh(Job job){
        long source=Long.parseLong(job.target());
        if(!job.kind().equals("REFRESH")){
            var rows=db.queryForList("""
                SELECT id FROM subjects WHERE bangumi_id=? AND visible
                  AND NOT EXISTS(SELECT FROM catalog_overrides WHERE kind='subject' AND source_id=?)
                """,Long.class,source,source);
            if(rows.isEmpty()){jobs.finish(job,()->{});return;}
            long id=rows.getFirst();
            Runnable publish;
            if(job.kind().equals("EPISODES")){
                var parts=api.episodes(source,()->jobs.renew(job));
                publish=()->imports.parts(id,parts);
            }else if(job.kind().equals("RELATIONS")){
                var links=api.relations(source);
                publish=()->imports.links(id,source,links);
            }else throw new IllegalArgumentException("UNKNOWN_JOB");
            jobs.finish(job,()->{
                if(!db.queryForList("""
                    SELECT id FROM subjects WHERE id=? AND visible
                      AND NOT EXISTS(SELECT FROM catalog_overrides WHERE kind='subject' AND source_id=?)
                    FOR UPDATE
                    """,Long.class,id,source).isEmpty())publish.run();
            });
            return;
        }
        BangumiClient.Entry entry;
        try{entry=api.entry(source);}
        catch(CatalogProblem e){
            if(!"RESTRICTED".equals(e.code))throw e;
            jobs.finish(job,()->hideRestricted(db,source));
            return;
        }
        jobs.finish(job,()->{
            if(imports.refresh(entry)!=null)jobs.afterRefresh(source,job);
        });
    }
}
