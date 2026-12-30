package app.startrail.identity;

import java.io.IOException;
import java.util.*;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.session.jdbc.config.annotation.web.http.EnableJdbcHttpSession;
import org.springframework.session.web.http.DefaultCookieSerializer;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

@Configuration
@Profile("api")
@EnableJdbcHttpSession(maxInactiveIntervalInSeconds = 1800)
public class ApiSecurity {
    static final String USER = "startrail.user";
    static final String VERSION = "startrail.version";

    @Bean
    PasswordEncoder passwords() {
        return new Argon2PasswordEncoder(16,32,1,19456,2);
    }

    @Bean
    DefaultCookieSerializer cookieSerializer(@Value("${startrail.secure-cookie}") boolean secure) {
        var cookie = new DefaultCookieSerializer();
        cookie.setCookieName("STARTRAIL");
        cookie.setCookiePath("/");
        cookie.setUseHttpOnlyCookie(true);
        cookie.setUseSecureCookie(secure);
        cookie.setSameSite("Lax");
        return cookie;
    }

    private static void error(ObjectMapper json, HttpServletResponse response, int status, String code) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getOutputStream().write(json.writeValueAsBytes(AuthErrors.error(code)));
    }

    @Bean
    SecurityFilterChain apiChain(HttpSecurity http, IdentityService users, ObjectMapper json) throws Exception {
        // Store only ID and revision in JDBC sessions. Rebuild the request principal
        // from the current user row so a password change revokes stale sessions.
        var sessionIdentity = new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                    FilterChain chain) throws IOException, ServletException {
                HttpSession session = request.getSession(false);
                if (session != null && session.getAttribute(USER) instanceof UUID id
                        && session.getAttribute(VERSION) instanceof Long version) {
                    var user = users.current(id,version);
                    if (user == null) {
                        session.invalidate();
                    } else {
                        // A different tab may have switched the browser's session since rendering.
                        String expected=request.getHeader("X-Expected-Account");
                        if(expected!=null && !user.id().toString().equals(expected)){
                            error(json,response,401,"SESSION_EXPIRED");
                            return;
                        }
                        var auth = UsernamePasswordAuthenticationToken.authenticated(user,null,
                            List.of(new SimpleGrantedAuthority("ROLE_USER")));
                        var context = SecurityContextHolder.createEmptyContext();
                        context.setAuthentication(auth);
                        SecurityContextHolder.setContext(context);
                    }
                }
                chain.doFilter(request,response);
            }
        };
        return http
            .securityContext(c -> c.securityContextRepository(new NullSecurityContextRepository()))
            .requestCache(c -> c.disable())
            .logout(c -> c.disable())
            .addFilterBefore(sessionIdentity, AnonymousAuthenticationFilter.class)
            .authorizeHttpRequests(r -> r
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers(HttpMethod.GET,"/actuator/health","/api/v1/system/info",
                    "/api/v1/auth/csrf","/v3/api-docs","/api/v1/subjects/**",
                    "/api/v1/calendar","/api/v1/media/**","/api/v1/search/bangumi").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/v1/auth/register","/api/v1/auth/verify",
                    "/api/v1/auth/login","/api/v1/auth/logout","/api/v1/auth/forgot",
                    "/api/v1/auth/reset").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/v1/admin/media/bangumi/subjects/*/refresh").authenticated()
                .requestMatchers("/api/v1/me","/api/v1/me/**","/api/v1/imports/**").authenticated()
                .anyRequest().denyAll())
            .exceptionHandling(c -> c
                .authenticationEntryPoint((req,res,ex) -> error(json,res,401,"SESSION_EXPIRED"))
                .accessDeniedHandler((req,res,ex) -> error(json,res,403,"ACCESS_DENIED")))
            .build();
    }
}
