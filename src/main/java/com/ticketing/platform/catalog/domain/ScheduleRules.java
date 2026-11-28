package com.ticketing.platform.catalog.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;

public final class ScheduleRules {
    private ScheduleRules() {}

    public static Window window(OffsetDateTime startsAt, int durationMinutes,
                                int turnaroundMinutes, Instant now) {
        if (startsAt == null || startsAt.getNano() != 0 || durationMinutes < 1
                || durationMinutes > 600 || turnaroundMinutes < 0 || turnaroundMinutes > 120) {
            throw new InvalidScheduleException();
        }
        Instant start = startsAt.toInstant();
        if (!start.isAfter(now) || start.isAfter(now.plus(365, ChronoUnit.DAYS))) {
            throw new InvalidScheduleException();
        }
        Instant end = start.plus(durationMinutes, ChronoUnit.MINUTES);
        return new Window(start, end, end.plus(turnaroundMinutes, ChronoUnit.MINUTES));
    }

    public static void validateQueryWindow(OffsetDateTime from, OffsetDateTime to) {
        if (from == null || to == null || from.getYear() < 1 || from.getYear() > 9999
                || to.getYear() < 1 || to.getYear() > 9999
                || !from.toInstant().isBefore(to.toInstant())
                || Duration.between(from.toInstant(), to.toInstant()).compareTo(Duration.ofDays(31)) > 0) {
            throw new InvalidScheduleException();
        }
    }

    public record Window(Instant startsAt, Instant endsAt, Instant blockedUntil) {}
}

