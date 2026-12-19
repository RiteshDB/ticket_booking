package com.ticketing.platform.booking.service;

public class BookingConflictException extends RuntimeException {
    private final String code;

    private BookingConflictException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() { return code; }
    public static BookingConflictException cancellationClosed() {
        return new BookingConflictException("BOOKING_CANCELLATION_CLOSED",
                "A new cancellation must be decided before show start.");
    }
    public static BookingConflictException expired() {
        return new BookingConflictException("HOLD_EXPIRED", "The hold deadline has been reached.");
    }
    public static BookingConflictException notActive() {
        return new BookingConflictException("HOLD_NOT_ACTIVE", "A released hold cannot be confirmed.");
    }
    public static BookingConflictException started() {
        return new BookingConflictException("SHOW_ALREADY_STARTED", "The show has already started.");
    }
    public static BookingConflictException inconsistent() {
        return new BookingConflictException("BOOKING_INCONSISTENT", "Booking data requires investigation.");
    }

    public static BookingConflictException paymentRequired() {
        return new BookingConflictException("PAYMENT_REQUIRED", "A successful payment is required to confirm this hold.");
    }

}

