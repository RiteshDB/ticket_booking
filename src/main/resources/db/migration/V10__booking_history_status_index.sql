CREATE INDEX ix_bookings_customer_status_confirmed
    ON bookings(customer_id, status, confirmed_at DESC, id DESC);
