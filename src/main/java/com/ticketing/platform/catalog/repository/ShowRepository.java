package com.ticketing.platform.catalog.repository;

import com.ticketing.platform.catalog.domain.Show;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface ShowRepository extends JpaRepository<Show, UUID> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Show s where s.id = :id")
    Optional<Show> lockForHolds(@Param("id") UUID id);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Show s where s.id = :id and s.screenId = :screenId")
    Optional<Show> lockForInventory(@Param("id") UUID id, @Param("screenId") UUID screenId);

    Optional<Show> findByIdAndScreenId(UUID id, UUID screenId);

    @Query("select s from Show s where s.screenId = :screenId "
            + "and s.startsAt >= :from and s.startsAt < :to")
    Page<Show> findStartingInWindow(@Param("screenId") UUID screenId,
                                    @Param("from") Instant from, @Param("to") Instant to, Pageable pageable);
}
