package com.ticketing.platform.catalog.domain;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class SeatLayoutTest {
    @Test
    void generatesPositionsInNumericRowMajorOrder() {
        var positions = SeatLayout.positions(2, 12);
        assertThat(positions).hasSize(24).doesNotHaveDuplicates();
        assertThat(positions.getFirst()).isEqualTo(new SeatLayout.Position("A", 1));
        assertThat(positions.get(9)).isEqualTo(new SeatLayout.Position("A", 10));
        assertThat(positions.get(12)).isEqualTo(new SeatLayout.Position("B", 1));
        assertThat(positions.getLast()).isEqualTo(new SeatLayout.Position("B", 12));
    }

    @Test
    void acceptsSmallestAndLargestAllowedCapacity() {
        assertThat(SeatLayout.positions(1, 1)).hasSize(1);
        assertThat(SeatLayout.positions(25, 40)).hasSize(1000);
        assertThat(SeatLayout.positions(26, 1).getLast().rowLabel()).isEqualTo("Z");
    }

    @Test
    void rejectsInvalidDimensionsBeforeMultiplyingOrAllocating() {
        for (int[] dimensions : new int[][]{
                {0, 1}, {27, 1}, {1, 0}, {1, 41}, {26, 40}, {Integer.MAX_VALUE, 2}}) {
            assertThatThrownBy(() -> SeatLayout.positions(dimensions[0], dimensions[1]))
                    .isInstanceOf(InvalidLayoutException.class);
        }
    }

    @Test
    void screenNormalizesNameAndDerivesCapacity() {
        var screen = new Screen(UUID.randomUUID(), " Screen 1 ", 2, 12);
        assertThat(screen.getName()).isEqualTo("Screen 1");
        assertThat(screen.getCapacity()).isEqualTo(24);
        assertThatThrownBy(() -> new Screen(UUID.randomUUID(), " ", 2, 12))
                .isInstanceOf(InvalidLayoutException.class);
    }

    @Test
    void seatRejectsUnsupportedPositionsAndMissingType() {
        assertThatThrownBy(() -> new Seat(UUID.randomUUID(), "AA", 1, SeatType.STANDARD))
                .isInstanceOf(InvalidLayoutException.class);
        assertThatThrownBy(() -> new Seat(UUID.randomUUID(), "A", 0, SeatType.STANDARD))
                .isInstanceOf(InvalidLayoutException.class);
        assertThatThrownBy(() -> new Seat(UUID.randomUUID(), "A", 1, null))
                .isInstanceOf(InvalidLayoutException.class);
    }
}
