package com.ticketing.platform.catalog.service;

import com.ticketing.platform.catalog.api.DiscoveryShowResponse;
import com.ticketing.platform.catalog.api.DiscoveryShowResponse.*;
import com.ticketing.platform.catalog.domain.EventType;
import com.ticketing.platform.catalog.repository.DiscoveryRepository;
import com.ticketing.platform.common.time.DatabaseTime;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DiscoveryServiceTest {
    private final DiscoveryRepository repository = mock(DiscoveryRepository.class);
    private final DatabaseTime time = mock(DatabaseTime.class);
    private final DiscoveryCursor cursors = new DiscoveryCursor();
    private final DiscoveryService service = new DiscoveryService(repository, cursors, time);
    private final Instant now = Instant.parse("2027-01-01T00:00:00Z");

    private List<DiscoveryShowResponse> rows(int count) {
        var rows = new ArrayList<DiscoveryShowResponse>();
        for (int i = 0; i < count; i++) {
            rows.add(new DiscoveryShowResponse(UUID.randomUUID(), now.plusSeconds(3600L * (i + 1)),
                    now.plusSeconds(3600L * (i + 2)),
                    new EventSummary(UUID.randomUUID(), "T", EventType.MOVIE, "English", 90),
                    new VenueSummary(UUID.randomUUID(), "V", "Pune", "Asia/Kolkata"),
                    new ScreenSummary(UUID.randomUUID(), "S"), "INR", 100L, 200L, 5, 6, Availability.AVAILABLE));
        }
        return rows;
    }

    @Test
    void fetchesOneExtraRowAndCursorsFromTheLastEmittedRow() {
        when(time.now()).thenReturn(now);
        var found = rows(3);
        when(repository.find(any(), isNull(), eq(now), eq(3))).thenReturn(found);
        var page = service.search("Pune", null, null, null, null, null, "2", null);
        assertThat(page.items()).containsExactlyElementsOf(found.subList(0, 2));
        assertThat(page.hasNext()).isTrue();
        var key = cursors.decode(page.nextCursor(), DiscoveryQuery.parse("Pune", null, null, null, null, null, null));
        assertThat(key.showId()).isEqualTo(found.get(1).showId());
        assertThat(key.startsAt()).isEqualTo(found.get(1).startsAt());
    }

    @Test
    void exactFullPageHasNoCursor() {
        when(time.now()).thenReturn(now);
        when(repository.find(any(), any(), any(), anyInt())).thenReturn(rows(2));
        var page = service.search(null, null, null, null, null, null, "2", null);
        assertThat(page.items()).hasSize(2);
        assertThat(page.hasNext()).isFalse();
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void passesDecodedCursorAndUsesOneClockReading() {
        when(time.now()).thenReturn(now);
        when(repository.find(any(), any(), any(), anyInt())).thenReturn(List.of());
        var query = DiscoveryQuery.parse("Pune", null, null, null, null, null, null);
        var key = new DiscoveryCursor.Key(now.plusSeconds(60), UUID.randomUUID());
        service.search("Pune", null, null, null, null, null, null, cursors.encode(query, key));
        var captured = ArgumentCaptor.forClass(DiscoveryCursor.Key.class);
        verify(repository).find(any(), captured.capture(), eq(now), eq(21));
        assertThat(captured.getValue()).isEqualTo(key);
        verify(time, times(1)).now();
    }

    @Test
    void invalidInputNeverReachesTheRepository() {
        assertThatThrownBy(() -> service.search(null, null, null, null, null, null, "0", null))
                .isInstanceOf(InvalidDiscoveryQueryException.class);
        assertThatThrownBy(() -> service.search("Pune", null, null, null, null, null, null, "bad!"))
                .isInstanceOf(InvalidDiscoveryQueryException.class);
        verifyNoInteractions(repository);
    }
}

