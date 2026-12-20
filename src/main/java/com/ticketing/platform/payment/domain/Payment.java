package com.ticketing.platform.payment.domain;

import com.ticketing.platform.booking.domain.HoldStatus;
import com.ticketing.platform.booking.domain.SeatHold;
import com.ticketing.platform.common.domain.BaseEntity;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "payments")
public class Payment extends BaseEntity {
    @Column(name = "hold_id", nullable = false, updatable = false)
    private UUID holdId;
    @Column(name = "show_id", nullable = false, updatable = false)
    private UUID showId;
    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;
    @Column(name = "request_id", nullable = false, updatable = false)
    private UUID requestId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentStatus status;
    @Column(name = "amount_minor", nullable = false, updatable = false)
    private long amountMinor;
    @Column(nullable = false, length = 3, updatable = false)
    private String currency;
    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;
    @Column(name = "completed_at")
    private Instant completedAt;
    @Column(name = "failure_code", length = 40)
    private String failureCode;

    protected Payment() {}

    /** The amount and deadline are copied from the hold, never accepted from the client. */
    public Payment(SeatHold hold, UUID requestId, Instant now) {
        Objects.requireNonNull(hold);
        Objects.requireNonNull(requestId);
        if (hold.effectiveStatusAt(now) != HoldStatus.ACTIVE) {
            throw new IllegalStateException("Only a live active hold can be paid for.");
        }
        this.holdId = hold.getId();
        this.showId = hold.getShowId();
        this.customerId = hold.getCustomerId();
        this.requestId = requestId;
        this.status = PaymentStatus.PENDING;
        this.amountMinor = hold.getTotalMinor();
        this.currency = hold.getCurrency();
        this.expiresAt = hold.getExpiresAt();
    }

    /** A pending payment whose deadline has passed is expired even before cleanup persists it. */
    public PaymentStatus effectiveStatusAt(Instant now) {
        return status == PaymentStatus.PENDING && !expiresAt.isAfter(now) ? PaymentStatus.EXPIRED : status;
    }

    public void succeed(Instant now) {
        requireLive(now);
        this.status = PaymentStatus.SUCCEEDED;
        this.completedAt = now;
    }

    public static boolean isValidFailureCode(String code) {
        return code != null && code.matches("[A-Z][A-Z0-9_]{2,39}");
    }

    public void fail(String code, Instant now) {
        if (!isValidFailureCode(code)) {
            throw new IllegalArgumentException("Failure code must be 3 to 40 upper-case letters, digits, or underscores.");
        }
        requireLive(now);
        this.status = PaymentStatus.FAILED;
        this.failureCode = code;
        this.completedAt = now;
    }

    public void cancel(Instant now) {
        requireLive(now);
        this.status = PaymentStatus.CANCELLED;
        this.completedAt = now;
    }

    public void expire(Instant now) {
        if (status != PaymentStatus.PENDING || expiresAt.isAfter(now)) {
            throw new IllegalStateException("Only an overdue pending payment can expire.");
        }
        this.status = PaymentStatus.EXPIRED;
        this.completedAt = expiresAt; // Same rule as holds: the recorded end is the deadline.
    }

    private void requireLive(Instant now) {
        if (status != PaymentStatus.PENDING || !expiresAt.isAfter(now)) {
            throw new IllegalStateException("Only a live pending payment can change state.");
        }
    }

    public UUID getHoldId() { return holdId; }
    public UUID getShowId() { return showId; }
    public UUID getCustomerId() { return customerId; }
    public UUID getRequestId() { return requestId; }
    public PaymentStatus getStatus() { return status; }
    public long getAmountMinor() { return amountMinor; }
    public String getCurrency() { return currency; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getCompletedAt() { return completedAt; }
    public String getFailureCode() { return failureCode; }
}

