package com.ticketing.platform.catalog.api;

import com.ticketing.platform.catalog.domain.Venue;
import java.time.Instant;
import java.util.UUID;

public record VenueResponse(
        UUID id, String name, String city, String address, String timeZone, Instant createdAt
) {
    public static VenueResponse from(Venue venue) {
        return new VenueResponse(venue.getId(), venue.getName(), venue.getCity(),
                venue.getAddress(), venue.getTimeZone(), venue.getCreatedAt());
    }
}
