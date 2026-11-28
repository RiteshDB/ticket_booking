package com.ticketing.platform.catalog.domain;

import com.ticketing.platform.common.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "shows")
public class Show extends BaseEntity {
    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;
    @Column(name = "screen_id", nullable = false, updatable = false)
    private UUID screenId;
    @Column(name = "starts_at", nullable = false, updatable = false)
    private Instant startsAt;
    @Column(name = "ends_at", nullable = false, updatable = false)
    private Instant endsAt;
    @Column(name = "blocked_until", nullable = false, updatable = false)
    private Instant blockedUntil;
    @Column(name = "turnaround_minutes", nullable = false, updatable = false)
    private int turnaroundMinutes;

    protected Show() {}

    public Show(UUID eventId, UUID screenId, ScheduleRules.Window window, int turnaroundMinutes) {
        this.eventId = Objects.requireNonNull(eventId);
        this.screenId = Objects.requireNonNull(screenId);
        this.startsAt = Objects.requireNonNull(window.startsAt());
        this.endsAt = Objects.requireNonNull(window.endsAt());
        this.blockedUntil = Objects.requireNonNull(window.blockedUntil());
        if (!endsAt.isAfter(startsAt) || turnaroundMinutes < 0 || turnaroundMinutes > 120
                || !blockedUntil.equals(endsAt.plusSeconds(turnaroundMinutes * 60L))) {
            throw new InvalidScheduleException();
        }
        this.turnaroundMinutes = turnaroundMinutes;
    }

    public UUID getEventId() { return eventId; }
    public UUID getScreenId() { return screenId; }
    public Instant getStartsAt() { return startsAt; }
    public Instant getEndsAt() { return endsAt; }
    public Instant getBlockedUntil() { return blockedUntil; }
    public int getTurnaroundMinutes() { return turnaroundMinutes; }
}

