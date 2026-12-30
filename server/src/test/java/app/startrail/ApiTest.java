package app.startrail;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("api")
class ApiTest {
    @Autowired ApplicationContext context;
    @Autowired SystemMapper mapper;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Test @Transactional void databaseRoundTrip() {
        var entry = new SystemEntry();
        entry.code = java.util.UUID.randomUUID().toString();
        entry.label = "中文测试 🌙";
        assertEquals(1, mapper.insert(entry));
        assertEquals(entry.label, mapper.selectById(entry.code).label);
        assertEquals("星轨",context.getBean(SystemController.class).info().name());
        assertTrue(context.getBeansOfType(ArchiveWorker.class).isEmpty());
        assertNotNull(jdbc.queryForObject("select count(*) from spring_session", Long.class));
        assertNotNull(jdbc.queryForObject("select count(*) from spring_session_attributes", Long.class));
    }
}
