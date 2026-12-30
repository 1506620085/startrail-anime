package app.startrail.catalog;

import com.fasterxml.jackson.annotation.*;
import java.io.*;
import java.math.BigDecimal;
import java.net.HttpURLConnection;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;

@Component
@Profile({"api","worker"})
class BangumiClient {
    @JsonIgnoreProperties(ignoreUnknown=true)
    record Entry(long id,int type,Boolean nsfw,String name,String name_cn,String summary,
                 String platform,String date,Integer eps,Integer total_episodes,Rating rating,
                 List<Tag> tags,List<Field> infobox,List<String> meta_tags,Images images){
        Entry {
            if((name_cn==null||name_cn.isBlank())&&infobox!=null){
                for(var field:infobox){
                    if(field==null||!"中文名".equals(field.key())||field.value()==null)continue;
                    var values=field.value() instanceof List<?> list?list:List.of(field.value());
                    for(Object value:values){
                        Object item=value instanceof Map<?,?> map?map.get("v"):value;
                        if(item instanceof String title&&!title.isBlank()){
                            name_cn=title.strip();
                            break;
                        }
                    }
                    if(name_cn!=null&&!name_cn.isBlank())break;
                }
            }
        }
        Entry(long id,int type,Boolean nsfw,String name,String name_cn,String summary,
              String platform,String date,Integer eps,Integer total_episodes,Rating rating,
              List<Tag> tags,List<Field> infobox,List<String> meta_tags){
            this(id,type,nsfw,name,name_cn,summary,platform,date,eps,total_episodes,rating,tags,infobox,meta_tags,null);
        }
        String posterUrl(){return images==null?null:images.large();}
    }
    @JsonIgnoreProperties(ignoreUnknown=true)
    record Images(String large){}
    @JsonIgnoreProperties(ignoreUnknown=true)
    record Rating(Double score,Integer rank,Integer total){
        Rating(Double score){this(score,null,null);}
    }
    @JsonIgnoreProperties(ignoreUnknown=true)
    record Tag(String name){}
    @JsonIgnoreProperties(ignoreUnknown=true)
    record Field(String key,Object value){}
    @JsonIgnoreProperties(ignoreUnknown=true)
    record Part(long id,Long subject_id,Integer type,BigDecimal sort,String name_cn,String name,String airdate){}
    @JsonIgnoreProperties(ignoreUnknown=true)
    record Link(long id,int type,String relation,String name,String name_cn,Boolean nsfw){
        Link(long id,int type,String relation){this(id,type,relation,null,null,null);}
    }
    @JsonIgnoreProperties(ignoreUnknown=true)
    record Results(Integer total,List<Entry> data){}
    @JsonIgnoreProperties(ignoreUnknown=true)
    record Parts(Integer total,Integer offset,List<Part> data){}
    record Snapshot(Entry entry,List<Part> parts,Link[] links){}

    private final RestClient api;
    private final BangumiBudget budget;

    BangumiClient(BangumiBudget budget){
        this.budget=budget;
        var factory=new SimpleClientHttpRequestFactory(){
            @Override protected void prepareConnection(HttpURLConnection connection,String method) throws IOException {
                super.prepareConnection(connection,method);
                connection.setInstanceFollowRedirects(false);
            }
        };
        factory.setProxy(budget.proxy);
        factory.setConnectTimeout(5000);
        // Keyword responses include full infoboxes and may arrive in chunks over the proxy.
        factory.setReadTimeout(25000);
        api=RestClient.builder().baseUrl("https://api.bgm.tv/v0")
            .requestFactory(factory).defaultHeader(HttpHeaders.USER_AGENT,budget.agent)
            .defaultStatusHandler(code->!code.is2xxSuccessful(),(req,res)->{
                int code=res.getStatusCode().value();
                if(code==429){
                    budget.defer(res.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
                    throw new CatalogProblem(429,"UPSTREAM_LIMIT","Bangumi 请求频繁，请稍后重试");
                }
                if(code==404)throw CatalogProblem.missing();
                if(code>=500)throw new ResourceAccessException("Bangumi unavailable");
                throw CatalogProblem.upstream();
            }).build();
    }

    private <T> T fetch(String kind,Supplier<T> work){
        for(int attempt=0;;attempt++){
            try{
                T result=budget.call(kind,work);
                if(result==null)throw CatalogProblem.upstream();
                return result;
            }catch(ResourceAccessException transientFailure){
                if(attempt>=2||"search".equals(kind))throw CatalogProblem.upstream();
                try{Thread.sleep((500L<<attempt)+ThreadLocalRandom.current().nextInt(250));}
                catch(InterruptedException ex){Thread.currentThread().interrupt();throw CatalogProblem.upstream();}
            }catch(RestClientException invalid){
                org.slf4j.LoggerFactory.getLogger(BangumiClient.class)
                    .warn("Bangumi response failed ({})",invalid.getMostSpecificCause().getClass().getSimpleName());
                throw CatalogProblem.upstream();
            }
        }
    }
    static boolean allowed(Entry item){
        return item!=null && item.id()>0 && item.type()==2 && Boolean.FALSE.equals(item.nsfw());
    }
    Entry entry(long id){
        Entry item=fetch("entry",()->api.get().uri("/subjects/{id}",id).retrieve().body(Entry.class));
        if(item.id()==id&&Boolean.TRUE.equals(item.nsfw()))throw new CatalogProblem(404,"RESTRICTED","条目不可展示");
        if(item.id()!=id || !allowed(item))throw CatalogProblem.missing();
        return item;
    }
    private Results searchPage(Map<String,Object> query,int offset){
        byte[] payload=Classification.JSON.writeValueAsBytes(query);
        return fetch(query.containsKey("sort")?"discover":"search",()->api.post().uri("/search/subjects?limit=20&offset={offset}",offset)
            .contentType(MediaType.APPLICATION_JSON).contentLength(payload.length).body(payload)
            .retrieve().body(Results.class));
    }
    Results search(String keyword,int offset){
        var page=searchPage(Map.of("keyword",keyword,"filter",Map.of("type",List.of(2),"nsfw",false)),offset);
        if(page.data()==null||page.total()==null||page.total()<0||page.data().size()>20)
            throw CatalogProblem.upstream();
        return page;
    }

    Results season(java.time.LocalDate start,int offset){
        var page=searchPage(Map.of("keyword","","sort","rank","filter",Map.of("type",List.of(2),"nsfw",false,
                "air_date",List.of(">="+start,"<"+start.plusMonths(3)))),offset);
        if(page.total()==null||page.total()<=0||page.total()>10000||page.data()==null||
           page.data().size()!=Math.min(20,page.total()-offset)||page.data().isEmpty())throw CatalogProblem.upstream();
        return page;
    }
    Snapshot snapshot(long id){
        return new Snapshot(entry(id),episodes(id,()->{}),relations(id));
    }
    List<Part> episodes(long id,Runnable heartbeat){
        List<Part> parts=new ArrayList<>();
        Set<Long> seen=new HashSet<>();
        Integer expected=null;
        do{
            int offset=parts.size();
            if(offset>0)heartbeat.run();
            Parts page=fetch("episodes",()->api.get().uri("/episodes?subject_id={id}&type=0&limit=100&offset={offset}",id,offset)
                .retrieve().body(Parts.class));
            if(page.total()==null || page.total()<0 || page.total()>20000 ||
                    (expected!=null&&!expected.equals(page.total())) ||
                    (page.offset()!=null&&page.offset()!=offset) || page.data()==null ||
                    page.data().size()>100 || (page.data().isEmpty()&&offset<page.total()))
                throw CatalogProblem.upstream();
            expected=page.total();
            for(Part part:page.data()){
                if(part==null || part.id()<=0 || !seen.add(part.id()) ||
                        (part.subject_id()!=null&&part.subject_id()!=id) ||
                        !Integer.valueOf(0).equals(part.type()) || part.sort()==null)
                    throw CatalogProblem.upstream();
                parts.add(part);
            }
            if(parts.size()>expected)throw CatalogProblem.upstream();
        }while(parts.size()<expected);
        return parts;
    }
    Link[] relations(long id){
        return fetch("relations",()->api.get().uri("/subjects/{id}/subjects",id).retrieve().body(Link[].class));
    }
}
