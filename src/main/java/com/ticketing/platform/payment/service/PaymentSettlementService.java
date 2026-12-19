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

    @Transactional
    public PaymentResponse succeed(UUID paymentId) {
        var now = lockShowAndReadClock(paymentId);
        var payment = payments.lockById(paymentId).orElseThrow(() -> new ResourceNotFoundException("Payment"));
        if (payment.getStatus() == PaymentStatus.SUCCEEDED) return PaymentResponse.from(payment, now);
        if (payment.getStatus() != PaymentStatus.PENDING) throw PaymentConflictException.notPending();
        if (payment.effectiveStatusAt(now) == PaymentStatus.EXPIRED) throw PaymentConflictException.expired();
        var hold = holds.findById(payment.getHoldId()).orElseThrow(PaymentConflictException::inconsistent);
        if (hold.effectiveStatusAt(now) != HoldStatus.ACTIVE
                || hold.getTotalMinor() != payment.getAmountMinor()
                || !hold.getCurrency().equals(payment.getCurrency())) {
            throw PaymentConflictException.holdNotPayable();
        }
        payment.succeed(now);
        payments.flush();
        return PaymentResponse.from(payment, now);
    }

    @Transactional
    public PaymentResponse fail(UUID paymentId, String failureCode) {
        var now = lockShowAndReadClock(paymentId);
        var payment = payments.lockById(paymentId).orElseThrow(() -> new ResourceNotFoundException("Payment"));
        if (payment.getStatus() == PaymentStatus.FAILED && failureCode != null
                && failureCode.equals(payment.getFailureCode())) {
            return PaymentResponse.from(payment, now); // Replay of the same provider outcome.
        }
        if (payment.getStatus() != PaymentStatus.PENDING) throw PaymentConflictException.notPending();
        if (payment.effectiveStatusAt(now) == PaymentStatus.EXPIRED) throw PaymentConflictException.expired();
        payment.fail(failureCode, now);
        payments.flush();
        return PaymentResponse.from(payment, now);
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

