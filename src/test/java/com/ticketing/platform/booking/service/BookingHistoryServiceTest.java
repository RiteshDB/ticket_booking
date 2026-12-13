package com.ticketing.platform.booking.service;

import com.ticketing.platform.booking.api.BookingSummary;
import com.ticketing.platform.booking.domain.BookingStatus;
import com.ticketing.platform.booking.repository.BookingHistoryRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class BookingHistoryServiceTest {
    private final BookingHistoryRepository repository = mock(BookingHistoryRepository.class);
    private final BookingHistoryCursor cursors = new BookingHistoryCursor();
    private final BookingHistoryService service = new BookingHistoryService(repository, cursors);
    private final UUID customer = UUID.randomUUID();

    @Test
    void defaultsToTwentyAndFetchesOnlyOneLookaheadRow() {
        when(repository.find(customer, null, null, 21)).thenReturn(List.of());
        var response = service.list(customer, null, null, null);
        assertThat(response.items()).isEmpty();
        assertThat(response.hasNext()).isFalse();
        assertThat(response.nextCursor()).isNull();
        verify(repository).find(customer, null, null, 21);
    }

    @Test
    void emitsCursorForLastReturnedRowRatherThanLookahead() {
        var first = summary(); var second = summary(); var extra = summary();
        when(repository.find(customer, BookingStatus.CONFIRMED, null, 3))
                .thenReturn(List.of(first, second, extra));
        var response = service.list(customer, "CONFIRMED", "2", null);
        assertThat(response.items()).containsExactly(first, second);
        assertThat(response.hasNext()).isTrue();
        assertThat(cursors.decode(response.nextCursor(), customer, BookingStatus.CONFIRMED))
                .isEqualTo(new BookingHistoryCursor.Key(second.confirmedAt(), second.id()));
        assertThatThrownBy(() -> response.items().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void exactPageSizeDoesNotAdvertiseAnotherPage() {
        when(repository.find(customer, null, null, 2)).thenReturn(List.of(summary()));
        var response = service.list(customer, null, "1", null);
        assertThat(response.hasNext()).isFalse();
        assertThat(response.nextCursor()).isNull();
    }

    @Test
    void maximumPageSizeAndDecodedBoundaryReachRepository() {
        var key = new BookingHistoryCursor.Key(Instant.parse("2026-01-01T00:00:00Z"), UUID.randomUUID());
        String token = cursors.encode(customer, BookingStatus.CANCELLED, key);
        when(repository.find(customer, BookingStatus.CANCELLED, key, 101)).thenReturn(List.of());
        service.list(customer, "CANCELLED", "100", token);
        verify(repository).find(customer, BookingStatus.CANCELLED, key, 101);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0", "-1", "101", "01", " 2", "2 ", "1.5", "NaN", "999999999999999999"})
    void invalidLimitDoesNotReachDatabase(String value) {
        assertThatThrownBy(() -> service.list(customer, null, value, null))
                .isInstanceOf(InvalidBookingHistoryQueryException.class);
        verifyNoInteractions(repository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "confirmed", "ALL", "PENDING", "CONFIRMED,CANCELLED", "CANCELLED "})
    void invalidStatusDoesNotReachDatabase(String value) {
        assertThatThrownBy(() -> service.list(customer, value, "20", null))
                .isInstanceOf(InvalidBookingHistoryQueryException.class);
        verifyNoInteractions(repository);
    }

    @Test
    void invalidCursorDoesNotReachDatabase() {
        assertThatThrownBy(() -> service.list(customer, null, "20", "invalid!"))
                .isInstanceOf(InvalidBookingHistoryQueryException.class);
        verifyNoInteractions(repository);
    }

    private BookingSummary summary() {
        return new BookingSummary(UUID.randomUUID(), UUID.randomUUID(), BookingStatus.CONFIRMED,
                Instant.parse("2026-01-01T00:00:00Z"), null, "INR", 1, 25000);
    }
}
