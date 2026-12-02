package com.ticketing.platform.booking.domain;

public class InvalidBookingRequestException extends RuntimeException {
    public InvalidBookingRequestException() {
        super("Booking confirmation and cancellation accept no request body.");
    }
}
