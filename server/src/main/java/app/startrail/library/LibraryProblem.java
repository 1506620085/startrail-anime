package app.startrail.library;

import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

final class LibraryProblem extends RuntimeException {
    final int status;
    final String code;
    LibraryProblem(int status,String code,String message){
        super(message);
        this.status=status;
        this.code=code;
    }
    static LibraryProblem missing(){return new LibraryProblem(404,"NOT_FOUND","未找到作品或对应正篇");}
    static LibraryProblem invalid(){return new LibraryProblem(422,"INVALID_INPUT","请检查输入内容及版本号");}
    static LibraryProblem rule(String message){return new LibraryProblem(422,"NOT_ALLOWED",message);}
    static LibraryProblem conflict(){return new LibraryProblem(409,"CONFLICT","记录已在其他页面更新，请核对最新内容后重试");}
}

@Profile("api")
@RestControllerAdvice(assignableTypes=LibraryController.class)
class LibraryErrors {
    record Failure(String code,String message,UUID requestId){}
    @ExceptionHandler(LibraryProblem.class)
    ResponseEntity<Failure> failure(LibraryProblem ex){
        return ResponseEntity.status(ex.status).body(new Failure(ex.code,ex.getMessage(),UUID.randomUUID()));
    }
    @ExceptionHandler({HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class,
        ServletRequestBindingException.class})
    ResponseEntity<Failure> invalid(){return failure(LibraryProblem.invalid());}
}
