package com.ticketing.platform.booking.domain;

import com.ticketing.platform.booking.api.BookingResponse;
import com.ticketing.platform.catalog.domain.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class BookingModelTest {
    private final Instant now = Instant.parse("2030-01-01T00:00:00Z");

    @Test
    void bookingPreservesOwnedHoldIdentityAndServerPriceSnapshots() {
        var hold = hold();
        var booking = new Booking(hold, now.plusSeconds(10));
        assertThat(booking.getHoldId()).isEqualTo(hold.getId());
        assertThat(booking.getCustomerId()).isEqualTo(hold.getCustomerId());
        assertThat(booking.getShowId()).isEqualTo(hold.getShowId());
        assertThat(booking.getTotalMinor()).isEqualTo(75000);
        assertThat(booking.getSeatCount()).isEqualTo(2);
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    void rejectsExpiredReleasedAndAlreadyConvertedHold() {
        var hold = hold();
        assertThatThrownBy(() -> new Booking(hold, hold.getExpiresAt()))
                .isInstanceOf(IllegalArgumentException.class);
        hold.close(now.plusSeconds(10));
        assertThatThrownBy(() -> new Booking(hold, now.plusSeconds(11)))
                .isInstanceOf(IllegalArgumentException.class);
        var converted = hold();
        converted.convert(now.plusSeconds(10));
        assertThatThrownBy(() -> new Booking(converted, now.plusSeconds(11)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void conversionIsTerminalAndCannotUseBackdatedOrExpiredTime() {
        var hold = hold();
        assertThatThrownBy(() -> hold.convert(now.minusNanos(1))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> hold.convert(hold.getExpiresAt())).isInstanceOf(IllegalStateException.class);
        hold.convert(now.plusSeconds(10));
        hold.close(now.plusSeconds(400));
        assertThat(hold.effectiveStatusAt(now.plusSeconds(400))).isEqualTo(HoldStatus.CONVERTED);
        assertThat(hold.getClosedAt()).isEqualTo(now.plusSeconds(10));
    }

    @Test
    void bookingClaimClearsTemporaryMetadataAndNeverExpiresBackToAvailable() {
        var seat = seats().getFirst();
        UUID hold = UUID.randomUUID(), booking = UUID.randomUUID();
        seat.placeHold(hold, now.plusSeconds(300));
        seat.confirmBooking(hold, booking, now.plusSeconds(10));
        assertThat(seat.getBookingId()).isEqualTo(booking);
        assertThat(seat.getHoldId()).isNull();
        assertThat(seat.getHoldExpiresAt()).isNull();
        assertThat(seat.effectiveStatusAt(now.plusSeconds(10000))).isEqualTo(ShowSeatStatus.BOOKED);
        assertThatThrownBy(() -> seat.releaseHold(hold)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> seat.placeHold(UUID.randomUUID(), now.plusSeconds(20000)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void wrongOwnerOrDeadlineCannotConvertSeatClaim() {
        var seat = seats().getFirst();
        UUID hold = UUID.randomUUID(), booking = UUID.randomUUID();
        seat.placeHold(hold, now.plusSeconds(300));
        assertThatThrownBy(() -> seat.confirmBooking(UUID.randomUUID(), booking, now.plusSeconds(1)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> seat.confirmBooking(hold, booking, now.plusSeconds(300)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(seat.getStatus()).isEqualTo(ShowSeatStatus.HELD);
    }

    @Test
    void responseUsesNumericSeatOrderAndOriginalPrices() {
        var response = BookingResponse.from(new Booking(hold(), now.plusSeconds(1)));
        assertThat(response.seats()).extracting(BookingResponse.BookedSeat::label).containsExactly("A2", "A10");
        assertThat(response.seats()).extracting(BookingResponse.BookedSeat::priceMinor)
                .containsExactly(25000L, 50000L);
    }

    @Test
    void cancellationPreservesIdentityPriceAndHistoricalItems() {
        var hold=hold();
        var booking=new Booking(hold,now.plusSeconds(10));
        var seats=booking.getSeats();
        booking.cancel(now.plusSeconds(20));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(booking.getCancelledAt()).isEqualTo(now.plusSeconds(20));
        assertThat(booking.getConfirmedAt()).isEqualTo(now.plusSeconds(10));
        assertThat(booking.getSeats()).containsExactlyElementsOf(seats);
        assertThat(booking.getTotalMinor()).isEqualTo(75000);
        assertThat(booking.getHoldId()).isEqualTo(hold.getId());
        assertThat(BookingResponse.from(booking).cancelledAt()).isEqualTo(now.plusSeconds(20));
    }

    @Test
    void domainRejectsBackdatedOrRepeatedCancellation() {
        var booking=new Booking(hold(),now.plusSeconds(10));
        assertThatThrownBy(() -> booking.cancel(now.plusSeconds(9))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> booking.cancel(null)).isInstanceOf(NullPointerException.class);
        booking.cancel(now.plusSeconds(10)); // Equality with confirmation is valid.
        assertThatThrownBy(() -> booking.cancel(now.plusSeconds(20))).isInstanceOf(IllegalStateException.class);
        assertThat(booking.getCancelledAt()).isEqualTo(now.plusSeconds(10));
    }

    @Test
    void releasingBookingRequiresExactCurrentBookingAndAllowsANewHold() {
        var seat=seats().getFirst(); var hold=UUID.randomUUID(); var booking=UUID.randomUUID();
        seat.placeHold(hold,now.plusSeconds(300));
        seat.confirmBooking(hold,booking,now.plusSeconds(10));
        assertThatThrownBy(() -> seat.releaseBooking(UUID.randomUUID())).isInstanceOf(IllegalStateException.class);
        seat.releaseBooking(booking);
        assertThat(seat.getStatus()).isEqualTo(ShowSeatStatus.AVAILABLE);
        assertThat(seat.getBookingId()).isNull();
        assertThat(seat.getHoldId()).isNull();
        assertThat(seat.getHoldExpiresAt()).isNull();
        assertThatThrownBy(() -> seat.releaseBooking(booking)).isInstanceOf(IllegalStateException.class);
        var next=UUID.randomUUID();
        seat.placeHold(next,now.plusSeconds(500));
        assertThat(seat.getHoldId()).isEqualTo(next);
    }

    private SeatHold hold() {
        var selected = seats();
        return persisted(new SeatHold(selected.getFirst().getShowId(), UUID.randomUUID(), UUID.randomUUID(),
                now, now.plusSeconds(3600), "INR", List.of(selected.get(1), selected.get(0))));
    }

    private List<ShowSeat> seats() {
        UUID screen = UUID.randomUUID();
        var start = now.plusSeconds(3600);
        var show = persisted(new Show(UUID.randomUUID(), screen,
                new ScheduleRules.Window(start, start.plusSeconds(3600), start.plusSeconds(3600)), 0));
        var pricing = new InventoryPricing(25000, 50000, "INR");
        return List.of(persisted(new ShowSeat(show, persisted(new Seat(screen, "A", 2, SeatType.STANDARD)), pricing)),
                persisted(new ShowSeat(show, persisted(new Seat(screen, "A", 10, SeatType.PREMIUM)), pricing)));
    }

    private static <T> T persisted(T entity) {
        ReflectionTestUtils.setField(entity, "id", UUID.randomUUID()); // Pure test fixture only.
        return entity;
    }
}

