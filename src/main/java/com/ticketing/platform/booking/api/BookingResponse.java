package com.ticketing.platform.booking.api;

import com.ticketing.platform.booking.domain.*;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public record BookingResponse(UUID id, UUID holdId, UUID showId, BookingStatus status,
                              Instant confirmedAt, Instant cancelledAt, String currency, int seatCount, long totalMinor, List<BookedSeat> seats) {
    public static BookingResponse from(Booking booking) {
        var items = booking.getSeats().stream()
                .sorted(Comparator.comparing(BookingSeatSnapshot::getRowLabel)
                        .thenComparingInt(BookingSeatSnapshot::getSeatNumber))
                .map(item -> new BookedSeat(item.getShowSeatId(),
                        item.getRowLabel() + item.getSeatNumber(), item.getPriceMinor())).toList();
        return new BookingResponse(booking.getId(), booking.getHoldId(), booking.getShowId(),
                booking.getStatus(), booking.getConfirmedAt(), booking.getCancelledAt(), booking.getCurrency(),
                booking.getSeatCount(), booking.getTotalMinor(), items);
    }

    public record BookedSeat(UUID showSeatId, String label, long priceMinor) {}
}

