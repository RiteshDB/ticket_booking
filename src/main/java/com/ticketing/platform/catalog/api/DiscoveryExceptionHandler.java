package com.ticketing.platform.catalog.api;

import com.ticketing.platform.catalog.service.InvalidDiscoveryQueryException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = DiscoveryController.class)
public class DiscoveryExceptionHandler {
    @ExceptionHandler(InvalidDiscoveryQueryException.class)
    ProblemDetail invalidQuery(InvalidDiscoveryQueryException exception) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        problem.setProperty("code", "INVALID_DISCOVERY_QUERY");
        return problem;
    }
}
