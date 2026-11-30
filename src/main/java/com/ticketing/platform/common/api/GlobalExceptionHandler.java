package com.ticketing.platform.common.api;

import com.ticketing.platform.user.service.DuplicateEmailException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.context.request.WebRequest;

@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {
    @ExceptionHandler(com.ticketing.platform.booking.domain.InvalidBookingRequestException.class)
    ProblemDetail invalidBooking(com.ticketing.platform.booking.domain.InvalidBookingRequestException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(com.ticketing.platform.booking.service.BookingConflictException.class)
    ProblemDetail bookingConflict(com.ticketing.platform.booking.service.BookingConflictException ex) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setProperty("code", ex.getCode());
        return problem;
    }

    @ExceptionHandler(com.ticketing.platform.booking.domain.InvalidHoldRequestException.class)
    ProblemDetail invalidHold(com.ticketing.platform.booking.domain.InvalidHoldRequestException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(com.ticketing.platform.booking.service.HoldConflictException.class)
    ProblemDetail holdConflict(com.ticketing.platform.booking.service.HoldConflictException ex) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setProperty("code", ex.getCode());
        return problem;
    }

    @ExceptionHandler(com.ticketing.platform.catalog.domain.InvalidInventoryPricingException.class)
    ProblemDetail invalidInventoryPricing(
            com.ticketing.platform.catalog.domain.InvalidInventoryPricingException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(com.ticketing.platform.catalog.service.InventoryConflictException.class)
    ProblemDetail inventoryConflict(com.ticketing.platform.catalog.service.InventoryConflictException ex) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setProperty("code", ex.getCode());
        return problem;
    }

    @ExceptionHandler(com.ticketing.platform.catalog.domain.InvalidEventException.class)
    ProblemDetail invalidEvent(com.ticketing.platform.catalog.domain.InvalidEventException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(com.ticketing.platform.catalog.domain.InvalidScheduleException.class)
    ProblemDetail invalidSchedule(com.ticketing.platform.catalog.domain.InvalidScheduleException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(com.ticketing.platform.catalog.service.ShowOverlapException.class)
    ProblemDetail overlappingShow(com.ticketing.platform.catalog.service.ShowOverlapException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(com.ticketing.platform.catalog.domain.InvalidLayoutException.class)
    ProblemDetail invalidLayout(com.ticketing.platform.catalog.domain.InvalidLayoutException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(com.ticketing.platform.catalog.service.DuplicateScreenException.class)
    ProblemDetail duplicateScreen(com.ticketing.platform.catalog.service.DuplicateScreenException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(com.ticketing.platform.common.exception.ResourceNotFoundException.class)
    ProblemDetail notFound(com.ticketing.platform.common.exception.ResourceNotFoundException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(com.ticketing.platform.catalog.domain.InvalidVenueException.class)
    ProblemDetail invalidVenue(com.ticketing.platform.catalog.domain.InvalidVenueException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    ProblemDetail forbidden(org.springframework.security.access.AccessDeniedException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN,
                "You do not have permission to perform this operation.");
    }

    @ExceptionHandler(org.springframework.security.authentication.BadCredentialsException.class)
    ProblemDetail badCredentials(
            org.springframework.security.authentication.BadCredentialsException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, ex.getMessage());
    }

    @ExceptionHandler(DuplicateEmailException.class)
    ProblemDetail duplicateEmail(DuplicateEmailException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
    }

    @Override
    protected org.springframework.http.ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST, "Check the submitted fields.");
        problem.setProperty("errors", ex.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldError(error.getField(), error.getDefaultMessage()))
                .toList());
        return handleExceptionInternal(ex, problem, headers, status, request);
    }

    public record FieldError(String field, String message) {}
}
