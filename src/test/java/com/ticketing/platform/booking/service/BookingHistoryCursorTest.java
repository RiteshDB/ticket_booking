package com.ticketing.platform.booking.service;

import com.ticketing.platform.booking.domain.BookingStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class BookingHistoryCursorTest {
    private final BookingHistoryCursor codec = new BookingHistoryCursor();
    private final UUID customer = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private final UUID booking = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private final Instant at = Instant.parse("2026-01-02T03:04:05.123456Z");

    @Test
    void roundTripsCanonicalDatabaseKeyAndScope() {
        var key = new BookingHistoryCursor.Key(at, booking);
        String token = codec.encode(customer, BookingStatus.CANCELLED, key);
        assertThat(token).matches("[A-Za-z0-9_-]+");
        assertThat(codec.decode(token, customer, BookingStatus.CANCELLED)).isEqualTo(key);
        assertThat(codec.decode(null, customer, null)).isNull();
    }

    @Test
    void bindsFilterAndCustomerButAllowsDifferentPageSizesOutsideTheToken() {
        String token = codec.encode(customer, null, new BookingHistoryCursor.Key(at, booking));
        assertThatThrownBy(() -> codec.decode(token, UUID.randomUUID(), null))
                .isInstanceOf(InvalidBookingHistoryQueryException.class);
        assertThatThrownBy(() -> codec.decode(token, customer, BookingStatus.CONFIRMED))
                .isInstanceOf(InvalidBookingHistoryQueryException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "abc=", "a", "***", "abc/def", "abc+def"})
    void rejectsMalformedTransport(String token) {
        assertThatThrownBy(() -> codec.decode(token, customer, null))
                .isInstanceOf(InvalidBookingHistoryQueryException.class);
    }

    @Test
    void rejectsOversizedInputBeforeDecoding() {
        assertThatThrownBy(() -> codec.decode("a".repeat(513), customer, null))
                .isInstanceOf(InvalidBookingHistoryQueryException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "2|11111111-1111-4111-8111-111111111111|ALL|2026-01-02T03:04:05.123456Z|aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
            "1|11111111-1111-4111-8111-111111111111|ALL|not-a-date|aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
            "1|11111111-1111-4111-8111-111111111111|ALL|2026-01-02T03:04:05.123456789Z|aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
            "1|11111111-1111-4111-8111-111111111111|ALL|2026-01-02T03:04:05.123456Z|AAAAAAAA-AAAA-4AAA-8AAA-AAAAAAAAAAAA",
            "1|11111111-1111-4111-8111-111111111111|ALL|2026-01-02T03:04:05.123456Z|a-a-a-a-a",
            "1|11111111-1111-4111-8111-111111111111|ALL|2026-01-02T03:04:05.123456Z",
            "1|11111111-1111-4111-8111-111111111111|ALL|2026-01-02T03:04:05.123456Z|aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa|extra"
    })
    void rejectsInvalidPayload(String payload) {
        String token = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> codec.decode(token, customer, null))
                .isInstanceOf(InvalidBookingHistoryQueryException.class);
    }

    @Test
    void rejectsUnsupportedYearsBeforeJdbcConversion() {
        for (String date : new String[] {"0000-12-31T23:59:59Z", "+10000-01-01T00:00:00Z",
                "+1000000000-12-31T23:59:59.999999Z"}) {
            String payload = "1|" + customer + "|ALL|" + date + "|" + booking;
            String token = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
            assertThatThrownBy(() -> codec.decode(token, customer, null))
                    .isInstanceOf(InvalidBookingHistoryQueryException.class);
        }
    }

    @Test
    void navigationKeyDoesNotHaveToIdentifyAnExistingBooking() {
        var invented = new BookingHistoryCursor.Key(at.minusSeconds(1), UUID.randomUUID());
        String token = codec.encode(customer, null, invented);
        assertThat(codec.decode(token, customer, null)).isEqualTo(invented);
        // The token is deliberately unsigned; SQL ownership, not obscurity, is the security boundary.
    }
}
