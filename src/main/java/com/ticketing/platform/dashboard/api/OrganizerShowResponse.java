package com.ticketing.platform.dashboard.api;

import com.ticketing.platform.catalog.domain.EventType;
import java.time.Instant;
import java.util.UUID;

public record OrganizerShowResponse(UUID showId, Instant startsAt, Instant endsAt,
                                    EventSummary event, VenueSummary venue, ScreenSummary screen,
                                    boolean inventoryInitialized, String currency, int totalSeats,
                                    int bookedSeats, int heldSeats, int availableSeats, long bookedValueMinor) {

    public record EventSummary(UUID id, String title, EventType eventType) {}

    public record VenueSummary(UUID id, String name, String city) {}

    public record ScreenSummary(UUID id, String name) {}
}

