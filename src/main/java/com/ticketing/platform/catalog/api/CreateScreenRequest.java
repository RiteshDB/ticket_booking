package com.ticketing.platform.catalog.api;

import com.ticketing.platform.catalog.domain.SeatType;
import jakarta.validation.constraints.*;

public record CreateScreenRequest(
        @NotBlank @Size(max = 80) String name,
        @NotNull @Min(1) @Max(26) Integer rows,
        @NotNull @Min(1) @Max(40) Integer seatsPerRow,
        @NotNull SeatType seatType
) {}
