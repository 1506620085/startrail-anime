package app.startrail;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class FoundationTest {
    @Test void requiresExactlyOneRole() {
        var env = new MockEnvironment();
        assertThrows(IllegalStateException.class, () -> StartrailApplication.validateRoles(env));
        env.setActiveProfiles("api", "worker");
        assertThrows(IllegalStateException.class, () -> StartrailApplication.validateRoles(env));
        env.setActiveProfiles("worker");
        StartrailApplication.validateRoles(env);
        env.setActiveProfiles("api");
        StartrailApplication.validateRoles(env);
    }
}
