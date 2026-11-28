CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE events (
    id UUID PRIMARY KEY,
    title VARCHAR(150) NOT NULL CHECK (btrim(title) <> ''),
    event_type VARCHAR(20) NOT NULL CHECK (event_type IN ('MOVIE', 'THEATRE', 'CONCERT')),
    description VARCHAR(2000) NOT NULL,
    language VARCHAR(40) NOT NULL CHECK (btrim(language) <> ''),
    duration_minutes INTEGER NOT NULL CHECK (duration_minutes BETWEEN 1 AND 600),
    owner_id UUID NOT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL DEFAULT 0
);
CREATE INDEX idx_events_title_id ON events(title, id);
CREATE INDEX idx_events_owner ON events(owner_id);

CREATE TABLE shows (
    id UUID PRIMARY KEY,
    event_id UUID NOT NULL REFERENCES events(id),
    screen_id UUID NOT NULL REFERENCES screens(id),
    starts_at TIMESTAMPTZ NOT NULL,
    ends_at TIMESTAMPTZ NOT NULL,
    blocked_until TIMESTAMPTZ NOT NULL,
    turnaround_minutes INTEGER NOT NULL CHECK (turnaround_minutes BETWEEN 0 AND 120),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT ck_shows_time_order CHECK (ends_at > starts_at),
    CONSTRAINT ck_shows_buffer CHECK (
        blocked_until = ends_at + turnaround_minutes * INTERVAL '1 minute'
    ),
    CONSTRAINT ex_shows_no_overlap EXCLUDE USING gist (
        screen_id WITH =,
        (tstzrange(starts_at, blocked_until, '[)')) WITH &&
    )
);
CREATE INDEX idx_shows_screen_start_id ON shows(screen_id, starts_at, id);
CREATE INDEX idx_shows_event ON shows(event_id);
