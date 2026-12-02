package com.ticketing.platform.catalog.domain;

import com.ticketing.platform.common.domain.BaseEntity;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.Objects;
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
    @Column(name = "hold_id")
    private UUID holdId;
    @Column(name = "hold_expires_at")
    private Instant holdExpiresAt;
    @Column(name = "booking_id")
    private UUID bookingId;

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
    public ShowSeatStatus effectiveStatusAt(Instant now) {
        return status == ShowSeatStatus.HELD && !holdExpiresAt.isAfter(now)
                ? ShowSeatStatus.AVAILABLE : status;
    }

    public void placeHold(UUID holdId, Instant expiresAt) {
        if (status != ShowSeatStatus.AVAILABLE) {
            throw new IllegalStateException("Release an expired claim before placing a new hold.");
        }
        this.holdId = Objects.requireNonNull(holdId);
        this.holdExpiresAt = Objects.requireNonNull(expiresAt);
        this.status = ShowSeatStatus.HELD;
    }

    public void releaseHold(UUID expectedHoldId) {
        if (status != ShowSeatStatus.HELD || !Objects.equals(holdId, expectedHoldId)) {
            throw new IllegalStateException("The seat is not claimed by this hold.");
        }
        this.status = ShowSeatStatus.AVAILABLE;
        this.holdId = null;
        this.holdExpiresAt = null;
    }

    public void confirmBooking(UUID expectedHoldId, UUID bookingId, Instant confirmedAt) {
        if (status != ShowSeatStatus.HELD || !Objects.equals(holdId, expectedHoldId)
                || !holdExpiresAt.isAfter(confirmedAt)) {
            throw new IllegalStateException("A live matching claim is required.");
        }
        this.bookingId = Objects.requireNonNull(bookingId);
        this.status = ShowSeatStatus.BOOKED;
        this.holdId = null;
        this.holdExpiresAt = null;
    }

    public void releaseBooking(UUID expectedBookingId) {
        if (status != ShowSeatStatus.BOOKED || !Objects.equals(bookingId, expectedBookingId)) {
            throw new IllegalStateException("The seat is not allocated to this booking.");
        }
        this.status = ShowSeatStatus.AVAILABLE;
        this.bookingId = null;
    }

    public UUID getBookingId() { return bookingId; }
    public UUID getHoldId() { return holdId; }
    public Instant getHoldExpiresAt() { return holdExpiresAt; }
    public UUID getScreenId() { return screenId; }
    public UUID getSeatId() { return seatId; }
    public String getRowLabel() { return rowLabel; }
    public int getSeatNumber() { return seatNumber; }
    public SeatType getSeatType() { return seatType; }
    public long getPriceMinor() { return priceMinor; }
    public ShowSeatStatus getStatus() { return status; }
}

