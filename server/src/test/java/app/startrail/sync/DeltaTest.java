package app.startrail.sync;

import app.startrail.catalog.BangumiBudget;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

class DeltaTest {
    @TempDir Path dir;
    private final ObjectMapper json=new ObjectMapper();
    private ArchiveFiles.Asset asset;

    private void fixture(int n) throws Exception {
        var file=dir.resolve("fixture.zip");
        try(var zip=new ZipOutputStream(Files.newOutputStream(file))){
            zip.putNextEntry(new ZipEntry("subject.jsonlines"));
            zip.write(("""
                {"id":1,"name":"winter","type":2,"date":"2026-12-01","nsfw":false,"summary":"revision%d"}
                {"id":2,"name":"winter","type":2,"date":"2027-01-01","nsfw":false,"score":%d}
                """).formatted(n,n+6).getBytes());
            for(int i=3;i<=24;i++){
                int id=i==24?23+n:i;
                zip.write(("{\"id\":"+id+",\"name\":\"stable\",\"type\":2,\"nsfw\":false}\n").getBytes());
            }
            zip.putNextEntry(new ZipEntry("episode.jsonlines"));
            zip.write(("""
                {"id":10,"subject_id":1,"sort":%1$d,"type":0,"airdate":"2027-01-0%1$d"}
                {"id":11,"subject_id":2,"sort":1,"type":0,"airdate":"2027-01-01"}
                """).formatted(n).getBytes());
            zip.putNextEntry(new ZipEntry("subject-relations.jsonlines"));
            zip.write(("{\"subject_id\":1,\"related_subject_id\":"+ (n+1)+",\"relation_type\":1,\"order\":"+n+"}").getBytes());
        }
        String sha=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        asset=new ArchiveFiles.Asset(n,"test.zip","","2027-01-0"+n+"T00:00:00Z","sha256:"+sha,Files.size(file));
        Files.move(file,dir.resolve(sha+".zip"));
    }

    @Test void twoRevisionsAndLeaseRecovery() throws Exception {
        String schema="s5_"+UUID.randomUUID().toString().replace("-","");
        var ds=new DriverManagerDataSource(System.getenv("DB_URL"),System.getenv("DB_USER"),System.getenv("DB_PASSWORD"));
        var db=new JdbcTemplate(ds);
        db.execute("create schema "+schema);
        try{
            ds.setSchema(schema);
            Flyway.configure().dataSource(ds).schemas(schema).load().migrate();
            var queue=new SyncQueue(db,new TransactionTemplate(new DataSourceTransactionManager(ds)));
            var files=new ArchiveFiles(json,new BangumiBudget("test",db),queue,dir.toString()){
                @Override Asset manifest(){return asset;}
            };
            var importer=new ArchiveImporter(files,new ArchiveReader(db,queue,json),queue,db);
            fixture(1);
            queue.put("ARCHIVE","latest","first",0);
            queue.put("ARCHIVE","latest","first",0);
            try(var pool=Executors.newFixedThreadPool(2)){
                var a=pool.submit(()->queue.claim(true));
                var b=pool.submit(()->queue.claim(true));
                assertTrue((a.get()==null)^(b.get()==null));
                var abandoned=a.get()==null?b.get():a.get();
                db.update("update sync_jobs set lease_until=now()-interval '1 second' where id=?",abandoned.id());
                var recovered=queue.claim(true);
                assertThrows(IllegalStateException.class,()->queue.renew(abandoned));
                importer.execute(recovered);
            }
            UUID user=UUID.randomUUID();
            db.update("insert into users(id,email,nickname,password_hash) values (?,'x@local.test','x','unused')",user);
            db.update("insert into library_entries(user_id,subject_id,favorite) select ?,id,true from subjects where bangumi_id=1",user);
            db.update("insert into episode_watches(user_id,subject_id,episode_id) select ?,subject_id,id from episodes where bangumi_episode_id=10",user);
            var unchanged=db.queryForObject("select synced_at from subjects where bangumi_id=3",OffsetDateTime.class);
            db.update("update subjects set original_name='补全原名',supplemented_original=true where bangumi_id=1");
            db.update("insert into subject_names(subject_id,normalized,name) select id,'补全原名','补全原名' from subjects where bangumi_id=1");
            db.update("update subject_stats set api_observed_at='2028-01-01',score=9 where subject_id=(select id from subjects where bangumi_id=2)");
            fixture(2);
            queue.put("ARCHIVE","latest","second",0);
            db.execute("create function interrupt_publish() returns trigger language plpgsql as $$ begin raise exception 'TEST_STOP'; end $$");
            var staging=queue.claim(true);
            db.execute("create trigger interrupt_stage before insert on stage_episodes for each row execute function interrupt_publish()");
            var interrupted=assertThrows(org.springframework.dao.DataAccessException.class,()->importer.execute(staging));
            queue.fail(staging,interrupted);
            assertEquals(1,db.queryForObject("select count(*) from archive_members m join archive_runs r on r.id=m.run_id where r.job_id=?",Integer.class,staging.id()));
            db.execute("drop trigger interrupt_stage on stage_episodes");
            db.update("update sync_jobs set ready_at=now() where id=?",staging.id());
            var job=queue.claim(true);
            // Fail after staging and before publication, then resume the same job.
            db.execute("create trigger interrupt before update on archive_head for each row execute function interrupt_publish()");
            var failure=assertThrows(org.springframework.dao.DataAccessException.class,()->importer.execute(job));
            queue.fail(job,failure);
            assertEquals("revision1",db.queryForObject("select summary from subjects where bangumi_id=1",String.class));
            db.execute("drop trigger interrupt on archive_head");
            db.update("update sync_jobs set ready_at=now() where id=?",job.id());
            importer.execute(queue.claim(true));
            assertEquals("补全原名",db.queryForObject("select original_name from subjects where bangumi_id=1",String.class));
            assertEquals(1,db.queryForObject("select count(*) from subject_names where normalized='补全原名'",Integer.class));
            assertEquals("revision2",db.queryForObject("select summary from subjects where bangumi_id=1",String.class));
            assertEquals(unchanged,db.queryForObject("select synced_at from subjects where bangumi_id=3",OffsetDateTime.class));
            assertEquals(9,db.queryForObject("select score from subject_stats join subjects on subject_id=id where bangumi_id=2",Integer.class));
            assertEquals(1,db.queryForObject("select missing_snapshots from subjects where bangumi_id=24",Integer.class));
            assertEquals(2,db.queryForObject("select sort from episodes where bangumi_episode_id=10",Integer.class));
            assertEquals(1,db.queryForObject("select count(*) from episode_watches join library_entries using(user_id,subject_id) where favorite",Integer.class));
            assertEquals(0,db.queryForObject("select count(*) from poster_bindings",Integer.class));
            for(String key:List.of("new","updated","episodesWritten","relationsWritten"))
                assertEquals(1,db.queryForObject("select (report->>?)::int from archive_runs where base_run is not null",Integer.class,key));
            assertEquals(2,db.queryForObject("select (report->>'statsWritten')::int from archive_runs where base_run is not null",Integer.class));
            fixture(3);
            Files.writeString(dir.resolve(asset.sha()+".zip"),"broken");
            queue.put("ARCHIVE","latest","bad",0);
            var broken=queue.claim(true);
            assertThrows(java.io.IOException.class,()->importer.execute(broken));
            queue.fail(broken,new IllegalArgumentException("ARCHIVE_QUALITY"));
            assertEquals("revision2",db.queryForObject("select summary from subjects where bangumi_id=1",String.class));
            for(String day:List.of("2026-12-01","2027-01-01")){
                var clock=Clock.fixed(Instant.parse(day+"T03:00:00Z"),ZoneOffset.UTC);
                try(var worker=new SyncWorker(queue,importer,null,db,clock,false)){
                    worker.schedule();worker.schedule();
                }
            }
            assertEquals(4,db.queryForObject("select count(*) from sync_jobs where kind='DISCOVER'",Integer.class));
            queue.fail(queue.claim(true),new IllegalArgumentException("SCHEMA_CHANGE"));
            queue.warnIfBehind(true);
            assertEquals(2,db.queryForObject("select count(*) from sync_jobs where state='FAILED'",Integer.class));
            queue.put("ARCHIVE","latest","manual-recovery",0);
            var manual=queue.claim(true);
            assertNotNull(manual);
            queue.finish(manual,()->{});
            if("true".equals(System.getenv("S5_TIMER_TEST"))){
                var ticks=new CountDownLatch(2);
                var timer=new org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler();
                try(var worker=new SyncWorker(queue,importer,null,db,Clock.systemUTC(),false)){
                    timer.initialize();
                    timer.scheduleWithFixedDelay(()->{
                        worker.schedule();
                        System.out.println("schedule completed "+Instant.now());
                        ticks.countDown();
                    },Duration.ofMillis(SyncWorker.class.getMethod("schedule").getAnnotation(
                        org.springframework.scheduling.annotation.Scheduled.class).fixedDelay()));
                    assertTrue(ticks.await(80,TimeUnit.SECONDS));
                }finally{timer.shutdown();}
            }
        }finally{
            ds.setSchema(null);
            db.execute("drop schema "+schema+" cascade");
        }
    }
}
