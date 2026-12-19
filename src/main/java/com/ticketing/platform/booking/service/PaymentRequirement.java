package com.ticketing.platform.booking.service;

import com.ticketing.platform.booking.domain.SeatHold;

/** Booking asks this question; the payment module answers it. Booking never imports payment code. */
public interface PaymentRequirement {
    /** Returns normally if the hold may become a booking; otherwise throws a booking conflict. */
    void requireSettled(SeatHold hold);
}

