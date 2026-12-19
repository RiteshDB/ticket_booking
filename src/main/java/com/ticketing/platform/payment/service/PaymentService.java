package com.ticketing.platform.payment.service;

import com.ticketing.platform.booking.domain.HoldStatus;
import com.ticketing.platform.booking.repository.SeatHoldRepository;
import com.ticketing.platform.catalog.repository.ShowRepository;
import com.ticketing.platform.common.exception.ResourceNotFoundException;
import com.ticketing.platform.common.time.DatabaseTime;
import com.ticketing.platform.payment.api.CreatePaymentRequest;
import com.ticketing.platform.payment.api.PaymentResponse;
import com.ticketing.platform.payment.domain.Payment;
import com.ticketing.platform.payment.domain.PaymentStatus;
import com.ticketing.platform.payment.repository.PaymentRepository;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.parameters.P;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class PaymentService {
    private final PaymentRepository payments;
    private final SeatHoldRepository holds;
    private final ShowRepository shows;
    private final DatabaseTime time;

    public PaymentService(PaymentRepository payments, SeatHoldRepository holds,
                          ShowRepository shows, DatabaseTime time) {
        this.payments = payments;
        this.holds = holds;
        this.shows = shows;
        this.time = time;
    }

    @Transactional
    @PreAuthorize("@holdAccess.isSelf(authentication, #customerId)")
    public CreationResult create(UUID holdId, CreatePaymentRequest request, @P("customerId") UUID customerId) {
        var showId = holds.findOwnedShowId(holdId, customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Hold"));
        // The same show lock used by holds, confirmation, and cancellation serializes all of them.
        shows.lockForHolds(showId).orElseThrow(() -> new ResourceNotFoundException("Show"));
        var now = time.now(); // Never captured before waiting for the lock.
        var hold = holds.findByIdAndCustomerId(holdId, customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Hold"));
        var replay = payments.findByCustomerIdAndRequestId(customerId, request.requestId());
        if (replay.isPresent()) {
            if (!replay.get().getHoldId().equals(holdId)) throw PaymentConflictException.requestReused();
            return new CreationResult(PaymentResponse.from(replay.get(), now), false);
        }
        if (hold.effectiveStatusAt(now) != HoldStatus.ACTIVE) throw PaymentConflictException.holdNotPayable();
        for (var existing : payments.findByHoldId(holdId)) {
            if (existing.getStatus() == PaymentStatus.SUCCEEDED) throw PaymentConflictException.alreadySucceeded();
            if (existing.getStatus() == PaymentStatus.PENDING) throw PaymentConflictException.alreadyPending();
        }
        var payment = payments.saveAndFlush(new Payment(hold, request.requestId(), now));
        return new CreationResult(PaymentResponse.from(payment, now), true);
    }

    @PreAuthorize("@holdAccess.isSelf(authentication, #customerId)")
    public PaymentResponse get(UUID paymentId, @P("customerId") UUID customerId) {
        var payment = payments.findByIdAndCustomerId(paymentId, customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment"));
        return PaymentResponse.from(payment, time.now());
    }

    @Transactional
    @PreAuthorize("@holdAccess.isSelf(authentication, #customerId)")
    public PaymentResponse cancel(UUID paymentId, @P("customerId") UUID customerId) {
        var showId = payments.findOwnedShowId(paymentId, customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment"));
        shows.lockForHolds(showId).orElseThrow(() -> new ResourceNotFoundException("Show"));
        var now = time.now();
        var payment = payments.lockOwned(paymentId, customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment"));
        if (payment.getStatus() == PaymentStatus.CANCELLED) return PaymentResponse.from(payment, now);
        if (payment.effectiveStatusAt(now) != PaymentStatus.PENDING) throw PaymentConflictException.notCancellable();
        payment.cancel(now);
        payments.flush();
        return PaymentResponse.from(payment, now);
    }

    public record CreationResult(PaymentResponse payment, boolean created) {}
}

