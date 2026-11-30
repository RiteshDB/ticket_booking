ALTER TABLE seat_holds ADD CONSTRAINT uq_hold_identity UNIQUE (id, show_id, customer_id);
ALTER TABLE seat_holds DROP CONSTRAINT ck_hold_lifecycle;
ALTER TABLE seat_holds ADD CONSTRAINT ck_hold_lifecycle CHECK (
    (status = 'ACTIVE' AND closed_at IS NULL)
    OR (status = 'RELEASED' AND closed_at IS NOT NULL
        AND closed_at >= held_at AND closed_at < expires_at)
    OR (status = 'EXPIRED' AND closed_at IS NOT NULL AND closed_at = expires_at)
    OR (status = 'CONVERTED' AND closed_at IS NOT NULL
        AND closed_at >= held_at AND closed_at < expires_at));

CREATE TABLE bookings (
    id UUID PRIMARY KEY,
    hold_id UUID NOT NULL,
    show_id UUID NOT NULL,
    customer_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status = 'CONFIRMED'),
    confirmed_at TIMESTAMPTZ NOT NULL,
    currency VARCHAR(3) NOT NULL CHECK (currency = 'INR'),
    seat_count INTEGER NOT NULL CHECK (seat_count BETWEEN 1 AND 10),
    total_minor BIGINT NOT NULL CHECK (total_minor BETWEEN 1 AND 100000000),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_booking_hold UNIQUE (hold_id),
    CONSTRAINT uq_booking_identity UNIQUE (id, show_id, hold_id),
    CONSTRAINT fk_booking_owned_hold FOREIGN KEY (hold_id, show_id, customer_id)
        REFERENCES seat_holds(id, show_id, customer_id)
);

CREATE TABLE booking_items (
    booking_id UUID NOT NULL,
    hold_id UUID NOT NULL,
    show_id UUID NOT NULL,
    show_seat_id UUID NOT NULL,
    row_label VARCHAR(1) NOT NULL CHECK (row_label ~ '^[A-Z]$'),
    seat_number INTEGER NOT NULL CHECK (seat_number BETWEEN 1 AND 40),
    price_minor BIGINT NOT NULL CHECK (price_minor BETWEEN 1 AND 10000000),
    PRIMARY KEY (booking_id, show_seat_id),
    CONSTRAINT uq_booking_item_seat UNIQUE (show_seat_id),
    CONSTRAINT fk_booking_item_header FOREIGN KEY (booking_id, show_id, hold_id)
        REFERENCES bookings(id, show_id, hold_id),
    CONSTRAINT fk_booking_item_hold_seat FOREIGN KEY (hold_id, show_seat_id)
        REFERENCES seat_hold_items(hold_id, show_seat_id),
    CONSTRAINT fk_booking_item_show_seat FOREIGN KEY (show_seat_id, show_id)
        REFERENCES show_seats(id, show_id)
);
CREATE INDEX ix_bookings_customer_confirmed ON bookings(customer_id, confirmed_at, id);

ALTER TABLE show_seats ADD COLUMN booking_id UUID;
ALTER TABLE show_seats DROP CONSTRAINT ck_show_seat_hold_state;
ALTER TABLE show_seats ADD CONSTRAINT ck_show_seat_hold_state CHECK (
    (status = 'AVAILABLE' AND hold_id IS NULL AND hold_expires_at IS NULL AND booking_id IS NULL)
    OR (status = 'HELD' AND hold_id IS NOT NULL AND hold_expires_at IS NOT NULL AND booking_id IS NULL)
    OR (status = 'BOOKED' AND hold_id IS NULL AND hold_expires_at IS NULL AND booking_id IS NOT NULL));
ALTER TABLE show_seats ADD CONSTRAINT fk_show_seat_booking_item
    FOREIGN KEY (booking_id, id) REFERENCES booking_items(booking_id, show_seat_id);
CREATE INDEX ix_show_seats_booking ON show_seats(booking_id) WHERE booking_id IS NOT NULL;

