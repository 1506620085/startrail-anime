package app.startrail.sync;

import app.startrail.catalog.BangumiBudget;
import java.nio.file.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.NONE,properties="startrail.sync.enabled=false")
@ActiveProfiles("worker")
class ArchiveAcceptanceTest {
    @Autowired JdbcTemplate db;
    @Autowired BangumiBudget budget;
    @Autowired SyncQueue queue;
    @Autowired ArchiveReader reader;

    @Test @EnabledIfEnvironmentVariable(named="LIVE_BANGUMI_TEST",matches="true")
    void liveManifest(@org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
        var files=new ArchiveFiles(new ObjectMapper(),budget,queue,dir.toString());
        var asset=files.manifest();
        assertTrue(asset.size()>0);
        System.out.println("Archive manifest "+asset.name()+" bytes="+asset.size());
    }

    @EnabledIfEnvironmentVariable(named="ISOLATED_ARCHIVE_TEST",matches="true")
    @Test void publishCachedSnapshotAndReplay() throws Exception {
        var json=new ObjectMapper();
        var files=new ArchiveFiles(json,budget,queue,System.getenv("ARCHIVE_DIRECTORY")){
            @Override Asset manifest(){
                return json.readValue(root.resolve("manifest.json").toFile(),Asset.class);
            }
        };
        var asset=files.manifest();
        assertTrue(Files.isRegularFile(files.root.resolve(asset.sha()+".zip")));
        var importer=new ArchiveImporter(files,reader,queue,db);
        for(int i=0;i<2;i++){
            queue.put("ARCHIVE","latest",UUID.randomUUID().toString(),0);
            var job=queue.claim(true);
            assertNotNull(job);
            try { importer.execute(job); }
            catch(Exception e){queue.fail(job,e);throw e;}
            assertEquals(1,db.queryForObject("select count(*) from archive_runs where sha256=? and parser_version=? and state='PUBLISHED'",Integer.class,asset.sha(),ArchiveReader.VERSION));
        }
        System.out.println(db.queryForList("select * from archive_coverage"));
    }
}
