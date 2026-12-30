package app.startrail.identity;

import org.springframework.http.HttpStatus;

final class AuthFailure extends RuntimeException {
    final HttpStatus status;
    final String code;

    AuthFailure(HttpStatus status, String code) {
        super(code);
        this.status = status;
        this.code = code;
    }

    static AuthFailure invalidLink() {
        return new AuthFailure(HttpStatus.BAD_REQUEST, "LINK_INVALID");
    }
}
