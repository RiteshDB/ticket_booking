package com.ticketing.platform.catalog.domain;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class ScheduleRulesTest {
    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private static final OffsetDateTime START = OffsetDateTime.parse("2030-01-02T18:00:00+05:30");

    @Test
    void convertsOffsetAndDerivesRuntimeAndTurnaround() {
        var window = ScheduleRules.window(START, 120, 15, NOW);
        assertThat(window.startsAt()).isEqualTo(Instant.parse("2030-01-02T12:30:00Z"));
        assertThat(window.endsAt()).isEqualTo(Instant.parse("2030-01-02T14:30:00Z"));
        assertThat(window.blockedUntil()).isEqualTo(Instant.parse("2030-01-02T14:45:00Z"));
    }

    @Test
    void equivalentOffsetsProduceIdenticalWindows() {
        assertThat(ScheduleRules.window(START, 120, 0, NOW)).isEqualTo(
                ScheduleRules.window(START.withOffsetSameInstant(ZoneOffset.UTC), 120, 0, NOW));
    }

    @Test
    void rejectsNowPastAndBeyondHorizonButAcceptsHorizonBoundary() {
        for (Instant start : new Instant[]{NOW, NOW.minusSeconds(1),
                NOW.plusSeconds(365L * 86400 + 1)}) {
            assertThatThrownBy(() -> ScheduleRules.window(start.atOffset(ZoneOffset.UTC), 1, 0, NOW))
                    .isInstanceOf(InvalidScheduleException.class);
        }
        assertThat(ScheduleRules.window(NOW.plusSeconds(365L * 86400).atOffset(ZoneOffset.UTC),
                1, 0, NOW).startsAt()).isEqualTo(NOW.plusSeconds(365L * 86400));
    }

    @Test
    void rejectsSubsecondStartsAndInvalidDurationOrBuffer() {
        assertThatThrownBy(() -> ScheduleRules.window(START.withNano(1), 120, 0, NOW))
                .isInstanceOf(InvalidScheduleException.class);
        for (int[] values : new int[][]{{0, 0}, {601, 0}, {120, -1}, {120, 121}}) {
            assertThatThrownBy(() -> ScheduleRules.window(START, values[0], values[1], NOW))
                    .isInstanceOf(InvalidScheduleException.class);
        }
    }

    @Test
    void validatesPositiveListingWindowOfAtMost31Days() {
        assertThatCode(() -> ScheduleRules.validateQueryWindow(START, START.plusDays(31)))
                .doesNotThrowAnyException();
        for (OffsetDateTime end : new OffsetDateTime[]{
                START, START.minusSeconds(1), START.plusDays(31).plusSeconds(1)}) {
            assertThatThrownBy(() -> ScheduleRules.validateQueryWindow(START, end))
                    .isInstanceOf(InvalidScheduleException.class);
        }
        assertThatThrownBy(() -> ScheduleRules.validateQueryWindow(START.withYear(10000),
                START.withYear(10000).plusDays(1))).isInstanceOf(InvalidScheduleException.class);
    }

    @Test
    void eventNormalizesMetadataAndDefaultsDescription() {
        var event = new Event(" Demo ", EventType.MOVIE, null, " English ", 120, UUID.randomUUID());
        assertThat(event.getTitle()).isEqualTo("Demo");
        assertThat(event.getLanguage()).isEqualTo("English");
        assertThat(event.getDescription()).isEmpty();
    }

    @Test
    void eventRejectsInvalidMetadataOutsideHttp() {
        assertThatThrownBy(() -> new Event(" ", EventType.MOVIE, "", "English", 120, UUID.randomUUID()))
                .isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> new Event("Demo", null, "", "English", 120, UUID.randomUUID()))
                .isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> new Event("Demo", EventType.MOVIE, "", "English", 601, UUID.randomUUID()))
                .isInstanceOf(InvalidEventException.class);
    }

    @Test
    void showRejectsInvalidStoredWindow() {
        var window = new ScheduleRules.Window(NOW, NOW.plusSeconds(120), NOW.plusSeconds(121));
        assertThatThrownBy(() -> new Show(UUID.randomUUID(), UUID.randomUUID(), window, 0))
                .isInstanceOf(InvalidScheduleException.class);
    }
}

