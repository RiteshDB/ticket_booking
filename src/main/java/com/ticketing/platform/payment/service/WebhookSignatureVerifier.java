package com.ticketing.platform.payment.service;

import org.springframework.stereotype.Component;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * Verifies the {@code Payment-Signature} header: {@code t=<unix seconds>,v1=<hex>}, where v1 is
 * HMAC-SHA256 over {@code "<t>." + rawBody}. The timestamp is inside the signed text, so an
 * old message cannot be replayed with a fresh timestamp.
 */
@Component
public class WebhookSignatureVerifier {
    private static final Pattern SECONDS = Pattern.compile("[0-9]{1,12}");
    private static final Pattern HEX = Pattern.compile("[0-9a-f]{64}");
    private static final int MAX_HEADER = 512;
    private static final int MAX_SIGNATURES = 5;

    private final PaymentWebhookProperties properties;

    public WebhookSignatureVerifier(PaymentWebhookProperties properties) { this.properties = properties; }

    public boolean verify(byte[] body, String header, Instant now) {
        if (header == null || header.length() > MAX_HEADER) return false;
        Long timestamp = null;
        var signatures = new ArrayList<byte[]>();
        for (String part : header.split(",", -1)) {
            int eq = part.indexOf('=');
            if (eq <= 0) return false;
            String key = part.substring(0, eq).trim();
            String value = part.substring(eq + 1).trim();
            if (key.equals("t")) {
                if (timestamp != null || !SECONDS.matcher(value).matches()) return false;
                timestamp = Long.parseLong(value);
            } else if (key.equals("v1")) {
                if (!HEX.matcher(value).matches() || signatures.size() >= MAX_SIGNATURES) return false;
                signatures.add(HexFormat.of().parseHex(value));
            } // Unknown keys are ignored so the provider can add schemes later.
        }
        if (timestamp == null || signatures.isEmpty()) return false;
        if (Math.abs(now.getEpochSecond() - timestamp) > properties.tolerance().toSeconds()) return false;
        boolean valid = false;
        for (String secret : properties.secrets()) {
            byte[] expected = sign(secret, timestamp, body);
            for (byte[] candidate : signatures) {
                valid |= MessageDigest.isEqual(expected, candidate); // Constant-time, no early exit.
            }
        }
        return valid;
    }

    static byte[] sign(String secret, long timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is unavailable", e);
        }
    }
}

