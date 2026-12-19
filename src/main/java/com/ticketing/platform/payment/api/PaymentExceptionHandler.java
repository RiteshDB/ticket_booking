package com.ticketing.platform.payment.api;

import com.ticketing.platform.payment.service.PaymentConflictException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = PaymentController.class)
public class PaymentExceptionHandler {
    @ExceptionHandler(PaymentConflictException.class)
    ProblemDetail conflict(PaymentConflictException exception) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
        problem.setProperty("code", exception.getCode());
        return problem;
    }
}

