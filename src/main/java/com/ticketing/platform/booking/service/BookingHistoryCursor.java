package com.ticketing.platform.booking.service;

import com.ticketing.platform.booking.domain.BookingStatus;
import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.UUID;

@Component
public class BookingHistoryCursor {
    private static final Instant EARLIEST = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant LATEST = Instant.parse("9999-12-31T23:59:59.999999Z");
    // Navigation data, not a credential: ownership is always enforced separately in SQL.
    public String encode(UUID customerId, BookingStatus status, Key key) {
        String payload = String.join("|", "1", customerId.toString(), filter(status),
                key.confirmedAt().toString(), key.bookingId().toString());
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    public Key decode(String token, UUID customerId, BookingStatus status) {
        if (token == null) return null;
        if (token.isEmpty() || token.length() > 512 || !token.matches("[A-Za-z0-9_-]+")) {
            throw new InvalidBookingHistoryQueryException();
        }
        try {
            byte[] bytes = Base64.getUrlDecoder().decode(token);
            if (!Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).equals(token)) {
                throw new IllegalArgumentException();
            }
            String[] fields = new String(bytes, StandardCharsets.UTF_8).split("\\|", -1);
            if (fields.length != 5 || !fields[0].equals("1")
                    || !fields[1].equals(customerId.toString()) || !fields[2].equals(filter(status))) {
                throw new IllegalArgumentException();
            }
            Instant at = Instant.parse(fields[3]);
            UUID id = UUID.fromString(fields[4]);
            if (!at.toString().equals(fields[3]) || !id.toString().equals(fields[4])
                    || !at.truncatedTo(ChronoUnit.MICROS).equals(at)
                    || at.isBefore(EARLIEST) || at.isAfter(LATEST)) {
                throw new IllegalArgumentException();
            }
            return new Key(at, id);
        } catch (RuntimeException ex) {
            throw new InvalidBookingHistoryQueryException();
        }
    }

    private static String filter(BookingStatus status) {
        return status == null ? "ALL" : status.name();
    }

    public record Key(Instant confirmedAt, UUID bookingId) {}
}

