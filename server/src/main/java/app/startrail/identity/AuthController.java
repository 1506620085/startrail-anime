package app.startrail.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.Locale;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.web.bind.annotation.*;

@Profile("api")
@RestController
@RequestMapping("/api/v1")
public class AuthController {
    private final IdentityService users;
    private final AccountMailer mail;

    public AuthController(IdentityService users, AccountMailer mail) {
        this.users = users;
        this.mail = mail;
    }

    public record Address(@Email @NotBlank @Size(max=254) String email) {}
    public record Credentials(@Email @NotBlank @Size(max=254) String email,
                              @NotBlank @Size(max=128) String password) {}
    public record Registration(@NotNull @Pattern(regexp="[A-Za-z0-9_-]{43}") String token,
                               @NotBlank @Size(max=24) String nickname,
                               @NotBlank @Size(min=12,max=128) String password) {}
    public record Reset(@NotNull @Pattern(regexp="[A-Za-z0-9_-]{43}") String token,
                        @NotBlank @Size(min=12,max=128) String password) {}
    public record Csrf(String header, String token) {}

    @GetMapping("/auth/csrf")
    public Csrf csrf(@io.swagger.v3.oas.annotations.Parameter(hidden=true) CsrfToken token) {
        return new Csrf(token.getHeaderName(),token.getToken());
    }

    private void requestLink(String address, String purpose, HttpServletRequest request) {
        String email = address.toLowerCase(Locale.ROOT);
        users.limit("mail-ip:"+request.getRemoteAddr(),20);
        users.limit("mail-address:"+email,4);
        mail.enqueue(email,purpose);
    }

    @PostMapping("/auth/register")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void requestRegistration(@Valid @RequestBody Address address, HttpServletRequest request) {
        requestLink(address.email(),"verify",request);
    }

    @PostMapping("/auth/forgot")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void forgot(@Valid @RequestBody Address address, HttpServletRequest request) {
        requestLink(address.email(),"reset",request);
    }

    @PostMapping("/auth/verify")
    @ResponseStatus(HttpStatus.CREATED)
    public void verify(@Valid @RequestBody Registration body, HttpServletRequest request) {
        users.limit("link-ip:"+request.getRemoteAddr(),30);
        users.register(body.token(),body.nickname(),body.password());
    }

    @PostMapping("/auth/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reset(@Valid @RequestBody Reset body, HttpServletRequest request) {
        users.limit("link-ip:"+request.getRemoteAddr(),30);
        users.reset(body.token(),body.password());
        invalidate(request);
    }

    @PostMapping("/auth/login")
    public IdentityService.Account login(@Valid @RequestBody Credentials body, HttpServletRequest request) {
        String email = body.email().toLowerCase(Locale.ROOT);
        users.limit("login-ip:"+request.getRemoteAddr(),60);
        users.limit("login-address:"+email,12);
        var login = users.authenticate(email,body.password());
        invalidate(request);
        var session = request.getSession(true);
        session.setAttribute(ApiSecurity.USER,login.account().id());
        session.setAttribute(ApiSecurity.VERSION,login.version());
        session.setAttribute(FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME,
            login.account().id().toString());
        return login.account();
    }

    @PostMapping("/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request) {
        invalidate(request);
    }

    private void invalidate(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null) session.invalidate();
    }

    @GetMapping("/me")
    public IdentityService.Account me(@AuthenticationPrincipal IdentityService.Account account) {
        return account;
    }
}
