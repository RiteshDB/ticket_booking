package com.ticketing.platform.payment.service;

import com.ticketing.platform.booking.domain.SeatHold;
import com.ticketing.platform.booking.service.BookingConflictException;
import com.ticketing.platform.booking.service.PaymentRequirement;
import com.ticketing.platform.payment.domain.PaymentStatus;
import com.ticketing.platform.payment.repository.PaymentRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Implements the booking module's payment rule using this module's data. */
@Component
public class PaymentGate implements PaymentRequirement {
    private final PaymentRepository payments;
    private final boolean required;

    public PaymentGate(PaymentRepository payments,
                       @Value("${booking.payments.required:false}") boolean required) {
        this.payments = payments;
        this.required = required;
    }

    @Override
    public void requireSettled(SeatHold hold) {
        if (!required) return;
        // The amount and currency must still equal the hold's, not merely exist.
        boolean paid = payments.existsByHoldIdAndStatusAndAmountMinorAndCurrency(hold.getId(),
                PaymentStatus.SUCCEEDED, hold.getTotalMinor(), hold.getCurrency());
        if (!paid) throw BookingConflictException.paymentRequired();
    }
}
