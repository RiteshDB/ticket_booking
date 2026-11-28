package com.ticketing.platform.catalog.domain;

import com.ticketing.platform.common.domain.BaseEntity;
import jakarta.persistence.*;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "events")
public class Event extends BaseEntity {
    @Column(nullable = false, length = 150, updatable = false)
    private String title;
    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 20, updatable = false)
    private EventType eventType;
    @Column(nullable = false, length = 2000, updatable = false)
    private String description;
    @Column(nullable = false, length = 40, updatable = false)
    private String language;
    @Column(name = "duration_minutes", nullable = false, updatable = false)
    private int durationMinutes;
    @Column(name = "owner_id", nullable = false, updatable = false)
    private UUID ownerId;

    protected Event() {}

    public Event(String title, EventType eventType, String description, String language,
                 int durationMinutes, UUID ownerId) {
        if (title == null || title.isBlank() || title.trim().length() > 150
                || language == null || language.isBlank() || language.trim().length() > 40
                || (description != null && description.length() > 2000)
                || eventType == null || durationMinutes < 1 || durationMinutes > 600) {
            throw new InvalidEventException();
        }
        this.title = title.trim();
        this.eventType = eventType;
        this.description = description == null ? "" : description.trim();
        this.language = language.trim();
        this.durationMinutes = durationMinutes;
        this.ownerId = Objects.requireNonNull(ownerId);
    }

    public String getTitle() { return title; }
    public EventType getEventType() { return eventType; }
    public String getDescription() { return description; }
    public String getLanguage() { return language; }
    public int getDurationMinutes() { return durationMinutes; }
    public UUID getOwnerId() { return ownerId; }
}
