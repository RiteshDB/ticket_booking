package com.ticketing.platform.payment.repository;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class PaymentWebhookEventStore {
    public record Stored(String bodySha256, String outcome, String reason) {}

    private final JdbcClient jdbc;

    public PaymentWebhookEventStore(JdbcClient jdbc) { this.jdbc = jdbc; }

    public Optional<Stored> find(String providerEventId) {
        return jdbc.sql("select body_sha256, outcome, reason from payment_webhook_events where provider_event_id = ?")
                .param(providerEventId)
                .query((rs, n) -> new Stored(rs.getString(1), rs.getString(2), rs.getString(3)))
                .optional();
    }

    /** Returns false when another delivery of the same event was stored first. */
    public boolean insert(String providerEventId, String type, UUID paymentId, String outcome,
                          String reason, String bodySha256, Instant receivedAt) {
        return jdbc.sql("insert into payment_webhook_events(id, provider_event_id, event_type, payment_id, outcome, "
                        + "reason, body_sha256, received_at) values (?, ?, ?, ?, ?, ?, ?, ?) "
                        + "on conflict (provider_event_id) do nothing")
                .params(UUID.randomUUID(), providerEventId, type, paymentId, outcome, reason, bodySha256,
                        Timestamp.from(receivedAt))
                .update() == 1;
    }
}

