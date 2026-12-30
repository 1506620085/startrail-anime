package app.startrail.catalog;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("api")
class ImportTest {
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate tx;
    @Autowired CatalogController catalog;

    @Test void supplementExistingBySourceId(){
        long source=UUID.randomUUID().getMostSignificantBits() & 0xffffffffffffL;
        var api=new BangumiClient(new BangumiBudget("test",db)){
            @Override Snapshot snapshot(long sourceId){throw new AssertionError("Existing title must not reload episodes");}
            @Override Entry entry(long sourceId){
                return new Entry(sourceId,2,false,"呪術廻戦","咒术回战","新简介","TV","2020-10-02",24,24,
                    null,List.of(),List.of(new Field("别名",List.of(Map.of("v","Jujutsu Kaisen")))),List.of());
            }
        };
        var imports=new CatalogImport(db,api,tx);
        tx.executeWithoutResult(status->{
            status.setRollbackOnly();
            long id=db.queryForObject("""
                INSERT INTO subjects(bangumi_id,original_name,archive_hash) VALUES (?,'呪術廻戦','a') RETURNING id
                """,Long.class,source);
            assertEquals(id,imports.load(source,true));
            assertEquals(id,imports.load(source,true));
            db.update("UPDATE subjects SET archive_hash='b',name_cn='旧名',summary='旧简介',original_name='旧原名' WHERE id=?",id);
            var detail=catalog.detail(id);
            assertEquals("咒术回战",detail.subject().title());
            assertEquals("呪術廻戦",detail.subject().originalName());
            assertEquals("新简介",detail.summary());
            assertEquals(List.of("Jujutsu Kaisen"),detail.aliases());
            for(String q:List.of("咒术回战","咒术 回战","JUJUTSUKAISEN","呪術廻戦"))
                assertEquals(id,catalog.list(q,null,false,null,"","",null,10).items().getFirst().id());
        });
    }

    @Test void concurrentImportAndConflictingEpisode(){
        long source=UUID.randomUUID().getMostSignificantBits() & 0xffffffffffffL;
        var calls=new AtomicInteger();
        var api=new BangumiClient(new BangumiBudget("test",db)){
            @Override Snapshot snapshot(long id){
                calls.incrementAndGet();
                var entry=new Entry(id,2,false,"title","name","summary","TV","1998-10-23",1,1,null,
                    List.of(new Tag("tag")),List.of(new Field("别名","Alias"+source)),List.of("日本","原创"));
                var part=new Part(source,id,0,BigDecimal.ONE,"title","","1998-10-23");
                return new Snapshot(entry,List.of(part),new Link[0]);
            }
        };
        var imports=new CatalogImport(db,api,tx);
        try(var pool=Executors.newFixedThreadPool(2)){
            var first=pool.submit(()->imports.load(source));
            var second=pool.submit(()->imports.load(source));
            long id=first.get();
            assertEquals(id,second.get());
            assertEquals(1,calls.get());
            assertEquals(id,catalog.list("Alias"+source,1998,false,4,"tag","TV",null,10).items().getFirst().id());
            assertEquals("预计完结",catalog.detail(id).airing());
            assertEquals(id,catalog.list("Alias"+source,1998,false,4,"tag","TV",null,10,"日本","","","原创","",true,"预计完结").items().getFirst().id());
            assertThrows(CatalogProblem.class,()->imports.load(source+1));
            assertEquals(0,db.queryForObject("select count(*) from subjects where bangumi_id=?",Integer.class,source+1));
            assertEquals(id,imports.load(source));
            assertEquals(2,calls.get());
        }catch(InterruptedException|ExecutionException e){throw new AssertionError(e);}
        finally{
            tx.executeWithoutResult(status->{
                for(String table:List.of("subject_names","subject_tags","episodes"))
                    db.update("delete from "+table+" where subject_id in(select id from subjects where bangumi_id in (?,?))",source,source+1);
                db.update("delete from subjects where bangumi_id in (?,?)",source,source+1);
            });
        }
    }
}
