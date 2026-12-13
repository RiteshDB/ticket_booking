package com.ticketing.platform.catalog.service;

import com.ticketing.platform.catalog.api.DiscoveryShowResponse.Availability;
import com.ticketing.platform.catalog.domain.EventType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.Instant;
import static org.assertj.core.api.Assertions.*;

class DiscoveryQueryTest {
    private static DiscoveryQuery parse(String city, String type, String language, String q,
                                        String from, String to, String limit) {
        return DiscoveryQuery.parse(city, type, language, q, from, to, limit);
    }

    @Test
    void absentFiltersUseDefaults() {
        var query = parse(null, null, null, null, null, null, null);
        assertThat(query.limit()).isEqualTo(20);
        assertThat(query.city()).isNull();
        assertThat(query.type()).isNull();
    }

    @Test
    void validFiltersAreTrimmedAndParsed() {
        var query = parse(" Bengaluru ", "MOVIE", "Hindi", " Dune ", "2027-01-01T10:00:00Z",
                "2027-01-02T10:00:00Z", "50");
        assertThat(query.city()).isEqualTo("Bengaluru");
        assertThat(query.type()).isEqualTo(EventType.MOVIE);
        assertThat(query.titleText()).isEqualTo("Dune");
        assertThat(query.from()).isEqualTo(Instant.parse("2027-01-01T10:00:00Z"));
        assertThat(query.limit()).isEqualTo(50);
    }

    @Test
    void timesAreTruncatedToDatabasePrecision() {
        var query = parse(null, null, null, null, "2027-01-01T10:00:00.123456789Z", null, null);
        assertThat(query.from()).isEqualTo(Instant.parse("2027-01-01T10:00:00.123456Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "51", "01", "-1", "abc", "", " 5", "5 ", "1.0"})
    void invalidLimitIsRejected(String limit) {
        assertThatThrownBy(() -> parse(null, null, null, null, null, null, limit))
                .isInstanceOf(InvalidDiscoveryQueryException.class);
    }

    @Test
    void invalidFiltersAreRejected() {
        assertThatThrownBy(() -> parse("", null, null, null, null, null, null)).isInstanceOf(InvalidDiscoveryQueryException.class);
        assertThatThrownBy(() -> parse("   ", null, null, null, null, null, null)).isInstanceOf(InvalidDiscoveryQueryException.class);
        assertThatThrownBy(() -> parse("x".repeat(81), null, null, null, null, null, null)).isInstanceOf(InvalidDiscoveryQueryException.class);
        assertThatThrownBy(() -> parse(null, "movie", null, null, null, null, null)).isInstanceOf(InvalidDiscoveryQueryException.class);
        assertThatThrownBy(() -> parse(null, "SPORTS", null, null, null, null, null)).isInstanceOf(InvalidDiscoveryQueryException.class);
        assertThatThrownBy(() -> parse(null, null, "x".repeat(41), null, null, null, null)).isInstanceOf(InvalidDiscoveryQueryException.class);
        assertThatThrownBy(() -> parse(null, null, null, "a", null, null, null)).isInstanceOf(InvalidDiscoveryQueryException.class);
        assertThatThrownBy(() -> parse("Pu\u0007ne", null, null, null, null, null, null)).isInstanceOf(InvalidDiscoveryQueryException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"tomorrow", "2027-01-01", "2027-01-01T10:00:00", "2027-01-01T10:00:00+05:30", "2027-01-01T10:00:00+00:00", "1999-12-31T23:59:59Z", "2100-01-01T00:00:00Z", ""})
    void invalidTimesAreRejected(String from) {
        assertThatThrownBy(() -> parse(null, null, null, null, from, null, null))
                .isInstanceOf(InvalidDiscoveryQueryException.class);
    }

    @Test
    void windowMustBePositiveAndAtMostOneYearAndAHalfOpenRange() {
        assertThatThrownBy(() -> parse(null, null, null, null, "2027-01-02T00:00:00Z", "2027-01-02T00:00:00Z", null))
                .isInstanceOf(InvalidDiscoveryQueryException.class);
        assertThatThrownBy(() -> parse(null, null, null, null, "2027-01-02T00:00:00Z", "2027-01-01T00:00:00Z", null))
                .isInstanceOf(InvalidDiscoveryQueryException.class);
        assertThat(parse(null, null, null, null, "2027-01-01T00:00:00Z", "2028-01-02T00:00:00Z", null).to()).isNotNull();
        assertThatThrownBy(() -> parse(null, null, null, null, "2027-01-01T00:00:00Z", "2028-01-02T00:00:00.000001Z", null))
                .isInstanceOf(InvalidDiscoveryQueryException.class);
    }

    @Test
    void fingerprintIgnoresCaseAndLimitButNotRealFilters() {
        var a = parse("Pune", "MOVIE", "Hindi", "Dune", null, null, "5");
        var b = parse("pune", "MOVIE", "hindi", "Dune", null, null, "30");
        var c = parse("Pune", "MOVIE", "Hindi", "Dunes", null, null, "5");
        assertThat(a.fingerprint()).isEqualTo(b.fingerprint()).isNotEqualTo(c.fingerprint());
    }

    @Test
    void availabilityBands() {
        assertThat(Availability.of(0, 100)).isEqualTo(Availability.SOLD_OUT);
        assertThat(Availability.of(1, 100)).isEqualTo(Availability.LIMITED);
        assertThat(Availability.of(10, 100)).isEqualTo(Availability.LIMITED);
        assertThat(Availability.of(11, 100)).isEqualTo(Availability.AVAILABLE);
    }
}

