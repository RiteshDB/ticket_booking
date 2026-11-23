package com.ticketing.platform.catalog.api;

import com.ticketing.platform.catalog.service.VenueService;
import com.ticketing.platform.common.api.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/venues")
public class VenueController {
    private final VenueService venues;

    public VenueController(VenueService venues) {
        this.venues = venues;
    }

    @PostMapping
    public ResponseEntity<VenueResponse> create(@Valid @RequestBody CreateVenueRequest request,
                                                @AuthenticationPrincipal Jwt jwt) {
        var response = venues.create(request, UUID.fromString(jwt.getSubject()));
        return ResponseEntity.created(URI.create("/api/v1/venues/" + response.id())).body(response);
    }

    @GetMapping("/{id}")
    public VenueResponse get(@PathVariable UUID id) {
        return venues.get(id);
    }

    @GetMapping
    public PageResponse<VenueResponse> list(
            @RequestParam(required = false) @Size(max = 80) String city,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return venues.list(city, page, size);
    }
}
