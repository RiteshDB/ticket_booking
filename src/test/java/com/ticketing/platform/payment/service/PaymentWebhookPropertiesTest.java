package com.ticketing.platform.payment.service;

import org.junit.jupiter.api.Test;
import java.time.Duration;
import static org.assertj.core.api.Assertions.*;

class PaymentWebhookPropertiesTest {
    private static final String SECRET = "s".repeat(32);

    @Test
    void emptySecretMeansDisabled() {
        var disabled = new PaymentWebhookProperties(null, null, Duration.ofMinutes(5), 16384);
        assertThat(disabled.enabled()).isFalse();
        assertThat(disabled.secrets()).isEmpty();
        assertThat(new PaymentWebhookProperties("", "", Duration.ofMinutes(5), 16384).enabled()).isFalse();
    }

    @Test
    void secretsListPutsCurrentFirst() {
        var props = new PaymentWebhookProperties(SECRET, "q".repeat(32), Duration.ofMinutes(5), 16384);
        assertThat(props.enabled()).isTrue();
        assertThat(props.secrets()).containsExactly(SECRET, "q".repeat(32));
    }

    @Test
    void rejectsWeakOrInconsistentSettings() {
        assertThatThrownBy(() -> new PaymentWebhookProperties("short", "", Duration.ofMinutes(5), 16384))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PaymentWebhookProperties("", SECRET, Duration.ofMinutes(5), 16384))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PaymentWebhookProperties(SECRET, "short", Duration.ofMinutes(5), 16384))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PaymentWebhookProperties(SECRET, "", Duration.ofSeconds(29), 16384))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PaymentWebhookProperties(SECRET, "", Duration.ofMinutes(16), 16384))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PaymentWebhookProperties(SECRET, "", Duration.ofMinutes(5), 255))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PaymentWebhookProperties(SECRET, "", Duration.ofMinutes(5), 1_048_577))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

