package app.startrail.sync;

import app.startrail.catalog.Classification;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.*;
import java.text.Normalizer;
import java.time.*;
import java.util.*;
import java.util.zip.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@Profile("worker")
class ArchiveReader {
    static final int VERSION=2;
    private final JdbcTemplate db;
    private final SyncQueue jobs;
    private final ObjectMapper json;
    ArchiveReader(JdbcTemplate db,SyncQueue jobs,ObjectMapper json){this.db=db;this.jobs=jobs;this.json=json;}

    private enum Member {
        SUBJECT("subject","stage_subjects","""
            INSERT INTO stage_subjects AS t
            SELECT DISTINCT ?::uuid,source_id,payload,fingerprint,stats,stats_hash
            FROM jsonb_to_recordset(?::jsonb) x(source_id bigint,payload jsonb,fingerprint text,stats jsonb,stats_hash text)
            ON CONFLICT(run_id,source_id) DO UPDATE SET fingerprint=NULL
            WHERE (t.fingerprint,t.stats_hash) IS DISTINCT FROM (excluded.fingerprint,excluded.stats_hash)
            """),
        EPISODE("episode","stage_episodes","""
            INSERT INTO stage_episodes AS t
            SELECT DISTINCT ?::uuid,source_id,parent_id,payload,fingerprint
            FROM jsonb_to_recordset(?::jsonb) x(source_id bigint,parent_id bigint,payload jsonb,fingerprint text)
            ON CONFLICT(run_id,source_id) DO UPDATE SET fingerprint=NULL
            WHERE (t.fingerprint,t.parent_id) IS DISTINCT FROM (excluded.fingerprint,excluded.parent_id)
            """),
        LINKS("subject-relations","stage_relations","""
            INSERT INTO stage_relations AS t
            SELECT DISTINCT ?::uuid,parent_id,target_id,relation,position,fingerprint
            FROM jsonb_to_recordset(?::jsonb) x(parent_id bigint,target_id bigint,relation text,position integer,fingerprint text)
            ON CONFLICT(run_id,parent_id,target_id,relation) DO UPDATE SET fingerprint=NULL
            WHERE t.fingerprint IS DISTINCT FROM excluded.fingerprint
            """);
        final String file,table,insert;
        Member(String file,String table,String insert){this.file=file;this.table=table;this.insert=insert;}
    }
    private static final class Counts {
        long input,filtered,missing,invalid;
        String day(String raw){
            if(raw.isBlank()||raw.equals("0000-00-00")){missing++;return null;}
            try{
                LocalDate date=LocalDate.parse(raw);
                if(date.getYear()>0&&date.getYear()<10000)return date.toString();
            }catch(DateTimeException ignored){}
            invalid++;
            return null;
        }
    }
    private static long number(Map<?,?> fields,String key){
        Object value=fields.get(key);
        if(value instanceof Integer||value instanceof Long)return ((Number)value).longValue();
        throw new IllegalArgumentException("SCHEMA_CHANGE");
    }
    private static long id(Map<?,?> fields,String key){
        long value=number(fields,key);
        if(value<=0)throw new IllegalArgumentException("INVALID_ID");
        return value;
    }
    private static String text(Map<?,?> fields,String key){
        Object value=fields.get(key);
        if(value==null)return "";
        if(!(value instanceof String s))throw new IllegalArgumentException("SCHEMA_CHANGE");
        return s.replace("\r\n","\n").replace('\r','\n').replace("\u0000","").strip();
    }
    private String hash(Object value){
        try{
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(value)));
        }catch(NoSuchAlgorithmException ex){throw new IllegalStateException(ex);}
    }
    private static void index(Map<String,String> out,String value){
        String normalized=Normalizer.normalize(value.strip(),Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        if(!normalized.isBlank()&&normalized.length()<=512)out.merge(normalized,value.strip(),
            (a,b)->a.compareTo(b)<=0?a:b);
    }
    private static Map<String,String> names(String cn,String name,String box){
        var out=new TreeMap<String,String>();
        index(out,cn);
        index(out,name);
        boolean aliases=false;
        for(String line:box.split("\n")){
            line=line.strip();
            if(line.startsWith("|")){
                String[] field=line.substring(1).split("=",2);
                aliases=field.length==2&&field[0].strip().equals("别名");
                if(!aliases)continue;
                line=field[1].strip();
            }
            if(!aliases)continue;
            if(line.equals("}")){aliases=false;continue;}
            if(line.startsWith("[")&&line.endsWith("]"))line=line.substring(1,line.length()-1);
            if(!line.equals("{"))index(out,line.substring(line.lastIndexOf('|')+1));
        }
        return out;
    }
    private Map<String,Object> subject(Map<?,?> m,Counts counts){
        if(number(m,"type")!=2)return null;
        long source=id(m,"id");
        if(!(m.get("nsfw") instanceof Boolean restricted))throw new IllegalArgumentException("SCHEMA_CHANGE");
        if(restricted){
            counts.filtered++;
            return Map.of("source_id",source,"payload",Map.of("restricted",true),"fingerprint","restricted",
                "stats",Map.of(),"stats_hash","restricted");
        }
        String cn=text(m,"name_cn"),name=text(m,"name"),box=text(m,"infobox");
        if(cn.isBlank()){
            var field=java.util.regex.Pattern.compile("(?m)^\\|中文名[ \\t]*=[ \\t]*([^{}|\\r\\n]+)").matcher(box);
            if(field.find())cn=field.group(1).strip();
        }
        var tags=new TreeMap<String,String>();
        var meta=new TreeSet<String>();
        for(String field:List.of("tags","meta_tags")){
            if(m.get(field) instanceof List<?> list)for(Object tag:list){
                if(tag instanceof Map<?,?> obj)index(tags,text(obj,"name"));
                else if(tag instanceof String str){
                    index(tags,str);
                    if(field.equals("meta_tags"))meta.add(str.strip());
                }
            }
        }
        int platform=m.get("platform")==null?0:Math.toIntExact(number(m,"platform"));
        String label=switch(platform){
            case 1,2001 -> "TV";
            case 2,2002 -> "OVA";
            case 3,2003 -> "剧场版";
            case 5,2005 -> "WEB";
            case 2006 -> "动态漫画";
            default -> "";
        };
        var body=new TreeMap<String,Object>();
        body.put("cn",cn);body.put("name",name);body.put("summary",text(m,"summary"));
        body.put("info",box);body.put("day",counts.day(text(m,"date")));
        body.put("platformId",platform);body.put("platform",label);
        body.put("names",names(cn,name,box));body.put("tags",tags);
        var stats=new TreeMap<String,Object>();
        if(m.get("score") instanceof Number score&&score.doubleValue()>0)stats.put("score",score);
        if(m.get("rank") instanceof Number rank&&rank.intValue()>0)stats.put("rank",rank);
        if(m.get("score_details") instanceof Map<?,?> votes)
            stats.put("voters",votes.values().stream().mapToLong(n->((Number)n).longValue()).sum());
        String fingerprint=hash(body);
        body.put("facets",Classification.derive(Classification.fields(box),meta,tags.values()));
        return Map.of("source_id",source,"payload",body,"fingerprint",fingerprint,"stats",stats,"stats_hash",hash(stats));
    }
    private Map<String,Object> map(Member member,String line,Set<Long> ids,Counts counts){
        var m=json.readValue(line,Map.class);
        if(member==Member.SUBJECT)return subject(m,counts);
        long parent=number(m,"subject_id");
        if(!ids.contains(parent))return null;
        if(member==Member.LINKS){
            long target=number(m,"related_subject_id");
            if(!ids.contains(target)||parent==target)return null;
            String relation="关联 · "+number(m,"relation_type");
            long pos=number(m,"order");
            return Map.of("parent_id",parent,"target_id",target,"relation",relation,"position",pos,
                "fingerprint",hash(List.of(parent,target,relation,pos)));
        }
        if(!(m.get("sort") instanceof Number sort))throw new IllegalArgumentException("SCHEMA_CHANGE");
        var body=new TreeMap<String,Object>();
        body.put("category",number(m,"type"));body.put("sort",new BigDecimal(sort.toString()).stripTrailingZeros());
        body.put("cn",text(m,"name_cn"));body.put("name",text(m,"name"));
        body.put("day",counts.day(text(m,"airdate")));body.put("description",text(m,"description"));
        body.put("duration",text(m,"duration"));
        return Map.of("source_id",id(m,"id"),"parent_id",parent,"payload",body,"fingerprint",hash(body));
    }

    void stage(Path file,UUID run,SyncQueue.Job job) throws IOException{
        long deadline=System.nanoTime()+Duration.ofHours(2).toNanos();
        Set<Long> ids=new HashSet<>();
        try(var zip=new ZipFile(file.toFile(),StandardCharsets.UTF_8)){
            long total=0;
            for(Member member:Member.values()){
                var entry=zip.getEntry(member.file+".jsonlines");
                if(entry==null||entry.getSize()<0||entry.getSize()>2_000_000_000L||
                   (total+=entry.getSize())>3_000_000_000L)throw new IOException("MEMBER_LIMIT");
                boolean done=Boolean.TRUE.equals(db.queryForObject(
                    "SELECT EXISTS(SELECT FROM archive_members WHERE run_id=? AND member=?)",Boolean.class,run,member.file));
                if(!done)read(zip,entry,member,ids,run,job,deadline);
                if(member==Member.SUBJECT)ids.addAll(db.queryForList(
                    "SELECT source_id FROM stage_subjects WHERE run_id=? AND NOT jsonb_exists(payload,'restricted')",Long.class,run));
            }
        }
    }

    private void read(ZipFile zip,ZipEntry entry,Member member,Set<Long> ids,UUID run,SyncQueue.Job job,long deadline)
            throws IOException{
        jobs.guarded(job,()->db.update("DELETE FROM "+member.table+" WHERE run_id=?",run));
        var counts=new Counts();
        List<Map<String,Object>> batch=new ArrayList<>();
        var crc=new CRC32();
        try(var in=new CheckedInputStream(zip.getInputStream(entry),crc);
            var reader=new InputStreamReader(in,StandardCharsets.UTF_8.newDecoder())){
            char[] buf=new char[65536];
            var row=new StringBuilder();
            long renewed=System.nanoTime(),characters=0;
            int buffered=0;
            for(int n;(n=reader.read(buf))!=-1||!row.isEmpty();){
                if(System.nanoTime()>deadline||(characters+=Math.max(0,n))>entry.getSize())
                    throw new IOException("MEMBER_LIMIT");
                if(System.nanoTime()-renewed>30_000_000_000L){jobs.renew(job);renewed=System.nanoTime();}
                if(n<0){n=1;buf[0]='\n';}
                int start=0;
                for(int i=0;i<n;i++){
                    if(buf[i]!='\n')continue;
                    row.append(buf,start,i-start);
                    start=i+1;
                    if(row.length()>1048576)throw new IOException("ROW_LIMIT");
                    counts.input++;
                    var data=map(member,row.toString(),ids,counts);
                    if(data==null)counts.filtered++;
                    else{
                        batch.add(data);buffered+=row.length();
                        if(batch.size()>=2000||buffered>=4_000_000){
                            flush(member,run,job,batch);buffered=0;
                        }
                    }
                    row.setLength(0);
                }
                row.append(buf,start,n-start);
                if(row.length()>1048576)throw new IOException("ROW_LIMIT");
            }
        }
        if(crc.getValue()!=entry.getCrc())throw new IOException("MEMBER_CRC");
        flush(member,run,job,batch);
        jobs.guarded(job,()->{
            long kept=db.queryForObject("SELECT count(*) FROM "+member.table+" WHERE run_id=?"+
                (member==Member.SUBJECT?" AND NOT jsonb_exists(payload,'restricted')":""),Long.class,run);
            return db.update("INSERT INTO archive_members VALUES (?,?,?,?,?,?,?,?,?)",run,member.file,
                counts.input,counts.filtered,kept,counts.input-counts.filtered-kept,counts.missing,counts.invalid,entry.getSize());
        });
    }
    private void flush(Member member,UUID run,SyncQueue.Job job,List<Map<String,Object>> batch){
        if(batch.isEmpty())return;
        String payload=json.writeValueAsString(batch);
        jobs.guarded(job,()->db.update(member.insert,run,payload));
        batch.clear();
    }
}
