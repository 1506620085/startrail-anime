package app.startrail.catalog;

import app.startrail.identity.IdentityService.Account;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static app.startrail.catalog.Classification.*;

@Profile("api")
@RestController
@RequestMapping("/api/v1")
public class PreferenceController {
    private final JdbcTemplate db;
    PreferenceController(JdbcTemplate db){this.db=db;}
    public record Preferences(List<String> regions,List<String> platforms,boolean searchAll,boolean preferChinese,String searchMode){
        public Preferences {
            if(searchMode==null)searchMode="SMART";
        }
    }
    @GetMapping("/subjects/options")
    public Map<String,List<String>> options(){
        return Map.of("region",GROUPS,"platform",PLATFORMS,"genre",GENRES,"audience",AUDIENCES,"origin",ORIGINS,"form",FORMS,"airing",AIRING);
    }
    @GetMapping("/me/preferences")
    public Preferences read(@AuthenticationPrincipal Account user){
        return JSON.readValue(db.queryForObject("SELECT catalog_preferences::text FROM users WHERE id=?",String.class,user.id()),Preferences.class);
    }
    @PutMapping("/me/preferences")
    public Preferences save(@AuthenticationPrincipal Account user,@RequestBody Preferences p){
        validate(p.regions(),GROUPS);
        validate(p.platforms(),PLATFORMS);
        if(!Set.of("SMART","JOINT","LOCAL").contains(p.searchMode()))throw CatalogProblem.bad();
        db.update("UPDATE users SET catalog_preferences=?::jsonb WHERE id=?",JSON.writeValueAsString(p),user.id());
        return p;
    }
    private void validate(List<String> values,List<String> options){
        if(values==null||values.size()>options.size()||new HashSet<>(values).size()!=values.size()
                ||values.stream().anyMatch(v->v==null||!options.contains(v)))throw CatalogProblem.bad();
    }
}
