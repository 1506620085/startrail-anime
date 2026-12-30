package app.startrail;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("api")
@RequestMapping("/api/v1/system")
public class SystemController {
    private final SystemMapper mapper;

    public SystemController(SystemMapper mapper) {
        this.mapper = mapper;
    }

    public record Info(String name, String phase) {}

    @GetMapping("/info")
    public Info info() {
        return new Info(mapper.selectById("app").label, "S5.1");
    }
}
