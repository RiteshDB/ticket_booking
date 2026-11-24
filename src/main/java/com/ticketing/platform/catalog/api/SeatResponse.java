package com.ticketing.platform.catalog.api;

import com.ticketing.platform.catalog.domain.Seat;
import com.ticketing.platform.catalog.domain.SeatType;
import java.util.UUID;

public record SeatResponse(UUID id, String rowLabel, int seatNumber,
                           String label, SeatType seatType) {
    public static SeatResponse from(Seat seat) {
        return new SeatResponse(seat.getId(), seat.getRowLabel(), seat.getSeatNumber(),
                seat.getRowLabel() + seat.getSeatNumber(), seat.getSeatType());
    }
}

