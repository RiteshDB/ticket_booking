CREATE TABLE screens (
    id UUID PRIMARY KEY,
    venue_id UUID NOT NULL REFERENCES venues(id),
    name VARCHAR(80) NOT NULL CHECK (btrim(name) <> ''),
    row_count INTEGER NOT NULL CHECK (row_count BETWEEN 1 AND 26),
    seats_per_row INTEGER NOT NULL CHECK (seats_per_row BETWEEN 1 AND 40),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT ck_screens_capacity CHECK (row_count * seats_per_row <= 1000)
);
CREATE UNIQUE INDEX uq_screens_venue_name ON screens(venue_id, lower(name));
CREATE INDEX idx_screens_venue_name_id ON screens(venue_id, name, id);

CREATE TABLE seats (
    id UUID PRIMARY KEY,
    screen_id UUID NOT NULL REFERENCES screens(id),
    row_label VARCHAR(1) NOT NULL CHECK (row_label ~ '^[A-Z]$'),
    seat_number INTEGER NOT NULL CHECK (seat_number BETWEEN 1 AND 40),
    seat_type VARCHAR(20) NOT NULL CHECK (seat_type IN ('STANDARD', 'PREMIUM')),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_seats_screen_position UNIQUE(screen_id, row_label, seat_number)
);
