package com.ticketing.platform.catalog.domain;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class InventoryModelTest {
    @Test
    void exactMinorUnitsSelectPriceByType() {
        var pricing = InventoryPricing.from(new BigDecimal("25000"), new BigDecimal("50000"), "INR");
        assertThat(pricing.priceFor(SeatType.STANDARD)).isEqualTo(25000);
        assertThat(pricing.priceFor(SeatType.PREMIUM)).isEqualTo(50000);
    }

    @Test
    void rejectsFractionalAndOverflowingAmountsWithoutTruncation() {
        for (String amount : new String[]{"25000.5", "9223372036854775808"}) {
            assertThatThrownBy(() -> InventoryPricing.from(new BigDecimal(amount),
                    new BigDecimal("50000"), "INR"))
                    .isInstanceOf(InvalidInventoryPricingException.class);
        }
        assertThatThrownBy(() -> InventoryPricing.from(null, BigDecimal.TEN, "INR"))
                .isInstanceOf(InvalidInventoryPricingException.class);
    }

    @Test
    void validatesBoundsCurrencyAndPremiumOrdering() {
        for (long[] amounts : new long[][]{{0, 1}, {1, 0}, {10, 9}, {1, 10000001}}) {
            assertThatThrownBy(() -> new InventoryPricing(amounts[0], amounts[1], "INR"))
                    .isInstanceOf(InvalidInventoryPricingException.class);
        }
        assertThatThrownBy(() -> new InventoryPricing(1, 1, "USD"))
                .isInstanceOf(InvalidInventoryPricingException.class);
        assertThat(new InventoryPricing(10000000, 10000000, "INR").standardPriceMinor())
                .isEqualTo(10000000);
    }

    @Test
    void samePhysicalSeatProducesIndependentShowSnapshots() {
        UUID screen = UUID.randomUUID();
        Seat seat = persisted(new Seat(screen, "A", 1, SeatType.STANDARD));
        var first = new ShowSeat(show(screen), seat, new InventoryPricing(25000, 50000, "INR"));
        var second = new ShowSeat(show(screen), seat, new InventoryPricing(30000, 50000, "INR"));
        assertThat(first.getSeatId()).isEqualTo(second.getSeatId());
        assertThat(first.getShowId()).isNotEqualTo(second.getShowId());
        assertThat(first.getPriceMinor()).isEqualTo(25000);
        assertThat(second.getPriceMinor()).isEqualTo(30000);
        assertThat(first.getStatus()).isEqualTo(ShowSeatStatus.AVAILABLE);
    }

    @Test
    void rejectsCrossScreenOrUnpersistedPhysicalSeat() {
        var show = show(UUID.randomUUID());
        assertThatThrownBy(() -> new ShowSeat(show,
                persisted(new Seat(UUID.randomUUID(), "A", 1, SeatType.STANDARD)),
                new InventoryPricing(1, 1, "INR"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ShowSeat(show,
                new Seat(show.getScreenId(), "A", 1, SeatType.STANDARD),
                new InventoryPricing(1, 1, "INR"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void headerComparesTheWholePricingConfiguration() {
        var inventory = new ShowInventory(show(UUID.randomUUID()),
                new InventoryPricing(25000, 50000, "INR"), 24);
        assertThat(inventory.hasPricing(new InventoryPricing(25000, 50000, "INR"))).isTrue();
        assertThat(inventory.hasPricing(new InventoryPricing(25000, 60000, "INR"))).isFalse();
        assertThat(inventory.getSeatCount()).isEqualTo(24);
    }

    @Test
    void headerRejectsInvalidSeatCount() {
        assertThatThrownBy(() -> new ShowInventory(show(UUID.randomUUID()),
                new InventoryPricing(1, 1, "INR"), 0)).isInstanceOf(IllegalArgumentException.class);
    }

    private static Show show(UUID screen) {
        Instant start = Instant.parse("2030-01-01T00:00:00Z");
        return persisted(new Show(UUID.randomUUID(), screen,
                new ScheduleRules.Window(start, start.plusSeconds(3600), start.plusSeconds(3600)), 0));
    }

    private static <T> T persisted(T entity) {
        // Test-only: simulate generated IDs without starting JPA.
        ReflectionTestUtils.setField(entity, "id", UUID.randomUUID());
        return entity;
    }
}
