package app.startrail.media;

import java.io.*;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import org.slf4j.*;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

@Component
@Profile("api")
class S3PosterStore implements AutoCloseable {
    private static final Logger log=LoggerFactory.getLogger(S3PosterStore.class);
    private final S3Client client;
    private final String bucket;
    private volatile long pausedUntil;

    S3PosterStore(Environment env){
        bucket=env.getProperty("S3_BUCKET","startrail-media");
        String endpoint=env.getProperty("S3_ENDPOINT","");
        String key=env.getProperty("S3_ACCESS_KEY","");
        String secret=env.getProperty("S3_SECRET_KEY","");
        if(endpoint.isBlank()||key.isBlank()||secret.isBlank()){
            client=null;
            return;
        }
        client=S3Client.builder().endpointOverride(URI.create(endpoint))
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(key,secret)))
            .region(Region.of(env.getProperty("S3_REGION","us-east-1"))).forcePathStyle(true)
            .overrideConfiguration(c->c.apiCallTimeout(Duration.ofSeconds(12)).apiCallAttemptTimeout(Duration.ofSeconds(5)))
            .build();
    }

    boolean writable(){return client!=null&&System.currentTimeMillis()>=pausedUntil;}
    private PosterFailure outage(Exception ex){
        pausedUntil=System.currentTimeMillis()+60000;
        log.warn("RustFS unavailable, suspending new downloads for 60s ({})",ex.getClass().getSimpleName());
        return new PosterFailure("STORAGE");
    }

    void write(String key,String mime,Path file){
        if(!writable())throw new PosterFailure("STORAGE");
        try{
            client.putObject(b->b.bucket(bucket).key(key).contentType(mime),RequestBody.fromFile(file));
        }catch(RuntimeException ex){throw outage(ex);}
    }

    byte[] read(String key,String sha){
        if(client==null)throw new PosterFailure("STORAGE");
        try(var stream=client.getObject(b->b.bucket(bucket).key(key))){
            byte[] bytes=stream.readNBytes(PosterOrigin.MAX+1);
            if(bytes.length>PosterOrigin.MAX || !PosterOrigin.hash(bytes).equals(sha))
                throw new PosterFailure("CORRUPT");
            return bytes;
        }catch(S3Exception e){
            if(e.statusCode()==404&&e.awsErrorDetails()!=null&&"NoSuchKey".equals(e.awsErrorDetails().errorCode()))
                throw new PosterFailure("MISSING");
            throw outage(e);
        }catch(PosterFailure ex){throw ex;}
        catch(IOException|RuntimeException e){throw outage(e);}
    }
    @Override public void close(){if(client!=null)client.close();}
}
