package com.ticketing.platform.booking.repository;

import com.ticketing.platform.booking.domain.HoldStatus;
import com.ticketing.platform.booking.domain.SeatHold;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SeatHoldRepository extends JpaRepository<SeatHold, UUID> {
    Optional<SeatHold> findByShowIdAndCustomerIdAndRequestId(UUID showId, UUID customerId, UUID requestId);
    Optional<SeatHold> findByIdAndCustomerId(UUID id, UUID customerId);

    @Query("select h.showId from SeatHold h where h.id = :id and h.customerId = :customerId")
    Optional<UUID> findOwnedShowId(@Param("id") UUID id, @Param("customerId") UUID customerId);

    List<SeatHold> findByShowIdAndStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc(
            UUID showId, HoldStatus status, Instant now);

    @Query("select h.showId from SeatHold h where h.status = :status and h.expiresAt <= :now "
            + "group by h.showId order by min(h.expiresAt), h.showId")
    List<UUID> findDueShowIds(@Param("status") HoldStatus status, @Param("now") Instant now,
                              Pageable pageable);
}
