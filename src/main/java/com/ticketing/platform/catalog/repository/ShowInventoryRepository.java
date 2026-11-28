package com.ticketing.platform.catalog.repository;

import com.ticketing.platform.catalog.domain.ShowInventory;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import java.util.UUID;

public interface ShowInventoryRepository extends JpaRepository<ShowInventory, UUID> {
    Optional<ShowInventory> findByShowId(UUID showId);
}
