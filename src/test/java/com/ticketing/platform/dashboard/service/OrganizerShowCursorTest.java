package com.ticketing.platform.dashboard.service;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class OrganizerShowCursorTest {
    private final OrganizerShowCursor cursors = new OrganizerShowCursor();
    private final UUID owner = UUID.randomUUID();
    private final OrganizerShowQuery query = OrganizerShowQuery.parse(owner, null, null, null);
    private final OrganizerShowCursor.Key key =
            new OrganizerShowCursor.Key(Instant.parse("2027-03-01T10:15:30.123456Z"), UUID.randomUUID());

    @Test
    void roundTripsForTheSameOwnerAndWindow() {
        String token = cursors.encode(query, key);
        assertThat(token).matches("[A-Za-z0-9_-]+");
        assertThat(cursors.decode(token, query)).isEqualTo(key);
        assertThat(cursors.decode(token, OrganizerShowQuery.parse(owner, null, null, "7"))).isEqualTo(key);
        assertThat(cursors.decode(null, query)).isNull();
    }

    @Test
    void rejectsAnotherOwnerOrWindow() {
        String token = cursors.encode(query, key);
        assertThatThrownBy(() -> cursors.decode(token, OrganizerShowQuery.parse(UUID.randomUUID(), null, null, null)))
                .isInstanceOf(InvalidDashboardQueryException.class);
        assertThatThrownBy(() -> cursors.decode(token, OrganizerShowQuery.parse(owner, "2027-01-01T00:00:00Z", null, null)))
                .isInstanceOf(InvalidDashboardQueryException.class);
    }

    @Test
    void rejectsMalformedAndNonCanonicalTokens() {
        String token = cursors.encode(query, key);
        for (String bad : new String[]{"", "!!", "a b", token + "A", token.substring(1), "x".repeat(300),
                raw("2|" + query.fingerprint() + "|" + key.startsAt() + "|" + key.showId()),
                raw("1|" + query.fingerprint() + "|2027-03-01|" + key.showId()),
                raw("1|" + query.fingerprint() + "|" + key.startsAt() + "|not-a-uuid"),
                raw("1|" + query.fingerprint() + "|1999-01-01T00:00:00Z|" + key.showId())}) {
            assertThatThrownBy(() -> cursors.decode(bad, query)).as(bad).isInstanceOf(InvalidDashboardQueryException.class);
        }
    }

    private static String raw(String payload) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }
}

