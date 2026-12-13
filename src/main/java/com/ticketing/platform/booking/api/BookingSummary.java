package com.ticketing.platform.booking.api;

import com.ticketing.platform.booking.domain.BookingStatus;
import java.time.Instant;
import java.util.UUID;

public record BookingSummary(UUID id, UUID showId, BookingStatus status,
                             Instant confirmedAt, Instant cancelledAt, String currency, int seatCount, long totalMinor) {}
