package app.startrail.catalog;

import app.startrail.media.PosterSources;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;
import static app.startrail.catalog.CatalogController.*;
import static app.startrail.catalog.CatalogImport.*;

/** Search is shared across users; never persist accounts, local IDs or raw search terms. */
@Service
@Profile("api")
final class SearchCache {
    private final JdbcTemplate db;
    private final BangumiClient api;
    private final Clock clock;
    private final ObjectMapper json;
    private record Key(String query,int offset){
        boolean idLookup(){return query.matches("[1-9][0-9]{0,17}");}
    }
    private record Local(long id,long source,boolean visible){}
    private record Result(List<Match> items,Long next,Instant fetched,int hits){
        Duration ttl(){
            if(items.isEmpty())return Duration.ofMinutes(30);
            return Duration.ofHours(hits>=10?6:24);
        }
    }
    private record Lookup(Result page,boolean cached,boolean stale){}
    private final ConcurrentMap<Key,CompletableFuture<Lookup>> pending=new ConcurrentHashMap<>();
    private final ConcurrentMap<Key,Instant> retryAfter=new ConcurrentHashMap<>();

    SearchCache(JdbcTemplate db,BangumiClient api,Clock clock,ObjectMapper json){
        this.db=db;
        this.api=api;
        this.clock=clock;
        this.json=json;
    }

    SearchPage find(String q,int offset,boolean refresh){
        String term=text(q);
        if(term.isBlank()||term.length()>120||term.indexOf(0)>=0||offset<0||offset>10000)throw CatalogProblem.bad();
        String normalized=normalize(term);
        if(normalized.isBlank())throw CatalogProblem.bad();
        var key=new Key(normalized,offset);
        if(key.idLookup()&&offset!=0)throw CatalogProblem.bad();
        var lookup=lookup(key,term,refresh);
        var result=lookup.page();
        List<Long> ids=result.items().stream().map(Match::bangumiId).toList();
        Map<Long,Local> mapped=new HashMap<>();
        if(!ids.isEmpty()){
            String params=String.join(",",Collections.nCopies(ids.size(),"?"));
            db.query("SELECT id,bangumi_id,visible FROM subjects WHERE bangumi_id IN ("+params+")",
                (rs,n)->new Local(rs.getLong(1),rs.getLong(2),rs.getBoolean(3)),ids.toArray())
                .forEach(row->mapped.put(row.source(),row));
        }
        var visible=new ArrayList<Match>();
        for(var hit:result.items()){
            Local row=mapped.get(hit.bangumiId());
            if(row==null)visible.add(hit);
            else if(row.visible())visible.add(new Match(hit.bangumiId(),hit.title(),hit.originalName(),hit.premiere(),row.id()));
        }
        return new SearchPage(visible,result.next(),lookup.cached(),lookup.stale(),result.fetched());
    }

    private Lookup lookup(Key key,String term,boolean refresh){
        var task=new CompletableFuture<Lookup>();
        var running=pending.putIfAbsent(key,task);
        if(running!=null){
            try{return running.join();}
            catch(CompletionException e){
                if(e.getCause() instanceof CatalogProblem p)throw p;
                throw CatalogProblem.upstream();
            }
        }
        try{
            Lookup result=resolve(key,term,refresh);
            task.complete(result);
            return result;
        }catch(RuntimeException failure){
            task.completeExceptionally(failure);
            throw failure;
        }finally{pending.remove(key,task);}
    }

    private Lookup resolve(Key key,String term,boolean refresh){
        Instant now=clock.instant();
        var cached=db.query("""
            UPDATE search_cache SET hits=least(hits+1,10)
            WHERE query_hash=sha256(convert_to(?,'UTF8')) AND page_offset=? AND fetched_at>?
            RETURNING items,next_cursor,fetched_at,hits
            """,(rs,n)->new Result(List.of(json.readValue(rs.getString(1),Match[].class)),
                rs.getObject(2,Long.class),rs.getTimestamp(3).toInstant(),rs.getInt(4)),
            key.query(),key.offset(),now.minus(Duration.ofDays(7)).atOffset(ZoneOffset.UTC)).stream().findFirst().orElse(null);
        // Force refresh bypasses the normal TTL, not the per-page cooldown or upstream budget.
        if(cached!=null && now.isBefore(cached.fetched().plus(refresh?Duration.ofMinutes(1):cached.ttl())))
            return new Lookup(cached,true,false);
        retryAfter.values().removeIf(until->!now.isBefore(until));
        if(retryAfter.containsKey(key)){
            if(cached!=null)return new Lookup(cached,true,true);
            throw new CatalogProblem(429,"UPSTREAM_LIMIT","上次补搜未完成，请稍后重试");
        }
        try{
            return new Lookup(fetch(key,term),false,false);
        }catch(CatalogProblem failure){
            if(failure.status==404){
                // Remove old keyword hits too when a direct lookup confirms a restricted ID.
                if(key.idLookup()&&"RESTRICTED".equals(failure.code))
                    hideRestricted(db,Long.parseLong(key.query()));
                db.update("DELETE FROM search_cache WHERE query_hash=sha256(convert_to(?,'UTF8'))",key.query());
                throw failure;
            }
            if(failure.status==429||failure.status>=500){
                retryAfter.put(key,clock.instant().plusSeconds(30));
                if(cached!=null)return new Lookup(cached,true,true);
            }
            throw failure;
        }
    }

    private Result fetch(Key key,String term){
        var page=key.idLookup()
            ?new BangumiClient.Results(1,List.of(api.entry(Long.parseLong(key.query()))))
            :api.search(term,key.offset());
        if(page.data().isEmpty()&&key.offset()<page.total())throw CatalogProblem.upstream();
        var items=new LinkedHashMap<Long,Match>();
        for(var s:page.data()){
            if(!BangumiClient.allowed(s)||items.containsKey(s.id()))continue;
            PosterSources.remember(db,s.id(),s.posterUrl());
            items.put(s.id(),new Match(s.id(),text(s.name_cn()).isEmpty()?text(s.name()):text(s.name_cn()),
                text(s.name()),date(s.date()),null));
        }
        // Advance using upstream rows, not the deduplicated and visibility-filtered count.
        long consumed=key.offset()+page.data().size();
        Long next=consumed<page.total()&&consumed<=10000?consumed:null;
        var result=new Result(List.copyOf(items.values()),next,clock.instant(),0);
        db.update("""
            INSERT INTO search_cache(query_hash,page_offset,items,next_cursor,fetched_at)
            VALUES(sha256(convert_to(?,'UTF8')),?,?::jsonb,?,?)
            ON CONFLICT(query_hash,page_offset) DO UPDATE SET
              items=excluded.items,next_cursor=excluded.next_cursor,fetched_at=excluded.fetched_at,hits=0
            WHERE search_cache.fetched_at<=excluded.fetched_at
            """,key.query(),key.offset(),json.writeValueAsString(result.items()),next,result.fetched().atOffset(ZoneOffset.UTC));
        db.update("DELETE FROM search_cache WHERE fetched_at<=?",result.fetched().minus(Duration.ofDays(7)).atOffset(ZoneOffset.UTC));
        return result;
    }
}
