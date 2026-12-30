import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import tools.jackson.core.*;

public class ArchiveProbe {
    public static void main(String[] args) throws Exception {
        long start = System.nanoTime();
        var digest = MessageDigest.getInstance("SHA-256");
        try (var input = new DigestInputStream(Files.newInputStream(Path.of(args[0])), digest)) {
            input.transferTo(OutputStream.nullOutputStream());
        }
        var actual = HexFormat.of().formatHex(digest.digest());
        if (!("sha256:" + actual).equals(args[1])) throw new IOException("Digest mismatch");
        System.out.println("sha256=" + actual);
        var ids = new HashSet<Long>();
        var factory = new tools.jackson.core.json.JsonFactory();
        try (var zip = new ZipFile(args[0])) {
            for (String key : List.of("subject","episode","subject-relations")) {
                var entry = Objects.requireNonNull(zip.getEntry(key+".jsonlines"));
                if (entry.getSize()<0 || entry.getSize()>2_000_000_000L) throw new IOException("Size limit");
                long rows=0, kept=0;
                var crc = new CRC32();
                try (var stream = new CheckedInputStream(zip.getInputStream(entry),crc);
                     var lines = new BufferedReader(new InputStreamReader(stream,java.nio.charset.StandardCharsets.UTF_8))) {
                    String line;
                    while ((line=lines.readLine())!=null) {
                        long id=-1, parent=-1, target=-1, type=-1;
                        boolean restricted=true;
                        try(var p=factory.createParser(line)) {
                            if(p.nextToken()!=JsonToken.START_OBJECT) throw new IOException("Invalid record");
                            while (p.nextToken()!=JsonToken.END_OBJECT) {
                                String field=p.currentName();
                                p.nextToken();
                                switch(field) {
                                    case "id" -> id=p.getLongValue();
                                    case "type" -> type=p.getLongValue();
                                    case "subject_id" -> parent=p.getLongValue();
                                    case "related_subject_id" -> target=p.getLongValue();
                                    case "nsfw" -> restricted=p.getBooleanValue();
                                    default -> p.skipChildren();
                                }
                            }
                        }
                        rows++;
                        if (switch(key) {
                            case "subject" -> id>0 && type==2 && !restricted && ids.add(id);
                            case "episode" -> id>0 && ids.contains(parent) && type==0;
                            default -> ids.contains(parent) && ids.contains(target);
                        }) kept++;
                    }
                }
                if(crc.getValue()!=entry.getCrc()) throw new IOException("CRC mismatch");
                System.out.printf("%s bytes=%d rows=%d selected=%d crc=ok%n",key,entry.getSize(),rows,kept);
            }
        }
        System.out.printf("elapsed=%.2fs maxHeap=%d%n",(System.nanoTime()-start)/1e9,Runtime.getRuntime().maxMemory());
    }
}

