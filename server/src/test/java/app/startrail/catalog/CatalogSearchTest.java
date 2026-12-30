package app.startrail.catalog;

import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("api")
@Transactional
class CatalogSearchTest {
    @Autowired JdbcTemplate db;
    @Autowired CatalogController catalog;
    @Autowired ObjectMapper json;
    private final long first=UUID.randomUUID().getMostSignificantBits()&0xffffffffffffL;
    private final String term="番'_% "+first;

    private long title(long source,String cn,String original,String alias){
        long id=db.queryForObject("""
            INSERT INTO subjects(bangumi_id,name_cn,original_name) VALUES (?,?,?) RETURNING id
            """,Long.class,source,cn,original);
        for(String name:List.of(cn,original,alias))if(!name.isBlank())
            db.update("INSERT INTO subject_names(subject_id,normalized,name) VALUES(?,?,?)",id,CatalogImport.normalize(name),name);
        return id;
    }

    @Test void exactChineseThenOriginalAliasPrefixAndSubstringAcrossCursors(){
        var ids=List.of(
            title(first,term,"first",""),
            title(first+1,"",term,""),
            title(first+2,"","third",term),
            title(first+3,term+" 续篇","fourth",""),
            title(first+4,"剧场版 "+term,"fifth",""),
            title(first+5,"","PV "+term,"")
        );
        var actual=new ArrayList<Long>();
        Long cursor=null;
        for(int page=0;page<3;page++){
            var result=catalog.list(term.replace(" ",""),null,false,null,"","",cursor,2,
                "","","","","",true,"");
            actual.addAll(result.items().stream().map(CatalogController.Card::id).toList());
            cursor=result.nextCursor();
        }
        assertNull(cursor);
        assertEquals(ids,actual);
    }

    private class Upstream extends BangumiClient {
        int calls;
        boolean unavailable,missing;
        Upstream(){super(new BangumiBudget("test",db));}
        private Entry row(long id,boolean restricted){
            return new Entry(id,2,restricted,"title","作品 "+id,"","TV","2025-04-01",null,null,
                null,null,null,null,new Images("https://lain.bgm.tv/pic/cover/l/12/34/"+id+".jpg"));
        }
        @Override Entry entry(long id){
            calls++;
            if(missing)throw new CatalogProblem(404,"RESTRICTED","条目不可展示");
            return row(id,false);
        }
        @Override Results search(String keyword,int offset){
            calls++;
            if(unavailable)throw CatalogProblem.upstream();
            if(offset==3)return new Results(4,List.of(row(first+2,false)));
            if(offset>3)return new Results(4,List.of());
            return new Results(4,List.of(row(first,false),row(first,false),row(first+1,true)));
        }
    }
    private SearchCache cache(Upstream upstream){
        return new SearchCache(db,upstream,Clock.systemUTC(),json);
    }
    private void age(String query,int offset,String interval){
        assertEquals(1,db.update("""
            UPDATE search_cache SET fetched_at=now()-?::interval
            WHERE query_hash=sha256(convert_to(?,'UTF8')) AND page_offset=?
            """,interval,CatalogImport.normalize(query),offset));
    }

    @Test void pageCacheFollowsLocalVisibilityAndRefreshesWithoutLosingGoodRows(){
        var api=new Upstream();
        var cache=cache(api);
        var fresh=cache.find(term,0,false);
        assertFalse(fresh.cached());
        assertEquals(1,fresh.items().size());
        assertNull(fresh.items().getFirst().localId());
        assertEquals(3L,fresh.nextCursor());
        assertEquals(1,db.queryForObject("select count(*) from poster_sources where bangumi_id in (?,?)",Integer.class,first,first+1));
        assertEquals(first+2,cache.find(term,3,false).items().getFirst().bangumiId());
        var id=title(first,"本地","title","");
        var hit=cache(api).find(" "+term+" ",0,true);
        assertTrue(hit.cached());
        assertEquals(id,hit.items().getFirst().localId());
        assertEquals(LocalDate.of(2025,4,1),hit.items().getFirst().premiere());
        assertEquals(2,api.calls);
        age(term,0,"2 minutes");
        assertFalse(cache.find(term,0,true).cached());
        age(term,0,"25 hours");
        api.unavailable=true;
        var stale=cache.find(term,0,false);
        assertTrue(stale.cached()&&stale.stale());
        assertEquals(id,stale.items().getFirst().localId());
        db.update("UPDATE subjects SET visible=false WHERE id=?",id);
        assertTrue(cache.find(term,0,false).items().isEmpty());
        assertEquals(4,api.calls);
        age(term,0,"8 days");
        assertThrows(CatalogProblem.class,()->cache(api).find(term,0,false));
    }

    @Test void errorsAreNotEmptyHitsAndDeletedIdDoesNotReappear(){
        var api=new Upstream();
        var cache=cache(api);
        String id=Long.toString(first);
        long local=title(first,"本地","title","");
        assertEquals(first,cache.find(term,0,false).items().getFirst().bangumiId());
        assertEquals(first,cache.find(id,0,false).items().getFirst().bangumiId());
        age(id,0,"2 minutes");
        api.missing=true;
        assertEquals(404,assertThrows(CatalogProblem.class,()->cache.find(id,0,true)).status);
        assertThrows(CatalogProblem.class,()->catalog.detail(local));
        assertThrows(CatalogProblem.class,()->cache.find(id,0,false));
        api.unavailable=true;
        assertEquals(503,assertThrows(CatalogProblem.class,()->cache.find(term,0,false)).status);
        assertEquals(429,assertThrows(CatalogProblem.class,()->cache.find(term,0,false)).status);
        api.unavailable=false;
        assertFalse(cache(api).find(term,0,false).cached());
        assertFalse(cache.find(term,4,false).cached());
        age(term,4,"29 minutes");
        assertTrue(cache.find(term,4,false).cached());
        age(term,4,"31 minutes");
        assertFalse(cache.find(term,4,false).cached());
    }
}
