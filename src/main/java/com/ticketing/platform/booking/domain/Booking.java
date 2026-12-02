package com.ticketing.platform.booking.domain;

import com.ticketing.platform.common.domain.BaseEntity;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "bookings")
public class Booking extends BaseEntity {
    @Column(name = "hold_id", nullable = false, updatable = false)
    private UUID holdId;
    @Column(name = "show_id", nullable = false, updatable = false)
    private UUID showId;
    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private BookingStatus status;
    @Column(name = "confirmed_at", nullable = false, updatable = false)
    private Instant confirmedAt;
    @Column(name = "cancelled_at")
    private Instant cancelledAt;
    @Column(nullable = false, length = 3, updatable = false)
    private String currency;
    @Column(name = "seat_count", nullable = false, updatable = false)
    private int seatCount;
    @Column(name = "total_minor", nullable = false, updatable = false)
    private long totalMinor;
    @ElementCollection
    @CollectionTable(name = "booking_items", joinColumns = @JoinColumn(name = "booking_id"))
    private List<BookingSeatSnapshot> seats = new ArrayList<>();

    protected Booking() {}

    public Booking(SeatHold hold, Instant confirmedAt) {
        Objects.requireNonNull(confirmedAt);
        if (hold.getStatus() != HoldStatus.ACTIVE || confirmedAt.isBefore(hold.getHeldAt())
                || !hold.getExpiresAt().isAfter(confirmedAt)) {
            throw new IllegalArgumentException("Booking requires a live active hold.");
        }
        this.holdId = Objects.requireNonNull(hold.getId());
        this.showId = hold.getShowId();
        this.customerId = hold.getCustomerId();
        this.status = BookingStatus.CONFIRMED;
        this.confirmedAt = confirmedAt;
        this.currency = hold.getCurrency();
        this.seatCount = hold.getSeatCount();
        this.totalMinor = hold.getTotalMinor();
        this.seats = new ArrayList<>(hold.getSeats().stream()
                .map(item -> new BookingSeatSnapshot(holdId, item)).toList());
    }

    public void cancel(Instant cancelledAt) {
        Objects.requireNonNull(cancelledAt);
        if (status != BookingStatus.CONFIRMED || cancelledAt.isBefore(confirmedAt)) {
            throw new IllegalStateException("Only a confirmed booking can be cancelled at a valid time.");
        }
        this.status = BookingStatus.CANCELLED;
        this.cancelledAt = cancelledAt;
    }

    public Instant getCancelledAt() { return cancelledAt; }
    public UUID getHoldId() { return holdId; }
    public UUID getShowId() { return showId; }
    public UUID getCustomerId() { return customerId; }
    public BookingStatus getStatus() { return status; }
    public Instant getConfirmedAt() { return confirmedAt; }
    public String getCurrency() { return currency; }
    public int getSeatCount() { return seatCount; }
    public long getTotalMinor() { return totalMinor; }
    public List<BookingSeatSnapshot> getSeats() { return List.copyOf(seats); }
}

