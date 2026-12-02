package com.ticketing.platform.booking.repository;

import com.ticketing.platform.booking.domain.Booking;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.UUID;

/**
 * Technical current-allocation ledger, separate from immutable JPA booking items.
 * JdbcTemplate participates in the same datasource transaction as JPA.
 */
@Repository
public class BookingAllocationRepository {
    private final JdbcTemplate jdbc;

    public BookingAllocationRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void insert(Booking booking) {
        for (var item : booking.getSeats()) {
            jdbc.update("INSERT INTO booking_allocations(show_seat_id, booking_id, show_id) VALUES (?, ?, ?)",
                    item.getShowSeatId(), booking.getId(), booking.getShowId());
        }
    }

    public List<Allocation> findByBookingId(UUID bookingId) {
        return jdbc.query("SELECT show_seat_id, show_id FROM booking_allocations WHERE booking_id = ?",
                (rs, row) -> new Allocation(rs.getObject("show_seat_id", UUID.class),
                        rs.getObject("show_id", UUID.class)), bookingId);
    }

    public int deleteByBookingId(UUID bookingId) {
        return jdbc.update("DELETE FROM booking_allocations WHERE booking_id = ?", bookingId);
    }

    public record Allocation(UUID showSeatId, UUID showId) {}
}

