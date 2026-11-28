package com.ticketing.platform.catalog.service;

import com.ticketing.platform.catalog.api.CreateShowRequest;
import com.ticketing.platform.catalog.api.ShowResponse;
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
import java.sql.SQLException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class ShowService {
    private final EventRepository events;
    private final VenueRepository venues;
    private final ScreenRepository screens;
    private final ShowRepository shows;
    private final UserRepository users;
    private final Clock clock;

    public ShowService(EventRepository events, VenueRepository venues, ScreenRepository screens,
                       ShowRepository shows, UserRepository users, Clock clock) {
        this.events = events;
        this.venues = venues;
        this.screens = screens;
        this.shows = shows;
        this.users = users;
        this.clock = clock;
    }

    @Transactional
    @PreAuthorize("@catalogAccess.canManage(authentication, #actorId)")
    public ShowResponse create(UUID venueId, UUID screenId, CreateShowRequest request,
                               @P("actorId") UUID actorId) {
        var venue = venue(venueId);
        screen(venueId, screenId);
        var actor = users.findById(actorId)
                .orElseThrow(() -> new AccessDeniedException("Account not found."));
        if (actor.getRole() != Role.ADMIN
                && (actor.getRole() != Role.ORGANIZER || !venue.getOwnerId().equals(actorId))) {
            throw new AccessDeniedException("Venue ownership required.");
        }
        if (request.eventId() == null) throw new InvalidScheduleException();
        var event = events.findById(request.eventId())
                .orElseThrow(() -> new ResourceNotFoundException("Event"));
        if (actor.getRole() != Role.ADMIN && !event.getOwnerId().equals(actorId)) {
            throw new AccessDeniedException("Event ownership required.");
        }
        if (request.turnaroundMinutes() == null) throw new InvalidScheduleException();
        var window = ScheduleRules.window(request.startsAt(), event.getDurationMinutes(),
                request.turnaroundMinutes(), clock.instant());
        try {
            var show = shows.saveAndFlush(new Show(event.getId(), screenId, window,
                    request.turnaroundMinutes()));
            return ShowResponse.from(show, venue);
        } catch (DataIntegrityViolationException ex) {
            if (isExclusionViolation(ex)) throw new ShowOverlapException();
            throw ex;
        }
    }

    public ShowResponse get(UUID venueId, UUID screenId, UUID showId) {
        var venue = venue(venueId);
        screen(venueId, screenId);
        var show = shows.findByIdAndScreenId(showId, screenId)
                .orElseThrow(() -> new ResourceNotFoundException("Show"));
        return ShowResponse.from(show, venue);
    }

    public PageResponse<ShowResponse> list(UUID venueId, UUID screenId,
                                           OffsetDateTime from, OffsetDateTime to, int page, int size) {
        ScheduleRules.validateQueryWindow(from, to);
        var venue = venue(venueId);
        screen(venueId, screenId);
        var result = shows.findStartingInWindow(screenId, from.toInstant(), to.toInstant(),
                PageRequest.of(page, size, Sort.by("startsAt", "id")));
        return PageResponse.from(result.map(show -> ShowResponse.from(show, venue)));
    }

    private Venue venue(UUID id) {
        return venues.findById(id).orElseThrow(() -> new ResourceNotFoundException("Venue"));
    }

    private Screen screen(UUID venueId, UUID screenId) {
        return screens.findByIdAndVenueId(screenId, venueId)
                .orElseThrow(() -> new ResourceNotFoundException("Screen"));
    }

    private boolean isExclusionViolation(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && "23P01".equals(sql.getSQLState())) return true;
        }
        return false;
    }
}

