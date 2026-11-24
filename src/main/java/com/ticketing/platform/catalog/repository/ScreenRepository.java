package com.ticketing.platform.catalog.repository;

import com.ticketing.platform.catalog.domain.Screen;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import java.util.UUID;

public interface ScreenRepository extends JpaRepository<Screen, UUID> {
    Page<Screen> findByVenueId(UUID venueId, Pageable pageable);
    Optional<Screen> findByIdAndVenueId(UUID id, UUID venueId);
}

