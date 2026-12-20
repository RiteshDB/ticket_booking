package com.ticketing.platform.payment.api;

import com.ticketing.platform.common.time.DatabaseTime;
import com.ticketing.platform.payment.service.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * Receives provider messages. Authentication is the signature, not a JWT, so check order matters:
 * enabled, size, signature, and only then parse the body.
 */
@RestController
@RequestMapping("/api/v1/webhooks")
public class PaymentWebhookController {
    private static final Logger log = LoggerFactory.getLogger(PaymentWebhookController.class);

    private final PaymentWebhookProperties properties;
    private final WebhookSignatureVerifier verifier;
    private final PaymentWebhookService service;
    private final JsonMapper mapper;
    private final DatabaseTime time;

    public PaymentWebhookController(PaymentWebhookProperties properties, WebhookSignatureVerifier verifier,
                                    PaymentWebhookService service, JsonMapper mapper, DatabaseTime time) {
        this.properties = properties;
        this.verifier = verifier;
        this.service = service;
        this.mapper = mapper;
        this.time = time;
    }

    @PostMapping("/payments")
    public ResponseEntity<WebhookAck> receive(@RequestBody(required = false) byte[] body,
                                              @RequestHeader(value = "Payment-Signature", required = false) String signature) {
        if (!properties.enabled()) throw WebhookException.notConfigured();
        byte[] raw = body == null ? new byte[0] : body;
        if (raw.length > properties.maxBodyBytes()) throw WebhookException.tooLarge();
        if (!verifier.verify(raw, signature, time.now())) {
            log.warn("Rejected payment webhook: signature verification failed");
            throw WebhookException.invalidSignature();
        }
        var event = ProviderEvent.parse(mapper, raw);
        var ack = service.process(event, sha256(raw));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ack);
    }

    private static String sha256(byte[] raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

