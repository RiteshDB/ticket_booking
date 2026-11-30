package com.ticketing.platform.booking.domain;

public class InvalidBookingRequestException extends RuntimeException {
    public InvalidBookingRequestException() {
        super("Confirmation accepts no request body; it converts the entire owned hold.");
    }
}
