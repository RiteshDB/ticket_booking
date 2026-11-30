package com.ticketing.platform.booking.service;

import com.ticketing.platform.booking.api.CreateHoldRequest;
import com.ticketing.platform.booking.api.HoldResponse;
import com.ticketing.platform.booking.domain.*;
import com.ticketing.platform.booking.repository.SeatHoldRepository;
import com.ticketing.platform.catalog.domain.ShowSeatStatus;
import com.ticketing.platform.catalog.repository.*;
import com.ticketing.platform.catalog.service.InventoryConflictException;
import com.ticketing.platform.common.exception.ResourceNotFoundException;
import com.ticketing.platform.common.time.DatabaseTime;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.parameters.P;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class SeatHoldService {
    private final ShowRepository shows;
    private final ShowInventoryRepository inventories;
    private final ShowSeatRepository showSeats;
    private final SeatHoldRepository holds;
    private final DatabaseTime time;

    public SeatHoldService(ShowRepository shows, ShowInventoryRepository inventories,
                           ShowSeatRepository showSeats, SeatHoldRepository holds, DatabaseTime time) {
        this.shows = shows;
        this.inventories = inventories;
        this.showSeats = showSeats;
        this.holds = holds;
        this.time = time;
    }

    @Transactional
    @PreAuthorize("@holdAccess.canCreate(authentication, #customerId)")
    public CreationResult create(UUID showId, CreateHoldRequest request,
                                 @P("customerId") UUID customerId) {
        if (request == null) throw new InvalidHoldRequestException();
        var selection = HoldSelection.normalize(request.requestId(), request.showSeatIds());
        var show = shows.lockForHolds(showId)
                .orElseThrow(() -> new ResourceNotFoundException("Show"));
        // Read current database time AFTER a possibly blocking lock acquisition.
        Instant now = time.now();
        expireDue(showId, now);
        var existing = holds.findByShowIdAndCustomerIdAndRequestId(showId, customerId, request.requestId());
        if (existing.isPresent()) {
            var hold = existing.get();
            validateSnapshot(hold);
            var original = hold.getSeats().stream().map(HoldSeatSnapshot::getShowSeatId).sorted().toList();
            if (!original.equals(selection)) throw HoldConflictException.requestReused();
            return new CreationResult(HoldResponse.from(hold, now), false);
        }
        if (!show.getStartsAt().isAfter(now)) throw HoldConflictException.started();
        var header = inventories.findByShowId(showId).orElseThrow(InventoryConflictException::notReady);
        var all = showSeats.findByShowIdOrderByRowLabelAscSeatNumberAsc(showId);
        if (all.size() != header.getSeatCount()) throw InventoryConflictException.inconsistent();
        var selected = all.stream().filter(seat -> selection.contains(seat.getId())).toList();
        if (selected.size() != selection.size()) throw new ResourceNotFoundException("Show seat");
        if (selected.stream().anyMatch(seat -> seat.getStatus() != ShowSeatStatus.AVAILABLE)) {
            throw HoldConflictException.unavailable();
        }
        // Persist header and immutable membership before setting the FK-backed seat claims.
        var hold = holds.saveAndFlush(new SeatHold(showId, customerId, request.requestId(),
                now, show.getStartsAt(), header.getCurrency(), selected));
        selected.forEach(seat -> seat.placeHold(hold.getId(), hold.getExpiresAt()));
        showSeats.flush();
        return new CreationResult(HoldResponse.from(hold, now), true);
    }

    @PreAuthorize("@holdAccess.isSelf(authentication, #customerId)")
    public HoldResponse get(UUID holdId, @P("customerId") UUID customerId) {
        var hold = owned(holdId, customerId);
        validateSnapshot(hold);
        return HoldResponse.from(hold, time.now());
    }

    @Transactional
    @PreAuthorize("@holdAccess.isSelf(authentication, #customerId)")
    public void release(UUID holdId, @P("customerId") UUID customerId) {
        // A scalar lookup does not put a potentially stale SeatHold in the persistence context.
        var showId = holds.findOwnedShowId(holdId, customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Hold"));
        shows.lockForHolds(showId).orElseThrow(() -> new ResourceNotFoundException("Show"));
        var hold = owned(holdId, customerId); // First entity load happens AFTER the show lock.
        if (hold.getStatus() == HoldStatus.CONVERTED) throw HoldConflictException.converted();
        close(hold, time.now());
    }

    public List<UUID> dueShowIds() {
        return holds.findDueShowIds(HoldStatus.ACTIVE, time.now(), PageRequest.of(0, 100));
    }

    // Internal maintenance entry point, deliberately not exposed by a controller.
    @Transactional
    public void expireShow(UUID showId) {
        if (shows.lockForHolds(showId).isEmpty()) return;
        expireDue(showId, time.now());
    }

    private void expireDue(UUID showId, Instant now) {
        holds.findByShowIdAndStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc(
                showId, HoldStatus.ACTIVE, now).forEach(hold -> close(hold, now));
        // Claims must be cleared before a later hold can reuse those rows.
        showSeats.flush();
    }

    private void close(SeatHold hold, Instant now) {
        validateSnapshot(hold);
        if (hold.getStatus() != HoldStatus.ACTIVE) return;
        var expected = hold.getSeats().stream().map(HoldSeatSnapshot::getShowSeatId)
                .collect(Collectors.toSet());
        var claimed = showSeats.findByHoldId(hold.getId());
        var actual = claimed.stream().map(seat -> seat.getId()).collect(Collectors.toSet());
        if (!actual.equals(expected) || claimed.stream().anyMatch(seat ->
                seat.getStatus() != ShowSeatStatus.HELD
                        || !hold.getExpiresAt().equals(seat.getHoldExpiresAt()))) {
            throw HoldConflictException.inconsistent();
        }
        claimed.forEach(seat -> seat.releaseHold(hold.getId()));
        hold.close(now);
    }

    private void validateSnapshot(SeatHold hold) {
        var items = hold.getSeats();
        if (items.size() != hold.getSeatCount()
                || items.stream().mapToLong(HoldSeatSnapshot::getPriceMinor).sum() != hold.getTotalMinor()) {
            throw HoldConflictException.inconsistent();
        }
    }

    private SeatHold owned(UUID holdId, UUID customerId) {
        return holds.findByIdAndCustomerId(holdId, customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Hold"));
    }

    public record CreationResult(HoldResponse hold, boolean created) {}
}

