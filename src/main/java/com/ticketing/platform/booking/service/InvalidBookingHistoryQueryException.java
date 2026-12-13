package com.ticketing.platform.booking.service;

public class InvalidBookingHistoryQueryException extends RuntimeException {
    public InvalidBookingHistoryQueryException() {
        super("Use limit 1 through 100, status CONFIRMED or CANCELLED, and a valid cursor for this account and filter.");
    }
}
