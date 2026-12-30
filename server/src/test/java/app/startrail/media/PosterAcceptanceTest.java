package app.startrail.media;

import app.startrail.identity.IdentityService;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.ServletWebRequest;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named="ISOLATED_POSTER_TEST",matches="true")
class PosterAcceptanceTest {
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate tx;
    @Autowired S3PosterStore store;

    @Test void missingInvalidUnavailableAndLostLease(){
        var unavailable=org.mockito.Mockito.mock(S3PosterStore.class);
        for(String code:List.of("ABSENT","INVALID_IMAGE","STORAGE","LEASE_LOST")){
            long id=UUID.randomUUID().getMostSignificantBits() & 0xffffffffffffL;
            db.update("insert into subjects(bangumi_id,original_name) values(?,'poster failure')",id);
            var origin=new PosterOrigin(null){
                @Override Image download(long source,Path file){
                    if(code.equals("STORAGE"))throw new AssertionError("unexpected origin request");
                    if(code.equals("LEASE_LOST")){
                        db.update("update poster_bindings set lease_until=now()-interval '1 second' where bangumi_id=?",id);
                        return new Image("a".repeat(64),"posters/s345/uncommitted","image/png",1,1,1);
                    }
                    throw new PosterFailure(code);
                }
            };
            var fake=org.mockito.Mockito.mock(S3PosterStore.class);
            org.mockito.Mockito.when(fake.writable()).thenReturn(true);
            var controller=new PosterController(db,tx,code.equals("STORAGE")?unavailable:fake,origin,true,"");
            var req=new MockHttpServletRequest();
            var response=controller.poster(id,req,new ServletWebRequest(req));
            assertEquals(code.equals("ABSENT")?404:503,response.getStatusCode().value());
            assertEquals(0,db.queryForObject("select count(*) from poster_bindings where bangumi_id=? and state='READY'",Integer.class,id));
            if(!code.equals("STORAGE"))assertEquals(code,db.queryForObject("select last_error from poster_bindings where bangumi_id=?",String.class,id));
        }
    }

    @Test void concurrentMissBackoffOfflineReadAndReplacement() throws Exception {
        var calls=new AtomicInteger();
        long id=UUID.randomUUID().getMostSignificantBits() & 0xffffffffffffL;
        db.update("insert into subjects(bangumi_id,original_name) values(?,'poster test')",id);
        var user=new IdentityService.Account(UUID.randomUUID(),"test@local.test","test");
        var origin=new PosterOrigin(null){
            @Override Image download(long source,Path file){
                int n=calls.incrementAndGet();
                if(n==1||n==3)throw new PosterFailure("ORIGIN_IO");
                try{
                    Thread.sleep(150);
                    var image=new java.awt.image.BufferedImage(1,1,1);
                    image.setRGB(0,0,n);
                    javax.imageio.ImageIO.write(image,"png",file.toFile());
                    String sha=hash(Files.readAllBytes(file));
                    return new Image(sha,"posters/s345/"+sha,"image/png",1,1,Files.size(file));
                }catch(Exception e){throw new AssertionError(e);}
            }
        };
        var controller=new PosterController(db,tx,store,origin,true,user.id().toString());
        var req=new MockHttpServletRequest();
        var web=new ServletWebRequest(req);
        assertEquals(503,controller.poster(id,req,web).getStatusCode().value());
        controller.poster(id,req,web);
        assertEquals(1,calls.get());
        db.update("update poster_bindings set retry_at=now() where bangumi_id=?",id);
        try(var pool=Executors.newFixedThreadPool(30)){
            List<Callable<byte[]>> work=Collections.nCopies(30,()->{
                var r=new MockHttpServletRequest();
                return controller.poster(id,r,new ServletWebRequest(r)).getBody();
            });
            var results=pool.invokeAll(work);
            var first=results.getFirst().get();
            assertNotNull(first);
            for(var r:results)assertArrayEquals(first,r.get());
            assertEquals(2,calls.get());
            assertEquals(503,controller.refresh(id,user,req).getStatusCode().value());
            var offline=new PosterController(db,tx,store,origin,false,"");
            assertArrayEquals(first,offline.poster(id,req,web).getBody());
            assertEquals(204,controller.refresh(id,user,req).getStatusCode().value());
            var updated=offline.poster(id,req,web);
            assertNotNull(updated.getBody());
            assertFalse(Arrays.equals(first,updated.getBody()));
            req.addHeader("If-None-Match",updated.getHeaders().getETag());
            assertEquals(304,offline.poster(id,req,new ServletWebRequest(req)).getStatusCode().value());
            assertEquals(4,calls.get());
        }
    }
}
