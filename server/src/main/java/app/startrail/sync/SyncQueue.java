package app.startrail.sync;

import java.time.*;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class SyncQueue {
    private static final Logger log=LoggerFactory.getLogger(SyncQueue.class);
    public record Job(long id,String kind,String target,UUID lease,int attempts,int cursor,Integer expected){}
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    public SyncQueue(JdbcTemplate db,TransactionTemplate tx){this.db=db;this.tx=tx;}

    public void put(String kind,String target,String window,int priority){
        db.update("""
            INSERT INTO sync_jobs(kind,target,window_key,priority) VALUES (?,?,?,?)
            ON CONFLICT DO NOTHING
            """,kind,target,window,priority);
    }

    public Job claim(boolean archive){
        return tx.execute(status->{
            UUID lease=UUID.randomUUID();
            var jobs=db.query("""
                WITH pick AS (
                  SELECT id FROM sync_jobs WHERE (kind='ARCHIVE')=?
                    AND ((state IN ('QUEUED','RETRY') AND ready_at<=now()) OR
                         (state='RUNNING' AND lease_until<now()))
                  ORDER BY CASE WHEN state='RETRY' THEN greatest(5,priority) ELSE priority END,ready_at,id
                  LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE sync_jobs j SET state='RUNNING',lease=?,lease_until=now()+interval '10 minutes',
                    attempts=attempts+1,updated_at=now()
                FROM pick WHERE j.id=pick.id
                RETURNING j.id,kind,target,attempts,cursor_pos,expected
                """,(rs,n)->new Job(rs.getLong(1),rs.getString(2),rs.getString(3),lease,rs.getInt(4),
                    rs.getInt(5),rs.getObject(6,Integer.class)),archive,lease);
            if(jobs.isEmpty())return null;
            Job job=jobs.getFirst();
            db.update("UPDATE sync_runs SET outcome='EXPIRED',ended_at=now() WHERE job_id=? AND ended_at IS NULL",job.id());
            db.update("INSERT INTO sync_runs(job_id,lease) VALUES (?,?)",job.id(),lease);
            return job;
        });
    }
    public void renew(Job job){
        if(db.update("""
            UPDATE sync_jobs SET lease_until=clock_timestamp()+interval '10 minutes',updated_at=now()
            WHERE id=? AND state='RUNNING' AND lease=? AND lease_until>clock_timestamp()
            """,job.id(),job.lease())!=1)throw new IllegalStateException("LEASE_LOST");
    }
    public <T> T guarded(Job job,Supplier<T> work){
        return tx.execute(status->{renew(job);return work.get();});
    }
    public void finish(Job job,Runnable publish){
        guarded(job,()->{
            publish.run();
            db.update("""
                UPDATE sync_jobs SET state='DONE',lease=NULL,lease_until=NULL,last_error=NULL,updated_at=now()
                WHERE id=? AND lease=?
                """,job.id(),job.lease());
            db.update("UPDATE sync_runs SET outcome='DONE',ended_at=now() WHERE lease=?",job.lease());
            return null;
        });
        log.info("Sync {} job {} completed",job.kind(),job.id());
    }
    public void fail(Job job,Exception error){
        String code=error.getClass().getSimpleName();
        Throwable cause=error;
        while(cause.getCause()!=null&&cause.getCause()!=cause)cause=cause.getCause();
        String message=Objects.toString(cause.getMessage(),"");
        if(message.matches("[A-Z_]{3,64}"))code=message;
        else if(message.contains("ARCHIVE_QUALITY"))code="ARCHIVE_QUALITY";
        else if(message.contains("ARCHIVE_STALE"))code="ARCHIVE_STALE";
        String note=code;
        boolean terminal=job.attempts()>=4||code.equals("ARCHIVE_QUALITY")||code.equals("SCHEMA_CHANGE");
        String state=terminal?"FAILED":"RETRY";
        long delay=Math.min(21600L,60L<<Math.min(8,job.attempts()-1))+ThreadLocalRandom.current().nextInt(30);
        tx.executeWithoutResult(status->{
            if(db.update("""
                UPDATE sync_jobs SET state=?,last_error=?,ready_at=now()+make_interval(secs=>?),
                   updated_at=now(),lease=NULL,lease_until=NULL
                WHERE id=? AND lease=? AND lease_until>clock_timestamp()
                """,state,note,delay,job.id(),job.lease())==0)return;
            db.update("UPDATE sync_runs SET outcome=?,ended_at=now(),detail=? WHERE lease=?",state,note,job.lease());
            db.update("""
                UPDATE archive_runs SET state='FAILED',report=report||jsonb_build_object('failure',?::text)
                WHERE job_id=? AND lease=? AND state='STAGING'
                """,note,job.id(),job.lease());
        });
        log.warn("Sync {} job {} attempt {} {} ({})",job.kind(),job.id(),job.attempts(),state,code);
    }

    public void schedule(LocalDate start,String window){
        for(int offset:new int[]{0,3,-3})put("DISCOVER",start.plusMonths(offset).toString(),window,2);
    }
    // Separate resource checks prevent a slow episode page from delaying a new title.
    // The active partial unique index also coalesces reads from other API processes.
    public boolean visit(long source,LocalDate today){
        String target=Long.toString(source);
        db.update("""
            WITH title AS (
                SELECT s.*, CASE
                    WHEN EXISTS(SELECT FROM sync_followed f WHERE f.subject_id=s.id) THEN interval '6 hours'
                    WHEN s.premiere BETWEEN ?::date-100 AND ?::date+90 THEN interval '1 day'
                    WHEN EXISTS(SELECT FROM sync_favorites f WHERE f.subject_id=s.id) THEN interval '30 days'
                    ELSE interval '90 days' END AS ttl
                FROM subjects s WHERE s.bangumi_id=? AND s.visible
                  AND NOT EXISTS(SELECT FROM catalog_overrides o WHERE o.kind='subject' AND o.source_id=s.bangumi_id)
            )
            INSERT INTO sync_jobs(kind,target,window_key,priority)
            SELECT resource.kind,?, 'visit-'||floor(extract(epoch FROM now())/21600)::bigint,resource.priority
            FROM title t CROSS JOIN LATERAL (VALUES
                ('REFRESH',t.api_observed_at,t.ttl,0),
                ('EPISODES',t.episodes_checked_at,t.ttl,1),
                ('RELATIONS',t.relations_checked_at,greatest(t.ttl,interval '7 days'),3)
            ) resource(kind,checked,expiry,priority)
            WHERE resource.checked IS NULL OR resource.checked < now()-resource.expiry
            ON CONFLICT DO NOTHING
            """,today,today,source,target);
        db.update("""
            UPDATE sync_jobs SET priority=CASE kind WHEN 'REFRESH' THEN 0 WHEN 'EPISODES' THEN 1 ELSE 3 END
            WHERE target=? AND state='QUEUED' AND kind IN ('REFRESH','EPISODES','RELATIONS') AND priority>3
            """,target);
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT FROM sync_jobs WHERE target=? AND kind IN ('REFRESH','EPISODES','RELATIONS')
                AND state IN ('QUEUED','RUNNING'))
            """,Boolean.class,target));
    }

    public void imminent(String window,LocalDate today){
        db.update("""
            INSERT INTO sync_jobs(kind,target,window_key,priority)
            SELECT 'EPISODES',s.bangumi_id::text,?,1
            FROM subjects s JOIN sync_followed f ON f.subject_id=s.id
            WHERE s.visible AND (s.episodes_checked_at IS NULL OR s.episodes_checked_at<now()-interval '2 hours')
              AND EXISTS(SELECT FROM episodes e WHERE e.subject_id=s.id AND e.active
                AND e.category=0 AND e.airdate BETWEEN ?::date AND ?::date+1)
            ORDER BY s.episodes_checked_at NULLS FIRST,s.id LIMIT 120 ON CONFLICT DO NOTHING
            """,window,today,today);
    }

    public void afterRefresh(long source,Job job){
        db.update("""
            INSERT INTO sync_jobs(kind,target,window_key,priority)
            SELECT r.kind,?, 'after-'||?::bigint,r.priority
            FROM subjects s CROSS JOIN LATERAL (VALUES
                ('EPISODES',s.episodes_checked_at,
                    CASE WHEN EXISTS(SELECT FROM sync_followed f WHERE f.subject_id=s.id)
                         THEN interval '5 hours' ELSE interval '20 hours' END,2),
                ('RELATIONS',s.relations_checked_at,interval '7 days',4)
            ) r(kind,checked,expiry,priority)
            WHERE s.bangumi_id=? AND (r.checked IS NULL OR r.checked<now()-r.expiry)
              AND EXISTS(SELECT FROM sync_jobs WHERE id=? AND window_key NOT LIKE 'visit-%')
            ON CONFLICT DO NOTHING
            """,Long.toString(source),job.id(),source,job.id());
    }
    public void followed(String window,LocalDate today){
        db.update("""
            INSERT INTO sync_jobs(kind,target,window_key,priority)
            SELECT 'REFRESH',s.bangumi_id::text,?,1
            FROM sync_followed f JOIN subjects s ON s.id=f.subject_id AND s.visible
            WHERE (s.api_observed_at IS NULL OR s.api_observed_at<now()-interval '5 hours')
            ORDER BY EXISTS(SELECT FROM episodes e WHERE e.subject_id=s.id AND e.active
                AND e.category=0 AND e.airdate BETWEEN ?::date-1 AND ?::date+2) DESC,
                s.api_observed_at NULLS FIRST,s.id LIMIT 120 ON CONFLICT DO NOTHING
            """,window,today,today);
    }
    // Only the default homepage selection and ten popular works. Personalised
    // lists use the followed/visit policies without sending account information.
    public void featured(String window,LocalDate quarter){
        db.update("""
            WITH home AS (
                SELECT id FROM subjects WHERE visible AND premiere>=? AND premiere<? ORDER BY id DESC LIMIT 7
            ), popular AS (
                SELECT s.id FROM subjects s JOIN subject_stats st ON st.subject_id=s.id
                WHERE s.visible AND st.voters>0 ORDER BY st.voters DESC,s.id DESC LIMIT 10
            )
            INSERT INTO sync_jobs(kind,target,window_key,priority)
            SELECT 'REFRESH',s.bangumi_id::text,'featured-'||?,3 FROM subjects s
            WHERE (s.id IN (SELECT id FROM home) OR s.id IN (SELECT id FROM popular))
              AND (s.api_observed_at IS NULL OR s.api_observed_at<now()-
                  CASE WHEN s.id IN (SELECT id FROM home) THEN interval '5 hours' ELSE interval '11 hours' END)
              AND NOT EXISTS(SELECT FROM catalog_overrides WHERE kind='subject' AND source_id=s.bangumi_id)
            ON CONFLICT DO NOTHING
            """,quarter,quarter.plusMonths(3),window);
    }
    public void warnIfBehind(boolean expectDiscovery){
        var totals=db.queryForMap("""
            SELECT count(*) FILTER(WHERE state='FAILED') AS failed,
              count(*) FILTER(WHERE state IN ('RETRY','QUEUED','RUNNING')) AS backlog,
              coalesce(max(updated_at) FILTER(WHERE kind='DISCOVER' AND state='DONE'),min(created_at))<now()-interval '24 hours' AS stale
            FROM sync_jobs
            """);
        if(((Number)totals.get("failed")).longValue()>0||((Number)totals.get("backlog")).longValue()>1000||
           (expectDiscovery&&Boolean.TRUE.equals(totals.get("stale"))))log.warn("Sync attention required {}",totals);
    }
}
