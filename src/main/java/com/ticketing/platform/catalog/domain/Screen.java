package com.ticketing.platform.catalog.domain;

import com.ticketing.platform.common.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "screens")
public class Screen extends BaseEntity {
    @Column(name = "venue_id", nullable = false, updatable = false)
    private UUID venueId;
    @Column(nullable = false, length = 80, updatable = false)
    private String name;
    @Column(name = "row_count", nullable = false, updatable = false)
    private int rowCount;
    @Column(name = "seats_per_row", nullable = false, updatable = false)
    private int seatsPerRow;

    protected Screen() {}

    public Screen(UUID venueId, String name, int rowCount, int seatsPerRow) {
        if (name == null || name.isBlank() || name.trim().length() > 80) {
            throw new InvalidLayoutException();
        }
        // Also protects callers that do not come through Bean Validation.
        SeatLayout.validateDimensions(rowCount, seatsPerRow);
        this.venueId = Objects.requireNonNull(venueId);
        this.name = name.trim();
        this.rowCount = rowCount;
        this.seatsPerRow = seatsPerRow;
    }

    public UUID getVenueId() { return venueId; }
    public String getName() { return name; }
    public int getRowCount() { return rowCount; }
    public int getSeatsPerRow() { return seatsPerRow; }
    public int getCapacity() { return rowCount * seatsPerRow; }
}

