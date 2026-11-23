package com.ticketing.platform.catalog.service;

import com.ticketing.platform.catalog.api.CreateVenueRequest;
import com.ticketing.platform.catalog.api.VenueResponse;
import com.ticketing.platform.catalog.domain.InvalidVenueException;
import com.ticketing.platform.catalog.domain.Venue;
import com.ticketing.platform.catalog.repository.VenueRepository;
import com.ticketing.platform.common.api.PageResponse;
import com.ticketing.platform.common.exception.ResourceNotFoundException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.parameters.P;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.ZoneId;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class VenueService {
    private static final Set<String> TIME_ZONES = Set.copyOf(ZoneId.getAvailableZoneIds());
    private final VenueRepository venues;

    public VenueService(VenueRepository venues) {
        this.venues = venues;
    }

    @Transactional
    @PreAuthorize("@catalogAccess.canManage(authentication, #ownerId)")
    public VenueResponse create(CreateVenueRequest request, @P("ownerId") UUID ownerId) {
        if (!TIME_ZONES.contains(request.timeZone())) throw new InvalidVenueException();
        var venue = venues.saveAndFlush(new Venue(request.name(), request.city(),
                request.address(), request.timeZone(), ownerId));
        return VenueResponse.from(venue);
    }

    public VenueResponse get(UUID id) {
        return VenueResponse.from(venues.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Venue")));
    }

    public PageResponse<VenueResponse> list(String city, int page, int size) {
        var pageable = PageRequest.of(page, size, Sort.by("name", "id"));
        var result = city == null || city.isBlank()
                ? venues.findAll(pageable)
                : venues.findInCity(city.trim(), pageable);
        return PageResponse.from(result.map(VenueResponse::from));
    }
}

