package com.ticketing.platform.dashboard.api;

import java.util.List;

public record OrganizerShowPageResponse(List<OrganizerShowResponse> items, boolean hasNext, String nextCursor) {
    public OrganizerShowPageResponse {
        items = List.copyOf(items);
    }
}
