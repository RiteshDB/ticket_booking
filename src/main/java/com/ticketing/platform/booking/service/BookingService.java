package com.ticketing.platform.booking.service;

import com.ticketing.platform.booking.api.BookingResponse;
import com.ticketing.platform.booking.domain.*;
import com.ticketing.platform.booking.repository.BookingRepository;
import com.ticketing.platform.booking.repository.BookingAllocationRepository;
import com.ticketing.platform.booking.repository.SeatHoldRepository;
import com.ticketing.platform.catalog.domain.Show;
import com.ticketing.platform.catalog.domain.ShowSeat;
import com.ticketing.platform.catalog.domain.ShowSeatStatus;
import com.ticketing.platform.catalog.repository.*;
import com.ticketing.platform.catalog.service.InventoryConflictException;
import com.ticketing.platform.common.exception.ResourceNotFoundException;
import com.ticketing.platform.common.time.DatabaseTime;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.parameters.P;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class BookingService {
    private final ShowRepository shows;
    private final ShowInventoryRepository inventories;
    private final ShowSeatRepository showSeats;
    private final SeatHoldRepository holds;
    private final BookingRepository bookings;
    private final BookingAllocationRepository allocations;
    private final DatabaseTime time;
    private final PaymentRequirement payments;

    public BookingService(ShowRepository shows, ShowInventoryRepository inventories,
                          ShowSeatRepository showSeats, SeatHoldRepository holds,
                          BookingRepository bookings, BookingAllocationRepository allocations, DatabaseTime time, PaymentRequirement payments) {
        this.shows = shows;
        this.inventories = inventories;
        this.showSeats = showSeats;
        this.holds = holds;
        this.bookings = bookings;
        this.allocations = allocations;
        this.time = time;
        this.payments = payments;
    }

    @Transactional
    @PreAuthorize("@holdAccess.isSelf(authentication, #customerId)")
    public ConfirmationResult confirm(UUID holdId, @P("customerId") UUID customerId) {
        var showId = holds.findOwnedShowId(holdId, customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Hold"));
        var show = shows.lockForHolds(showId)
                .orElseThrow(() -> new ResourceNotFoundException("Show"));
        var now = time.now(); // Never capture this before waiting for the show lock.
        var hold = ownedHold(holdId, customerId);
        var existing = bookings.findByHoldId(holdId);
        if (existing.isPresent()) {
            verifyBooking(existing.get(), hold);
            return new ConfirmationResult(BookingResponse.from(existing.get()), false);
        }
        requireConfirmable(hold, show, now);
        payments.requireSettled(hold); // Under the show lock, so a payment cannot change meanwhile.
        var expected = holdValues(hold);
        var inventory = inventories.findByShowId(showId).orElseThrow(InventoryConflictException::notReady);
        if (!inventory.getCurrency().equals(hold.getCurrency())) throw HoldConflictException.inconsistent();
        var all = showSeats.findByShowIdOrderByRowLabelAscSeatNumberAsc(showId);
        if (all.size() != inventory.getSeatCount()) throw InventoryConflictException.inconsistent();
        var claims = showSeats.findByHoldId(holdId);
        var actual = claims.stream().collect(Collectors.toMap(ShowSeat::getId, SeatValue::from));
        if (!actual.equals(expected) || claims.stream().anyMatch(seat ->
                seat.getStatus() != ShowSeatStatus.HELD || seat.getBookingId() != null
                        || !hold.getExpiresAt().equals(seat.getHoldExpiresAt()))) {
            throw HoldConflictException.inconsistent();
        }
        // Recheck after validation/queries, immediately before the allocation decision.
        var confirmedAt = time.now();
        requireConfirmable(hold, show, confirmedAt);
        var booking = bookings.saveAndFlush(new Booking(hold, confirmedAt));
        allocations.insert(booking); // Insert-only, unique current allocation per show-seat.
        claims.forEach(seat -> seat.confirmBooking(holdId, booking.getId(), confirmedAt));
        hold.convert(confirmedAt);
        showSeats.flush(); // Header, item snapshots, converted hold and all seats commit together.
        return new ConfirmationResult(BookingResponse.from(booking), true);
    }

    @Transactional
    @PreAuthorize("@holdAccess.isSelf(authentication, #customerId)")
    public BookingResponse get(UUID bookingId, @P("customerId") UUID customerId) {
        lockOwnedShow(bookingId, customerId); // Multi-query consistency during cancellation.
        var booking = ownedBooking(bookingId, customerId);
        verifyBooking(booking, ownedHold(booking.getHoldId(), customerId));
        return BookingResponse.from(booking);
    }

    @Transactional
    @PreAuthorize("@holdAccess.isSelf(authentication, #customerId)")
    public BookingResponse cancel(UUID bookingId, @P("customerId") UUID customerId) {
        var show = lockOwnedShow(bookingId, customerId);
        var now = time.now(); // After any lock wait, before the first booking entity load.
        var booking = ownedBooking(bookingId, customerId);
        verifyBooking(booking, ownedHold(booking.getHoldId(), customerId));
        if (booking.getStatus() == BookingStatus.CANCELLED) return BookingResponse.from(booking);
        requireCancellable(booking, show, now);
        var claims = showSeats.findByBookingId(bookingId);
        var cancelledAt = time.now(); // Validation can cross the cutoff.
        requireCancellable(booking, show, cancelledAt);
        claims.forEach(seat -> seat.releaseBooking(bookingId));
        showSeats.flush(); // Clear FK-backed claims before deleting current allocations.
        if (allocations.deleteByBookingId(bookingId) != booking.getSeatCount()) {
            throw BookingConflictException.inconsistent();
        }
        booking.cancel(cancelledAt);
        bookings.flush(); // Same transaction: never commit released seats independently.
        return BookingResponse.from(booking);
    }

    private Show lockOwnedShow(UUID bookingId, UUID customerId) {
        var showId = bookings.findOwnedShowId(bookingId, customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking"));
        return shows.lockForHolds(showId).orElseThrow(() -> new ResourceNotFoundException("Show"));
    }

    private Booking ownedBooking(UUID bookingId, UUID customerId) {
        return bookings.findByIdAndCustomerId(bookingId, customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking"));
    }

    private void requireCancellable(Booking booking, Show show, Instant now) {
        if (booking.getStatus() != BookingStatus.CONFIRMED || now.isBefore(booking.getConfirmedAt())) {
            throw BookingConflictException.inconsistent();
        }
        if (!show.getStartsAt().isAfter(now)) throw BookingConflictException.cancellationClosed();
    }

    private void requireConfirmable(SeatHold hold, Show show, Instant now) {
        if (hold.getStatus() == HoldStatus.CONVERTED) throw BookingConflictException.inconsistent();
        if (hold.effectiveStatusAt(now) == HoldStatus.EXPIRED) throw BookingConflictException.expired();
        if (hold.getStatus() != HoldStatus.ACTIVE) throw BookingConflictException.notActive();
        if (now.isBefore(hold.getHeldAt())) throw HoldConflictException.inconsistent();
        if (!show.getStartsAt().isAfter(now)) throw BookingConflictException.started();
    }

    private Map<UUID, SeatValue> holdValues(SeatHold hold) {
        var items = hold.getSeats();
        if (items.size() != hold.getSeatCount()
                || items.stream().map(HoldSeatSnapshot::getShowSeatId).distinct().count() != items.size()
                || items.stream().anyMatch(item -> !hold.getShowId().equals(item.getShowId()))
                || items.stream().mapToLong(HoldSeatSnapshot::getPriceMinor).sum() != hold.getTotalMinor()) {
            throw HoldConflictException.inconsistent();
        }
        return items.stream().collect(Collectors.toMap(HoldSeatSnapshot::getShowSeatId, SeatValue::from));
    }

    private void verifyBooking(Booking booking, SeatHold hold) {
        var expected = holdValues(hold);
        var items = booking.getSeats();
        if (hold.getStatus() != HoldStatus.CONVERTED
                || !booking.getHoldId().equals(hold.getId())
                || !booking.getShowId().equals(hold.getShowId())
                || !booking.getCustomerId().equals(hold.getCustomerId())
                || !booking.getCurrency().equals(hold.getCurrency())
                || !booking.getConfirmedAt().equals(hold.getClosedAt())
                || booking.getSeatCount() != hold.getSeatCount()
                || booking.getTotalMinor() != hold.getTotalMinor()
                || items.size() != booking.getSeatCount()
                || items.stream().map(BookingSeatSnapshot::getShowSeatId).distinct().count() != items.size()
                || items.stream().anyMatch(item -> !hold.getId().equals(item.getHoldId()))) {
            throw BookingConflictException.inconsistent();
        }
        var snapshot = items.stream().collect(Collectors.toMap(BookingSeatSnapshot::getShowSeatId, SeatValue::from));
        var claims = showSeats.findByBookingId(booking.getId());
        var actual = claims.stream().collect(Collectors.toMap(ShowSeat::getId, SeatValue::from));
        var ledger = allocations.findByBookingId(booking.getId());
        if (!snapshot.equals(expected)) throw BookingConflictException.inconsistent();
        if (booking.getStatus() == BookingStatus.CANCELLED) {
            if (booking.getCancelledAt() == null || booking.getCancelledAt().isBefore(booking.getConfirmedAt())
                    || !claims.isEmpty() || !ledger.isEmpty()) throw BookingConflictException.inconsistent();
            // Historical seats may now be AVAILABLE, HELD, or BOOKED by somebody else.
            return;
        }
        if (booking.getStatus() != BookingStatus.CONFIRMED || booking.getCancelledAt() != null
                || ledger.size() != expected.size()
                || !ledger.stream().map(BookingAllocationRepository.Allocation::showSeatId)
                .collect(Collectors.toSet()).equals(expected.keySet())
                || ledger.stream().anyMatch(item -> !booking.getShowId().equals(item.showId()))
                || !actual.equals(expected)
                || claims.stream().anyMatch(seat -> seat.getStatus() != ShowSeatStatus.BOOKED
                || seat.getHoldId() != null || seat.getHoldExpiresAt() != null)) {
            throw BookingConflictException.inconsistent();
        }
    }

    private SeatHold ownedHold(UUID holdId, UUID customerId) {
        return holds.findByIdAndCustomerId(holdId, customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Hold"));
    }

    private record SeatValue(UUID showId, String rowLabel, int seatNumber, long priceMinor) {
        static SeatValue from(ShowSeat seat) {
            return new SeatValue(seat.getShowId(), seat.getRowLabel(), seat.getSeatNumber(), seat.getPriceMinor());
        }
        static SeatValue from(HoldSeatSnapshot seat) {
            return new SeatValue(seat.getShowId(), seat.getRowLabel(), seat.getSeatNumber(), seat.getPriceMinor());
        }
        static SeatValue from(BookingSeatSnapshot seat) {
            return new SeatValue(seat.getShowId(), seat.getRowLabel(), seat.getSeatNumber(), seat.getPriceMinor());
        }
    }

    public record ConfirmationResult(BookingResponse booking, boolean created) {}
}

