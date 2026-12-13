package com.ticketing.platform.booking.api;

import java.util.List;

public record BookingHistoryResponse(List<BookingSummary> items, boolean hasNext, String nextCursor) {
    public BookingHistoryResponse {
        items = List.copyOf(items);
    }
}
