package com.ticketing.platform.payment.service;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class ProviderEventTest {
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final UUID payment = UUID.randomUUID();

    private ProviderEvent parse(String json) {
        return ProviderEvent.parse(mapper, json.getBytes(StandardCharsets.UTF_8));
    }

    private void invalid(String json) {
        assertThatThrownBy(() -> parse(json)).as(json).isInstanceOfSatisfying(WebhookException.class,
                e -> assertThat(e.getCode()).isEqualTo("INVALID_WEBHOOK_EVENT"));
    }

    @Test
    void parsesASuccessAndAFailure() {
        var ok = parse("{\"eventId\":\"evt_12345678\",\"type\":\"payment.succeeded\",\"paymentId\":\"" + payment
                + "\",\"amountMinor\":50000,\"currency\":\"INR\",\"extra\":true}");
        assertThat(ok.paymentId()).isEqualTo(payment);
        assertThat(ok.amountMinor()).isEqualTo(50000);
        assertThat(ok.isPaymentOutcome()).isTrue();
        var failed = parse("{\"eventId\":\"evt_12345678\",\"type\":\"payment.failed\",\"paymentId\":\"" + payment
                + "\",\"amountMinor\":1,\"currency\":\"INR\",\"failureCode\":\"CARD_DECLINED\"}");
        assertThat(failed.failureCode()).isEqualTo("CARD_DECLINED");
    }

    @Test
    void unknownTypesNeedOnlyAnIdAndAType() {
        var event = parse("{\"eventId\":\"evt_12345678\",\"type\":\"customer.created\"}");
        assertThat(event.isPaymentOutcome()).isFalse();
        assertThat(event.paymentId()).isNull();
    }

    @Test
    void rejectsMalformedEvents() {
        String id = "\"eventId\":\"evt_12345678\",\"type\":\"payment.succeeded\"";
        String pay = "\"paymentId\":\"" + payment + "\"";
        invalid("");
        invalid("not json");
        invalid("[]");
        invalid("\"text\"");
        invalid("{}");
        invalid("{\"eventId\":\"short\",\"type\":\"payment.succeeded\"}");
        invalid("{\"eventId\":\"evt 12345678\",\"type\":\"payment.succeeded\"}");
        invalid("{\"eventId\":12345678,\"type\":\"payment.succeeded\"}");
        invalid("{\"eventId\":\"evt_12345678\",\"type\":\"BAD TYPE\"}");
        invalid("{" + id + "," + pay + ",\"currency\":\"INR\"}");
        invalid("{" + id + ",\"paymentId\":\"nope\",\"amountMinor\":1,\"currency\":\"INR\"}");
        invalid("{" + id + "," + pay + ",\"amountMinor\":0,\"currency\":\"INR\"}");
        invalid("{" + id + "," + pay + ",\"amountMinor\":-5,\"currency\":\"INR\"}");
        invalid("{" + id + "," + pay + ",\"amountMinor\":1.5,\"currency\":\"INR\"}");
        invalid("{" + id + "," + pay + ",\"amountMinor\":\"100\",\"currency\":\"INR\"}");
        invalid("{" + id + "," + pay + ",\"amountMinor\":99999999999999999999,\"currency\":\"INR\"}");
        invalid("{" + id + "," + pay + ",\"amountMinor\":1,\"currency\":\"inr\"}");
        invalid("{" + id + "," + pay + ",\"amountMinor\":1}");
    }
}

