package com.ticketing.platform.booking.domain;

import com.ticketing.platform.catalog.domain.ShowSeat;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.util.UUID;

@Embeddable
public class HoldSeatSnapshot {
    @Column(name = "show_id", nullable = false, updatable = false)
    private UUID showId;
    @Column(name = "show_seat_id", nullable = false, updatable = false)
    private UUID showSeatId;
    @Column(name = "row_label", nullable = false, length = 1, updatable = false)
    private String rowLabel;
    @Column(name = "seat_number", nullable = false, updatable = false)
    private int seatNumber;
    @Column(name = "price_minor", nullable = false, updatable = false)
    private long priceMinor;

    protected HoldSeatSnapshot() {}

    public HoldSeatSnapshot(ShowSeat seat) {
        this.showId = seat.getShowId();
        this.showSeatId = seat.getId();
        this.rowLabel = seat.getRowLabel();
        this.seatNumber = seat.getSeatNumber();
        this.priceMinor = seat.getPriceMinor();
    }

    public UUID getShowId() { return showId; }
    public UUID getShowSeatId() { return showSeatId; }
    public String getRowLabel() { return rowLabel; }
    public int getSeatNumber() { return seatNumber; }
    public long getPriceMinor() { return priceMinor; }
}
