package com.ticketing.platform.catalog.service;

import com.ticketing.platform.catalog.domain.EventType;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Locale;

/** Validated, normalized public discovery filters. */
public record DiscoveryQuery(String city, EventType type, String language, String titleText,
                             Instant from, Instant to, int limit) {
    private static final Instant MIN_TIME = Instant.parse("2000-01-01T00:00:00Z");
    private static final Instant MAX_TIME = Instant.parse("2100-01-01T00:00:00Z");
    private static final Duration MAX_WINDOW = Duration.ofDays(366);

    public static DiscoveryQuery parse(String city, String type, String language, String q,
                                       String from, String to, String limit) {
        Instant start = time(from);
        Instant end = time(to);
        if (start != null && end != null
                && (!end.isAfter(start) || Duration.between(start, end).compareTo(MAX_WINDOW) > 0)) {
            throw new InvalidDiscoveryQueryException();
        }
        return new DiscoveryQuery(text(city, 1, 80), eventType(type), text(language, 1, 40),
                text(q, 2, 100), start, end, limit(limit));
    }

    /** Stable identity of the filters, used to reject a cursor reused with different filters. */
    public String fingerprint() {
        String canonical = String.join("\u001f",
                city == null ? "" : city.toLowerCase(Locale.ROOT),
                type == null ? "" : type.name(),
                language == null ? "" : language.toLowerCase(Locale.ROOT),
                titleText == null ? "" : titleText,
                from == null ? "" : from.toString(),
                to == null ? "" : to.toString());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 12);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String text(String value, int min, int max) {
        if (value == null) return null;
        String trimmed = value.trim();
        if (trimmed.length() < min || trimmed.length() > max
                || trimmed.chars().anyMatch(Character::isISOControl)) {
            throw new InvalidDiscoveryQueryException();
        }
        return trimmed;
    }

    private static EventType eventType(String value) {
        if (value == null) return null;
        try { return EventType.valueOf(value); }
        catch (IllegalArgumentException ex) { throw new InvalidDiscoveryQueryException(); }
    }

    private static Instant time(String value) {
        if (value == null) return null;
        if (!value.endsWith("Z")) throw new InvalidDiscoveryQueryException(); // UTC only
        try {
            Instant parsed = Instant.parse(value).truncatedTo(ChronoUnit.MICROS);
            if (parsed.isBefore(MIN_TIME) || !parsed.isBefore(MAX_TIME)) {
                throw new InvalidDiscoveryQueryException();
            }
            return parsed;
        } catch (java.time.format.DateTimeParseException ex) {
            throw new InvalidDiscoveryQueryException();
        }
    }

    private static int limit(String value) {
        if (value == null) return 20;
        if (!value.matches("([1-9]|[1-4][0-9]|50)")) throw new InvalidDiscoveryQueryException();
        return Integer.parseInt(value);
    }
}

