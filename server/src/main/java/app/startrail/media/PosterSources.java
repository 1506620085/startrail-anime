package app.startrail.media;

import java.net.URI;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;

/** Hints from metadata only. They never overwrite a published RustFS binding. */
public final class PosterSources {
    private PosterSources(){}
    private static final Set<String> HOSTS=Set.of("lain.bgm.tv","lain.bangumi.tv");
    private static final Pattern COVER=Pattern.compile(
        "/pic/cover/[lcm]/[a-f0-9]{2}/[a-f0-9]{2}/([1-9][0-9]*)(?:_[a-zA-Z0-9-]+)?\\.(?:jpg|jpeg|png)");

    static boolean trusted(URI uri){
        return "https".equalsIgnoreCase(uri.getScheme())&&uri.getHost()!=null&&HOSTS.contains(uri.getHost())
            &&uri.getRawUserInfo()==null&&(uri.getPort()==-1||uri.getPort()==443)
            &&uri.getRawFragment()==null;
    }

    static boolean matches(long id,URI uri){
        if(!trusted(uri)||uri.getRawQuery()!=null)return false;
        var match=COVER.matcher(uri.getRawPath());
        return match.matches()&&match.group(1).equals(Long.toString(id));
    }

    public static void remember(JdbcTemplate db,long id,String url){
        if(id<1||url==null||url.isBlank()||url.length()>512)return;
        try{
            if(!matches(id,URI.create(url)))return;
        }catch(IllegalArgumentException invalid){return;}
        db.update("""
            WITH changed AS (
                INSERT INTO poster_sources AS p(bangumi_id,source_url) VALUES (?,?)
                ON CONFLICT(bangumi_id) DO UPDATE SET source_url=excluded.source_url,observed_at=now()
                WHERE p.source_url<>excluded.source_url RETURNING bangumi_id
            )
            UPDATE poster_bindings SET state='RETRY_AT',retry_at=now(),failures=0,updated_at=now()
            WHERE variant='master' AND state='ABSENT' AND bangumi_id IN (SELECT bangumi_id FROM changed)
            """,id,url);
    }
}
