package com.ticketing.platform.catalog.repository;

import com.ticketing.platform.catalog.domain.Event;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;

public interface EventRepository extends JpaRepository<Event, UUID> {}
