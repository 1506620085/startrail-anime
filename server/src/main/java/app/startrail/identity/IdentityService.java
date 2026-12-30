package app.startrail.identity;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("api")
public class IdentityService {
    public record Account(UUID id, String email, String nickname) {}
    record Login(Account account, long version) {}
    private record Credentials(Login login, String hash) {}
    private final JdbcTemplate db;
    private final PasswordEncoder passwords;
    private final String fallback;
    private final SecureRandom random = new SecureRandom();

    public IdentityService(JdbcTemplate db, PasswordEncoder passwords) {
        this.db = db;
        this.passwords = passwords;
        this.fallback = passwords.encode(UUID.randomUUID().toString());
    }

    static String digest(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // This statement commits independently, even when a later login fails.
    void limit(String scope, int max) {
        Integer attempts = db.queryForObject("""
            INSERT INTO auth_limits AS l(scope_hash, attempts, expires_at)
            VALUES (?, 1, now() + interval '15 minutes')
            ON CONFLICT (scope_hash) DO UPDATE SET
              attempts = CASE WHEN l.expires_at <= now() THEN 1 ELSE l.attempts + 1 END,
              expires_at = CASE WHEN l.expires_at <= now() THEN excluded.expires_at ELSE l.expires_at END
            RETURNING attempts
            """, Integer.class, digest(scope));
        if (attempts == null || attempts > max)
            throw new AuthFailure(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_REQUESTS");
        if (random.nextInt(64) == 0) {
            db.update("DELETE FROM auth_limits WHERE expires_at < now()");
            db.update("DELETE FROM account_tokens WHERE expires_at < now()");
        }
    }

    Login authenticate(String email, String password) {
        var rows = db.query("""
            SELECT id, email, nickname, password_hash, session_version FROM users WHERE email=?
            """, (rs,n) -> new Credentials(new Login(new Account(rs.getObject("id",UUID.class),
                rs.getString("email"), rs.getString("nickname")), rs.getLong("session_version")),
                rs.getString("password_hash")), email);
        Credentials found = rows.isEmpty() ? null : rows.getFirst();
        boolean matches = passwords.matches(password, found == null ? fallback : found.hash());
        if (!matches || found == null) throw new AuthFailure(HttpStatus.UNAUTHORIZED, "LOGIN_FAILED");
        return found.login();
    }

    Account current(UUID id, long version) {
        return db.query("SELECT id,email,nickname FROM users WHERE id=? AND session_version=?",
            (rs,n) -> new Account(id,rs.getString("email"),rs.getString("nickname")),
            id,version).stream().findFirst().orElse(null);
    }

    // One outstanding link per address and purpose. Its raw value only goes to mail.
    Optional<String> issue(String email, String purpose) {
        boolean registered = Boolean.TRUE.equals(db.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM users WHERE email=?)", Boolean.class, email));
        if (registered != purpose.equals("reset")) return Optional.empty();
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        db.update("""
            INSERT INTO account_tokens(email,purpose,token_hash,expires_at)
            VALUES (?,?,?,now()+interval '30 minutes')
            ON CONFLICT (email,purpose) DO UPDATE SET token_hash=excluded.token_hash,
                issued_at=now(), expires_at=excluded.expires_at
            """,email,purpose,digest(raw));
        return Optional.of(raw);
    }

    void discard(String raw) {
        db.update("DELETE FROM account_tokens WHERE token_hash=?",digest(raw));
    }

    private String consume(String token, String purpose) {
        return db.query("""
            DELETE FROM account_tokens WHERE token_hash=? AND purpose=? AND expires_at>now()
            RETURNING email
            """,(rs,n)->rs.getString(1),digest(token),purpose).stream()
            .findFirst().orElseThrow(AuthFailure::invalidLink);
    }

    @Transactional
    public void register(String token, String nickname, String password) {
        String email = consume(token,"verify");
        int written = db.update("""
            INSERT INTO users(id,email,nickname,password_hash) VALUES (?,?,?,?)
            ON CONFLICT(email) DO NOTHING
            """, UUID.randomUUID(),email,nickname.strip(),passwords.encode(password));
        if (written == 0) throw AuthFailure.invalidLink();
    }

    @Transactional
    public void reset(String token, String password) {
        String email = consume(token,"reset");
        UUID id = db.query("""
            UPDATE users SET password_hash=?, password_changed_at=now(), session_version=session_version+1
            WHERE email=? RETURNING id
            """,(rs,n)->rs.getObject(1,UUID.class),passwords.encode(password),email)
            .stream().findFirst().orElseThrow(AuthFailure::invalidLink);
        db.update("DELETE FROM spring_session WHERE principal_name=?",id.toString());
    }
}
