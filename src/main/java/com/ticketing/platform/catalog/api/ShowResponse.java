package com.ticketing.platform.catalog.api;

import com.ticketing.platform.catalog.domain.Show;
import com.ticketing.platform.catalog.domain.Venue;
import java.time.Instant;
import java.util.UUID;

public record ShowResponse(UUID id, UUID venueId, UUID screenId, UUID eventId,
                           Instant startsAt, Instant endsAt, Instant blockedUntil,
                           int turnaroundMinutes, String venueTimeZone, Instant createdAt) {
    public static ShowResponse from(Show show, Venue venue) {
        return new ShowResponse(show.getId(), venue.getId(), show.getScreenId(), show.getEventId(),
                show.getStartsAt(), show.getEndsAt(), show.getBlockedUntil(),
                show.getTurnaroundMinutes(), venue.getTimeZone(), show.getCreatedAt());
    }
}
