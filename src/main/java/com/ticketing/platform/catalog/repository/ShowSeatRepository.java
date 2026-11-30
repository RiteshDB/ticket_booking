package com.ticketing.platform.catalog.repository;

import com.ticketing.platform.catalog.domain.ShowSeat;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface ShowSeatRepository extends JpaRepository<ShowSeat, UUID> {
    List<ShowSeat> findByBookingId(UUID bookingId);
    java.util.List<ShowSeat> findByHoldId(UUID holdId);
    List<ShowSeat> findByShowIdOrderByRowLabelAscSeatNumberAsc(UUID showId);
}

