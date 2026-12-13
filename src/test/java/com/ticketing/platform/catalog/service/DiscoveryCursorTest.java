package com.ticketing.platform.catalog.service;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class DiscoveryCursorTest {
    private final DiscoveryCursor cursors = new DiscoveryCursor();
    private final DiscoveryQuery query = DiscoveryQuery.parse("Pune", null, null, null, null, null, null);
    private final DiscoveryCursor.Key key = new DiscoveryCursor.Key(Instant.parse("2027-03-01T10:15:30.123456Z"), UUID.randomUUID());

    @Test
    void roundTripsForTheSameFilters() {
        String token = cursors.encode(query, key);
        assertThat(token).matches("[A-Za-z0-9_-]+").doesNotContain("=");
        assertThat(cursors.decode(token, query)).isEqualTo(key);
        var sameFiltersOtherLimit = DiscoveryQuery.parse("pune", null, null, null, null, null, "7");
        assertThat(cursors.decode(token, sameFiltersOtherLimit)).isEqualTo(key);
    }

    @Test
    void absentCursorMeansFirstPage() {
        assertThat(cursors.decode(null, query)).isNull();
    }

    @Test
    void rejectsCursorFromDifferentFilters() {
        String token = cursors.encode(query, key);
        var other = DiscoveryQuery.parse("Delhi", null, null, null, null, null, null);
        assertThatThrownBy(() -> cursors.decode(token, other)).isInstanceOf(InvalidDiscoveryQueryException.class);
    }

    @Test
    void rejectsMalformedAndNonCanonicalTokens() {
        String token = cursors.encode(query, key);
        for (String bad : new String[]{"", "!!", "a b", token + "A", token.substring(1), "x".repeat(300),
                raw("2|" + query.fingerprint() + "|" + key.startsAt() + "|" + key.showId()),
                raw("1|" + query.fingerprint() + "|2027-03-01|" + key.showId()),
                raw("1|" + query.fingerprint() + "|" + key.startsAt() + "|not-a-uuid"),
                raw("1|" + query.fingerprint() + "|1999-01-01T00:00:00Z|" + key.showId()),
                raw("1|" + query.fingerprint() + "|" + key.startsAt() + "|" + key.showId() + "|extra")}) {
            assertThatThrownBy(() -> cursors.decode(bad, query)).as(bad).isInstanceOf(InvalidDiscoveryQueryException.class);
        }
    }

    private static String raw(String payload) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }
}
