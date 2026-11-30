package com.ticketing.platform.booking.service;

public class HoldConflictException extends RuntimeException {
    private final String code;

    private HoldConflictException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() { return code; }
    public static HoldConflictException converted() {
        return new HoldConflictException("HOLD_ALREADY_CONVERTED",
                "This hold is a booking; releasing it is not booking cancellation.");
    }
    public static HoldConflictException unavailable() {
        return new HoldConflictException("SEATS_UNAVAILABLE", "One or more requested seats are not available.");
    }
    public static HoldConflictException requestReused() {
        return new HoldConflictException("HOLD_REQUEST_REUSED", "This requestId has a different seat selection.");
    }
    public static HoldConflictException started() {
        return new HoldConflictException("SHOW_ALREADY_STARTED", "The show has already started.");
    }
    public static HoldConflictException inconsistent() {
        return new HoldConflictException("HOLD_INCONSISTENT", "Hold data requires investigation.");
    }
}

