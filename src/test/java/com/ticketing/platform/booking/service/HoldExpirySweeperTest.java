package com.ticketing.platform.booking.service;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.UUID;
import static org.mockito.Mockito.*;

class HoldExpirySweeperTest {
    @Test
    void failureForOneShowDoesNotStopTheRemainingBatch() {
        var holds = mock(SeatHoldService.class);
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        when(holds.dueShowIds()).thenReturn(List.of(first, second));
        doThrow(new IllegalStateException("Test failure")).when(holds).expireShow(first);
        new HoldExpirySweeper(holds).sweep();
        verify(holds).expireShow(first);
        verify(holds).expireShow(second);
    }
}
