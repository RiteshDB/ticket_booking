package com.ticketing.platform.booking.service;

import com.ticketing.platform.booking.api.BookingHistoryResponse;
import com.ticketing.platform.booking.domain.BookingStatus;
import com.ticketing.platform.booking.repository.BookingHistoryRepository;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.parameters.P;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class BookingHistoryService {
    private final BookingHistoryRepository history;
    private final BookingHistoryCursor cursors;

    public BookingHistoryService(BookingHistoryRepository history, BookingHistoryCursor cursors) {
        this.history = history;
        this.cursors = cursors;
    }

    @PreAuthorize("@holdAccess.isSelf(authentication, #customerId)")
    public BookingHistoryResponse list(@P("customerId") UUID customerId,
                                       String statusText, String limitText, String cursor) {
        BookingStatus status = parseStatus(statusText);
        int limit = parseLimit(limitText);
        var after = cursors.decode(cursor, customerId, status);
        var rows = history.find(customerId, status, after, limit + 1);
        boolean hasNext = rows.size() > limit;
        var items = rows.subList(0, Math.min(rows.size(), limit));
        String nextCursor = null;
        if (hasNext) {
            var last = items.getLast(); // Last emitted row, NOT the lookahead row.
            nextCursor = cursors.encode(customerId, status,
                    new BookingHistoryCursor.Key(last.confirmedAt(), last.id()));
        }
        return new BookingHistoryResponse(items, hasNext, nextCursor);
    }

    private static BookingStatus parseStatus(String value) {
        if (value == null) return null;
        try { return BookingStatus.valueOf(value); }
        catch (IllegalArgumentException ex) { throw new InvalidBookingHistoryQueryException(); }
    }

    private static int parseLimit(String value) {
        if (value == null) return 20;
        if (!value.matches("([1-9][0-9]?|100)")) throw new InvalidBookingHistoryQueryException();
        return Integer.parseInt(value);
    }
}
