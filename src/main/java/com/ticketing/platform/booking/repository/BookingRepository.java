package com.ticketing.platform.booking.repository;

import com.ticketing.platform.booking.domain.Booking;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import java.util.UUID;

public interface BookingRepository extends JpaRepository<Booking, UUID> {
    Optional<Booking> findByHoldId(UUID holdId);
    Optional<Booking> findByIdAndCustomerId(UUID id, UUID customerId);
}
