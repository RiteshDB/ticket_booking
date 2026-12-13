package com.ticketing.platform.dashboard.repository;

import com.ticketing.platform.catalog.domain.EventType;
import com.ticketing.platform.dashboard.api.OrganizerShowResponse;
import com.ticketing.platform.dashboard.api.OrganizerShowResponse.*;
import com.ticketing.platform.dashboard.api.OrganizerSummaryResponse;
import com.ticketing.platform.dashboard.service.OrganizerShowCursor.Key;
import com.ticketing.platform.dashboard.service.OrganizerShowQuery;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Repository
public class OrganizerDashboardRepository {
    private final JdbcTemplate jdbc;

    public OrganizerDashboardRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public OrganizerSummaryResponse summary(UUID ownerId, Instant now) {
        Timestamp nowValue = Timestamp.from(now);
        // "Upcoming" means the show has not started. Sales come from current allocations only,
        // so a cancelled booking (whose allocations were released) is not counted.
        return jdbc.queryForObject("""
                WITH upcoming AS (
                    SELECT s.id FROM shows s
                    JOIN screens sc ON sc.id = s.screen_id
                    JOIN venues v ON v.id = sc.venue_id
                    WHERE v.owner_id = ? AND s.starts_at > ?
                ), sales AS (
                    SELECT count(*) AS seats, coalesce(sum(bi.price_minor), 0) AS value,
                           count(DISTINCT ba.booking_id) AS bookings
                    FROM booking_allocations ba
                    JOIN booking_items bi ON bi.booking_id = ba.booking_id AND bi.show_seat_id = ba.show_seat_id
                    WHERE ba.show_id IN (SELECT id FROM upcoming)
                )
                SELECT (SELECT count(*) FROM venues WHERE owner_id = ?) AS venues,
                       (SELECT count(*) FROM events WHERE owner_id = ?) AS events,
                       (SELECT count(*) FROM upcoming) AS upcoming_shows,
                       sales.seats, sales.value, sales.bookings
                FROM sales
                """, (rs, row) -> new OrganizerSummaryResponse(rs.getLong("venues"), rs.getLong("events"),
                        rs.getLong("upcoming_shows"), rs.getLong("seats"), rs.getLong("value"),
                        rs.getLong("bookings"), "INR"),
                ownerId, nowValue, ownerId, ownerId);
    }

    public List<OrganizerShowResponse> shows(OrganizerShowQuery query, Key after, Instant now, int fetchLimit) {
        if (query == null || now == null || fetchLimit < 2 || fetchLimit > 51) {
            throw new IllegalArgumentException("Invalid bounded dashboard query");
        }
        Timestamp nowValue = Timestamp.from(now);
        // Fixed SQL fragments only: every caller-controlled value is a bind parameter.
        var sql = new StringBuilder("""
                WITH page AS (
                    SELECT s.id AS show_id, s.starts_at, s.ends_at,
                           e.id AS event_id, e.title, e.event_type,
                           v.id AS venue_id, v.name AS venue_name, v.city,
                           sc.id AS screen_id, sc.name AS screen_name,
                           i.show_id AS inventory_show, i.currency, i.seat_count
                    FROM shows s
                    JOIN events e ON e.id = s.event_id
                    JOIN screens sc ON sc.id = s.screen_id
                    JOIN venues v ON v.id = sc.venue_id
                    LEFT JOIN show_inventories i ON i.show_id = s.id
                    WHERE v.owner_id = ?
                """);
        var arguments = new ArrayList<Object>();
        arguments.add(query.ownerId());
        if (query.from() != null) {
            sql.append(" AND s.starts_at >= ?");
            arguments.add(Timestamp.from(query.from()));
        }
        if (query.to() != null) {
            sql.append(" AND s.starts_at < ?");
            arguments.add(Timestamp.from(query.to()));
        }
        if (after != null) {
            sql.append(" AND (s.starts_at, s.id) > (?, ?)");
            arguments.add(Timestamp.from(after.startsAt()));
            arguments.add(after.showId());
        }
        sql.append("""
                     ORDER BY s.starts_at, s.id
                     LIMIT ?
                )
                SELECT p.*, a.booked, a.held, a.available, b.booked_value
                FROM page p
                CROSS JOIN LATERAL (
                    SELECT count(*) FILTER (WHERE ss.status = 'BOOKED') AS booked,
                           count(*) FILTER (WHERE ss.status = 'HELD' AND ss.hold_expires_at > ?) AS held,
                           count(*) FILTER (WHERE ss.status = 'AVAILABLE'
                                OR (ss.status = 'HELD' AND ss.hold_expires_at <= ?)) AS available
                    FROM show_seats ss WHERE ss.show_id = p.show_id
                ) a
                CROSS JOIN LATERAL (
                    SELECT coalesce(sum(bi.price_minor), 0) AS booked_value
                    FROM booking_allocations ba
                    JOIN booking_items bi ON bi.booking_id = ba.booking_id AND bi.show_seat_id = ba.show_seat_id
                    WHERE ba.show_id = p.show_id
                ) b
                ORDER BY p.starts_at, p.show_id
                """);
        arguments.add(fetchLimit);
        arguments.add(nowValue);
        arguments.add(nowValue);
        return jdbc.query(sql.toString(), (rs, row) -> new OrganizerShowResponse(
                rs.getObject("show_id", UUID.class),
                rs.getTimestamp("starts_at").toInstant(), rs.getTimestamp("ends_at").toInstant(),
                new EventSummary(rs.getObject("event_id", UUID.class), rs.getString("title"),
                        EventType.valueOf(rs.getString("event_type"))),
                new VenueSummary(rs.getObject("venue_id", UUID.class), rs.getString("venue_name"),
                        rs.getString("city")),
                new ScreenSummary(rs.getObject("screen_id", UUID.class), rs.getString("screen_name")),
                rs.getObject("inventory_show") != null, rs.getString("currency"),
                rs.getInt("seat_count"), rs.getInt("booked"), rs.getInt("held"),
                rs.getInt("available"), rs.getLong("booked_value")), arguments.toArray());
    }
}

