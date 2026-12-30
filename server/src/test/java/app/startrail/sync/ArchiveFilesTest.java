package app.startrail.sync;

import app.startrail.catalog.BangumiBudget;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ArchiveFilesTest {
    @TempDir Path root;

    @Test void cachedManifestAndResumeValidation() throws Exception {
        byte[] data={1,2,3,4};
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        var json=new ObjectMapper();
        String name="dump-2026-01-01.000000Z.zip";
        var asset=new ArchiveFiles.Asset(1,name,"https://github.com/bangumi/Archive/releases/download/archive/"+name,
                "2026-01-01T00:00:00Z","sha256:"+hash,data.length);
        var replies=new ArrayDeque<HttpsURLConnection>();
        var files=new ArchiveFiles(json,new BangumiBudget("test",null),null,root.toString()){
            @Override HttpsURLConnection open(String url,String etag,long offset){
                if(offset>0){assertEquals(2,offset);assertEquals("\"zip\"",etag);}
                return replies.remove();
            }
        };
        json.writeValue(root.resolve("manifest.json").toFile(),asset);
        Files.writeString(root.resolve("manifest.etag"),"\"manifest\"");
        var unchanged=mock(HttpsURLConnection.class);
        when(unchanged.getResponseCode()).thenReturn(304);
        replies.add(unchanged);
        assertEquals(asset,files.manifest());
        var part=root.resolve(hash+"-1.part");
        var tag=root.resolve(hash+"-1.etag");
        for(boolean valid:new boolean[]{true,false}){
            Files.write(part,new byte[]{1,2});
            Files.writeString(tag,"\"zip\"");
            var partial=mock(HttpsURLConnection.class);
            when(partial.getResponseCode()).thenReturn(206);
            when(partial.getHeaderField("ETag")).thenReturn("\"zip\"");
            when(partial.getHeaderField("Content-Range")).thenReturn(valid?"bytes 2-3/4":"bytes 1-3/4");
            when(partial.getInputStream()).thenReturn(new ByteArrayInputStream(new byte[]{3,4}));
            replies.add(partial);
            if(!valid){
                var full=mock(HttpsURLConnection.class);
                when(full.getResponseCode()).thenReturn(200);
                when(full.getInputStream()).thenReturn(new ByteArrayInputStream(data));
                replies.add(full);
            }
            assertEquals(valid?2:4,files.fetch(asset,null).received());
            assertArrayEquals(data,Files.readAllBytes(part));
            assertTrue(replies.isEmpty());
        }
        Files.delete(part);
        var corrupt=mock(HttpsURLConnection.class);
        when(corrupt.getResponseCode()).thenReturn(200);
        when(corrupt.getInputStream()).thenReturn(new ByteArrayInputStream(new byte[]{1,2,3,0}));
        replies.add(corrupt);
        assertEquals("DIGEST_MISMATCH",assertThrows(IOException.class,()->files.fetch(asset,null)).getMessage());
    }
}
