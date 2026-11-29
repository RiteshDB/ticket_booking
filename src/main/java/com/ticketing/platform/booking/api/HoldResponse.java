package com.ticketing.platform.booking.api;

import com.ticketing.platform.booking.domain.HoldSeatSnapshot;
import com.ticketing.platform.booking.domain.HoldStatus;
import com.ticketing.platform.booking.domain.SeatHold;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public record HoldResponse(UUID id, UUID showId, HoldStatus status, Instant heldAt, Instant expiresAt,
                           String currency, int seatCount, long totalMinor, List<HeldSeat> seats) {
    public static HoldResponse from(SeatHold hold, Instant now) {
        var items = hold.getSeats().stream()
                .sorted(Comparator.comparing(HoldSeatSnapshot::getRowLabel)
                        .thenComparingInt(HoldSeatSnapshot::getSeatNumber))
                .map(item -> new HeldSeat(item.getShowSeatId(),
                        item.getRowLabel() + item.getSeatNumber(), item.getPriceMinor())).toList();
        return new HoldResponse(hold.getId(), hold.getShowId(), hold.effectiveStatusAt(now),
                hold.getHeldAt(), hold.getExpiresAt(), hold.getCurrency(), hold.getSeatCount(),
                hold.getTotalMinor(), items);
    }

    public record HeldSeat(UUID showSeatId, String label, long priceMinor) {}
}
