package com.ticketing.platform.catalog.service;

import com.ticketing.platform.catalog.api.*;
import com.ticketing.platform.catalog.domain.*;
import com.ticketing.platform.catalog.repository.*;
import com.ticketing.platform.common.exception.ResourceNotFoundException;
import com.ticketing.platform.user.domain.Role;
import com.ticketing.platform.user.repository.UserRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.parameters.P;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import com.ticketing.platform.common.time.DatabaseTime;

@Service
@Transactional(readOnly = true)
public class ShowInventoryService {
    private final VenueRepository venues;
    private final ScreenRepository screens;
    private final ShowRepository shows;
    private final SeatRepository physicalSeats;
    private final ShowInventoryRepository inventories;
    private final ShowSeatRepository showSeats;
    private final UserRepository users;
    private final Clock clock;
    private final DatabaseTime databaseTime;

    public ShowInventoryService(VenueRepository venues, ScreenRepository screens, ShowRepository shows,
                                SeatRepository physicalSeats, ShowInventoryRepository inventories,
                                ShowSeatRepository showSeats, UserRepository users, Clock clock, DatabaseTime databaseTime) {
        this.venues = venues;
        this.screens = screens;
        this.shows = shows;
        this.physicalSeats = physicalSeats;
        this.inventories = inventories;
        this.showSeats = showSeats;
        this.users = users;
        this.clock = clock;
        this.databaseTime = databaseTime;
    }

    @Transactional
    @PreAuthorize("@catalogAccess.canManage(authentication, #actorId)")
    public InitializationResult initialize(UUID venueId, UUID screenId, UUID showId,
                                           InitializeInventoryRequest request, @P("actorId") UUID actorId) {
        var venue = venue(venueId);
        var screen = screen(venueId, screenId);
        var actor = users.findById(actorId)
                .orElseThrow(() -> new AccessDeniedException("Account not found."));
        if (actor.getRole() != Role.ADMIN
                && (actor.getRole() != Role.ORGANIZER || !venue.getOwnerId().equals(actorId))) {
            throw new AccessDeniedException("Venue ownership required.");
        }
        var pricing = InventoryPricing.from(request.standardPriceMinor(),
                request.premiumPriceMinor(), request.currency());
        var show = shows.lockForInventory(showId, screenId)
                .orElseThrow(() -> new ResourceNotFoundException("Show"));
        // Do not load the inventory before acquiring the parent-row lock.
        var existing = inventories.findByShowId(showId);
        if (existing.isPresent()) {
            if (!existing.get().hasPricing(pricing)) throw InventoryConflictException.pricingLocked();
            return new InitializationResult(readMap(venueId, existing.get()), false);
        }
        if (!show.getStartsAt().isAfter(clock.instant())) throw InventoryConflictException.notFuture();

        var source = physicalSeats.findByScreenIdOrderByRowLabelAscSeatNumberAsc(screenId);
        var expected = SeatLayout.positions(screen.getRowCount(), screen.getSeatsPerRow());
        var actual = source.stream()
                .map(seat -> new SeatLayout.Position(seat.getRowLabel(), seat.getSeatNumber())).toList();
        if (!actual.equals(expected)) throw InventoryConflictException.invalidLayout();

        var inventory = inventories.saveAndFlush(new ShowInventory(show, pricing, source.size()));
        var generated = source.stream().map(seat -> new ShowSeat(show, seat, pricing)).toList();
        showSeats.saveAllAndFlush(generated);
        return new InitializationResult(readMap(venueId, inventory), true);
    }

    public ShowSeatMapResponse get(UUID venueId, UUID screenId, UUID showId) {
        venue(venueId);
        screen(venueId, screenId);
        shows.findByIdAndScreenId(showId, screenId)
                .orElseThrow(() -> new ResourceNotFoundException("Show"));
        var inventory = inventories.findByShowId(showId)
                .orElseThrow(InventoryConflictException::notReady);
        return readMap(venueId, inventory);
    }

    private ShowSeatMapResponse readMap(UUID venueId, ShowInventory inventory) {
        var seats = showSeats.findByShowIdOrderByRowLabelAscSeatNumberAsc(inventory.getShowId());
        if (seats.size() != inventory.getSeatCount()) throw InventoryConflictException.inconsistent();
        var now = databaseTime.now();
        int available = (int) seats.stream()
                .filter(seat -> seat.effectiveStatusAt(now) == ShowSeatStatus.AVAILABLE).count();
        return new ShowSeatMapResponse(inventory.getShowId(), venueId, inventory.getScreenId(),
                inventory.getCurrency(), seats.size(), available,
                seats.stream().map(seat -> ShowSeatResponse.from(seat, now)).toList());
    }

    private Venue venue(UUID id) {
        return venues.findById(id).orElseThrow(() -> new ResourceNotFoundException("Venue"));
    }
    private Screen screen(UUID venueId, UUID screenId) {
        return screens.findByIdAndVenueId(screenId, venueId)
                .orElseThrow(() -> new ResourceNotFoundException("Screen"));
    }

    public record InitializationResult(ShowSeatMapResponse seatMap, boolean created) {}
}
