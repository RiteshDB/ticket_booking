package com.ticketing.platform.catalog.api;

import java.util.List;

public record DiscoveryPageResponse(List<DiscoveryShowResponse> items, boolean hasNext, String nextCursor) {
    public DiscoveryPageResponse {
        items = List.copyOf(items);
    }
}
