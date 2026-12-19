package com.ticketing.platform.payment.api;

import com.ticketing.platform.booking.domain.InvalidBookingRequestException;
import com.ticketing.platform.payment.service.PaymentService;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class PaymentController {
    private final PaymentService payments;

    public PaymentController(PaymentService payments) { this.payments = payments; }

    @PostMapping("/holds/{holdId}/payments")
    public ResponseEntity<PaymentResponse> create(@PathVariable UUID holdId,
                                                  @Valid @RequestBody CreatePaymentRequest request, @AuthenticationPrincipal Jwt jwt) {
        var result = payments.create(holdId, request, UUID.fromString(jwt.getSubject()));
        return ResponseEntity.status(result.created() ? 201 : 200)
                .location(URI.create("/api/v1/payments/" + result.payment().id()))
                .cacheControl(CacheControl.noStore()).body(result.payment());
    }

    @GetMapping("/payments/{paymentId}")
    public ResponseEntity<PaymentResponse> get(@PathVariable UUID paymentId, @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(payments.get(paymentId, UUID.fromString(jwt.getSubject())));
    }

    @PutMapping("/payments/{paymentId}/cancellation")
    public ResponseEntity<PaymentResponse> cancel(@PathVariable UUID paymentId,
                                                  @RequestBody(required = false) String body, @AuthenticationPrincipal Jwt jwt) {
        if (body != null && !body.isBlank()) throw new InvalidBookingRequestException();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(payments.cancel(paymentId, UUID.fromString(jwt.getSubject())));
    }
}

