package com.ticketing.platform.booking.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.util.UUID;

@Embeddable
public class BookingSeatSnapshot {
    @Column(name = "hold_id", nullable = false, updatable = false)
    private UUID holdId;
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

    protected BookingSeatSnapshot() {}

    public BookingSeatSnapshot(UUID holdId, HoldSeatSnapshot source) {
        this.holdId = java.util.Objects.requireNonNull(holdId);
        this.showId = source.getShowId();
        this.showSeatId = source.getShowSeatId();
        this.rowLabel = source.getRowLabel();
        this.seatNumber = source.getSeatNumber();
        this.priceMinor = source.getPriceMinor();
    }

    public UUID getHoldId() { return holdId; }
    public UUID getShowId() { return showId; }
    public UUID getShowSeatId() { return showSeatId; }
    public String getRowLabel() { return rowLabel; }
    public int getSeatNumber() { return seatNumber; }
    public long getPriceMinor() { return priceMinor; }
}

