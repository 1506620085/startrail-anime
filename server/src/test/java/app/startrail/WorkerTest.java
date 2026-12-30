package app.startrail;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "startrail.initial-delay-ms=60000")
@ActiveProfiles("worker")
class WorkerTest {
    @Autowired ApplicationContext context;
    @Test void onlyWorker() {
        assertTrue(context.getBeansOfType(SystemController.class).isEmpty());
        assertTrue(context.getBeansOfType(org.flywaydb.core.Flyway.class).isEmpty());
        assertNotNull(context.getBean(ArchiveWorker.class));
    }
}
