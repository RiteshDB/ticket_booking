package com.ticketing.platform.catalog.domain;

import com.ticketing.platform.common.domain.BaseEntity;
import jakarta.persistence.*;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "seats")
public class Seat extends BaseEntity {
    @Column(name = "screen_id", nullable = false, updatable = false)
    private UUID screenId;
    @Column(name = "row_label", nullable = false, length = 1, updatable = false)
    private String rowLabel;
    @Column(name = "seat_number", nullable = false, updatable = false)
    private int seatNumber;
    @Enumerated(EnumType.STRING)
    @Column(name = "seat_type", nullable = false, length = 20, updatable = false)
    private SeatType seatType;

    protected Seat() {}

    public Seat(UUID screenId, String rowLabel, int seatNumber, SeatType seatType) {
        if (rowLabel == null || !rowLabel.matches("[A-Z]")
                || seatNumber < 1 || seatNumber > 40 || seatType == null) {
            throw new InvalidLayoutException();
        }
        this.screenId = Objects.requireNonNull(screenId);
        this.rowLabel = rowLabel;
        this.seatNumber = seatNumber;
        this.seatType = seatType;
    }

    public UUID getScreenId() { return screenId; }
    public String getRowLabel() { return rowLabel; }
    public int getSeatNumber() { return seatNumber; }
    public SeatType getSeatType() { return seatType; }
}
