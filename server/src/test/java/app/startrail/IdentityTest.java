package app.startrail;

import jakarta.servlet.Filter;
import jakarta.servlet.http.Cookie;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.*;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(properties={"startrail.public-url=http://127.0.0.1:15173","startrail.secure-cookie=false"})
@ActiveProfiles("api")
class IdentityTest {
    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate db;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder passwords;
    @Autowired ObjectMapper mapper;
    @MockitoBean JavaMailSenderImpl mail;
    private MockMvc mvc;
    private final BlockingQueue<String> links=new LinkedBlockingQueue<>();
    private final String email=UUID.randomUUID()+"@local.test";
    private final String password="pass-"+UUID.randomUUID();
    private final String ip="test-"+UUID.randomUUID();

    @BeforeEach void setup(){
        mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(
            context.getBean("springSessionRepositoryFilter",Filter.class),
            context.getBean("springSecurityFilterChain",Filter.class)).build();
        doAnswer(invocation->{
            SimpleMailMessage message=invocation.getArgument(0);
            assertEquals(email,message.getTo()[0]);
            String url=message.getText().lines().filter(line->line.startsWith("http://127.0.0.1:15173/account/"))
                .findFirst().orElseThrow();
            links.add(url.substring(url.indexOf('#')+1));
            return null;
        }).when(mail).send(any(SimpleMailMessage.class));
    }

    private class Browser {
        Cookie cookie;
        MockHttpServletResponse send(String action,Map<String,String> data)throws Exception{
            var csrf=get("/api/v1/auth/csrf");
            if(cookie!=null)csrf.cookie(cookie);
            var res=mvc.perform(csrf).andReturn().getResponse();
            assertEquals(200,res.getStatus());
            if(res.getCookie("STARTRAIL")!=null)cookie=res.getCookie("STARTRAIL");
            var token=mapper.readValue(res.getContentAsByteArray(),Map.class);
            var request=post("/api/v1/auth/"+action).cookie(cookie)
                .with(r->{r.setRemoteAddr(ip);return r;})
                .header((String)token.get("header"),token.get("token"))
                .contentType("application/json").content(mapper.writeValueAsBytes(data));
            var result=mvc.perform(request).andReturn().getResponse();
            var replacement=result.getCookie("STARTRAIL");
            if(replacement!=null)cookie=replacement.getMaxAge()==0?null:replacement;
            return result;
        }
        void expect(String action,Map<String,String> data,int status)throws Exception{
            assertEquals(status,send(action,data).getStatus(),action);
        }
        String link(String purpose)throws Exception{
            expect(purpose,Map.of("email",email),202);
            String token=links.poll(8,TimeUnit.SECONDS);
            assertNotNull(token);
            return token;
        }
        void register()throws Exception{
            expect("verify",registration(link("register")),201);
        }
        void login(String pass)throws Exception{
            expect("login",Map.of("email",email,"password",pass),200);
            assertNotNull(cookie);
        }
    }
    private Map<String,String> registration(String token){
        return Map.of("nickname","星轨用户","password",password,"token",token);
    }
    private int me(Cookie cookie)throws Exception{
        return mvc.perform(get("/api/v1/me").cookie(cookie)).andReturn().getResponse().getStatus();
    }

    @Test void csrfAndAnonymousAccess()throws Exception{
        for(String action:List.of("register","verify","forgot","reset","login","logout"))
            assertEquals(403,mvc.perform(post("/api/v1/auth/"+action)).andReturn().getResponse().getStatus());
        assertEquals(401,mvc.perform(get("/api/v1/me/library")).andReturn().getResponse().getStatus());
        assertEquals(403,mvc.perform(patch("/api/v1/me/library/1")).andReturn().getResponse().getStatus());
    }

    @Test void registrationExpiryReplacementAndSingleUse()throws Exception{
        var client=new Browser();
        String old=client.link("register"),expired=client.link("register");
        client.expect("verify",registration(old),400);
        db.update("UPDATE account_tokens SET issued_at=now()-interval '1 hour',expires_at=now()-interval '1 minute' WHERE email=?",email);
        client.expect("verify",registration(expired),400);
        var valid=registration(client.link("register"));
        client.expect("verify",valid,201);
        client.expect("verify",valid,400);
        assertEquals(1,db.queryForObject("SELECT count(*) FROM users WHERE email=?",Integer.class,email));
    }

    @Test void loginRotationAndLogoutReplay()throws Exception{
        var client=new Browser();
        client.register();
        var anonymous=client.cookie;
        client.expect("login",Map.of("email",email,"password","incorrect"),401);
        client.login(password);
        assertNotEquals(anonymous.getValue(),client.cookie.getValue());
        assertEquals(401,me(anonymous));
        var old=client.cookie;
        assertTrue(old.isHttpOnly());
        assertEquals(200,me(old));
        client.expect("logout",Map.of(),204);
        assertEquals(401,me(old));
    }

    @Test void concurrentResetRevokesBothDevices()throws Exception{
        var first=new Browser();
        first.register();
        first.login(password);
        String expired=first.link("forgot");
        db.update("UPDATE account_tokens SET issued_at=now()-interval '1 hour',expires_at=now()-interval '1 minute' WHERE email=?",email);
        first.expect("reset",Map.of("token",expired,"password",password),400);
        var second=new Browser();
        second.login(password);
        String replacement="new-"+UUID.randomUUID();
        var body=Map.of("token",first.link("forgot"),"password",replacement);
        try(var executor=Executors.newFixedThreadPool(2)){
            Callable<Integer> submit=()->new Browser().send("reset",body).getStatus();
            var a=executor.submit(submit);
            var b=executor.submit(submit);
            var outcomes=new ArrayList<>(List.of(a.get(12,TimeUnit.SECONDS),b.get(12,TimeUnit.SECONDS)));
            Collections.sort(outcomes);
            assertEquals(List.of(204,400),outcomes);
        }
        assertEquals(401,me(first.cookie));
        assertEquals(401,me(second.cookie));
        var fresh=new Browser();
        fresh.expect("reset",body,400);
        fresh.expect("login",Map.of("email",email,"password",password),401);
        fresh.login(replacement);
    }

    @Test void privateReviewsAndAccountSwitch()throws Exception{
        var first=new Browser();
        first.register();
        first.login(password);
        UUID owner=db.queryForObject("SELECT id FROM users WHERE email=?",UUID.class,email);
        long source=ThreadLocalRandom.current().nextLong(10000000000L,20000000000L);
        long subject=db.queryForObject("INSERT INTO subjects(bangumi_id,original_name) VALUES (?,'S2 fixture') RETURNING id",Long.class,source);
        db.update("INSERT INTO library_entries(user_id,subject_id,whole,whole_listed,review_version) VALUES (?,?,true,0,1)",owner,subject);
        db.update("INSERT INTO reviews(user_id,subject_id,body,version) VALUES (?,?,'private-s2',1)",owner,subject);
        String path="/api/v1/me/library/"+subject;
        String note="/api/v1/me/reviews/"+subject;
        String otherEmail=UUID.randomUUID()+"@local.test";
        UUID secondId=UUID.randomUUID();
        db.update("INSERT INTO users(id,email,nickname,password_hash) VALUES (?,?,'乙',?)",
            secondId,otherEmail,passwords.encode(password));
        try{
            var res=mvc.perform(get(path).cookie(first.cookie)).andReturn().getResponse();
            assertEquals(200,res.getStatus());
            assertEquals("private-s2",mapper.readValue(res.getContentAsByteArray(),Map.class).get("review"));
            var second=new Browser();
            second.expect("login",Map.of("email",otherEmail,"password",password),200);
            var mine=mvc.perform(get(path).cookie(second.cookie)).andReturn().getResponse();
            assertEquals(200,mine.getStatus());
            assertNull(mapper.readValue(mine.getContentAsByteArray(),Map.class).get("review"));
            assertEquals(401,mvc.perform(get(path).cookie(second.cookie).header("X-Expected-Account",owner.toString()))
                    .andReturn().getResponse().getStatus());
            var csrf=mvc.perform(get("/api/v1/auth/csrf").cookie(second.cookie)).andReturn().getResponse();
            var fields=mapper.readValue(csrf.getContentAsByteArray(),Map.class);
            var attempt=put(note).cookie(second.cookie).header((String)fields.get("header"),fields.get("token"))
                .contentType("application/json").content(mapper.writeValueAsBytes(
                    Map.of("body","attempt","version",0,"userId",owner.toString())));
            assertEquals(422,mvc.perform(attempt).andReturn().getResponse().getStatus());
            assertEquals(403,mvc.perform(delete(note).cookie(first.cookie).param("version","1")).andReturn().getResponse().getStatus());
            assertEquals("private-s2",db.queryForObject("SELECT body FROM reviews WHERE subject_id=?",String.class,subject));
        }finally{
            db.update("DELETE FROM reviews WHERE subject_id=?",subject);
            db.update("DELETE FROM library_entries WHERE subject_id=?",subject);
            db.update("DELETE FROM subjects WHERE id=? AND bangumi_id=?",subject,source);
        }
    }

    @Test void failedDeliveryRevokesTokenAndThrottles()throws Exception{
        var failure=new CountDownLatch(1);
        doAnswer(i->{failure.countDown();throw new MailSendException("test failure");})
           .when(mail).send(any(SimpleMailMessage.class));
        var client=new Browser();
        client.expect("register",Map.of("email",email),202);
        assertTrue(failure.await(5,TimeUnit.SECONDS));
        for(int n=0;n<100;n++){
            if(db.queryForObject("SELECT count(*) FROM account_tokens WHERE email=?",Integer.class,email)==0)break;
            Thread.sleep(25);
        }
        assertEquals(0,db.queryForObject("SELECT count(*) FROM account_tokens WHERE email=?",Integer.class,email));
        for(int i=0;i<3;i++)client.expect("forgot",Map.of("email",email),202);
        client.expect("forgot",Map.of("email",email),429);
    }

    @Test void upgradeFromV1AndRepeat() {
        String schema="s2_upgrade_"+UUID.randomUUID().toString().replace("-","");
        DataSource source=db.getDataSource();
        Flyway.configure().dataSource(source).schemas(schema).target("1").load().migrate();
        try{
            db.update("INSERT INTO "+schema+".system_entries(code,label) VALUES ('before','保留')");
            var current=Flyway.configure().dataSource(source).schemas(schema).load();
            assertTrue(current.migrate().migrationsExecuted>0);
            assertEquals(0,current.migrate().migrationsExecuted);
            assertEquals("保留",db.queryForObject("SELECT label FROM "+schema+".system_entries WHERE code='before'",String.class));
        }finally{
            db.execute("DROP SCHEMA "+schema+" CASCADE");
        }
    }
}
