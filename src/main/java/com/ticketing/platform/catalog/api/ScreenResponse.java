package com.ticketing.platform.catalog.api;

import com.ticketing.platform.catalog.domain.Screen;
import java.time.Instant;
import java.util.UUID;

public record ScreenResponse(UUID id, UUID venueId, String name, int rows,
                             int seatsPerRow, int capacity, Instant createdAt) {
    public static ScreenResponse from(Screen screen) {
        return new ScreenResponse(screen.getId(), screen.getVenueId(), screen.getName(),
                screen.getRowCount(), screen.getSeatsPerRow(), screen.getCapacity(),
                screen.getCreatedAt());
    }
}

