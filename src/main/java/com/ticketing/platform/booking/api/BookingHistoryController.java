package com.ticketing.platform.booking.api;

import com.ticketing.platform.booking.service.BookingHistoryService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/bookings")
public class BookingHistoryController {
    private final BookingHistoryService history;

    public BookingHistoryController(BookingHistoryService history) { this.history = history; }

    @GetMapping
    public ResponseEntity<BookingHistoryResponse> list(@AuthenticationPrincipal Jwt jwt,
                                                       @RequestParam(required = false) String status,
                                                       @RequestParam(required = false) String limit,
                                                       @RequestParam(required = false) String cursor) {
        var result = history.list(UUID.fromString(jwt.getSubject()), status, limit, cursor);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
}
