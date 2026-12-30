package app.startrail.library;

import app.startrail.identity.IdentityService.Account;
import app.startrail.library.LibraryQueries.*;
import app.startrail.library.LibraryService.*;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("api")
@RequestMapping("/api/v1/me")
public class LibraryController {
    private final LibraryQueries reads;
    private final LibraryService writes;
    public LibraryController(LibraryQueries reads,LibraryService writes){
        this.reads=reads;
        this.writes=writes;
    }

    @ModelAttribute
    void privacy(HttpServletResponse response){response.setHeader("Cache-Control","private, no-store");}

    @GetMapping("/home")
    public Home home(@AuthenticationPrincipal Account account){
        return reads.home(account.id());
    }

    @GetMapping("/library/counts")
    public Counts counts(@AuthenticationPrincipal Account account){
        return reads.counts(account.id());
    }

    @GetMapping("/library/flags")
    public List<Flag> flags(@AuthenticationPrincipal Account account,@RequestParam List<Long> ids){
        return reads.flags(account.id(),ids);
    }

    @GetMapping("/library")
    public Page list(@AuthenticationPrincipal Account account,@RequestParam(defaultValue="ALL") Tab tab,
            @RequestParam(required=false) String cursor,@RequestParam(defaultValue="24") int limit){
        return reads.list(account.id(),tab,cursor,limit);
    }

    @GetMapping("/library/{id}")
    public Personal detail(@AuthenticationPrincipal Account account,@PathVariable long id){
        return reads.detail(account.id(),id);
    }

    @PatchMapping("/library/{id}")
    public Result change(@AuthenticationPrincipal Account account,@PathVariable long id,@RequestBody Change body){
        return writes.change(account.id(),id,body);
    }

    @PutMapping("/library/{id}/episodes/{episodeId}")
    public Result watch(@AuthenticationPrincipal Account account,@PathVariable long id,@PathVariable long episodeId,
                        @RequestParam long version){
        return writes.episode(account.id(),id,episodeId,version,true);
    }

    @DeleteMapping("/library/{id}/episodes/{episodeId}")
    public Result undo(@AuthenticationPrincipal Account account,@PathVariable long id,@PathVariable long episodeId,
                       @RequestParam long version){
        return writes.episode(account.id(),id,episodeId,version,false);
    }

    @PostMapping("/library/{id}/catch-up")
    public Result catchUp(@AuthenticationPrincipal Account account,@PathVariable long id,@RequestParam long version,
                          @RequestHeader("Idempotency-Key") UUID key){
        return writes.catchUp(account.id(),id,version,key);
    }

    @PutMapping("/reviews/{id}")
    public Result save(@AuthenticationPrincipal Account account,@PathVariable long id,@RequestBody Note body){
        return writes.review(account.id(),id,body,false);
    }

    @DeleteMapping("/reviews/{id}")
    public Result remove(@AuthenticationPrincipal Account account,@PathVariable long id,@RequestParam long version){
        return writes.review(account.id(),id,new Note(version,null),true);
    }
}
