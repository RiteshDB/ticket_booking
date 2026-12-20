package com.ticketing.platform.payment.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Settings for provider webhooks. With no secret configured the endpoint is switched off, so a
 * missing environment variable can never leave an unauthenticated route open.
 */
@Validated
@ConfigurationProperties(prefix = "app.payments.webhook")
public record PaymentWebhookProperties(String secret, String previousSecret,
                                       @DefaultValue("5m") Duration tolerance, @DefaultValue("16384") int maxBodyBytes) {

    public PaymentWebhookProperties {
        secret = secret == null ? "" : secret;
        previousSecret = previousSecret == null ? "" : previousSecret;
        if (!secret.isEmpty() && secret.length() < 32) {
            throw new IllegalArgumentException("Webhook secret must be at least 32 characters");
        }
        if (!previousSecret.isEmpty() && (previousSecret.length() < 32 || secret.isEmpty())) {
            throw new IllegalArgumentException("Previous webhook secret needs a current secret and 32 characters");
        }
        if (tolerance.compareTo(Duration.ofSeconds(30)) < 0 || tolerance.compareTo(Duration.ofMinutes(15)) > 0) {
            throw new IllegalArgumentException("Webhook tolerance must be between 30 seconds and 15 minutes");
        }
        if (maxBodyBytes < 256 || maxBodyBytes > 1_048_576) {
            throw new IllegalArgumentException("Webhook body limit must be between 256 bytes and 1 MiB");
        }
    }

    public boolean enabled() { return !secret.isEmpty(); }

    /** Current secret first; the previous one stays valid while the provider rotates. */
    public List<String> secrets() {
        var all = new ArrayList<String>();
        if (!secret.isEmpty()) all.add(secret);
        if (!previousSecret.isEmpty()) all.add(previousSecret);
        return all;
    }
}



