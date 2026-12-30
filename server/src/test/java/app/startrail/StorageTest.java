package app.startrail;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;
import java.net.URI;
import java.net.http.*;
import java.security.MessageDigest;
import java.util.HexFormat;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="S1_STORAGE_TEST", matches="true")
class StorageTest {
    @Test void privateBucket() throws Exception {
        var env = System.getenv();
        var endpoint = env.get("S3_ENDPOINT");
        var bucket = env.get("S3_BUCKET");
        var bytes = "Startrail S1 data".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var key = "posters/s1/fixture.bin";
        var creds = AwsBasicCredentials.create(env.get("S3_ACCESS_KEY"), env.get("S3_SECRET_KEY"));
        try (var client = S3Client.builder().endpointOverride(URI.create(endpoint))
                .credentialsProvider(StaticCredentialsProvider.create(creds))
                .region(Region.of(env.get("S3_REGION"))).forcePathStyle(true).build()) {
            boolean readOnly="true".equals(env.get("S1_READ_ONLY"));
            if (!readOnly) {
                client.putObject(b -> b.bucket(bucket).key(key), RequestBody.fromBytes(bytes));
            }
            assertEquals(bytes.length,client.headObject(b -> b.bucket(bucket).key(key)).contentLength());
            var downloaded = client.getObjectAsBytes(b -> b.bucket(bucket).key(key)).asByteArray();
            assertArrayEquals(bytes, downloaded);
            System.out.println("storage sha256=" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(downloaded)));
            var request = HttpRequest.newBuilder(URI.create(endpoint+"/"+bucket+"/"+key)).GET().build();
            try(var http = HttpClient.newHttpClient()) {
                assertEquals(403, http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
            }
            if(readOnly)return;
            var denied = assertThrows(S3Exception.class, () ->
                client.putObject(b -> b.bucket(bucket).key("outside-s1.bin"), RequestBody.fromBytes(bytes)));
            assertEquals(403,denied.statusCode());
        }
    }
}
