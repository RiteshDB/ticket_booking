package com.ticketing.platform.dashboard.api;

import com.ticketing.platform.dashboard.service.InvalidDashboardQueryException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = OrganizerDashboardController.class)
public class OrganizerDashboardExceptionHandler {
    @ExceptionHandler(InvalidDashboardQueryException.class)
    ProblemDetail invalidQuery(InvalidDashboardQueryException exception) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        problem.setProperty("code", "INVALID_DASHBOARD_QUERY");
        return problem;
    }
}

