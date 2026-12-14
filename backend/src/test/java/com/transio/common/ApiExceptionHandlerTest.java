package com.transio.common;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ApiExceptionHandlerTest {
    @Test
    void validationProblemUsesPublicDetail() {
        var problem = new ApiExceptionHandler().invalid(null);
        assertEquals(HttpStatus.BAD_REQUEST.value(), problem.getStatus());
        assertEquals("Invalid request", problem.getDetail());
    }
}
