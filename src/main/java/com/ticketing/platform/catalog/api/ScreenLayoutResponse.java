package com.ticketing.platform.catalog.api;

import java.util.List;

public record ScreenLayoutResponse(ScreenResponse screen, List<SeatResponse> seats) {}
