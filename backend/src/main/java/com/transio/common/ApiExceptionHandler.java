package com.transio.common;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
@RestControllerAdvice
class ApiExceptionHandler {
 @ExceptionHandler(MethodArgumentNotValidException.class)
 ProblemDetail invalid(MethodArgumentNotValidException ex){return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,"Invalid request");}
}
