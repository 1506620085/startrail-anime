package app.startrail;

import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.*;
import org.springframework.stereotype.Component;
import org.slf4j.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;

@Component
@Profile("worker")
@EnableScheduling
public class ArchiveWorker {
    private static final Logger log = LoggerFactory.getLogger(ArchiveWorker.class);
    private final SystemMapper mapper;
    @Value("${WORKER_HEARTBEAT_FILE:}")
    private String heartbeatFile = "";

    public ArchiveWorker(SystemMapper mapper) {
        this.mapper = mapper;
    }

    @Scheduled(fixedDelayString = "${startrail.heartbeat-ms:60000}",
               initialDelayString = "${startrail.initial-delay-ms:0}")
    public void heartbeat() throws IOException {
        log.info("worker ready: {}", mapper.selectById("app").label);
        // Publish only after a successful database read on the scheduling thread.
        if (!heartbeatFile.isBlank()) {
            Files.writeString(Path.of(heartbeatFile), Long.toString(System.currentTimeMillis()));
        }
    }
}
