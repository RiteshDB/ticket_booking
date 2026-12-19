package com.ticketing.platform.payment.service;

import com.ticketing.platform.booking.domain.SeatHold;
import com.ticketing.platform.booking.service.BookingConflictException;
import com.ticketing.platform.payment.domain.PaymentStatus;
import com.ticketing.platform.payment.repository.PaymentRepository;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PaymentGateTest {
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final SeatHold hold = mock(SeatHold.class);
    private final UUID holdId = UUID.randomUUID();

    PaymentGateTest() {
        when(hold.getId()).thenReturn(holdId);
        when(hold.getTotalMinor()).thenReturn(50000L);
        when(hold.getCurrency()).thenReturn("INR");
    }

    @Test
    void disabledGateNeverTouchesPayments() {
        new PaymentGate(payments, false).requireSettled(hold);
        verifyNoInteractions(payments);
    }

    @Test
    void enabledGateAcceptsOnlyASucceededPaymentMatchingAmountAndCurrency() {
        when(payments.existsByHoldIdAndStatusAndAmountMinorAndCurrency(holdId, PaymentStatus.SUCCEEDED, 50000L, "INR"))
                .thenReturn(true);
        new PaymentGate(payments, true).requireSettled(hold);
        verify(payments).existsByHoldIdAndStatusAndAmountMinorAndCurrency(holdId, PaymentStatus.SUCCEEDED, 50000L, "INR");
    }

    @Test
    void enabledGateRejectsAMissingOrMismatchedPayment() {
        when(payments.existsByHoldIdAndStatusAndAmountMinorAndCurrency(any(), any(), anyLong(), any())).thenReturn(false);
        assertThatThrownBy(() -> new PaymentGate(payments, true).requireSettled(hold))
                .isInstanceOf(BookingConflictException.class)
                .extracting(e -> ((BookingConflictException) e).getCode()).isEqualTo("PAYMENT_REQUIRED");
    }
}
