package app.startrail.media;

import app.startrail.catalog.BangumiBudget;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.function.Supplier;
import javax.imageio.ImageIO;
import javax.net.ssl.HttpsURLConnection;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.ServletWebRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real SQL, lease, redirect, streaming and image validation. No external network or storage. */
@SpringBootTest
@ActiveProfiles("api")
@Transactional
class PosterSourceTest {
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate tx;
    private final long id=(UUID.randomUUID().getMostSignificantBits() & 0xffffffffffffL)+1;
    private final String cdn="https://lain.bgm.tv/pic/cover/l/60/fe/"+id+"_JrrzK.jpg";
    private final String api="https://api.bgm.tv/v0/subjects/"+id+"/image?type=large";
    private final List<String> sent=new ArrayList<>();
    private final Queue<HttpsURLConnection> replies=new ArrayDeque<>();
    private final List<String> deferrals=new ArrayList<>();
    private final PosterOrigin origin=new PosterOrigin(new BangumiBudget("test",null){
        @Override public <T>T call(String kind,Supplier<T> work){
            assertEquals("poster",kind);
            return work.get();
        }
        @Override public void defer(String header){deferrals.add(header);}
    }){
        @Override HttpsURLConnection open(URI uri){
            sent.add(uri.toString());
            assertFalse(replies.isEmpty(),"Unexpected request to "+uri);
            return replies.remove();
        }
    };
    private final S3PosterStore store=mock(S3PosterStore.class);
    private PosterController controller;
    private byte[] png;

    @BeforeEach void setup() throws IOException {
        db.update("INSERT INTO subjects(bangumi_id,original_name) VALUES (?,'test')",id);
        var bytes=new ByteArrayOutputStream();
        var image=new BufferedImage(4,4,BufferedImage.TYPE_INT_RGB);
        image.setRGB(0,0,(int)id);
        image.setRGB(0,1,(int)(id>>24));
        ImageIO.write(image,"png",bytes);
        png=bytes.toByteArray();
        when(store.writable()).thenReturn(true);
        when(store.read(anyString(),eq(PosterOrigin.hash(png)))).thenReturn(png);
        controller=new PosterController(db,tx,store,origin,true,"");
    }

    private HttpsURLConnection reply(int status) throws IOException {
        var conn=mock(HttpsURLConnection.class);
        when(conn.getResponseCode()).thenReturn(status);
        when(conn.getContentLengthLong()).thenReturn(-1L);
        replies.add(conn);
        return conn;
    }
    private void image() throws IOException {
        var conn=reply(200);
        when(conn.getInputStream()).thenReturn(new ByteArrayInputStream(png));
    }
    private ResponseEntity<byte[]> load(String page){
        var request=new MockHttpServletRequest();
        request.addHeader("Referer","http://127.0.0.1:15173"+page);
        return controller.poster(id,request,new ServletWebRequest(request));
    }
    private String state(){
        return db.queryForObject("SELECT state FROM poster_bindings WHERE bangumi_id=?",String.class,id);
    }
    private void due(){
        db.update("UPDATE poster_bindings SET retry_at=now()-interval '1 second' WHERE bangumi_id=?",id);
    }

    @Test void metadataIsLazyAndSharedByEveryPage() throws Exception {
        PosterSources.remember(db,id,cdn);
        assertTrue(sent.isEmpty());
        image();
        for(var page:List.of("/","/catalog?q=test","/subject/1","/library","/subject/2")){
            var response=load(page);
            assertEquals(200,response.getStatusCode().value());
            assertArrayEquals(png,response.getBody());
        }
        PosterSources.remember(db,id,cdn.replace("JrrzK","B"));
        assertArrayEquals(png,load("/").getBody());
        assertEquals(List.of(cdn),sent);
        verify(store,times(1)).write(anyString(),eq("image/png"),any(Path.class));
        assertEquals("READY",state());
    }

    @Test void staleHintFallsBackAndInvalidMetadataCannotReplaceIt() throws Exception {
        PosterSources.remember(db,id,cdn);
        PosterSources.remember(db,id,null);
        for(String invalid:List.of("","x y",cdn.replace("https","http"),cdn.replace(".tv/",".tv:8080/"),
            cdn.replace("lain.bgm.tv","127.0.0.1"),cdn.replace("lain.","user@lain."),
            cdn.replace(id+"_", (id+1)+"_"),cdn+"?redirect=1",cdn+"#fragment"))
            PosterSources.remember(db,id,invalid);
        reply(404);
        when(reply(302).getHeaderField("Location")).thenReturn(cdn.replace("JrrzK","B"));
        image();
        assertArrayEquals(png,load("/").getBody());
        assertEquals(List.of(cdn,api,cdn.replace("JrrzK","B")),sent);
        assertEquals(0,db.queryForObject("SELECT count(*) FROM poster_sources WHERE bangumi_id=? AND source_url=?",Integer.class,id,cdn));
    }

    @Test void redirectsRejectPlaceholdersAndUntrustedHosts() throws Exception {
        when(reply(302).getHeaderField("Location")).thenReturn("https://lain.bgm.tv/img/no_icon_subject.png");
        assertEquals(404,load("/").getStatusCode().value());
        assertEquals("ABSENT",state());
        assertEquals(404,load("/catalog").getStatusCode().value());
        assertEquals(List.of(api),sent);
        due();
        when(reply(302).getHeaderField("Location")).thenReturn(cdn.replace("lain.bgm.tv","other.example"));
        assertEquals("BLOCKED",load("/").getHeaders().getFirst("X-Poster-Status"));
        assertEquals("RETRY_AT",state());
        assertEquals(List.of(api,api),sent);
        verify(store,never()).write(anyString(),anyString(),any(Path.class));
    }

    @Test void newSourceEndsNegativeCacheButAnUnchangedSourceDoesNot() throws Exception {
        String old=cdn.replace("JrrzK","old");
        PosterSources.remember(db,id,old);
        reply(404);
        reply(404);
        assertEquals(404,load("/").getStatusCode().value());
        PosterSources.remember(db,id,old);
        assertEquals(404,load("/catalog").getStatusCode().value());
        assertEquals(List.of(old,api),sent);
        PosterSources.remember(db,id,cdn);
        assertEquals("RETRY_AT",state());
        image();
        assertArrayEquals(png,load("/").getBody());
        assertEquals(List.of(old,api,cdn),sent);
    }

    @Test void rateLimitDoesNotTriggerAnotherOutboundRequest() throws Exception {
        PosterSources.remember(db,id,cdn);
        when(reply(429).getHeaderField("Retry-After")).thenReturn("93");
        assertEquals("93",load("/").getHeaders().getFirst("Retry-After"));
        assertEquals(List.of("93"),deferrals);
        assertEquals("BACKOFF",load("/").getHeaders().getFirst("X-Poster-Status"));
        assertEquals(List.of(cdn),sent);
        due();
        image();
        assertArrayEquals(png,load("/").getBody());
        assertEquals(List.of(cdn,cdn),sent);
    }

    @Test void invalidAndOversizedResponsesNeverPublish() throws Exception {
        var huge=reply(200);
        when(huge.getContentLengthLong()).thenReturn(PosterOrigin.MAX+1L);
        var streamed=reply(200);
        when(streamed.getInputStream()).thenReturn(new ByteArrayInputStream(new byte[PosterOrigin.MAX+1]));
        var html=reply(200);
        when(html.getInputStream()).thenReturn(new ByteArrayInputStream("<html></html>".getBytes()));
        var truncated=reply(200);
        when(truncated.getInputStream()).thenReturn(new ByteArrayInputStream(png));
        when(truncated.getContentLengthLong()).thenReturn(png.length+50L);
        for(int i=0;i<4;i++){
            assertEquals("INVALID_IMAGE",load("/").getHeaders().getFirst("X-Poster-Status"));
            assertEquals("RETRY_AT",state());
            due();
        }
        verify(huge,never()).getInputStream();
        verify(store,never()).write(anyString(),anyString(),any(Path.class));
        assertEquals(4,sent.size());
    }
}
