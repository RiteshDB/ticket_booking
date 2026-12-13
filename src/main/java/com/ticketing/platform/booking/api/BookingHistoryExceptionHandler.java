package com.ticketing.platform.booking.api;

import com.ticketing.platform.booking.service.InvalidBookingHistoryQueryException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = BookingHistoryController.class)
public class BookingHistoryExceptionHandler {
    @ExceptionHandler(InvalidBookingHistoryQueryException.class)
    ProblemDetail invalidQuery(InvalidBookingHistoryQueryException exception) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        problem.setProperty("code", "INVALID_BOOKING_HISTORY_QUERY");
        return problem;
    }
}

