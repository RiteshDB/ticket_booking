package com.ticketing.platform.dashboard.api;

/** Totals for the caller's own venues and events. Money values are INR minor units. */
public record OrganizerSummaryResponse(long venues, long events, long upcomingShows,
                                       long upcomingBookedSeats, long upcomingBookedValueMinor, long upcomingActiveBookings,
                                       String currency) {}

