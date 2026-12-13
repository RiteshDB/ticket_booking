package com.ticketing.platform.dashboard.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.UUID;

/** Validated filters for the organizer's own show list. */
public record OrganizerShowQuery(UUID ownerId, Instant from, Instant to, int limit) {
    private static final Instant MIN_TIME = Instant.parse("2000-01-01T00:00:00Z");
    private static final Instant MAX_TIME = Instant.parse("2100-01-01T00:00:00Z");
    private static final Duration MAX_WINDOW = Duration.ofDays(366);

    public static OrganizerShowQuery parse(UUID ownerId, String from, String to, String limit) {
        Instant start = time(from);
        Instant end = time(to);
        if (start != null && end != null
                && (!end.isAfter(start) || Duration.between(start, end).compareTo(MAX_WINDOW) > 0)) {
            throw new InvalidDashboardQueryException();
        }
        return new OrganizerShowQuery(ownerId, start, end, limit(limit));
    }

    /** Binds a cursor to this owner and window so it cannot be replayed under other filters. */
    public String fingerprint() {
        String canonical = String.join("\u001f", ownerId.toString(),
                from == null ? "" : from.toString(), to == null ? "" : to.toString());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 12);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static Instant time(String value) {
        if (value == null) return null;
        if (!value.endsWith("Z")) throw new InvalidDashboardQueryException(); // UTC only
        try {
            Instant parsed = Instant.parse(value).truncatedTo(ChronoUnit.MICROS);
            if (parsed.isBefore(MIN_TIME) || !parsed.isBefore(MAX_TIME)) {
                throw new InvalidDashboardQueryException();
            }
            return parsed;
        } catch (DateTimeParseException ex) {
            throw new InvalidDashboardQueryException();
        }
    }

    private static int limit(String value) {
        if (value == null) return 20;
        if (!value.matches("([1-9]|[1-4][0-9]|50)")) throw new InvalidDashboardQueryException();
        return Integer.parseInt(value);
    }
}

