CREATE TABLE venues (
    id         UUID PRIMARY KEY,
    name       VARCHAR(150) NOT NULL CHECK (btrim(name) <> ''),
    city       VARCHAR(80) NOT NULL CHECK (btrim(city) <> ''),
    address    VARCHAR(300) NOT NULL CHECK (btrim(address) <> ''),
    time_zone  VARCHAR(64) NOT NULL CHECK (btrim(time_zone) <> ''),
    owner_id   UUID NOT NULL REFERENCES users (id),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    version    BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX idx_venues_name_id ON venues (name, id);
CREATE INDEX idx_venues_city_name_id ON venues (lower(city), name, id);
CREATE INDEX idx_venues_owner ON venues (owner_id);
