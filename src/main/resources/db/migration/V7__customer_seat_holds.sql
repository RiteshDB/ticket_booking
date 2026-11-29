ALTER TABLE show_seats ADD CONSTRAINT uq_show_seats_id_show UNIQUE (id, show_id);

CREATE TABLE seat_holds (
    id UUID PRIMARY KEY,
    show_id UUID NOT NULL REFERENCES shows(id),
    customer_id UUID NOT NULL REFERENCES users(id),
    request_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL,
    held_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    closed_at TIMESTAMPTZ,
    currency VARCHAR(3) NOT NULL CHECK (currency = 'INR'),
    seat_count INTEGER NOT NULL CHECK (seat_count BETWEEN 1 AND 10),
    total_minor BIGINT NOT NULL CHECK (total_minor BETWEEN 1 AND 100000000),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_hold_request UNIQUE (show_id, customer_id, request_id),
    CONSTRAINT uq_hold_id_show UNIQUE (id, show_id),
    CONSTRAINT uq_hold_deadline UNIQUE (id, show_id, expires_at),
    CONSTRAINT ck_hold_window CHECK (
        expires_at > held_at AND expires_at <= held_at + INTERVAL '5 minutes'),
    CONSTRAINT ck_hold_lifecycle CHECK (
        (status = 'ACTIVE' AND closed_at IS NULL)
        OR (status = 'RELEASED' AND closed_at IS NOT NULL
            AND closed_at >= held_at AND closed_at < expires_at)
        OR (status = 'EXPIRED' AND closed_at IS NOT NULL AND closed_at = expires_at))
);

CREATE TABLE seat_hold_items (
    hold_id UUID NOT NULL,
    show_id UUID NOT NULL,
    show_seat_id UUID NOT NULL,
    row_label VARCHAR(1) NOT NULL CHECK (row_label ~ '^[A-Z]$'),
    seat_number INTEGER NOT NULL CHECK (seat_number BETWEEN 1 AND 40),
    price_minor BIGINT NOT NULL CHECK (price_minor BETWEEN 1 AND 10000000),
    PRIMARY KEY (hold_id, show_seat_id),
    CONSTRAINT fk_hold_item_header FOREIGN KEY (hold_id, show_id)
        REFERENCES seat_holds(id, show_id),
    CONSTRAINT fk_hold_item_show_seat FOREIGN KEY (show_seat_id, show_id)
        REFERENCES show_seats(id, show_id)
);
CREATE INDEX ix_hold_items_show_seat ON seat_hold_items(show_seat_id);
CREATE INDEX ix_due_holds ON seat_holds(expires_at, show_id) WHERE status = 'ACTIVE';

ALTER TABLE show_seats
    ADD COLUMN hold_id UUID,
    ADD COLUMN hold_expires_at TIMESTAMPTZ,
    DROP CONSTRAINT show_seats_status_check;
ALTER TABLE show_seats
    ADD CONSTRAINT ck_show_seat_hold_state CHECK (
        (status = 'AVAILABLE' AND hold_id IS NULL AND hold_expires_at IS NULL)
        OR (status = 'HELD' AND hold_id IS NOT NULL AND hold_expires_at IS NOT NULL)),
    ADD CONSTRAINT fk_show_seat_hold_deadline
        FOREIGN KEY (hold_id, show_id, hold_expires_at)
        REFERENCES seat_holds(id, show_id, expires_at),
    ADD CONSTRAINT fk_show_seat_hold_item FOREIGN KEY (hold_id, id)
        REFERENCES seat_hold_items(hold_id, show_seat_id);
CREATE INDEX ix_show_seats_hold ON show_seats(hold_id) WHERE hold_id IS NOT NULL;

