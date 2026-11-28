package com.ticketing.platform.catalog.api;

import java.util.List;
import java.util.UUID;

public record ShowSeatMapResponse(UUID showId, UUID venueId, UUID screenId, String currency,
                                  int totalSeats, int availableSeats, List<ShowSeatResponse> seats) {}
