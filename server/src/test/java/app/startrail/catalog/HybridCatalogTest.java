package app.startrail.catalog;

import app.startrail.sync.SyncQueue;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"startrail.sync.enabled=true","LIVE_SYNC_ENABLED=true"})
@ActiveProfiles("api")
@Transactional
class HybridCatalogTest {
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate tx;
    @Autowired SyncQueue jobs;
    @Autowired CatalogController catalog;
    long source=UUID.randomUUID().getMostSignificantBits()&0xfffffffffffL;

    private class Fixture extends BangumiClient {
        boolean fail;
        Fixture(){super(new BangumiBudget("test",db));}
        @Override Entry entry(long id){
            return new Entry(id,2,false,"original","新译名","新简介","TV","2026-12-21",24,24,
                new Rating(8.2,51,888),List.of(),List.of(),List.of(),new Images("https://lain.bgm.tv/pic/cover/l/aa/bb/"+id+".jpg"));
        }
        @Override List<Part> episodes(long id,Runnable renew){
            if(fail)throw CatalogProblem.upstream();
            renew.run();
            return List.of(new Part(source,id,0,BigDecimal.ONE,"第一集","First","2026-12-21"));
        }
        @Override Link[] relations(long id){
            return new Link[]{new Link(id+1,2,"续篇","next","可导入",false),
                new Link(id+2,2,"续篇","hidden","不可展示",true),new Link(id+3,1,"原作")};
        }
        @Override Results season(LocalDate day,int offset){return new Results(1,List.of(entry(source)));}
    }

    @Test void localFirstAndRetriedEpisodesDoNotBlockLinks(){
        var api=new Fixture();
        var live=new LiveCatalog(api,new CatalogImport(db,api,tx),jobs,db);
        long id=db.queryForObject("""
            INSERT INTO subjects(bangumi_id,name_cn,original_name,summary,supplemented_cn)
            VALUES(?,'受保护','旧原名','原简介',true) RETURNING id
            """,Long.class,source);
        var initial=catalog.detail(id);
        assertTrue(initial.refreshQueued());
        assertEquals("原简介",initial.summary());
        assertTrue(catalog.detail(id).refreshQueued());
        assertEquals(3,db.queryForObject("SELECT count(*) FROM sync_jobs WHERE target=?",Integer.class,""+source));
        live.refresh(jobs.claim(false));
        api.fail=true;
        var ep=jobs.claim(false);
        assertEquals("EPISODES",ep.kind());
        jobs.fail(ep,assertThrows(CatalogProblem.class,()->live.refresh(ep)));
        live.refresh(jobs.claim(false));
        var partial=catalog.detail(id);
        assertFalse(partial.refreshQueued());
        assertEquals("受保护",partial.subject().title());
        assertEquals("新简介",db.queryForObject("SELECT summary FROM subjects WHERE id=?",String.class,id));
        assertEquals(1,partial.pendingRelations().size());
        assertEquals("可导入",partial.pendingRelations().getFirst().title());
        assertEquals(1,db.queryForObject("SELECT count(*) FROM poster_sources WHERE bangumi_id=?",Integer.class,source));
        assertNull(db.queryForObject("SELECT episodes_checked_at FROM subjects WHERE id=?",OffsetDateTime.class,id));
        api.fail=false;
        db.update("UPDATE sync_jobs SET ready_at=now() WHERE id=?",ep.id());
        live.refresh(jobs.claim(false));
        assertEquals(1,catalog.detail(id).listed());
        assertFalse(catalog.detail(id).refreshQueued());
        db.update("INSERT INTO subjects(bangumi_id,original_name) VALUES(?,'next')",source+1);
        assertTrue(catalog.detail(id).pendingRelations().isEmpty());
        assertEquals(1,catalog.links(id).size());
        assertNull(jobs.claim(false));
    }

    @Test void discoveryAndIndependentSuccessClocks(){
        var api=new Fixture();
        var live=new LiveCatalog(api,new CatalogImport(db,api,tx),jobs,db);
        jobs.put("DISCOVER","2026-10-01","test",2);
        live.discover(jobs.claim(false));
        live.refresh(jobs.claim(false));
        live.refresh(jobs.claim(false));
        live.refresh(jobs.claim(false));
        assertNull(jobs.claim(false));
        var id=db.queryForObject("SELECT id FROM subjects WHERE bangumi_id=?",Long.class,source);
        assertEquals(888,db.queryForObject("SELECT voters FROM subject_stats WHERE subject_id=?",Integer.class,id));
        assertFalse(catalog.detail(id).refreshQueued());
        db.update("UPDATE subjects SET episodes_checked_at=NULL WHERE id=?",id);
        assertTrue(catalog.detail(id).refreshQueued());
        assertEquals("EPISODES",jobs.claim(false).kind());
        assertNull(jobs.claim(false));
    }

    @Test void deferredImportAndReplacedLinks(){
        var api=new Fixture();
        api.fail=true;
        var imports=new CatalogImport(db,api,tx);
        long id=imports.load(source,true,true);
        assertTrue(catalog.detail(id).refreshQueued());
        assertEquals(0,catalog.detail(id).listed());
        assertEquals(2,db.queryForObject("SELECT count(*) FROM sync_jobs WHERE target=?",Integer.class,""+source));
        imports.links(id,source,api.relations(source));
        assertEquals(1,catalog.detail(id).pendingRelations().size());
        imports.links(id,source,new BangumiClient.Link[]{
            new BangumiClient.Link(source+1,2,"其他","hidden","不展示",true),
            new BangumiClient.Link(source+1,2,"前传","visible","也不展示",false)});
        assertTrue(catalog.detail(id).pendingRelations().isEmpty());
        imports.links(id,source,new BangumiClient.Link[0]);
        assertTrue(catalog.detail(id).pendingRelations().isEmpty());
        assertThrows(CatalogProblem.class,()->imports.links(id,source,new BangumiClient.Link[]{null}));
    }

    @Test void followingUsesActualProgressNotLastWatchTime(){
        var owner=UUID.randomUUID();
        db.update("INSERT INTO users(id,email,nickname,password_hash) VALUES (?,?,'测试','fixture')",owner,owner+"@example.test");
        var imports=new CatalogImport(db,new Fixture(),tx);
        long id=imports.load(source,true,true);
        db.update("UPDATE subjects SET planned=1,premiere=current_date-10 WHERE id=?",id);
        long ep=db.queryForObject("""
            INSERT INTO episodes(bangumi_episode_id,subject_id,category,sort,name_cn,original_name,airdate)
            VALUES(?,?,0,1,'','test',current_date-5) RETURNING id
            """,Long.class,source,id);
        db.update("INSERT INTO library_entries(user_id,subject_id,planned_watch,last_watch_at) VALUES (?,?,true,now())",owner,id);
        String count="SELECT count(*) FROM sync_followed WHERE subject_id=?";
        assertEquals(1,db.queryForObject(count,Integer.class,id));
        db.update("UPDATE library_entries SET planned_watch=false WHERE user_id=?",owner);
        assertEquals(0,db.queryForObject(count,Integer.class,id));
        db.update("INSERT INTO episode_watches(user_id,subject_id,episode_id) VALUES (?,?,?)",owner,id,ep);
        assertEquals(0,db.queryForObject(count,Integer.class,id));
        db.update("UPDATE subjects SET planned=2 WHERE id=?",id);
        assertEquals(1,db.queryForObject(count,Integer.class,id));
    }

    @Test void chineseNameFallbackAndExplicitRestriction(){
        var imports=new CatalogImport(db,new Fixture(){
            boolean restricted;
            @Override Entry entry(long id){
                if(restricted)throw new CatalogProblem(404,"RESTRICTED","不可展示");
                restricted=true;
                return new Entry(id,2,false,"original"," ","","TV",null,null,null,null,List.of(),
                    List.of(new Field("中文名",List.of(Map.of("v","从信息框补全")))),List.of());
            }
        },tx);
        long id=imports.load(source,true,true);
        assertEquals("从信息框补全",catalog.detail(id).subject().title());
        assertTrue(db.queryForObject("SELECT supplemented_cn FROM subjects WHERE id=?",Boolean.class,id));
        assertThrows(CatalogProblem.class,()->imports.load(source,true,true));
        assertThrows(CatalogProblem.class,()->catalog.detail(id));
    }

    @Test void outageCountersAreIsolatedAndNeverIncludeKeywords(){
        var budget=new BangumiBudget("fixture",db);
        for(int i=0;i<3;i++)assertEquals(503,assertThrows(CatalogProblem.class,
            ()->budget.call("search",()->{throw CatalogProblem.upstream();})).status);
        assertEquals(429,assertThrows(CatalogProblem.class,()->budget.call("search",()->"blocked")).status);
        assertEquals("ok",budget.call("entry",()->"ok"));
        assertEquals(3,db.queryForObject("SELECT sum(failures) FROM upstream_metrics WHERE kind='search'",Integer.class));
    }
}
