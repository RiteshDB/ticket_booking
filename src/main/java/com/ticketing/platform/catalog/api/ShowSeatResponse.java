package com.ticketing.platform.catalog.api;

import com.ticketing.platform.catalog.domain.SeatType;
import com.ticketing.platform.catalog.domain.ShowSeat;
import com.ticketing.platform.catalog.domain.ShowSeatStatus;
import java.util.UUID;

public record ShowSeatResponse(UUID id, UUID physicalSeatId, String rowLabel, int seatNumber,
                               String label, SeatType seatType, long priceMinor,
                               ShowSeatStatus status) {
    public static ShowSeatResponse from(ShowSeat seat) {
        return new ShowSeatResponse(seat.getId(), seat.getSeatId(), seat.getRowLabel(),
                seat.getSeatNumber(), seat.getRowLabel() + seat.getSeatNumber(),
                seat.getSeatType(), seat.getPriceMinor(), seat.getStatus());
    }
}
