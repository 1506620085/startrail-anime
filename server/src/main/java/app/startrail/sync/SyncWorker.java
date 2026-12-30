package app.startrail.sync;

import app.startrail.catalog.LiveCatalog;
import java.time.*;
import java.time.temporal.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("worker")
@ConditionalOnProperty(name="startrail.sync.enabled",havingValue="true")
public class SyncWorker implements AutoCloseable {
    private static final Logger log=LoggerFactory.getLogger(SyncWorker.class);
    private final SyncQueue jobs;
    private final ArchiveImporter archive;
    private final LiveCatalog catalog;
    private final JdbcTemplate db;
    private final Clock clock;
    private final boolean monthly;
    private final ExecutorService pool=Executors.newFixedThreadPool(2);
    private final AtomicBoolean bulk=new AtomicBoolean(),live=new AtomicBoolean();
    private String daily,period,archiveSlot,quarter,imminent;
    @Value("${LIVE_SYNC_ENABLED:true}") boolean liveEnabled=true;
    @Value("${LIVE_AUTO_ENABLED:true}") boolean automaticLive=true;
    @Value("${ARCHIVE_AUTO_ENABLED:true}") boolean automaticArchive=true;

    public SyncWorker(SyncQueue jobs,ArchiveImporter archive,LiveCatalog catalog,JdbcTemplate db,Clock clock,
                      @Value("${ARCHIVE_MONTHLY:true}") boolean monthly){
        this.jobs=jobs;this.archive=archive;this.catalog=catalog;this.db=db;this.clock=clock;this.monthly=monthly;
    }
    private LocalDate start(LocalDate day){
        return LocalDate.of(day.getYear(),((day.getMonthValue()-1)/3)*3+1,1);
    }

    // Reconstruct the latest due windows after startup, including missed boundaries.
    @Scheduled(fixedDelay=60000)
    public void schedule(){
        var now=LocalDateTime.now(clock);
        var day=now.toLocalDate();
        if(liveEnabled&&automaticLive)scheduleLive(now,day);
        if(!automaticArchive)return;
        var shifted=now.minusHours(6).minusMinutes(30);
        var wednesday=shifted.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.WEDNESDAY));
        if(monthly)wednesday=wednesday.withDayOfMonth(1).with(TemporalAdjusters.nextOrSame(DayOfWeek.WEDNESDAY));
        String tick=shifted.toLocalDate()+"-"+shifted.getHour()/6;
        if(!tick.equals(archiveSlot)){
            var stamp=db.queryForObject("SELECT source_time FROM archive_head WHERE singleton",OffsetDateTime.class);
            if((archiveSlot==null&&!monthly)||stamp==null||stamp.atZoneSameInstant(clock.getZone()).toLocalDate().isBefore(wednesday))
                jobs.put("ARCHIVE","latest",tick,6);
            archiveSlot=tick;
        }
    }

    private void scheduleLive(LocalDateTime now,LocalDate day){
        String near=day+"-"+now.getHour()/2;
        if(!near.equals(imminent)){
            jobs.imminent("near-"+near,day);
            imminent=near;
        }
        var due=now.minusHours(2).minusMinutes(10).toLocalDate();
        if(!due.toString().equals(daily)){
            jobs.schedule(start(due),"daily-"+due);
            daily=due.toString();
        }
        var season=start(now.minusMinutes(15).toLocalDate());
        if(!season.toString().equals(quarter)){
            if(day.equals(season))jobs.schedule(season,"season-"+season);
            quarter=season.toString();
        }
        String slot=day+"-"+now.getHour()/6;
        if(!slot.equals(period)){
            jobs.followed(slot,day);
            jobs.featured(slot,start(day));
            // Include ongoing shows that started before the three discovery windows.
            db.update("""
                INSERT INTO sync_jobs(kind,target,window_key,priority)
                SELECT 'REFRESH',s.bangumi_id::text,?,4 FROM subjects s WHERE s.visible
                  AND (s.api_observed_at IS NULL OR s.api_observed_at<now()-interval '20 hours')
                  AND EXISTS(SELECT FROM episodes e WHERE e.subject_id=s.id AND e.active
                    AND e.category=0 AND e.airdate BETWEEN ?::date-3 AND ?::date+7)
                ORDER BY s.api_observed_at NULLS FIRST,s.id LIMIT 80 ON CONFLICT DO NOTHING
                """,slot,day,day);
            period=slot;
        }
    }

    @Scheduled(fixedDelay=3600000)
    public void alerts(){jobs.warnIfBehind(liveEnabled&&automaticLive);}

    @Scheduled(fixedDelay=2000)
    public void dispatch(){
        submit(bulk,true);
        if(liveEnabled)submit(live,false);
    }
    private void submit(AtomicBoolean running,boolean isArchive){
        if(!running.compareAndSet(false,true))return;
        pool.submit(()->{
            try{
                var job=jobs.claim(isArchive);
                if(job==null)return;
                try{
                    switch(job.kind()){
                        case "ARCHIVE" -> archive.execute(job);
                        case "DISCOVER" -> catalog.discover(job);
                        case "REFRESH","EPISODES","RELATIONS" -> catalog.refresh(job);
                        default -> throw new IllegalArgumentException("UNKNOWN_JOB");
                    }
                }catch(Exception ex){jobs.fail(job,ex);}
            }catch(RuntimeException ex){log.warn("Sync queue unavailable ({})",ex.getClass().getSimpleName());}
            finally{running.set(false);}
        });
    }
    @Override public void close(){pool.shutdownNow();}
}
