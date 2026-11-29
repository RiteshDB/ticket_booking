package com.ticketing.platform.booking.domain;

import com.ticketing.platform.catalog.domain.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class HoldModelTest {
    private final Instant now = Instant.parse("2030-01-01T00:00:00Z");

    @Test
    void selectionRejectsDuplicatesNullsEmptyAndTooMany() {
        UUID id = UUID.randomUUID(), key = UUID.randomUUID();
        for (List<UUID> ids : List.of(List.<UUID>of(), List.of(id, id),
                Arrays.asList(id, null), java.util.Collections.nCopies(11, id))) {
            assertThatThrownBy(() -> HoldSelection.normalize(key, ids))
                    .isInstanceOf(InvalidHoldRequestException.class);
        }
        assertThatThrownBy(() -> HoldSelection.normalize(null, List.of(id)))
                .isInstanceOf(InvalidHoldRequestException.class);
        assertThatThrownBy(() -> HoldSelection.normalize(key, null))
                .isInstanceOf(InvalidHoldRequestException.class);
    }

    @Test
    void selectionIsOrderIndependentWithoutMutatingTheInput() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), key = UUID.randomUUID();
        assertThat(HoldSelection.normalize(key, List.of(a, b)))
                .isEqualTo(HoldSelection.normalize(key, List.of(b, a)));
    }

    @Test
    void headerSnapshotsServerPriceAndCapsDurationAtFiveMinutes() {
        var seat = seat();
        var hold = hold(seat, now.plusSeconds(3600));
        assertThat(hold.getExpiresAt()).isEqualTo(now.plusSeconds(300));
        assertThat(hold.getTotalMinor()).isEqualTo(25000);
        assertThat(hold.getSeats().getFirst().getShowSeatId()).isEqualTo(seat.getId());
    }

    @Test
    void deadlineIsAlsoCappedAtShowStart() {
        assertThat(hold(seat(), now.plusSeconds(30)).getExpiresAt()).isEqualTo(now.plusSeconds(30));
    }

    @Test
    void exactDeadlineIsExpiredWithoutMutatingTheStoredHeader() {
        var hold = hold(seat(), now.plusSeconds(3600));
        assertThat(hold.effectiveStatusAt(now.plusSeconds(300).minusNanos(1))).isEqualTo(HoldStatus.ACTIVE);
        assertThat(hold.effectiveStatusAt(now.plusSeconds(300))).isEqualTo(HoldStatus.EXPIRED);
        assertThat(hold.getStatus()).isEqualTo(HoldStatus.ACTIVE);
        hold.close(now.plusSeconds(301));
        assertThat(hold.getStatus()).isEqualTo(HoldStatus.EXPIRED);
        assertThat(hold.getClosedAt()).isEqualTo(hold.getExpiresAt());
    }

    @Test
    void releaseIsTerminalAndNeverResurrectsAsExpired() {
        var hold = hold(seat(), now.plusSeconds(3600));
        hold.close(now.plusSeconds(10));
        hold.close(now.plusSeconds(400));
        assertThat(hold.effectiveStatusAt(now.plusSeconds(400))).isEqualTo(HoldStatus.RELEASED);
        assertThat(hold.getClosedAt()).isEqualTo(now.plusSeconds(10));
    }

    @Test
    void claimExpiryIsLogicalAndStaleHoldCannotReleaseANewerClaim() {
        var seat = seat();
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        seat.placeHold(first, now.plusSeconds(300));
        assertThat(seat.effectiveStatusAt(now.plusSeconds(300))).isEqualTo(ShowSeatStatus.AVAILABLE);
        assertThat(seat.getStatus()).isEqualTo(ShowSeatStatus.HELD);
        assertThatThrownBy(() -> seat.placeHold(second, now.plusSeconds(600)))
                .isInstanceOf(IllegalStateException.class);
        seat.releaseHold(first);
        seat.placeHold(second, now.plusSeconds(600));
        assertThatThrownBy(() -> seat.releaseHold(first)).isInstanceOf(IllegalStateException.class);
        assertThat(seat.getHoldId()).isEqualTo(second);
    }

    @Test
    void rejectsPastShowsAndMixedShowMembership() {
        var seat = seat();
        assertThatThrownBy(() -> hold(seat, now)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SeatHold(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                now, now.plusSeconds(3600), "INR", List.of(seat)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private SeatHold hold(ShowSeat seat, Instant start) {
        return new SeatHold(seat.getShowId(), UUID.randomUUID(), UUID.randomUUID(),
                now, start, "INR", List.of(seat));
    }

    private ShowSeat seat() {
        UUID screen = UUID.randomUUID();
        var start = now.plusSeconds(3600);
        var show = persisted(new Show(UUID.randomUUID(), screen,
                new ScheduleRules.Window(start, start.plusSeconds(3600), start.plusSeconds(3600)), 0));
        var seat = persisted(new Seat(screen, "A", 1, SeatType.STANDARD));
        return persisted(new ShowSeat(show, seat, new InventoryPricing(25000, 50000, "INR")));
    }

    private static <T> T persisted(T entity) {
        ReflectionTestUtils.setField(entity, "id", UUID.randomUUID()); // Test only.
        return entity;
    }
}

