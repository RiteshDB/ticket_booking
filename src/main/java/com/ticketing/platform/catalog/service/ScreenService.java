package com.ticketing.platform.catalog.service;

import com.ticketing.platform.catalog.api.*;
import com.ticketing.platform.catalog.domain.*;
import com.ticketing.platform.catalog.repository.*;
import com.ticketing.platform.common.api.PageResponse;
import com.ticketing.platform.common.exception.ResourceNotFoundException;
import com.ticketing.platform.user.domain.Role;
import com.ticketing.platform.user.repository.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.parameters.P;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class ScreenService {
    private final VenueRepository venues;
    private final ScreenRepository screens;
    private final SeatRepository seats;
    private final UserRepository users;

    public ScreenService(VenueRepository venues, ScreenRepository screens,
                         SeatRepository seats, UserRepository users) {
        this.venues = venues;
        this.screens = screens;
        this.seats = seats;
        this.users = users;
    }

    @Transactional
    @PreAuthorize("@catalogAccess.canManage(authentication, #actorId)")
    public ScreenResponse create(UUID venueId, CreateScreenRequest request,
                                 @P("actorId") UUID actorId) {
        Venue venue = venues.findById(venueId)
                .orElseThrow(() -> new ResourceNotFoundException("Venue"));
        var actor = users.findById(actorId)
                .orElseThrow(() -> new AccessDeniedException("Account not found."));
        boolean allowed = actor.getRole() == Role.ADMIN
                || (actor.getRole() == Role.ORGANIZER && venue.getOwnerId().equals(actorId));
        if (!allowed) throw new AccessDeniedException("Venue ownership required.");
        if (request.rows() == null || request.seatsPerRow() == null || request.seatType() == null) {
            throw new InvalidLayoutException();
        }
        Screen screen = new Screen(venueId, request.name(), request.rows(), request.seatsPerRow());
        var positions = SeatLayout.positions(request.rows(), request.seatsPerRow());
        try {
            screens.saveAndFlush(screen);
            var generated = positions.stream().map(position -> new Seat(screen.getId(),
                    position.rowLabel(), position.seatNumber(), request.seatType())).toList();
            seats.saveAllAndFlush(generated);
        } catch (DataIntegrityViolationException ex) {
            if (isDuplicateName(ex)) throw new DuplicateScreenException();
            throw ex;
        }
        return ScreenResponse.from(screen);
    }

    public PageResponse<ScreenResponse> list(UUID venueId, int page, int size) {
        if (!venues.existsById(venueId)) throw new ResourceNotFoundException("Venue");
        return PageResponse.from(screens.findByVenueId(venueId,
                PageRequest.of(page, size, Sort.by("name", "id"))).map(ScreenResponse::from));
    }

    public ScreenLayoutResponse getLayout(UUID venueId, UUID screenId) {
        // A valid screen ID under the wrong venue must not resolve successfully.
        Screen screen = screens.findByIdAndVenueId(screenId, venueId)
                .orElseThrow(() -> new ResourceNotFoundException("Screen"));
        var layout = seats.findByScreenIdOrderByRowLabelAscSeatNumberAsc(screenId)
                .stream().map(SeatResponse::from).toList();
        return new ScreenLayoutResponse(ScreenResponse.from(screen), layout);
    }

    private boolean isDuplicateName(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof org.hibernate.exception.ConstraintViolationException violation
                    && "uq_screens_venue_name".equals(violation.getConstraintName())) {
                return true;
            }
        }
        return false;
    }
}

