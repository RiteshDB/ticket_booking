package com.ticketing.platform.catalog.api;

import com.ticketing.platform.catalog.domain.Event;
import com.ticketing.platform.catalog.domain.EventType;
import java.time.Instant;
import java.util.UUID;

public record EventResponse(UUID id, String title, EventType eventType, String description,
                            String language, int durationMinutes, Instant createdAt) {
    public static EventResponse from(Event event) {
        return new EventResponse(event.getId(), event.getTitle(), event.getEventType(),
                event.getDescription(), event.getLanguage(), event.getDurationMinutes(),
                event.getCreatedAt());
    }
}

