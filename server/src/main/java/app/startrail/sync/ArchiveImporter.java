package app.startrail.sync;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import org.slf4j.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@Profile("worker")
class ArchiveImporter {
    private static final Logger log=LoggerFactory.getLogger(ArchiveImporter.class);
    private final ArchiveFiles files;
    private final ArchiveReader reader;
    private final SyncQueue jobs;
    private final JdbcTemplate db;
    ArchiveImporter(ArchiveFiles files,ArchiveReader reader,SyncQueue jobs,JdbcTemplate db){
        this.files=files;this.reader=reader;this.jobs=jobs;this.db=db;
    }
    void execute(SyncQueue.Job job) throws IOException{
        Files.createDirectories(files.root);
        try(var channel=FileChannel.open(files.root.resolve(".import.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
            var lock=channel.tryLock()){
            if(lock==null)throw new IOException("ARCHIVE_BUSY");
            var asset=files.manifest();
            var run=jobs.guarded(job,()->begin(job,asset));
            if(run==null){
                jobs.finish(job,()->{});
                return;
            }
            var download=files.fetch(asset,job);
            jobs.guarded(job,()->db.update("UPDATE archive_runs SET downloaded=downloaded+? WHERE id=?",download.received(),run));
            reader.stage(download.file(),run,job);
            jobs.renew(job);
            files.commit(asset,download.file());
            jobs.finish(job,()->{
                db.update("UPDATE archive_assets SET verified_at=now() WHERE sha256=?",asset.sha());
                db.queryForObject("SELECT publish_archive(?,?)::text",String.class,run,job.lease());
                // Separate from the content hash so earlier archives can be reclassified without rewriting names.
                db.update("""
                    UPDATE subjects s SET facets=t.payload->'facets' FROM stage_subjects t
                    WHERE t.run_id=? AND s.bangumi_id=t.source_id AND t.payload->'facets' IS NOT NULL
                      AND s.facets IS DISTINCT FROM t.payload->'facets'
                      AND NOT EXISTS(SELECT FROM catalog_overrides o WHERE o.kind='subject' AND o.source_id=t.source_id)
                    """,run);
            });
            try{cleanup();}
            catch(IOException|RuntimeException ex){log.warn("Archive cleanup pending after run {}",run);}
        }
    }
    private UUID begin(SyncQueue.Job job,ArchiveFiles.Asset asset){
        if(Boolean.TRUE.equals(db.queryForObject("SELECT coalesce(source_time>?,false) FROM archive_head",Boolean.class,asset.stamp())))
            throw new IllegalStateException("OLDER_MANIFEST");
        if(Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT FROM archive_runs WHERE state='PUBLISHED' AND sha256=? AND parser_version=?)
            """,Boolean.class,asset.sha(),ArchiveReader.VERSION)))return null;
        db.update("""
            INSERT INTO archive_assets(sha256,asset_id,filename,source_time,byte_size) VALUES (?,?,?,?,?)
            ON CONFLICT DO NOTHING
            """,asset.sha(),asset.id(),asset.name(),asset.stamp(),asset.size());
        return db.queryForObject("""
            INSERT INTO archive_runs(id,job_id,sha256,parser_version,base_run,lease,state)
            SELECT ?,?,?,?,run_id,?,'STAGING' FROM archive_head WHERE singleton
            ON CONFLICT(job_id,sha256,parser_version) DO UPDATE SET state='STAGING',lease=excluded.lease
            RETURNING id
            """,UUID.class,UUID.randomUUID(),job.id(),asset.sha(),ArchiveReader.VERSION,job.lease());
    }
    private void cleanup() throws IOException{
        var expired=db.queryForList("""
            SELECT sha256 FROM archive_runs WHERE state='PUBLISHED'
            GROUP BY sha256 ORDER BY max(completed_at) DESC OFFSET 2
            """,String.class);
        files.removeExpired(expired);
        for(String table:List.of("stage_relations","stage_episodes","stage_subjects")){
            db.update("DELETE FROM "+table+" t USING archive_runs r WHERE t.run_id=r.id AND r.state='PUBLISHED'");
        }
    }
}
