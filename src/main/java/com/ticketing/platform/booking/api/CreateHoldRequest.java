package com.ticketing.platform.booking.api;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record CreateHoldRequest(@NotNull UUID requestId,
                                @NotNull @Size(min = 1, max = 10) List<@NotNull UUID> showSeatIds) {}

