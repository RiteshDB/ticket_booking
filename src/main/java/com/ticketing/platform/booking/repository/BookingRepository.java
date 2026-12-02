package com.ticketing.platform.booking.repository;

import com.ticketing.platform.booking.domain.Booking;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Optional;
import java.util.UUID;

public interface BookingRepository extends JpaRepository<Booking, UUID> {
    @Query("select b.showId from Booking b where b.id = :id and b.customerId = :customerId")
    Optional<UUID> findOwnedShowId(@Param("id") UUID id, @Param("customerId") UUID customerId);
    Optional<Booking> findByHoldId(UUID holdId);
    Optional<Booking> findByIdAndCustomerId(UUID id, UUID customerId);
}

