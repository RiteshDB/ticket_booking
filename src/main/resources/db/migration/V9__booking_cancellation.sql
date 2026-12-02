ALTER TABLE bookings DROP CONSTRAINT bookings_status_check;
ALTER TABLE bookings ADD COLUMN cancelled_at TIMESTAMPTZ;
ALTER TABLE bookings ADD CONSTRAINT ck_booking_lifecycle CHECK (
    (status = 'CONFIRMED' AND cancelled_at IS NULL)
    OR (status = 'CANCELLED' AND cancelled_at IS NOT NULL AND cancelled_at >= confirmed_at));

-- Historical membership is no longer an exclusive current allocation.
ALTER TABLE booking_items DROP CONSTRAINT uq_booking_item_seat;
CREATE INDEX ix_booking_items_show_seat ON booking_items(show_seat_id);

CREATE TABLE booking_allocations (
    show_seat_id UUID PRIMARY KEY,
    booking_id UUID NOT NULL,
    show_id UUID NOT NULL,
    CONSTRAINT uq_booking_allocation_identity UNIQUE (booking_id, show_seat_id),
    CONSTRAINT fk_allocation_booking_item FOREIGN KEY (booking_id, show_seat_id)
        REFERENCES booking_items(booking_id, show_seat_id),
    CONSTRAINT fk_allocation_show_seat FOREIGN KEY (show_seat_id, show_id)
        REFERENCES show_seats(id, show_id)
);

-- Every V8 item is an active allocation. Preserve all history and current claims.
INSERT INTO booking_allocations(show_seat_id, booking_id, show_id)
SELECT show_seat_id, booking_id, show_id FROM booking_items;

ALTER TABLE show_seats ADD CONSTRAINT fk_show_seat_active_allocation
    FOREIGN KEY (booking_id, id)
    REFERENCES booking_allocations(booking_id, show_seat_id);
