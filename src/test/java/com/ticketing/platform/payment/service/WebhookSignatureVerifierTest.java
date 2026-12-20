package com.ticketing.platform.payment.service;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import static org.assertj.core.api.Assertions.*;

class WebhookSignatureVerifierTest {
    private static final String CURRENT = "c".repeat(32);
    private static final String PREVIOUS = "p".repeat(32);
    private final Instant now = Instant.parse("2030-01-01T00:00:00Z");
    private final byte[] body = "{\"eventId\":\"evt_12345678\"}".getBytes(StandardCharsets.UTF_8);
    private final WebhookSignatureVerifier verifier = new WebhookSignatureVerifier(
            new PaymentWebhookProperties(CURRENT, PREVIOUS, Duration.ofMinutes(5), 16384));

    private String v1(String secret, long t, byte[] data) {
        return HexFormat.of().formatHex(WebhookSignatureVerifier.sign(secret, t, data));
    }

    private String header(String secret, long t) { return "t=" + t + ",v1=" + v1(secret, t, body); }

    @Test
    void acceptsCurrentAndPreviousSecrets() {
        long t = now.getEpochSecond();
        assertThat(verifier.verify(body, header(CURRENT, t), now)).isTrue();
        assertThat(verifier.verify(body, header(PREVIOUS, t), now)).isTrue();
    }

    @Test
    void acceptsAnyMatchingSignatureAndIgnoresUnknownKeys() {
        long t = now.getEpochSecond();
        String good = v1(CURRENT, t, body);
        String bad = "0".repeat(64);
        assertThat(verifier.verify(body, "t=" + t + ",v1=" + bad + ",v1=" + good, now)).isTrue();
        assertThat(verifier.verify(body, "t=" + t + ",v0=abc,v1=" + good, now)).isTrue();
        assertThat(verifier.verify(body, "t=" + t + ",v1=" + bad, now)).isFalse();
    }

    @Test
    void rejectsWrongSecretAndTamperedBodyAndTimestamp() {
        long t = now.getEpochSecond();
        assertThat(verifier.verify(body, header("x".repeat(32), t), now)).isFalse();
        assertThat(verifier.verify("{\"eventId\":\"evt_87654321\"}".getBytes(StandardCharsets.UTF_8),
                header(CURRENT, t), now)).isFalse();
        // The timestamp is part of the signed text, so changing it invalidates the signature.
        assertThat(verifier.verify(body, "t=" + (t + 1) + ",v1=" + v1(CURRENT, t, body), now)).isFalse();
    }

    @Test
    void enforcesTheToleranceWindowInBothDirections() {
        long t = now.getEpochSecond();
        assertThat(verifier.verify(body, header(CURRENT, t - 300), now)).isTrue();
        assertThat(verifier.verify(body, header(CURRENT, t - 301), now)).isFalse();
        assertThat(verifier.verify(body, header(CURRENT, t + 300), now)).isTrue();
        assertThat(verifier.verify(body, header(CURRENT, t + 301), now)).isFalse();
    }

    @Test
    void rejectsMalformedHeaders() {
        long t = now.getEpochSecond();
        String sig = v1(CURRENT, t, body);
        for (String header : new String[]{null, "", "garbage", "t=" + t, "v1=" + sig, "t=abc,v1=" + sig,
                "t=" + t + ",t=" + t + ",v1=" + sig, "t=" + t + ",v1=" + sig.toUpperCase(),
                "t=" + t + ",v1=" + sig.substring(1), "t=" + t + ",v1=zz" + sig.substring(2),
                "t=-" + t + ",v1=" + sig, "t=" + t + ",,v1=" + sig, "t=" + t + ",v1=" + sig + "," + "x".repeat(600)}) {
            assertThat(verifier.verify(body, header, now)).as(String.valueOf(header)).isFalse();
        }
    }

    @Test
    void rejectsMoreThanFiveSignatures() {
        long t = now.getEpochSecond();
        String sig = v1(CURRENT, t, body);
        String header = "t=" + t + (",v1=" + sig).repeat(6);
        assertThat(verifier.verify(body, header, now)).isFalse();
    }
}
