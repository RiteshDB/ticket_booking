package com.ticketing.platform.booking.domain;

import com.ticketing.platform.catalog.domain.ShowSeat;
import com.ticketing.platform.common.domain.BaseEntity;
import jakarta.persistence.*;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "seat_holds")
public class SeatHold extends BaseEntity {
    @Column(name = "show_id", nullable = false, updatable = false)
    private UUID showId;
    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;
    @Column(name = "request_id", nullable = false, updatable = false)
    private UUID requestId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private HoldStatus status;
    @Column(name = "held_at", nullable = false, updatable = false)
    private Instant heldAt;
    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;
    @Column(name = "closed_at")
    private Instant closedAt;
    @Column(nullable = false, length = 3, updatable = false)
    private String currency;
    @Column(name = "seat_count", nullable = false, updatable = false)
    private int seatCount;
    @Column(name = "total_minor", nullable = false, updatable = false)
    private long totalMinor;
    @ElementCollection
    @CollectionTable(name = "seat_hold_items", joinColumns = @JoinColumn(name = "hold_id"))
    private List<HoldSeatSnapshot> seats = new ArrayList<>();

    protected SeatHold() {
    }

    public SeatHold(UUID showId, UUID customerId, UUID requestId, Instant now,
                    Instant showStartsAt, String currency, List<ShowSeat> selected) {
        this.showId = Objects.requireNonNull(showId);
        this.customerId = Objects.requireNonNull(customerId);
        this.requestId = Objects.requireNonNull(requestId);
        Objects.requireNonNull(now);
        if (!showStartsAt.isAfter(now) || !"INR".equals(currency)) {
            throw new IllegalArgumentException("A future show and supported currency are required.");
        }
        HoldSelection.normalize(requestId, selected.stream().map(ShowSeat::getId).toList());
        if (selected.stream().anyMatch(seat -> !showId.equals(seat.getShowId()))) {
            throw new IllegalArgumentException("All seats must belong to the show.");
        }
        this.status = HoldStatus.ACTIVE;
        this.heldAt = now;
        Instant deadline = now.plus(Duration.ofMinutes(5));
        this.expiresAt = deadline.isBefore(showStartsAt) ? deadline : showStartsAt;
        this.currency = currency;
        this.seatCount = selected.size();
        this.totalMinor = selected.stream().mapToLong(ShowSeat::getPriceMinor).sum();
        this.seats = new ArrayList<>(selected.stream().map(HoldSeatSnapshot::new).toList());
    }

    public HoldStatus effectiveStatusAt(Instant now) {
        return status == HoldStatus.ACTIVE && !expiresAt.isAfter(now) ? HoldStatus.EXPIRED : status;
    }

    public void close(Instant now) {
        if (status != HoldStatus.ACTIVE) return;
        if (now.isBefore(heldAt)) throw new IllegalStateException("Database time moved backwards.");
        boolean expired = !expiresAt.isAfter(now);
        this.status = expired ? HoldStatus.EXPIRED : HoldStatus.RELEASED;
        this.closedAt = expired ? expiresAt : now;
    }

    public void convert(Instant confirmedAt) {
        if (status != HoldStatus.ACTIVE || confirmedAt.isBefore(heldAt)
                || !expiresAt.isAfter(confirmedAt)) {
            throw new IllegalStateException("Only a live active hold can be converted.");
        }
        this.status = HoldStatus.CONVERTED;
        this.closedAt = confirmedAt;
    }
    public UUID getShowId() { return showId; }
    public UUID getCustomerId() { return customerId; }
    public UUID getRequestId() { return requestId; }
    public HoldStatus getStatus() { return status; }
    public Instant getHeldAt() { return heldAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getClosedAt() { return closedAt; }
    public String getCurrency() { return currency; }
    public int getSeatCount() { return seatCount; }
    public long getTotalMinor() { return totalMinor; }
    public List<HoldSeatSnapshot> getSeats() { return List.copyOf(seats); }
}
