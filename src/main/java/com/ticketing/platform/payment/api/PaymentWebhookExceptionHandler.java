package com.ticketing.platform.payment.api;

import com.ticketing.platform.payment.service.WebhookException;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = PaymentWebhookController.class)
public class PaymentWebhookExceptionHandler {
    @ExceptionHandler(WebhookException.class)
    ProblemDetail refused(WebhookException exception) {
        var problem = ProblemDetail.forStatusAndDetail(exception.getStatus(), exception.getMessage());
        problem.setProperty("code", exception.getCode());
        return problem;
    }
}

