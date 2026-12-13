package com.ticketing.platform.dashboard.service;

import com.ticketing.platform.common.time.DatabaseTime;
import com.ticketing.platform.dashboard.api.OrganizerShowPageResponse;
import com.ticketing.platform.dashboard.api.OrganizerSummaryResponse;
import com.ticketing.platform.dashboard.repository.OrganizerDashboardRepository;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.parameters.P;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class OrganizerDashboardService {
    private final OrganizerDashboardRepository repository;
    private final OrganizerShowCursor cursors;
    private final DatabaseTime time;

    public OrganizerDashboardService(OrganizerDashboardRepository repository,
                                     OrganizerShowCursor cursors, DatabaseTime time) {
        this.repository = repository;
        this.cursors = cursors;
        this.time = time;
    }

    // The role is checked against the database on every call, not trusted from the token.
    @PreAuthorize("@catalogAccess.canManage(authentication, #actorId)")
    public OrganizerSummaryResponse summary(@P("actorId") UUID actorId) {
        return repository.summary(actorId, time.now());
    }

    @PreAuthorize("@catalogAccess.canManage(authentication, #actorId)")
    public OrganizerShowPageResponse shows(@P("actorId") UUID actorId, String from, String to,
                                           String limit, String cursor) {
        var query = OrganizerShowQuery.parse(actorId, from, to, limit);
        var after = cursors.decode(cursor, query);
        var rows = repository.shows(query, after, time.now(), query.limit() + 1);
        boolean hasNext = rows.size() > query.limit();
        var items = rows.subList(0, Math.min(rows.size(), query.limit()));
        String nextCursor = null;
        if (hasNext) {
            var last = items.getLast();
            nextCursor = cursors.encode(query, new OrganizerShowCursor.Key(last.startsAt(), last.showId()));
        }
        return new OrganizerShowPageResponse(items, hasNext, nextCursor);
    }
}

