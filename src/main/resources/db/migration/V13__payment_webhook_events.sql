-- Every provider message that passed signature verification, kept for idempotency and audit.
CREATE TABLE payment_webhook_events (
    id                uuid         PRIMARY KEY,
    provider_event_id varchar(100) NOT NULL,
    event_type        varchar(60)  NOT NULL,
    payment_id        uuid         REFERENCES payments (id),
    outcome           varchar(20)  NOT NULL,
    reason            varchar(60),
    body_sha256       char(64)     NOT NULL,
    received_at       timestamptz  NOT NULL,
    CONSTRAINT uq_webhook_provider_event UNIQUE (provider_event_id),
    CONSTRAINT ck_webhook_outcome CHECK (outcome IN ('APPLIED', 'REJECTED', 'IGNORED')),
    CONSTRAINT ck_webhook_reason CHECK ((outcome = 'APPLIED') = (reason IS NULL)),
    CONSTRAINT ck_webhook_sha CHECK (body_sha256 ~ '^[0-9a-f]{64}$')
);

CREATE INDEX ix_webhook_events_payment ON payment_webhook_events (payment_id, received_at)
    WHERE payment_id IS NOT NULL;

