package com.ticketing.platform.catalog.api;

import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.UUID;

public record CreateShowRequest(
        @NotNull UUID eventId,
        @NotNull OffsetDateTime startsAt,
        @NotNull @Min(0) @Max(120) Integer turnaroundMinutes
) {}
