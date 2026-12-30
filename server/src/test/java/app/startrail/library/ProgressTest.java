package app.startrail.library;

import app.startrail.catalog.CatalogController;
import java.util.UUID;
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
class ProgressTest {
    @Autowired JdbcTemplate db;
    @Autowired LibraryQueries reads;
    @Autowired LibraryService writes;
    @Autowired CatalogController catalog;
    @Autowired app.startrail.catalog.CalendarController calendar;
    @Autowired Clock clock;

    @Test void yearBoundaryAndExactIdCursor(){
        long source=UUID.randomUUID().getMostSignificantBits() & 0xffffffffffffL;
        long old=db.queryForObject("insert into subjects(bangumi_id,original_name,premiere) values(?,'winter','2098-12-01') returning id",Long.class,source);
        long fresh=db.queryForObject("insert into subjects(bangumi_id,original_name,premiere) values(?,'winter','2099-01-01') returning id",Long.class,source+1);
        for(long id:new long[]{old,fresh})
            db.update("insert into subject_names(subject_id,normalized,name) values(?,?,'winter')",id,"winter"+source);
        db.update("insert into episodes(bangumi_episode_id,subject_id,category,sort,airdate) values(?,?,0,1,'2099-01-01'),(?,?,1,2,'2099-01-01')",source,old,source+1,old);
        var first=catalog.list(""+source,null,false,null,"","",null,1);
        assertEquals(old,first.items().getFirst().id());
        assertEquals(fresh,catalog.list(""+source,null,false,null,"","",first.nextCursor(),1).items().getFirst().id());
        assertEquals(fresh,catalog.list(""+source,2099,false,1,"","",null,10).items().getFirst().id());
        assertEquals(old,catalog.list(""+source,2099,true,1,"","",null,10).items().getFirst().id());
        var jan=LocalDate.of(2099,1,1);
        assertEquals(1,calendar.calendar(jan,jan,false,0).items().stream().filter(e->e.subjectId()==old).count());
        assertEquals(1,catalog.detail(old).listed());
    }

    @Test @Transactional(propagation=org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void simultaneousWriteAndRollback() throws Exception {
        var user=UUID.randomUUID();
        long source=UUID.randomUUID().getMostSignificantBits() & 0xffffffffffffL;
        long id=db.queryForObject("insert into subjects(bangumi_id,original_name) values(?,'version test') returning id",Long.class,source);
        db.update("insert into users(id,email,nickname,password_hash) values(?,?,'test','unused')",user,user+"@local.test");
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)){
            assertThrows(LibraryProblem.class,()->writes.review(user,id,new LibraryService.Note(0L,"before watching"),false));
            assertEquals(0,db.queryForObject("select count(*) from library_entries where user_id=?",Integer.class,user));
            var gate=new java.util.concurrent.CyclicBarrier(2);
            java.util.concurrent.Callable<Integer> operation=()->{
                gate.await();
                try{writes.change(user,id,new LibraryService.Change(0L,true,null,null,null));return 200;}
                catch(LibraryProblem e){return e.status;}
            };
            var a=pool.submit(operation);
            var b=pool.submit(operation);
            assertEquals(java.util.Set.of(200,409),java.util.Set.of(a.get(),b.get()));
            assertEquals(1,reads.detail(user,id).progress().version());
        }finally{
            db.update("delete from library_entries where user_id=?",user);
            db.update("delete from users where id=?",user);
            db.update("delete from subjects where id=?",id);
        }
    }

    @Test void skipCatchUpCompleteUndoAndUnknownDates(){
        var user=UUID.randomUUID();
        db.update("insert into users(id,email,nickname,password_hash) values(?,?,'Test','unused')",user,user+"@local.test");
        long source=UUID.randomUUID().getMostSignificantBits() & 0xffffffffffffL;
        long id=db.queryForObject("insert into subjects(bangumi_id,original_name,planned) values(?,'Test',12) returning id",Long.class,source);
        var day=LocalDate.now(clock);
        long[] ep=new long[13];
        for(int i=1;i<=12;i++)ep[i]=db.queryForObject("""
            insert into episodes(bangumi_episode_id,subject_id,category,sort,airdate)
            values(?,?,0,?,?) returning id
            """,Long.class,source+i,id,i,day.plusDays(i-8));
        var p=writes.change(user,id,new LibraryService.Change(0L,true,null,null,null)).progress();
        for(int i:new int[]{1,2,4})p=writes.episode(user,id,ep[i],p.version(),true).progress();
        assertEquals(3,p.watched());
        assertEquals(ep[3],p.next().id());
        assertEquals(ep[9],catalog.detail(id).next().id());
        assertEquals("预计连载中",catalog.detail(id).airing());
        var key=UUID.randomUUID();
        long version=p.version();
        var first=writes.catchUp(user,id,version,key);
        assertEquals(5,first.added().size());
        p=writes.catchUp(user,id,version,key).progress();
        assertEquals(8,p.watched());
        assertEquals("WATCHING",p.state());
        db.update("update episodes set airdate=? where subject_id=?",day,id);
        p=writes.catchUp(user,id,p.version(),UUID.randomUUID()).progress();
        assertEquals("DONE",p.state());
        p=writes.review(user,id,new LibraryService.Note(0L,"note"),false).progress();
        p=writes.episode(user,id,ep[6],p.version(),false).progress();
        assertEquals("WATCHING",p.state());
        assertEquals(11,p.watched());
        assertEquals(ep[6],p.next().id());
        assertTrue(p.favorite());
        assertEquals("note",reads.detail(user,id).review());
        db.update("update subjects set planned=null where id=?",id);
        db.update("update episodes set airdate=null where id=?",ep[6]);
        db.update("update episodes set airdate=? where id=?",day.plusDays(1),ep[12]);
        assertEquals(10,catalog.detail(id).aired());
        assertEquals(ep[12],catalog.detail(id).next().id());
        assertNotEquals("DONE",reads.detail(user,id).progress().state());
        db.update("update episodes set airdate=? where id=?",day,ep[12]);
        p=writes.change(user,id,new LibraryService.Change(p.version(),null,null,true,null)).progress();
        assertEquals("DONE",p.state());
        p=writes.change(user,id,new LibraryService.Change(p.version(),null,true,null,true)).progress();
        assertEquals("PLANNED",p.state());
        assertEquals(0,p.watched());
        assertTrue(p.favorite());
        assertEquals("note",reads.detail(user,id).review());
    }
}
