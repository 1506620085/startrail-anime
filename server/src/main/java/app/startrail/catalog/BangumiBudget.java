package app.startrail.catalog;

import java.time.*;
import java.net.*;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.stereotype.Component;
import org.springframework.jdbc.core.JdbcTemplate;

@Component
@Profile({"api","worker"})
public class BangumiBudget {
    private final ReentrantLock lane=new ReentrantLock(true);
    private final java.util.concurrent.Semaphore active=new java.util.concurrent.Semaphore(4,true);
    private volatile long next;
    public final String agent;
    public final Proxy proxy;
    private final JdbcTemplate db;

    public BangumiBudget(String agent,JdbcTemplate db){this(agent,db,"");}

    @org.springframework.beans.factory.annotation.Autowired
    public BangumiBudget(@Value("${BANGUMI_USER_AGENT:Startrail/0.1 (local development)}") String agent,JdbcTemplate db,
                          @Value("${STARTRAIL_HTTP_PROXY:}") String endpoint){
        this.agent=agent;
        this.db=db;
        this.proxy=parseProxy(endpoint);
    }

    static Proxy parseProxy(String value){
        if(value.isBlank())return Proxy.NO_PROXY;
        try{
            var uri=new URI(value.strip());
            if("http".equalsIgnoreCase(uri.getScheme()) && uri.getHost()!=null &&
               uri.getPort()>0 && uri.getPort()<=65535 && uri.getUserInfo()==null &&
               uri.getQuery()==null && uri.getFragment()==null &&
               (uri.getPath().isEmpty() || uri.getPath().equals("/")))
                return new Proxy(Proxy.Type.HTTP,new InetSocketAddress(uri.getHost(),uri.getPort()));
        }catch(URISyntaxException ignored){}
        throw new IllegalArgumentException("STARTRAIL_HTTP_PROXY requires http://host:port without credentials");
    }

    @Bean Clock catalogClock(){return Clock.system(ZoneId.of("Asia/Shanghai"));}

    public <T> T call(Supplier<T> work){
        return call("metadata",work);
    }

    public <T> T call(String kind,Supplier<T> work){
        try{
            if(!active.tryAcquire(6,TimeUnit.SECONDS))throw busy();
            try{
                if(Boolean.TRUE.equals(db.queryForObject("""
                    SELECT EXISTS(SELECT FROM upstream_metrics WHERE kind=? AND paused_until>now()
                        AND day >= (now() AT TIME ZONE 'Asia/Shanghai')::date-1)
                    """,Boolean.class,kind)))throw busy();
                reserveStart();
                long start=System.nanoTime();
                boolean failed=true;
                try{
                    T result=work.get();
                    failed=false;
                    return result;
                }catch(CatalogProblem e){
                    failed=e.status>=500||e.status==429;
                    throw e;
                }finally{
                    recordCall(kind,failed,TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start));
                }
            }finally{active.release();}
        }catch(InterruptedException ex){
            Thread.currentThread().interrupt();
            throw busy();
        }
    }

    private void recordCall(String kind,boolean failed,long duration){
        try{
            db.update("""
                INSERT INTO upstream_metrics AS m(kind,calls,failures,elapsed_ms,consecutive)
                VALUES (?,1,?,?,?)
                ON CONFLICT(day,kind) DO UPDATE SET calls=m.calls+1,
                    failures=m.failures+excluded.failures, elapsed_ms=m.elapsed_ms+excluded.elapsed_ms,
                    consecutive=CASE WHEN excluded.failures=0 THEN 0 ELSE m.consecutive+1 END,
                    paused_until=CASE WHEN excluded.failures=1 AND m.consecutive>=2
                                      THEN now()+interval '60 seconds' END
                """,kind,failed?1:0,duration,failed?1:0);
        }catch(org.springframework.dao.DataAccessException e){
            org.slf4j.LoggerFactory.getLogger(BangumiBudget.class).warn("Cannot record upstream metric for {}",kind);
        }
    }

    // A slow image response must not block unrelated lookups after the next slot opens.
    private void reserveStart() throws InterruptedException {
        if(!lane.tryLock(6,TimeUnit.SECONDS))throw busy();
        try{
            long wait=next-System.currentTimeMillis();
            if(wait>1200)throw busy();
            if(wait>0)Thread.sleep(wait);
            // Reserve a start time across API and worker processes. No database
            // connection is held during the wait or the external request.
            long deadline=System.nanoTime()+6_000_000_000L;
            while(db.update("UPDATE upstream_budget SET next_at=clock_timestamp()+interval '1 second' WHERE singleton AND next_at<=clock_timestamp()")==0){
                if(System.nanoTime()>deadline)throw busy();
                Thread.sleep(200);
            }
            next=System.currentTimeMillis()+1000;
        }finally{lane.unlock();}
    }
    public void defer(String header){
        long seconds=retrySeconds(header);
        next=Math.max(next,System.currentTimeMillis()+seconds*1000);
        db.update("UPDATE upstream_budget SET next_at=greatest(next_at,clock_timestamp()+make_interval(secs=>?))",seconds);
    }
    public static long retrySeconds(String header){
        if(header==null)return 60;
        try{
            return Math.clamp(Long.parseLong(header),1L,86400L);
        }catch(NumberFormatException ex){
            try{
                var instant=ZonedDateTime.parse(header,DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
                return Math.clamp(Duration.between(Instant.now(),instant).getSeconds()+1,1L,86400L);
            }catch(DateTimeException invalid){return 60;}
        }
    }
    private CatalogProblem busy(){return new CatalogProblem(429,"BUSY","上游繁忙，请稍后再试");}
}
