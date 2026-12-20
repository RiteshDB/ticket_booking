package com.ticketing.platform.payment.service;

import com.ticketing.platform.booking.domain.HoldStatus;
import com.ticketing.platform.booking.repository.SeatHoldRepository;
import com.ticketing.platform.catalog.repository.ShowRepository;
import com.ticketing.platform.common.exception.ResourceNotFoundException;
import com.ticketing.platform.common.time.DatabaseTime;
import com.ticketing.platform.payment.api.PaymentResponse;
import com.ticketing.platform.payment.domain.PaymentStatus;
import com.ticketing.platform.payment.repository.PaymentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

/**
 * Records the outcome of a payment. Deliberately has no controller: a later step will call it only
 * after verifying a signed message from a payment provider. Customers can never mark themselves paid.
 */
@Service
@Transactional(readOnly = true)
public class PaymentSettlementService {
    private final PaymentRepository payments;
    private final SeatHoldRepository holds;
    private final ShowRepository shows;
    private final DatabaseTime time;

    public PaymentSettlementService(PaymentRepository payments, SeatHoldRepository holds,
                                    ShowRepository shows, DatabaseTime time) {
        this.payments = payments;
        this.holds = holds;
        this.shows = shows;
        this.time = time;
    }

    /** Result of an outcome that may be refused for a business reason without throwing. */
    public record Attempt(PaymentResponse payment, PaymentConflictException conflict) {
        public boolean applied() { return conflict == null; }
    }

    @Transactional
    public PaymentResponse succeed(UUID paymentId) {
        return orThrow(trySucceed(paymentId));
    }

    @Transactional
    public PaymentResponse fail(UUID paymentId, String failureCode) {
        return orThrow(tryFail(paymentId, failureCode));
    }

    /**
     * Same rules as {@link #succeed}, but a refusal is returned instead of thrown. Throwing through a
     * transactional proxy would mark a surrounding transaction rollback-only, which the webhook
     * must avoid because it records the refusal in the same transaction.
     */
    @Transactional
    public Attempt trySucceed(UUID paymentId) {
        var now = lockShowAndReadClock(paymentId);
        var payment = payments.lockById(paymentId).orElseThrow(() -> new ResourceNotFoundException("Payment"));
        if (payment.getStatus() == PaymentStatus.SUCCEEDED) return new Attempt(PaymentResponse.from(payment, now), null);
        if (payment.getStatus() != PaymentStatus.PENDING) return refused(PaymentConflictException.notPending());
        if (payment.effectiveStatusAt(now) == PaymentStatus.EXPIRED) return refused(PaymentConflictException.expired());
        var hold = holds.findById(payment.getHoldId()).orElseThrow(PaymentConflictException::inconsistent);
        if (hold.effectiveStatusAt(now) != HoldStatus.ACTIVE
                || hold.getTotalMinor() != payment.getAmountMinor()
                || !hold.getCurrency().equals(payment.getCurrency())) {
            return refused(PaymentConflictException.holdNotPayable());
        }
        payment.succeed(now);
        payments.flush();
        return new Attempt(PaymentResponse.from(payment, now), null);
    }

    @Transactional
    public Attempt tryFail(UUID paymentId, String failureCode) {
        var now = lockShowAndReadClock(paymentId);
        var payment = payments.lockById(paymentId).orElseThrow(() -> new ResourceNotFoundException("Payment"));
        if (payment.getStatus() == PaymentStatus.FAILED && failureCode != null
                && failureCode.equals(payment.getFailureCode())) {
            return new Attempt(PaymentResponse.from(payment, now), null); // Replay of the same provider outcome.
        }
        if (payment.getStatus() != PaymentStatus.PENDING) return refused(PaymentConflictException.notPending());
        if (payment.effectiveStatusAt(now) == PaymentStatus.EXPIRED) return refused(PaymentConflictException.expired());
        payment.fail(failureCode, now);
        payments.flush();
        return new Attempt(PaymentResponse.from(payment, now), null);
    }

    private static Attempt refused(PaymentConflictException conflict) { return new Attempt(null, conflict); }

    private static PaymentResponse orThrow(Attempt attempt) {
        if (attempt.conflict() != null) throw attempt.conflict();
        return attempt.payment();
    }

    /** Persists the expiry of every overdue pending payment. Returns how many were changed. */
    @Transactional
    public int expireOverdue() {
        return payments.expireOverdue(time.now());
    }

    private java.time.Instant lockShowAndReadClock(UUID paymentId) {
        var showId = payments.findShowId(paymentId).orElseThrow(() -> new ResourceNotFoundException("Payment"));
        shows.lockForHolds(showId).orElseThrow(() -> new ResourceNotFoundException("Show"));
        return time.now();
    }
}

