package com.ticketing.platform.catalog.api;

import com.ticketing.platform.catalog.domain.EventType;
import java.time.Instant;
import java.util.UUID;

public record DiscoveryShowResponse(UUID showId, Instant startsAt, Instant endsAt,
                                    EventSummary event, VenueSummary venue, ScreenSummary screen,
                                    String currency, Long minPriceMinor, Long maxPriceMinor,
                                    int availableSeats, int totalSeats, Availability availability) {

    public enum Availability {
        AVAILABLE, LIMITED, SOLD_OUT;

        // Demo policy: LIMITED means at most ten percent of the inventory remains.
        public static Availability of(int available, int total) {
            if (available <= 0) return SOLD_OUT;
            return available * 10L <= total ? LIMITED : AVAILABLE;
        }
    }

    public record EventSummary(UUID id, String title, EventType eventType,
                               String language, int durationMinutes) {}

    public record VenueSummary(UUID id, String name, String city, String timeZone) {}

    public record ScreenSummary(UUID id, String name) {}
}

