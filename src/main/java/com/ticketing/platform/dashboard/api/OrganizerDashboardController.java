package com.ticketing.platform.dashboard.api;

import com.ticketing.platform.dashboard.service.OrganizerDashboardService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizer")
public class OrganizerDashboardController {
    private final OrganizerDashboardService dashboard;

    public OrganizerDashboardController(OrganizerDashboardService dashboard) { this.dashboard = dashboard; }

    @GetMapping("/summary")
    public ResponseEntity<OrganizerSummaryResponse> summary(@AuthenticationPrincipal Jwt jwt) {
        var body = dashboard.summary(UUID.fromString(jwt.getSubject()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    @GetMapping("/shows")
    public ResponseEntity<OrganizerShowPageResponse> shows(@AuthenticationPrincipal Jwt jwt,
                                                           @RequestParam(required = false) String from,
                                                           @RequestParam(required = false) String to,
                                                           @RequestParam(required = false) String limit,
                                                           @RequestParam(required = false) String cursor) {
        var body = dashboard.shows(UUID.fromString(jwt.getSubject()), from, to, limit, cursor);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
