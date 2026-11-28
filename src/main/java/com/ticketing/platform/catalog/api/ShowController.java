package com.ticketing.platform.catalog.api;

import com.ticketing.platform.catalog.service.ShowService;
import com.ticketing.platform.common.api.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.time.OffsetDateTime;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/venues/{venueId}/screens/{screenId}/shows")
public class ShowController {
    private final ShowService shows;
    public ShowController(ShowService shows) { this.shows = shows; }

    @PostMapping
    public ResponseEntity<ShowResponse> create(@PathVariable UUID venueId, @PathVariable UUID screenId,
                                               @Valid @RequestBody CreateShowRequest request, @AuthenticationPrincipal Jwt jwt) {
        var result = shows.create(venueId, screenId, request, UUID.fromString(jwt.getSubject()));
        return ResponseEntity.created(URI.create("/api/v1/venues/" + venueId + "/screens/"
                + screenId + "/shows/" + result.id())).body(result);
    }

    @GetMapping("/{showId}")
    public ShowResponse get(@PathVariable UUID venueId, @PathVariable UUID screenId,
                            @PathVariable UUID showId) {
        return shows.get(venueId, screenId, showId);
    }

    @GetMapping
    public PageResponse<ShowResponse> list(@PathVariable UUID venueId, @PathVariable UUID screenId,
                                           @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
                                           @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
                                           @RequestParam(defaultValue = "0") @Min(0) @Max(1000) int page,
                                           @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return shows.list(venueId, screenId, from, to, page, size);
    }
}

