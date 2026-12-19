-- A payment is one attempt to pay for exactly one seat hold. It stores the amount agreed at request
-- time and a small, guarded lifecycle. Provider references are added in a later step.
CREATE TABLE payments (
    id UUID PRIMARY KEY,
    hold_id UUID NOT NULL,
    show_id UUID NOT NULL,
    customer_id UUID NOT NULL,
    request_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL
        CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'EXPIRED')),
    amount_minor BIGINT NOT NULL CHECK (amount_minor BETWEEN 1 AND 100000000),
    currency VARCHAR(3) NOT NULL CHECK (currency = 'INR'),
    expires_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ,
    failure_code VARCHAR(40),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_payment_request UNIQUE (customer_id, request_id),
    CONSTRAINT fk_payment_owned_hold FOREIGN KEY (hold_id, show_id, customer_id)
        REFERENCES seat_holds(id, show_id, customer_id),
    CONSTRAINT ck_payment_lifecycle CHECK (
        (status = 'PENDING' AND completed_at IS NULL AND failure_code IS NULL)
        OR (status = 'SUCCEEDED' AND completed_at IS NOT NULL AND failure_code IS NULL
            AND completed_at < expires_at)
        OR (status = 'FAILED' AND completed_at IS NOT NULL AND failure_code IS NOT NULL
            AND completed_at < expires_at)
        OR (status = 'CANCELLED' AND completed_at IS NOT NULL AND failure_code IS NULL
            AND completed_at < expires_at)
        OR (status = 'EXPIRED' AND completed_at IS NOT NULL AND completed_at = expires_at
            AND failure_code IS NULL))
);

-- At most one payment per hold may be waiting or successful. Failed, cancelled, and expired
-- attempts stay as history and allow a retry while the hold is still live.
CREATE UNIQUE INDEX uq_payment_one_live_per_hold ON payments(hold_id)
    WHERE status IN ('PENDING', 'SUCCEEDED');
CREATE INDEX ix_payments_pending_expiry ON payments(expires_at) WHERE status = 'PENDING';
CREATE INDEX ix_payments_customer_created ON payments(customer_id, created_at, id);

