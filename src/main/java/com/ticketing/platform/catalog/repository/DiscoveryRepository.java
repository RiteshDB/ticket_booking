package com.ticketing.platform.catalog.repository;

import com.ticketing.platform.catalog.api.DiscoveryShowResponse;
import com.ticketing.platform.catalog.api.DiscoveryShowResponse.*;
import com.ticketing.platform.catalog.domain.EventType;
import com.ticketing.platform.catalog.service.DiscoveryCursor.Key;
import com.ticketing.platform.catalog.service.DiscoveryQuery;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Repository
public class DiscoveryRepository {
    private final JdbcTemplate jdbc;

    public DiscoveryRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<DiscoveryShowResponse> find(DiscoveryQuery query, Key after, Instant now, int fetchLimit) {
        // Fixed SQL fragments only: every caller-controlled value is a bind parameter.
        if (query == null || now == null || fetchLimit < 2 || fetchLimit > 51) {
            throw new IllegalArgumentException("Invalid bounded discovery query");
        }
        Timestamp nowValue = Timestamp.from(now);
        var sql = new StringBuilder("""
                WITH page AS (
                    SELECT s.id AS show_id, s.starts_at, s.ends_at,
                           e.id AS event_id, e.title, e.event_type, e.language, e.duration_minutes,
                           v.id AS venue_id, v.name AS venue_name, v.city, v.time_zone,
                           sc.id AS screen_id, sc.name AS screen_name,
                           i.currency, i.seat_count
                    FROM shows s
                    JOIN events e ON e.id = s.event_id
                    JOIN screens sc ON sc.id = s.screen_id
                    JOIN venues v ON v.id = sc.venue_id
                    JOIN show_inventories i ON i.show_id = s.id
                    WHERE s.starts_at > ?
                """);
        var arguments = new ArrayList<Object>();
        arguments.add(nowValue);
        if (query.from() != null) {
            sql.append(" AND s.starts_at >= ?");
            arguments.add(Timestamp.from(query.from()));
        }
        if (query.to() != null) {
            sql.append(" AND s.starts_at < ?");
            arguments.add(Timestamp.from(query.to()));
        }
        if (query.city() != null) {
            sql.append(" AND lower(v.city) = lower(?)");
            arguments.add(query.city());
        }
        if (query.type() != null) {
            sql.append(" AND e.event_type = ?");
            arguments.add(query.type().name());
        }
        if (query.language() != null) {
            sql.append(" AND lower(e.language) = lower(?)");
            arguments.add(query.language());
        }
        if (query.titleText() != null) {
            sql.append(" AND e.title ILIKE ? ESCAPE '\\'");
            arguments.add("%" + escapeLike(query.titleText()) + "%");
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
                SELECT p.*, a.available_seats, a.min_price, a.max_price
                FROM page p
                CROSS JOIN LATERAL (
                    SELECT count(*) FILTER (WHERE ss.status = 'AVAILABLE'
                                OR (ss.status = 'HELD' AND ss.hold_expires_at <= ?)) AS available_seats,
                           min(ss.price_minor) FILTER (WHERE ss.status = 'AVAILABLE'
                                OR (ss.status = 'HELD' AND ss.hold_expires_at <= ?)) AS min_price,
                           max(ss.price_minor) FILTER (WHERE ss.status = 'AVAILABLE'
                                OR (ss.status = 'HELD' AND ss.hold_expires_at <= ?)) AS max_price
                    FROM show_seats ss WHERE ss.show_id = p.show_id
                ) a
                ORDER BY p.starts_at, p.show_id
                """);
        arguments.add(fetchLimit);
        arguments.add(nowValue);
        arguments.add(nowValue);
        arguments.add(nowValue);
        return jdbc.query(sql.toString(), (rs, row) -> {
            int available = rs.getInt("available_seats");
            int total = rs.getInt("seat_count");
            long min = rs.getLong("min_price");
            Long minPrice = rs.wasNull() ? null : min;
            long max = rs.getLong("max_price");
            Long maxPrice = rs.wasNull() ? null : max;
            return new DiscoveryShowResponse(rs.getObject("show_id", UUID.class),
                    rs.getTimestamp("starts_at").toInstant(), rs.getTimestamp("ends_at").toInstant(),
                    new EventSummary(rs.getObject("event_id", UUID.class), rs.getString("title"),
                            EventType.valueOf(rs.getString("event_type")), rs.getString("language"),
                            rs.getInt("duration_minutes")),
                    new VenueSummary(rs.getObject("venue_id", UUID.class), rs.getString("venue_name"),
                            rs.getString("city"), rs.getString("time_zone")),
                    new ScreenSummary(rs.getObject("screen_id", UUID.class), rs.getString("screen_name")),
                    rs.getString("currency"), minPrice, maxPrice, available, total,
                    Availability.of(available, total));
        }, arguments.toArray());
    }

    static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}

