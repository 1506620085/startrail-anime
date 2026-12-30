package app.startrail.media;

import app.startrail.catalog.BangumiBudget;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.FileImageInputStream;
import javax.net.ssl.HttpsURLConnection;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("api")
class PosterOrigin {
    static final int MAX=8*1024*1024;
    private final BangumiBudget budget;
    record Image(String sha,String key,String mime,int width,int height,long size){}

    PosterOrigin(BangumiBudget budget){this.budget=budget;}

    private static MessageDigest digest(){
        try{return MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    static String hash(byte[] bytes){return HexFormat.of().formatHex(digest().digest(bytes));}

    Image download(long id,Path file){
        return fetch(id,file,URI.create("https://api.bgm.tv/v0/subjects/"+id+"/image?type=large"));
    }

    Image fromSource(long id,Path file,String source){
        URI uri;
        try{uri=URI.create(source);}
        catch(IllegalArgumentException malformed){throw new PosterFailure("BLOCKED");}
        if(!PosterSources.matches(id,uri))throw new PosterFailure("BLOCKED");
        return fetch(id,file,uri);
    }

    private Image fetch(long id,Path file,URI start){
        Image image=budget.call("poster",()->{
            try{
                URI uri=start;
                for(int hop=0;hop<=3;hop++){
                    if(hop>0){
                        if(PosterSources.trusted(uri)&&uri.getPath().endsWith("/no_icon_subject.png"))
                            return null;
                        if(!PosterSources.matches(id,uri))throw new PosterFailure("BLOCKED");
                    }
                    var conn=open(uri);
                    try{
                        conn.setConnectTimeout(3000);
                        conn.setReadTimeout(15000);
                        conn.setInstanceFollowRedirects(false);
                        conn.setRequestProperty("User-Agent",budget.agent);
                        conn.setRequestProperty("Accept","image/jpeg,image/png");
                        int status=conn.getResponseCode();
                        if(status==429){
                            String header=conn.getHeaderField("Retry-After");
                            budget.defer(header);
                            throw new PosterFailure("LIMITED",BangumiBudget.retrySeconds(header));
                        }
                        if(status==404||status==410)return null;
                        if(status==403)throw new PosterFailure("EXPIRED");
                        if(status>=300&&status<400&&conn.getHeaderField("Location")!=null){
                            uri=uri.resolve(conn.getHeaderField("Location"));
                            continue;
                        }
                        if(status!=200)throw new PosterFailure("ORIGIN_HTTP");
                        if(conn.getContentLengthLong()>MAX)throw new PosterFailure("INVALID_IMAGE");
                        return save(conn,file);
                    }finally{conn.disconnect();}
                }
                throw new PosterFailure("REDIRECT");
            }catch(IOException|IllegalArgumentException e){throw new PosterFailure("ORIGIN_IO");}
        });
        if(image==null)throw new PosterFailure("ABSENT");
        return image;
    }

    HttpsURLConnection open(URI uri) throws IOException {
        for(var ip:InetAddress.getAllByName(uri.getHost())){
            byte[] raw=ip.getAddress();
            if(ip.isAnyLocalAddress()||ip.isLoopbackAddress()||ip.isLinkLocalAddress()||
                    ip.isSiteLocalAddress()||ip.isMulticastAddress()||
                    (raw.length==16&&(raw[0]&0xe0)!=0x20)||
                    (raw.length==4&&((raw[0]&255)==0||((raw[0]&255)==100&&(raw[1]&0xc0)==64))))
                throw new PosterFailure("BLOCKED");
        }
        return (HttpsURLConnection)uri.toURL().openConnection(budget.proxy);
    }

    private Image save(HttpsURLConnection conn,Path file) throws IOException {
        var digest=digest();
        int size=0;
        long deadline=System.nanoTime()+12_000_000_000L;
        try(var in=conn.getInputStream();var out=Files.newOutputStream(file)){
            byte[] buffer=new byte[16384];
            for(int n;(n=in.read(buffer))!=-1;){
                size+=n;
                if(size>MAX||System.nanoTime()>deadline)throw new PosterFailure("INVALID_IMAGE");
                digest.update(buffer,0,n);
                out.write(buffer,0,n);
            }
        }
        String sha=HexFormat.of().formatHex(digest.digest());
        if(conn.getContentLengthLong()>=0&&conn.getContentLengthLong()!=size)throw new PosterFailure("INVALID_IMAGE");
        String key="posters/v1/sha256/"+sha.substring(0,2)+"/"+sha.substring(2,4)+"/"+sha;
        try(var stream=new FileImageInputStream(file.toFile())){
            var readers=ImageIO.getImageReaders(stream);
            if(!readers.hasNext())throw new PosterFailure("INVALID_IMAGE");
            var reader=readers.next();
            try{
                String mime=switch(reader.getFormatName().toLowerCase(Locale.ROOT)){
                    case "jpeg","jpg" -> "image/jpeg";
                    case "png" -> "image/png";
                    default -> throw new PosterFailure("INVALID_IMAGE");
                };
                reader.setInput(stream,true,true);
                int width=reader.getWidth(0),height=reader.getHeight(0);
                if(width<1||height<1||(long)width*height>24000000||reader.read(0)==null)
                    throw new PosterFailure("INVALID_IMAGE");
                return new Image(sha,key,mime,width,height,size);
            }finally{reader.dispose();}
        }catch(javax.imageio.IIOException corrupt){throw new PosterFailure("INVALID_IMAGE");}
    }
}
