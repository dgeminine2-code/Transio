package com.transio.storage;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
class StorageErrorAdvice {
    @ExceptionHandler(StorageFailure.class)
    ProblemDetail storage(StorageFailure error) {
        var status = switch (error.code()) {
            case INVALID_NAME, INVALID_CONTENT -> HttpStatus.BAD_REQUEST;
            case UNSUPPORTED_TYPE -> HttpStatus.UNSUPPORTED_MEDIA_TYPE;
            case TOO_LARGE -> HttpStatus.PAYLOAD_TOO_LARGE;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case ATTACHED -> HttpStatus.CONFLICT;
            case UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        var problem = ProblemDetail.forStatus(status);
        problem.setProperty("code", error.code().name());
        return problem;
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ProblemDetail oversized() {
        return storage(new StorageFailure(StorageFailure.Code.TOO_LARGE));
    }
}
