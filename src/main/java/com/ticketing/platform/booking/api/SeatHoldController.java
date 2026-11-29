package com.ticketing.platform.booking.api;

import com.ticketing.platform.booking.service.SeatHoldService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class SeatHoldController {
    private final SeatHoldService holds;

    public SeatHoldController(SeatHoldService holds) { this.holds = holds; }

    @PostMapping("/shows/{showId}/holds")
    public ResponseEntity<HoldResponse> create(@PathVariable UUID showId,
                                               @Valid @RequestBody CreateHoldRequest request, @AuthenticationPrincipal Jwt jwt) {
        var result = holds.create(showId, request, UUID.fromString(jwt.getSubject()));
        return ResponseEntity.status(result.created() ? 201 : 200)
                .location(URI.create("/api/v1/holds/" + result.hold().id())).body(result.hold());
    }

    @GetMapping("/holds/{holdId}")
    public HoldResponse get(@PathVariable UUID holdId, @AuthenticationPrincipal Jwt jwt) {
        return holds.get(holdId, UUID.fromString(jwt.getSubject()));
    }

    @DeleteMapping("/holds/{holdId}")
    public ResponseEntity<Void> release(@PathVariable UUID holdId, @AuthenticationPrincipal Jwt jwt) {
        holds.release(holdId, UUID.fromString(jwt.getSubject()));
        return ResponseEntity.noContent().build();
    }
}
