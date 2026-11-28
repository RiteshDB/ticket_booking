package com.ticketing.platform.catalog.domain;

import com.ticketing.platform.common.domain.BaseEntity;
import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "show_seats")
public class ShowSeat extends BaseEntity {
    @Column(name = "show_id", nullable = false, updatable = false)
    private UUID showId;
    @Column(name = "screen_id", nullable = false, updatable = false)
    private UUID screenId;
    @Column(name = "seat_id", nullable = false, updatable = false)
    private UUID seatId;
    @Column(name = "row_label", nullable = false, length = 1, updatable = false)
    private String rowLabel;
    @Column(name = "seat_number", nullable = false, updatable = false)
    private int seatNumber;
    @Enumerated(EnumType.STRING)
    @Column(name = "seat_type", nullable = false, length = 20, updatable = false)
    private SeatType seatType;
    @Column(name = "price_minor", nullable = false, updatable = false)
    private long priceMinor;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ShowSeatStatus status;

    protected ShowSeat() {}

    public ShowSeat(Show show, Seat seat, InventoryPricing pricing) {
        if (show.getId() == null || seat.getId() == null
                || !show.getScreenId().equals(seat.getScreenId())) {
            throw new IllegalArgumentException("Persisted show and physical seat must share a screen.");
        }
        this.showId = show.getId();
        this.screenId = show.getScreenId();
        this.seatId = seat.getId();
        this.rowLabel = seat.getRowLabel();
        this.seatNumber = seat.getSeatNumber();
        this.seatType = seat.getSeatType();
        this.priceMinor = pricing.priceFor(seatType);
        this.status = ShowSeatStatus.AVAILABLE;
    }

    public UUID getShowId() { return showId; }
    public UUID getScreenId() { return screenId; }
    public UUID getSeatId() { return seatId; }
    public String getRowLabel() { return rowLabel; }
    public int getSeatNumber() { return seatNumber; }
    public SeatType getSeatType() { return seatType; }
    public long getPriceMinor() { return priceMinor; }
    public ShowSeatStatus getStatus() { return status; }
}
