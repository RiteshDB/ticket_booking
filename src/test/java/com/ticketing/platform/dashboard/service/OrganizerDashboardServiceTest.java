package com.ticketing.platform.dashboard.service;

import com.ticketing.platform.catalog.domain.EventType;
import com.ticketing.platform.common.time.DatabaseTime;
import com.ticketing.platform.dashboard.api.OrganizerShowResponse;
import com.ticketing.platform.dashboard.api.OrganizerShowResponse.*;
import com.ticketing.platform.dashboard.repository.OrganizerDashboardRepository;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OrganizerDashboardServiceTest {
    private final OrganizerDashboardRepository repository = mock(OrganizerDashboardRepository.class);
    private final DatabaseTime time = mock(DatabaseTime.class);
    private final OrganizerShowCursor cursors = new OrganizerShowCursor();
    private final OrganizerDashboardService service = new OrganizerDashboardService(repository, cursors, time);
    private final Instant now = Instant.parse("2027-01-01T00:00:00Z");
    private final UUID owner = UUID.randomUUID();

    private List<OrganizerShowResponse> rows(int count) {
        var rows = new ArrayList<OrganizerShowResponse>();
        for (int i = 0; i < count; i++) {
            rows.add(new OrganizerShowResponse(UUID.randomUUID(), now.plusSeconds(3600L * (i + 1)),
                    now.plusSeconds(3600L * (i + 2)), new EventSummary(UUID.randomUUID(), "T", EventType.MOVIE),
                    new VenueSummary(UUID.randomUUID(), "V", "Pune"), new ScreenSummary(UUID.randomUUID(), "S"),
                    true, "INR", 6, 1, 0, 5, 25000));
        }
        return rows;
    }

    @Test
    void fetchesOneExtraRowAndCursorsFromTheLastEmittedRow() {
        when(time.now()).thenReturn(now);
        var found = rows(3);
        when(repository.shows(any(), isNull(), eq(now), eq(3))).thenReturn(found);
        var page = service.shows(owner, null, null, "2", null);
        assertThat(page.items()).containsExactlyElementsOf(found.subList(0, 2));
        assertThat(page.hasNext()).isTrue();
        var key = cursors.decode(page.nextCursor(), OrganizerShowQuery.parse(owner, null, null, null));
        assertThat(key.showId()).isEqualTo(found.get(1).showId());
    }

    @Test
    void exactFullPageHasNoCursor() {
        when(time.now()).thenReturn(now);
        when(repository.shows(any(), any(), any(), anyInt())).thenReturn(rows(2));
        var page = service.shows(owner, null, null, "2", null);
        assertThat(page.hasNext()).isFalse();
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void queriesAreScopedToTheActorAndUseOneClockReading() {
        when(time.now()).thenReturn(now);
        when(repository.shows(any(), any(), any(), anyInt())).thenReturn(List.of());
        service.shows(owner, null, null, null, null);
        verify(repository).shows(argThat(q -> q.ownerId().equals(owner) && q.limit() == 20), isNull(), eq(now), eq(21));
        verify(time, times(1)).now();
    }

    @Test
    void invalidInputNeverReachesTheRepository() {
        assertThatThrownBy(() -> service.shows(owner, null, null, "0", null)).isInstanceOf(InvalidDashboardQueryException.class);
        assertThatThrownBy(() -> service.shows(owner, null, null, null, "bad!")).isInstanceOf(InvalidDashboardQueryException.class);
        verifyNoInteractions(repository);
    }

    @Test
    void summaryUsesTheActorAndTheDatabaseClock() {
        when(time.now()).thenReturn(now);
        service.summary(owner);
        verify(repository).summary(owner, now);
    }
}
