package app.startrail.sync;

import app.startrail.catalog.BangumiBudget;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@Profile("worker")
class ArchiveFiles {
    private static final String MANIFEST="https://raw.githubusercontent.com/bangumi/Archive/master/aux/latest.json";
    private static final String PREFIX="https://github.com/bangumi/Archive/releases/download/archive/";
    private static final Set<String> HOSTS=Set.of("raw.githubusercontent.com","github.com",
        "release-assets.githubusercontent.com","objects.githubusercontent.com","github-releases.githubusercontent.com");
    @JsonIgnoreProperties(ignoreUnknown=true)
    record Asset(long id,String name,String browser_download_url,String created_at,String digest,long size){
        String sha(){return digest.substring(7);}
        OffsetDateTime stamp(){return OffsetDateTime.parse(created_at);}
    }
    record Download(Path file,long received){}
    final Path root;
    private final ObjectMapper json;
    private final String agent;
    private final Proxy proxy;
    private final SyncQueue jobs;
    ArchiveFiles(ObjectMapper json,BangumiBudget budget,SyncQueue jobs,
                 @Value("${ARCHIVE_DIRECTORY:./var/archive}") String directory){
        this.json=json;
        this.agent=budget.agent;
        this.proxy=budget.proxy;
        this.jobs=jobs;
        root=Path.of(directory).toAbsolutePath().normalize();
    }

    HttpsURLConnection open(String url,String etag,long offset) throws IOException{
        URI uri=URI.create(url);
        for(int i=0;i<=4;i++){
            if(!"https".equals(uri.getScheme())||uri.getHost()==null||!HOSTS.contains(uri.getHost())||
               uri.getUserInfo()!=null||uri.getPort()!=-1)throw new IOException("UNTRUSTED_RELEASE");
            var c=(HttpsURLConnection)uri.toURL().openConnection(proxy);
            c.setConnectTimeout(8000);
            c.setReadTimeout(30000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent",agent);
            c.setRequestProperty("Accept-Encoding","identity");
            if(offset>0){
                c.setRequestProperty("Range","bytes="+offset+"-");
                c.setRequestProperty("If-Range",etag);
            }else if(etag!=null)c.setRequestProperty("If-None-Match",etag);
            int status=c.getResponseCode();
            if(status==304||status<300||status>=400)return c;
            String location=c.getHeaderField("Location");
            c.disconnect();
            if(location==null)break;
            uri=uri.resolve(location);
        }
        throw new IOException("REDIRECT_LIMIT");
    }
    Asset manifest() throws IOException{
        Path cache=root.resolve("manifest.json"),tag=root.resolve("manifest.etag");
        String previous=Files.exists(cache)&&Files.exists(tag)?Files.readString(tag):null;
        var c=open(MANIFEST,previous,0);
        try{
            boolean reused=c.getResponseCode()==304&&previous!=null;
            if(!reused&&c.getResponseCode()!=200)throw new IOException("MANIFEST_HTTP");
            byte[] bytes;
            try(var in=reused?Files.newInputStream(cache):c.getInputStream()){bytes=in.readNBytes(65537);}
            if(bytes.length>65536)throw new IOException("MANIFEST_LIMIT");
            var asset=json.readValue(bytes,Asset.class);
            if(asset.id()<1||asset.name()==null||!asset.name().matches("dump-[0-9.-]+Z[.]zip")||
               !(PREFIX+asset.name()).equals(asset.browser_download_url())||
               asset.digest()==null||!asset.digest().matches("sha256:[a-f0-9]{64}")||
               asset.size()<1||asset.size()>1073741824L||asset.stamp().isAfter(OffsetDateTime.now().plusHours(1)))
                throw new IOException("UNTRUSTED_MANIFEST");
            if(!reused){
                Files.deleteIfExists(tag);
                Files.write(cache,bytes);
                if(c.getHeaderField("ETag")!=null)Files.writeString(tag,c.getHeaderField("ETag"));
            }
            return asset;
        }finally{c.disconnect();}
    }
    private static boolean valid(Path file,Asset asset) throws IOException{
        if(!Files.isRegularFile(file)||Files.size(file)!=asset.size())return false;
        try(var stream=new DigestInputStream(Files.newInputStream(file),MessageDigest.getInstance("SHA-256"))){
            stream.transferTo(OutputStream.nullOutputStream());
            return HexFormat.of().formatHex(stream.getMessageDigest().digest()).equals(asset.sha());
        }catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }

    Download fetch(Asset asset,SyncQueue.Job job) throws IOException{
        Path complete=root.resolve(asset.sha()+".zip");
        if(valid(complete,asset))return new Download(complete,0);
        String identity=asset.sha()+"-"+asset.id();
        Path part=root.resolve(identity+".part"),tag=root.resolve(identity+".etag");
        if(valid(part,asset))return new Download(part,0);
        long start=Files.exists(part)?Files.size(part):0;
        String etag=Files.exists(tag)?Files.readString(tag):"";
        if(!etag.matches("\"[^\"\\r\\n]+\"")||start>=asset.size())start=0;
        if(Files.getFileStore(root).getUsableSpace()<asset.size()+67108864L)throw new IOException("DISK_QUOTA");
        var c=open(asset.browser_download_url(),start>0?etag:null,start);
        try{
            if(start>0&&(c.getResponseCode()!=206||!etag.equals(c.getHeaderField("ETag"))||
                !("bytes "+start+"-"+(asset.size()-1)+"/"+asset.size()).equals(c.getHeaderField("Content-Range")))){
                c.disconnect();
                start=0;
                c=open(asset.browser_download_url(),null,0);
            }
            if(c.getResponseCode()!=(start>0?206:200))throw new IOException("ASSET_HTTP");
            if(start==0){
                Files.deleteIfExists(tag);
                Files.write(part,new byte[0]);
                String next=c.getHeaderField("ETag");
                if(next!=null)Files.writeString(tag,next);
            }
            long written=start,begin=System.nanoTime(),last=begin;
            try(var in=c.getInputStream();var out=Files.newOutputStream(part,StandardOpenOption.APPEND)){
                byte[] buf=new byte[131072];
                for(int n;(n=in.read(buf))!=-1;){
                    written+=n;
                    if(written>asset.size()||System.nanoTime()-begin>Duration.ofHours(2).toNanos())
                        throw new IOException("DOWNLOAD_LIMIT");
                    out.write(buf,0,n);
                    if(System.nanoTime()-last>30_000_000_000L){jobs.renew(job);last=System.nanoTime();}
                }
            }
            if(!valid(part,asset))throw new IOException("DIGEST_MISMATCH");
            return new Download(part,written-start);
        }finally{c.disconnect();}
    }
    void commit(Asset asset,Path file) throws IOException{
        Path target=root.resolve(asset.sha()+".zip");
        if(!file.equals(target))Files.move(file,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        Files.deleteIfExists(root.resolve(asset.sha()+"-"+asset.id()+".etag"));
    }
    void removeExpired(List<String> expired) throws IOException{
        for(String digest:expired){
            if(digest.matches("[a-f0-9]{64}"))Files.deleteIfExists(root.resolve(digest+".zip"));
        }
    }
}
