package app.startrail.identity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.mail.*;
import org.springframework.stereotype.Service;
import java.util.concurrent.*;

@Service
@Profile("api")
class AccountMailer implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(AccountMailer.class);
    private final IdentityService users;
    private final MailSender sender;
    private final String origin;
    private final String from;
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1,1,0L,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(64),Thread.ofPlatform().name("account-mail-",0).factory());

    AccountMailer(IdentityService users, MailSender sender,
                  @Value("${startrail.public-url}") String origin,
                  @Value("${startrail.mail-from}") String from) {
        this.users = users;
        this.sender = sender;
        this.origin = origin.replaceAll("/+$","");
        this.from = from;
    }

    // Both known and unknown addresses get the same immediate response.
    void enqueue(String email, String purpose) {
        try {
            executor.execute(() -> {
                try {
                    users.issue(email,purpose).ifPresent(raw -> send(email,purpose,raw));
                } catch (RuntimeException failure) {
                    log.warn("Account mail task failed: {}",failure.getClass().getSimpleName());
                }
            });
        } catch (RejectedExecutionException e) {
            throw new AuthFailure(HttpStatus.SERVICE_UNAVAILABLE,"MAIL_BUSY");
        }
    }

    private void send(String email, String purpose, String raw) {
        String action = purpose.equals("verify") ? "完成注册" : "重置密码";
        var message = new SimpleMailMessage();
        message.setTo(email);
        message.setFrom(from);
        message.setSubject("星轨 · "+action);
        message.setText("请在 30 分钟内打开以下链接"+action+"。只有最近一次申请的链接有效。\n\n"
            +origin+"/account/"+purpose+"#"+raw+"\n\n如果你没有发起申请，请忽略此邮件。");
        try {
            sender.send(message);
        } catch (MailException ex) {
            users.discard(raw);
            throw ex;
        }
    }

    @Override public void close() {
        executor.shutdown();
    }
}
