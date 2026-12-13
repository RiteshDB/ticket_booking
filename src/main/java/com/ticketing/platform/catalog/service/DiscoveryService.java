package com.ticketing.platform.catalog.service;

import com.ticketing.platform.catalog.api.DiscoveryPageResponse;
import com.ticketing.platform.catalog.repository.DiscoveryRepository;
import com.ticketing.platform.common.time.DatabaseTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class DiscoveryService {
    private final DiscoveryRepository shows;
    private final DiscoveryCursor cursors;
    private final DatabaseTime time;

    public DiscoveryService(DiscoveryRepository shows, DiscoveryCursor cursors, DatabaseTime time) {
        this.shows = shows;
        this.cursors = cursors;
        this.time = time;
    }

    public DiscoveryPageResponse search(String city, String type, String language, String q,
                                        String from, String to, String limit, String cursor) {
        var query = DiscoveryQuery.parse(city, type, language, q, from, to, limit);
        var after = cursors.decode(cursor, query);
        var now = time.now(); // One clock reading drives visibility and seat availability.
        var rows = shows.find(query, after, now, query.limit() + 1);
        boolean hasNext = rows.size() > query.limit();
        var items = rows.subList(0, Math.min(rows.size(), query.limit()));
        String nextCursor = null;
        if (hasNext) {
            var last = items.getLast(); // Last emitted row, not the lookahead row.
            nextCursor = cursors.encode(query, new DiscoveryCursor.Key(last.startsAt(), last.showId()));
        }
        return new DiscoveryPageResponse(items, hasNext, nextCursor);
    }
}
