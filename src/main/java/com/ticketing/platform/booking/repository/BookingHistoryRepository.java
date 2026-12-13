package com.ticketing.platform.booking.repository;

import com.ticketing.platform.booking.api.BookingSummary;
import com.ticketing.platform.booking.domain.BookingStatus;
import com.ticketing.platform.booking.service.BookingHistoryCursor.Key;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Repository
public class BookingHistoryRepository {
    private final JdbcTemplate jdbc;

    public BookingHistoryRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<BookingSummary> find(UUID customerId, BookingStatus status, Key after, int fetchLimit) {
        // This is an internal bounded reader, not a caller-controlled table/ORDER BY interface.
        if (customerId == null || fetchLimit < 2 || fetchLimit > 101) {
            throw new IllegalArgumentException("Invalid bounded history query");
        }
        var sql = new StringBuilder("""
                SELECT id, show_id, status, confirmed_at, cancelled_at, currency, seat_count, total_minor
                FROM bookings WHERE customer_id = ?
                """);
        var arguments = new ArrayList<Object>();
        arguments.add(customerId);
        if (status != null) {
            sql.append(" AND status = ?");
            arguments.add(status.name());
        }
        if (after != null) {
            sql.append(" AND (confirmed_at, id) < (?, ?)");
            arguments.add(Timestamp.from(after.confirmedAt()));
            arguments.add(after.bookingId());
        }
        sql.append(" ORDER BY confirmed_at DESC, id DESC LIMIT ?");
        arguments.add(fetchLimit);
        return jdbc.query(sql.toString(), (rs, row) -> {
            Timestamp cancelled = rs.getTimestamp("cancelled_at");
            return new BookingSummary(rs.getObject("id", UUID.class), rs.getObject("show_id", UUID.class),
                    BookingStatus.valueOf(rs.getString("status")), rs.getTimestamp("confirmed_at").toInstant(),
                    cancelled == null ? null : cancelled.toInstant(), rs.getString("currency"),
                    rs.getInt("seat_count"), rs.getLong("total_minor"));
        }, arguments.toArray());
    }
}

