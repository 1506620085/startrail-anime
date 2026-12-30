package app.startrail.sync;

import java.time.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("api")
@Transactional
class HybridScheduleTest {
    @Autowired JdbcTemplate db;
    @Autowired SyncQueue jobs;
    void tick(String time,boolean live,boolean archive){
        var zone=ZoneId.of("Asia/Shanghai");
        var clock=Clock.fixed(LocalDateTime.parse(time).atZone(zone).toInstant(),zone);
        try(var worker=new SyncWorker(jobs,null,null,db,clock,true)){
            worker.automaticArchive=archive;
            worker.liveEnabled=live;
            worker.schedule();
            worker.schedule();
        }
    }
    @Test void monthlyAndLiveAreIndependent(){
        db.update("UPDATE archive_head SET source_time='2026-12-02 05:00+08'");
        tick("2026-12-30T06:31",false,true);
        tick("2027-01-06T06:29",false,true);
        assertNull(jobs.claim(true));
        tick("2027-01-06T06:30",false,true);
        assertNotNull(jobs.claim(true));
        assertNull(jobs.claim(false));
        assertNull(jobs.claim(true));
    }
    @Test void liveOnlyStillAllowsExplicitArchive(){
        tick("2027-01-06T06:30",true,false);
        assertNull(jobs.claim(true));
        assertEquals(3,db.queryForObject("SELECT count(*) FROM sync_jobs WHERE kind='DISCOVER'",Integer.class));
        jobs.put("ARCHIVE","latest","manual-fixture",6);
        assertNotNull(jobs.claim(true));
    }
    @Test void onDemandOnlyAndBoundedHomepage(){
        try(var worker=new SyncWorker(jobs,null,null,db,Clock.systemUTC(),true)){
            worker.automaticArchive=false;
            worker.automaticLive=false;
            worker.schedule();
            assertNull(jobs.claim(false));
            assertNull(jobs.claim(true));
        }
        db.update("""
            INSERT INTO subjects(bangumi_id,original_name,premiere)
            SELECT 4700000000000+i,'test','2026-10-01' FROM generate_series(1,9) i
            """);
        db.update("""
            INSERT INTO subject_stats(subject_id,voters)
            SELECT id,50000 FROM subjects WHERE bangumi_id=4700000000001
            """);
        for(int i=0;i<2;i++)jobs.featured("test",LocalDate.of(2026,10,1));
        assertEquals(8,db.queryForObject("""
            SELECT count(*) FROM sync_jobs WHERE window_key='featured-test'
            AND target::bigint BETWEEN 4700000000001 AND 4700000000009
            """,Integer.class));
    }
}
