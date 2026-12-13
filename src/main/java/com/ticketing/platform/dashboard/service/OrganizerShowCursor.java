package com.ticketing.platform.dashboard.service;

import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.UUID;

@Component
public class OrganizerShowCursor {
    private static final Instant EARLIEST = Instant.parse("2000-01-01T00:00:00Z");
    private static final Instant LATEST = Instant.parse("2100-01-01T00:00:00Z");

    // Unsigned navigation data. Ownership is enforced by SQL on every page, never by the cursor.
    public String encode(OrganizerShowQuery query, Key key) {
        String payload = String.join("|", "1", query.fingerprint(),
                key.startsAt().toString(), key.showId().toString());
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    public Key decode(String token, OrganizerShowQuery query) {
        if (token == null) return null;
        if (token.isEmpty() || token.length() > 256 || !token.matches("[A-Za-z0-9_-]+")) {
            throw new InvalidDashboardQueryException();
        }
        try {
            byte[] bytes = Base64.getUrlDecoder().decode(token);
            if (!Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).equals(token)) {
                throw new IllegalArgumentException();
            }
            String[] fields = new String(bytes, StandardCharsets.UTF_8).split("\\|", -1);
            if (fields.length != 4 || !fields[0].equals("1") || !fields[1].equals(query.fingerprint())) {
                throw new IllegalArgumentException();
            }
            Instant at = Instant.parse(fields[2]);
            UUID id = UUID.fromString(fields[3]);
            if (!at.toString().equals(fields[2]) || !id.toString().equals(fields[3])
                    || !at.truncatedTo(ChronoUnit.MICROS).equals(at)
                    || at.isBefore(EARLIEST) || !at.isBefore(LATEST)) {
                throw new IllegalArgumentException();
            }
            return new Key(at, id);
        } catch (RuntimeException ex) {
            throw new InvalidDashboardQueryException();
        }
    }

    public record Key(Instant startsAt, UUID showId) {}
}

