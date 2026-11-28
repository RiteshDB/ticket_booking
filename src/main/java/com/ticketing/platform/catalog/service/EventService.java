package com.ticketing.platform.catalog.service;

import com.ticketing.platform.catalog.api.CreateEventRequest;
import com.ticketing.platform.catalog.api.EventResponse;
import com.ticketing.platform.catalog.domain.Event;
import com.ticketing.platform.catalog.domain.InvalidEventException;
import com.ticketing.platform.catalog.repository.EventRepository;
import com.ticketing.platform.common.api.PageResponse;
import com.ticketing.platform.common.exception.ResourceNotFoundException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.parameters.P;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class EventService {
    private final EventRepository events;
    public EventService(EventRepository events) { this.events = events; }

    @Transactional
    @PreAuthorize("@catalogAccess.canManage(authentication, #actorId)")
    public EventResponse create(CreateEventRequest request, @P("actorId") UUID actorId) {
        if (request.durationMinutes() == null) throw new InvalidEventException();
        return EventResponse.from(events.saveAndFlush(new Event(request.title(),
                request.eventType(), request.description(), request.language(),
                request.durationMinutes(), actorId)));
    }

    public EventResponse get(UUID id) {
        return EventResponse.from(events.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Event")));
    }

    public PageResponse<EventResponse> list(int page, int size) {
        return PageResponse.from(events.findAll(
                PageRequest.of(page, size, Sort.by("title", "id"))).map(EventResponse::from));
    }
}

