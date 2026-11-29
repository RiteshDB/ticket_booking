package com.ticketing.platform.booking.domain;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;

public final class HoldSelection {
    private HoldSelection() {}

    public static List<UUID> normalize(UUID requestId, List<UUID> ids) {
        if (requestId == null || ids == null || ids.isEmpty() || ids.size() > 10
                || ids.stream().anyMatch(java.util.Objects::isNull)
                || new HashSet<>(ids).size() != ids.size()) {
            throw new InvalidHoldRequestException();
        }
        return ids.stream().sorted().toList();
    }
}
