package com.ticketing.platform.catalog.api;

import com.ticketing.platform.catalog.service.DiscoveryService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.time.Duration;

@RestController
@RequestMapping("/api/v1/discovery")
public class DiscoveryController {
    private final DiscoveryService discovery;

    public DiscoveryController(DiscoveryService discovery) { this.discovery = discovery; }

    @GetMapping("/shows")
    public ResponseEntity<DiscoveryPageResponse> shows(
            @RequestParam(required = false) String city,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String language,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String limit,
            @RequestParam(required = false) String cursor) {
        var page = discovery.search(city, type, language, q, from, to, limit, cursor);
        // Availability is intentionally allowed to be a few seconds stale for shared caches.
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofSeconds(10)).cachePublic())
                .body(page);
    }
}

