package com.ticketing.platform.catalog.api;

import com.ticketing.platform.catalog.service.ShowInventoryService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/venues/{venueId}/screens/{screenId}/shows/{showId}/seats")
public class ShowInventoryController {
    private final ShowInventoryService inventory;
    public ShowInventoryController(ShowInventoryService inventory) { this.inventory = inventory; }

    @PutMapping
    public ResponseEntity<ShowSeatMapResponse> initialize(@PathVariable UUID venueId,
                                                          @PathVariable UUID screenId, @PathVariable UUID showId,
                                                          @Valid @RequestBody InitializeInventoryRequest request, @AuthenticationPrincipal Jwt jwt) {
        var result = inventory.initialize(venueId, screenId, showId, request,
                UUID.fromString(jwt.getSubject()));
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .location(URI.create("/api/v1/venues/" + venueId + "/screens/" + screenId
                        + "/shows/" + showId + "/seats")).body(result.seatMap());
    }

    @GetMapping
    public ShowSeatMapResponse get(@PathVariable UUID venueId, @PathVariable UUID screenId,
                                   @PathVariable UUID showId) {
        return inventory.get(venueId, screenId, showId);
    }
}

