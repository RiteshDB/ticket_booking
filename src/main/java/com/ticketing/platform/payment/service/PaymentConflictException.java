package com.ticketing.platform.payment.service;

public class PaymentConflictException extends RuntimeException {
    private final String code;

    private PaymentConflictException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() { return code; }

    public static PaymentConflictException requestReused() {
        return new PaymentConflictException("PAYMENT_REQUEST_REUSED", "This requestId belongs to a different hold.");
    }
    public static PaymentConflictException alreadyPending() {
        return new PaymentConflictException("PAYMENT_ALREADY_PENDING", "This hold already has a pending payment.");
    }
    public static PaymentConflictException alreadySucceeded() {
        return new PaymentConflictException("PAYMENT_ALREADY_SUCCEEDED", "This hold has already been paid for.");
    }
    public static PaymentConflictException holdNotPayable() {
        return new PaymentConflictException("HOLD_NOT_PAYABLE", "Only a live active hold can be paid for.");
    }
    public static PaymentConflictException notCancellable() {
        return new PaymentConflictException("PAYMENT_NOT_CANCELLABLE", "Only a live pending payment can be cancelled.");
    }
    public static PaymentConflictException notPending() {
        return new PaymentConflictException("PAYMENT_NOT_PENDING", "The payment is no longer pending.");
    }
    public static PaymentConflictException expired() {
        return new PaymentConflictException("PAYMENT_EXPIRED", "The payment deadline has been reached.");
    }
    public static PaymentConflictException inconsistent() {
        return new PaymentConflictException("PAYMENT_INCONSISTENT", "Payment data requires investigation.");
    }
}

