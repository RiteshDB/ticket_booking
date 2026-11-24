package com.ticketing.platform.catalog.api;

import com.ticketing.platform.catalog.service.ScreenService;
import com.ticketing.platform.common.api.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/venues/{venueId}/screens")
public class ScreenController {
    private final ScreenService screens;

    public ScreenController(ScreenService screens) { this.screens = screens; }

    @PostMapping
    public ResponseEntity<ScreenResponse> create(@PathVariable UUID venueId,
                                                 @Valid @RequestBody CreateScreenRequest request, @AuthenticationPrincipal Jwt jwt) {
        var result = screens.create(venueId, request, UUID.fromString(jwt.getSubject()));
        return ResponseEntity.created(URI.create("/api/v1/venues/" + venueId
                + "/screens/" + result.id())).body(result);
    }

    @GetMapping
    public PageResponse<ScreenResponse> list(@PathVariable UUID venueId,
                                             @RequestParam(defaultValue = "0") @Min(0) @Max(1000) int page,
                                             @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return screens.list(venueId, page, size);
    }

    @GetMapping("/{screenId}")
    public ScreenLayoutResponse get(@PathVariable UUID venueId, @PathVariable UUID screenId) {
        return screens.getLayout(venueId, screenId);
    }
}

