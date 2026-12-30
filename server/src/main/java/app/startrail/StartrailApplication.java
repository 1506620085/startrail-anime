package app.startrail;

import java.util.Set;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.core.env.Environment;

@SpringBootApplication
public class StartrailApplication {
    public static void main(String[] args) {
        var app = new SpringApplication(StartrailApplication.class);
        app.addInitializers(context -> validateRoles(context.getEnvironment()));
        app.run(args);
    }

    static void validateRoles(Environment env) {
        var profiles = Set.of(env.getActiveProfiles());
        if (profiles.contains("api") == profiles.contains("worker")) {
            throw new IllegalStateException("Activate exactly one role: api or worker");
        }
    }
}
