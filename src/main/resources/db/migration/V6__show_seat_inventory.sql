ALTER TABLE shows ADD CONSTRAINT uq_shows_id_screen UNIQUE (id, screen_id);
ALTER TABLE seats ADD CONSTRAINT uq_seats_id_screen UNIQUE (id, screen_id);

CREATE TABLE show_inventories (
    id UUID PRIMARY KEY,
    show_id UUID NOT NULL,
    screen_id UUID NOT NULL,
    currency VARCHAR(3) NOT NULL CHECK (currency = 'INR'),
    standard_price_minor BIGINT NOT NULL CHECK (standard_price_minor BETWEEN 1 AND 10000000),
    premium_price_minor BIGINT NOT NULL CHECK (premium_price_minor BETWEEN 1 AND 10000000),
    seat_count INTEGER NOT NULL CHECK (seat_count BETWEEN 1 AND 1000),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT ck_show_inventory_price_order CHECK (premium_price_minor >= standard_price_minor),
    CONSTRAINT uq_show_inventories_show UNIQUE (show_id),
    CONSTRAINT uq_show_inventories_show_screen UNIQUE (show_id, screen_id),
    CONSTRAINT fk_inventory_show_screen FOREIGN KEY (show_id, screen_id)
        REFERENCES shows (id, screen_id)
);

CREATE TABLE show_seats (
    id UUID PRIMARY KEY,
    show_id UUID NOT NULL,
    screen_id UUID NOT NULL,
    seat_id UUID NOT NULL,
    row_label VARCHAR(1) NOT NULL CHECK (row_label ~ '^[A-Z]$'),
    seat_number INTEGER NOT NULL CHECK (seat_number BETWEEN 1 AND 40),
    seat_type VARCHAR(20) NOT NULL CHECK (seat_type IN ('STANDARD', 'PREMIUM')),
    price_minor BIGINT NOT NULL CHECK (price_minor BETWEEN 1 AND 10000000),
    status VARCHAR(20) NOT NULL CHECK (status = 'AVAILABLE'),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_show_seats_show_seat UNIQUE (show_id, seat_id),
    CONSTRAINT uq_show_seats_show_position UNIQUE (show_id, row_label, seat_number),
    CONSTRAINT fk_show_seats_inventory FOREIGN KEY (show_id, screen_id)
        REFERENCES show_inventories (show_id, screen_id),
    CONSTRAINT fk_show_seats_physical_screen FOREIGN KEY (seat_id, screen_id)
        REFERENCES seats (id, screen_id)
);
