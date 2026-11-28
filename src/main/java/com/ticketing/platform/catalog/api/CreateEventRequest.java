package com.ticketing.platform.catalog.api;

import com.ticketing.platform.catalog.domain.EventType;
import jakarta.validation.constraints.*;

public record CreateEventRequest(
        @NotBlank @Size(max = 150) String title,
        @NotNull EventType eventType,
        @Size(max = 2000) String description,
        @NotBlank @Size(max = 40) String language,
        @NotNull @Min(1) @Max(600) Integer durationMinutes
) {}

