package app.startrail.catalog;

import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.http.converter.HttpMessageNotReadableException;

final class CatalogProblem extends RuntimeException {
    final int status;
    final String code;
    CatalogProblem(int status,String code,String message){
        super(message);
        this.status=status;
        this.code=code;
    }
    static CatalogProblem bad(){return new CatalogProblem(422,"INVALID_INPUT","请检查查询参数或条目编号");}
    static CatalogProblem missing(){return new CatalogProblem(404,"NOT_FOUND","条目不存在或不可展示");}
    static CatalogProblem upstream(){return new CatalogProblem(503,"UPSTREAM_UNAVAILABLE","暂时无法获取完整资料，请稍后重试");}
}

@RestControllerAdvice(assignableTypes={CatalogController.class,CalendarController.class,PreferenceController.class})
@Profile("api")
class CatalogErrors {
    record Failure(String code,String message,UUID requestId){}
    @ExceptionHandler(CatalogProblem.class)
    ResponseEntity<Failure> failure(CatalogProblem e){
        return ResponseEntity.status(e.status).body(new Failure(e.code,e.getMessage(),UUID.randomUUID()));
    }
    @ExceptionHandler({MethodArgumentTypeMismatchException.class,HttpMessageNotReadableException.class})
    ResponseEntity<Failure> bad(){return failure(CatalogProblem.bad());}
}
