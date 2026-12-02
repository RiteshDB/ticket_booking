package com.ticketing.platform.booking.api;

import com.ticketing.platform.booking.domain.InvalidBookingRequestException;
import com.ticketing.platform.booking.service.BookingService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class BookingController {
    private final BookingService bookings;

    public BookingController(BookingService bookings) { this.bookings = bookings; }

    @PutMapping("/holds/{holdId}/booking")
    public ResponseEntity<BookingResponse> confirm(@PathVariable UUID holdId,
                                                   @RequestBody(required = false) String body, @AuthenticationPrincipal Jwt jwt) {
        if (body != null && !body.isBlank()) throw new InvalidBookingRequestException();
        var result = bookings.confirm(holdId, UUID.fromString(jwt.getSubject()));
        return ResponseEntity.status(result.created() ? 201 : 200)
                .location(URI.create("/api/v1/bookings/" + result.booking().id())).body(result.booking());
    }

    @GetMapping("/bookings/{bookingId}")
    public BookingResponse get(@PathVariable UUID bookingId, @AuthenticationPrincipal Jwt jwt) {
        return bookings.get(bookingId, UUID.fromString(jwt.getSubject()));
    }

    @PutMapping("/bookings/{bookingId}/cancellation")
    public BookingResponse cancel(@PathVariable UUID bookingId,
                                  @RequestBody(required = false) String body, @AuthenticationPrincipal Jwt jwt) {
        if (body != null && !body.isBlank()) throw new InvalidBookingRequestException();
        return bookings.cancel(bookingId, UUID.fromString(jwt.getSubject()));
    }
}

