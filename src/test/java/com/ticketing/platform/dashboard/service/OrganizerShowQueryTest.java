package com.ticketing.platform.dashboard.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.Instant;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class OrganizerShowQueryTest {
    private final UUID owner = UUID.randomUUID();

    @Test
    void absentFiltersUseDefaults() {
        var query = OrganizerShowQuery.parse(owner, null, null, null);
        assertThat(query.limit()).isEqualTo(20);
        assertThat(query.from()).isNull();
        assertThat(query.to()).isNull();
    }

    @Test
    void validWindowIsParsedAndTruncatedToMicroseconds() {
        var query = OrganizerShowQuery.parse(owner, "2027-01-01T10:00:00.123456789Z", "2027-01-02T10:00:00Z", "50");
        assertThat(query.from()).isEqualTo(Instant.parse("2027-01-01T10:00:00.123456Z"));
        assertThat(query.limit()).isEqualTo(50);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "51", "01", "-1", "abc", "", " 5", "1.0"})
    void invalidLimitIsRejected(String limit) {
        assertThatThrownBy(() -> OrganizerShowQuery.parse(owner, null, null, limit))
                .isInstanceOf(InvalidDashboardQueryException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"tomorrow", "2027-01-01", "2027-01-01T10:00:00", "2027-01-01T10:00:00+05:30",
            "1999-12-31T23:59:59Z", "2100-01-01T00:00:00Z", ""})
    void invalidTimesAreRejected(String from) {
        assertThatThrownBy(() -> OrganizerShowQuery.parse(owner, from, null, null))
                .isInstanceOf(InvalidDashboardQueryException.class);
    }

    @Test
    void windowMustBePositiveAndAtMostOneYearAndADay() {
        assertThatThrownBy(() -> OrganizerShowQuery.parse(owner, "2027-01-02T00:00:00Z", "2027-01-02T00:00:00Z", null))
                .isInstanceOf(InvalidDashboardQueryException.class);
        assertThatThrownBy(() -> OrganizerShowQuery.parse(owner, "2027-01-02T00:00:00Z", "2027-01-01T00:00:00Z", null))
                .isInstanceOf(InvalidDashboardQueryException.class);
        assertThat(OrganizerShowQuery.parse(owner, "2027-01-01T00:00:00Z", "2028-01-02T00:00:00Z", null).to()).isNotNull();
        assertThatThrownBy(() -> OrganizerShowQuery.parse(owner, "2027-01-01T00:00:00Z", "2028-01-02T00:00:00.000001Z", null))
                .isInstanceOf(InvalidDashboardQueryException.class);
    }

    @Test
    void fingerprintDependsOnOwnerAndWindowButNotLimit() {
        var a = OrganizerShowQuery.parse(owner, "2027-01-01T00:00:00Z", null, "5");
        var sameWithOtherLimit = OrganizerShowQuery.parse(owner, "2027-01-01T00:00:00Z", null, "30");
        var otherOwner = OrganizerShowQuery.parse(UUID.randomUUID(), "2027-01-01T00:00:00Z", null, "5");
        var otherWindow = OrganizerShowQuery.parse(owner, "2027-01-02T00:00:00Z", null, "5");
        assertThat(a.fingerprint()).isEqualTo(sameWithOtherLimit.fingerprint())
                .isNotEqualTo(otherOwner.fingerprint()).isNotEqualTo(otherWindow.fingerprint());
    }
}

