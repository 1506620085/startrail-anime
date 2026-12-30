package app.startrail.media;

import app.startrail.identity.IdentityService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.WebRequest;

@RestController
@Profile("api")
public class PosterController {
    private static final Logger log=LoggerFactory.getLogger(PosterController.class);
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final S3PosterStore store;
    private final PosterOrigin origin;
    private final boolean enabled;
    private final String operator;
    private final ConcurrentMap<Long,CompletableFuture<Picture>> flights=new ConcurrentHashMap<>();
    private final Map<String,Integer> clients=new HashMap<>();
    private final Semaphore slots=new Semaphore(8);

    public PosterController(JdbcTemplate db,TransactionTemplate tx,S3PosterStore store,PosterOrigin origin,
                            @Value("${POSTER_ORIGIN_ENABLED:false}") boolean enabled,
                            @Value("${POSTER_ADMIN_ID:}") String operator){
        this.db=db;
        this.tx=tx;
        this.store=store;
        this.origin=origin;
        this.enabled=enabled;
        this.operator=operator;
        if(!enabled)log.info("Poster downloads disabled (POSTER_ORIGIN_ENABLED=false). Serving cached objects only.");
        if(!store.writable())log.warn("Poster storage not configured. Check S3_ENDPOINT, S3_ACCESS_KEY and S3_SECRET_KEY.");
    }

    private record Binding(String state,String sha,String key,String mime,long retrySeconds,int failures){}
    private record Picture(String sha,String mime,byte[] bytes){}

    // A manual replacement keeps serving the old object until publication commits.
    @PostMapping("/api/v1/admin/media/bangumi/subjects/{id}/refresh")
    public ResponseEntity<Void> refresh(@PathVariable long id,
            @AuthenticationPrincipal IdentityService.Account user,HttpServletRequest request){
        if(user==null||!user.id().toString().equals(operator))return ResponseEntity.status(403).build();
        if(!enabled||!store.writable())return ResponseEntity.status(503).build();
        String ip=request.getRemoteAddr();
        if(!enter(ip))return ResponseEntity.status(429).build();
        try{
            UUID token=UUID.randomUUID();
            int claimed=db.update("""
                UPDATE poster_bindings SET lease=?,lease_until=now()+interval '2 minutes',updated_at=now()
                WHERE bangumi_id=? AND variant='master' AND state IN ('READY','REPAIR')
                  AND (lease_until IS NULL OR lease_until<=now())
                  AND EXISTS(SELECT 1 FROM subjects WHERE bangumi_id=? AND visible)
                """,token,id,id);
            if(claimed==0)return ResponseEntity.status(409).build();
            log.info("Poster refresh requested for subject {} by {}",id,user.id());
            transfer(id,token,0,true);
            log.info("Poster refresh published for subject {}",id);
            return ResponseEntity.noContent().build();
        }catch(PosterFailure failure){return ResponseEntity.status(503).build();}
        finally{leave(ip);}
    }

    @GetMapping("/api/v1/media/bangumi/subjects/{id}/poster")
    public ResponseEntity<byte[]> poster(@PathVariable long id,HttpServletRequest request,WebRequest web){
        try{
            Binding current=binding(id);
            if("READY".equals(current.state()) && web.checkNotModified(quote(current.sha())))
                return ResponseEntity.status(304).header("Cache-Control","private, max-age=86400").eTag(quote(current.sha())).build();
            Picture picture="READY".equals(current.state())?read(id,current):cold(id,request.getRemoteAddr(),current);
            return ResponseEntity.ok().contentType(MediaType.parseMediaType(picture.mime()))
                .header("Cache-Control","private, max-age=86400").eTag(quote(picture.sha())).body(picture.bytes());
        }catch(PosterFailure ex){
            int status=switch(ex.code){
                case "ABSENT","HIDDEN","DISABLED" -> 404;
                default -> 503;
            };
            var response=ResponseEntity.status(status).cacheControl(CacheControl.noStore());
            if(!"HIDDEN".equals(ex.code))response.header("X-Poster-Status",ex.code);
            if(status==503)response.header(HttpHeaders.RETRY_AFTER,Long.toString(Math.max(3,ex.retry)));
            return response.build();
        }
    }
    private static String quote(String sha){return "\""+sha+"\"";}

    private Binding binding(long id){
        return db.query("""
            SELECT b.state,b.active_sha256,m.object_key,m.mime,ceil(extract(epoch FROM b.retry_at-now())),b.failures
            FROM subjects s
            LEFT JOIN poster_bindings b ON b.bangumi_id=s.bangumi_id AND b.variant='master'
            LEFT JOIN media_objects m ON m.sha256=b.active_sha256
            WHERE s.bangumi_id=? AND s.visible
            """,(rs,n)->new Binding(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),
               rs.getLong(5),rs.getInt(6)),id).stream().findFirst().orElseThrow(()->new PosterFailure("HIDDEN"));
    }

    private Picture read(long id,Binding b){
        try{return new Picture(b.sha(),b.mime(),store.read(b.key(),b.sha()));}
        catch(PosterFailure ex){
            if(ex.code.equals("MISSING")||ex.code.equals("CORRUPT")){
                db.update("""
                    UPDATE poster_bindings SET state='REPAIR',last_error=?,updated_at=now()
                    WHERE bangumi_id=? AND variant='master' AND active_sha256=?
                    """,ex.code,id,b.sha());
                log.warn("Poster requires repair for subject {} ({})",id,ex.code);
            }
            throw ex;
        }
    }

    private synchronized boolean enter(String ip){
        if(clients.getOrDefault(ip,0)>=4||!slots.tryAcquire())return false;
        clients.merge(ip,1,Integer::sum);
        return true;
    }
    private synchronized void leave(String ip){
        clients.computeIfPresent(ip,(k,v)->v==1?null:v-1);
        slots.release();
    }
    private Picture cold(long id,String ip,Binding b){
        if(!enabled)throw new PosterFailure("DISABLED");
        if("REPAIR".equals(b.state()))throw new PosterFailure("REPAIR");
        if(b.retrySeconds()>0)throw new PosterFailure("ABSENT".equals(b.state())?"ABSENT":"BACKOFF",b.retrySeconds());
        if(!store.writable())throw new PosterFailure("STORAGE",60);
        var future=new CompletableFuture<Picture>();
        var existing=flights.putIfAbsent(id,future);
        if(existing!=null){
            try{return existing.get(25,TimeUnit.SECONDS);}
            catch(ExecutionException e){
                if(e.getCause() instanceof PosterFailure f)throw f;
                throw new PosterFailure("RETRY");
            }catch(InterruptedException e){Thread.currentThread().interrupt();throw new PosterFailure("RETRY");}
            catch(TimeoutException e){throw new PosterFailure("RETRY");}
        }
        try{
            if(!enter(ip))throw new PosterFailure("BUSY");
            try{
                Picture result=claim(id,b.failures());
                future.complete(result);
                return result;
            }finally{leave(ip);}
        }catch(RuntimeException ex){
            future.completeExceptionally(ex);
            throw ex;
        }finally{flights.remove(id,future);}
    }

    private Picture claim(long id,int failures){
        UUID lease=UUID.randomUUID();
        int acquired=db.update("""
            INSERT INTO poster_bindings AS b(bangumi_id,state,lease,lease_until)
            SELECT bangumi_id,'FETCHING',?,now()+interval '2 minutes' FROM subjects WHERE bangumi_id=? AND visible
            ON CONFLICT(bangumi_id,variant) DO UPDATE SET state='FETCHING',lease=excluded.lease,
              lease_until=excluded.lease_until,retry_at=NULL,updated_at=now()
            WHERE b.active_sha256 IS NULL AND (b.lease_until IS NULL OR b.lease_until<=now())
              AND (b.retry_at IS NULL OR b.retry_at<=now())
            """,lease,id);
        if(acquired==0){
            for(int n=0;n<12;n++){
                var other=binding(id);
                if("READY".equals(other.state()))return read(id,other);
                if(!"FETCHING".equals(other.state()))break;
                try{Thread.sleep(300);}
                catch(InterruptedException e){Thread.currentThread().interrupt();break;}
            }
            throw new PosterFailure("BUSY");
        }
        return transfer(id,lease,failures,false);
    }

    private PosterOrigin.Image fetch(long id,Path file,boolean replacement){
        if(replacement)return origin.download(id,file);
        String source=db.queryForList("SELECT source_url FROM poster_sources WHERE bangumi_id=?",String.class,id)
            .stream().findFirst().orElse(null);
        if(source==null)return origin.download(id,file);
        try{
            return origin.fromSource(id,file,source);
        }catch(PosterFailure failure){
            // Never retry a throttled request or fetch a second oversized response.
            if(!Set.of("ABSENT","EXPIRED","BLOCKED","REDIRECT","ORIGIN_IO","ORIGIN_HTTP").contains(failure.code))
                throw failure;
            // Keep an old URL during negative caching so repeated identical metadata
            // cannot restart the seven-day missing-image window.
            var image=origin.download(id,file);
            db.update("DELETE FROM poster_sources WHERE bangumi_id=? AND source_url=?",id,source);
            return image;
        }
    }

    private Picture transfer(long id,UUID lease,int failures,boolean replacement){
        Path file=null;
        try{
            file=Files.createTempFile("startrail-poster-",".tmp");
            var image=fetch(id,file,replacement);
            boolean known=Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM media_objects WHERE sha256=?)",Boolean.class,image.sha()));
            if(!known||replacement&&Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM poster_bindings WHERE bangumi_id=? AND variant='master'
                  AND state='REPAIR' AND lease=? AND active_sha256=?)
                """,Boolean.class,id,lease,image.sha())))
                store.write(image.key(),image.mime(),file);
            byte[] bytes=store.read(image.key(),image.sha());
            publish(id,lease,image);
            return new Picture(image.sha(),image.mime(),bytes);
        }catch(IOException|RuntimeException ex){
            PosterFailure failure=ex instanceof PosterFailure f?f:new PosterFailure("FETCH_FAILED");
            boolean absent=failure.code.equals("ABSENT");
            long retry=absent?604800:Math.max(failure.retry,Math.min(3600,30L<<Math.min(failures,7)));
            log.warn("Poster {} failed ({}, {}), retry after {}s",id,failure.code,ex.getClass().getSimpleName(),retry);
            if(replacement)db.update("""
                UPDATE poster_bindings SET last_error=?,lease=NULL,lease_until=NULL,updated_at=now()
                WHERE bangumi_id=? AND variant='master' AND lease=?
                """,failure.code,id,lease);
            else db.update("""
                UPDATE poster_bindings SET state=?,last_error=?,failures=failures+1,lease=NULL,lease_until=NULL,
                    retry_at=now()+make_interval(secs=>?),updated_at=now()
                WHERE bangumi_id=? AND variant='master' AND lease=?
                """,absent?"ABSENT":"RETRY_AT",failure.code,retry,id,lease);
            throw new PosterFailure(failure.code,retry);
        }finally{
            if(file!=null)try{Files.deleteIfExists(file);}
            catch(IOException e){log.warn("Unable to remove temporary file for poster {}",id);}
        }
    }

    private void publish(long id,UUID lease,PosterOrigin.Image image){
        tx.executeWithoutResult(status->{
            db.update("""
                INSERT INTO media_objects(sha256,object_key,byte_size,mime,width,height)
                VALUES (?,?,?,?,?,?) ON CONFLICT(sha256) DO NOTHING
                """,image.sha(),image.key(),image.size(),image.mime(),image.width(),image.height());
            int changed=db.update("""
                UPDATE poster_bindings SET state='READY',active_sha256=?,lease=NULL,lease_until=NULL,
                   last_error=NULL,retry_at=NULL,failures=0,updated_at=now()
                WHERE bangumi_id=? AND variant='master' AND lease=? AND lease_until>now()
                  AND EXISTS(SELECT 1 FROM subjects WHERE bangumi_id=? AND visible)
                """,image.sha(),id,lease,id);
            if(changed!=1)throw new PosterFailure("LEASE_LOST");
        });
    }
}
