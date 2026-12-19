package com.ticketing.platform.payment.domain;

import com.ticketing.platform.booking.domain.SeatHold;
import com.ticketing.platform.catalog.domain.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class PaymentTest {
    private final Instant now = Instant.parse("2030-01-01T00:00:00Z");

    @Test
    void copiesAmountCurrencyAndDeadlineFromTheHold() {
        var hold = hold(now.plusSeconds(3600));
        var payment = new Payment(hold, UUID.randomUUID(), now);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(payment.getAmountMinor()).isEqualTo(25000);
        assertThat(payment.getCurrency()).isEqualTo("INR");
        assertThat(payment.getExpiresAt()).isEqualTo(now.plusSeconds(300));
        assertThat(payment.getHoldId()).isEqualTo(hold.getId());
        assertThat(payment.getCompletedAt()).isNull();
    }

    @Test
    void refusesAnExpiredHold() {
        var hold = hold(now.plusSeconds(3600));
        assertThatThrownBy(() -> new Payment(hold, UUID.randomUUID(), now.plusSeconds(300)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void effectiveStatusExpiresExactlyAtTheDeadline() {
        var payment = pending();
        assertThat(payment.effectiveStatusAt(now.plusSeconds(299))).isEqualTo(PaymentStatus.PENDING);
        assertThat(payment.effectiveStatusAt(now.plusSeconds(300))).isEqualTo(PaymentStatus.EXPIRED);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.PENDING);
    }

    @Test
    void eachLiveOutcomeIsTerminal() {
        var succeeded = pending();
        succeeded.succeed(now.plusSeconds(10));
        assertThat(succeeded.getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(succeeded.getCompletedAt()).isEqualTo(now.plusSeconds(10));
        var failed = pending();
        failed.fail("CARD_DECLINED", now.plusSeconds(10));
        assertThat(failed.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(failed.getFailureCode()).isEqualTo("CARD_DECLINED");
        var cancelled = pending();
        cancelled.cancel(now.plusSeconds(10));
        assertThat(cancelled.getStatus()).isEqualTo(PaymentStatus.CANCELLED);
        for (var done : List.of(succeeded, failed, cancelled)) {
            assertThatThrownBy(() -> done.succeed(now.plusSeconds(11))).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> done.fail("OTHER_CODE", now.plusSeconds(11))).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> done.cancel(now.plusSeconds(11))).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> done.expire(now.plusSeconds(400))).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void noOutcomeIsAcceptedAtOrAfterTheDeadline() {
        assertThatThrownBy(() -> pending().succeed(now.plusSeconds(300))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> pending().fail("CARD_DECLINED", now.plusSeconds(300))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> pending().cancel(now.plusSeconds(300))).isInstanceOf(IllegalStateException.class);
        pending().succeed(now.plusSeconds(299));
    }

    @Test
    void expiryRecordsTheDeadlineAndNeverHappensEarly() {
        var payment = pending();
        assertThatThrownBy(() -> payment.expire(now.plusSeconds(299))).isInstanceOf(IllegalStateException.class);
        payment.expire(now.plusSeconds(500));
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.EXPIRED);
        assertThat(payment.getCompletedAt()).isEqualTo(now.plusSeconds(300));
    }

    @Test
    void failureCodeMustBeAShortUpperCaseToken() {
        for (String bad : new String[]{null, "", "ab", "lower_case", "HAS SPACE", "1START", "X".repeat(41)}) {
            assertThatThrownBy(() -> pending().fail(bad, now.plusSeconds(1)))
                    .as(String.valueOf(bad)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private Payment pending() { return new Payment(hold(now.plusSeconds(3600)), UUID.randomUUID(), now); }

    private SeatHold hold(Instant start) {
        UUID screen = UUID.randomUUID();
        var window = new ScheduleRules.Window(start, start.plusSeconds(3600), start.plusSeconds(3600));
        var show = persisted(new Show(UUID.randomUUID(), screen, window, 0));
        var seat = persisted(new Seat(screen, "A", 1, SeatType.STANDARD));
        var showSeat = persisted(new ShowSeat(show, seat, new InventoryPricing(25000, 50000, "INR")));
        return persisted(new SeatHold(showSeat.getShowId(), UUID.randomUUID(), UUID.randomUUID(),
                now, start, "INR", List.of(showSeat)));
    }

    private static <T> T persisted(T entity) {
        ReflectionTestUtils.setField(entity, "id", UUID.randomUUID()); // Test only.
        return entity;
    }
}

