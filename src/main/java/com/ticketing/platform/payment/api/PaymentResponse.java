
package com.ticketing.platform.payment.api;

import com.ticketing.platform.payment.domain.Payment;
import com.ticketing.platform.payment.domain.PaymentStatus;
import java.time.Instant;
import java.util.UUID;

public record PaymentResponse(UUID id, UUID holdId, PaymentStatus status, long amountMinor,
                              String currency, Instant createdAt, Instant expiresAt, Instant completedAt, String failureCode) {
    public static PaymentResponse from(Payment payment, Instant now) {
        var status = payment.effectiveStatusAt(now);
        // A derived expiry reports the deadline as its end, exactly as persisting it would.
        var completedAt = status == PaymentStatus.EXPIRED && payment.getCompletedAt() == null
                ? payment.getExpiresAt() : payment.getCompletedAt();
        return new PaymentResponse(payment.getId(), payment.getHoldId(), status, payment.getAmountMinor(),
                payment.getCurrency(), payment.getCreatedAt(), payment.getExpiresAt(), completedAt,
                payment.getFailureCode());
    }
}

