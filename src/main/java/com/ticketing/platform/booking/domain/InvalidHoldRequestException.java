package com.ticketing.platform.booking.domain;

public class InvalidHoldRequestException extends RuntimeException {
    public InvalidHoldRequestException() {
        super("Supply a requestId and 1 to 10 distinct, non-null show-seat IDs.");
    }
}
