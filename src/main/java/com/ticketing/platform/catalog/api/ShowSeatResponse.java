package com.ticketing.platform.catalog.api;

import com.ticketing.platform.catalog.domain.SeatType;
import com.ticketing.platform.catalog.domain.ShowSeat;
import com.ticketing.platform.catalog.domain.ShowSeatStatus;
import java.util.UUID;
import java.time.Instant;

public record ShowSeatResponse(UUID id, UUID physicalSeatId, String rowLabel, int seatNumber,
                               String label, SeatType seatType, long priceMinor,
                               ShowSeatStatus status) {
    public static ShowSeatResponse from(ShowSeat seat, Instant now) {
        return new ShowSeatResponse(seat.getId(), seat.getSeatId(), seat.getRowLabel(),
                seat.getSeatNumber(), seat.getRowLabel() + seat.getSeatNumber(),
                seat.getSeatType(), seat.getPriceMinor(), seat.effectiveStatusAt(now));
    }
}

