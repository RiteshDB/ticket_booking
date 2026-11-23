package com.ticketing.platform.catalog.repository;

import com.ticketing.platform.catalog.domain.Venue;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.UUID;

public interface VenueRepository extends JpaRepository<Venue, UUID> {
    @Query("select v from Venue v where lower(v.city) = lower(:city)")
    Page<Venue> findInCity(@Param("city") String city, Pageable pageable);
}
