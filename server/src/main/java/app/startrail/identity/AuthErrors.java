package app.startrail.identity;

import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;

@Profile("api")
@RestControllerAdvice(assignableTypes = AuthController.class)
class AuthErrors {
    record Error(String code, String message, UUID requestId) {}

    static Error error(String code) {
        String message = switch (code) {
            case "LOGIN_FAILED" -> "邮箱或密码有误";
            case "INVALID_INPUT" -> "请检查输入格式";
            case "LINK_INVALID" -> "链接已失效或已使用";
            case "TOO_MANY_REQUESTS" -> "操作过于频繁，请稍后再试";
            case "MAIL_BUSY" -> "邮件服务繁忙，请稍后再试";
            case "SESSION_EXPIRED" -> "请重新登录";
            case "ACCESS_DENIED" -> "请求未获授权";
            default -> "暂时无法处理请求";
        };
        return new Error(code, message, UUID.randomUUID());
    }

    @ExceptionHandler(AuthFailure.class)
    ResponseEntity<Error> auth(AuthFailure ex) {
        return ResponseEntity.status(ex.status).body(error(ex.code));
    }

    // Validation exceptions may contain the rejected password or a link.
    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ResponseEntity<Error> badData() {
        return ResponseEntity.status(422).body(error("INVALID_INPUT"));
    }
}
