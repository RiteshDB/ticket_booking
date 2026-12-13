package com.ticketing.platform.dashboard.service;

public class InvalidDashboardQueryException extends RuntimeException {
    public InvalidDashboardQueryException() {
        super("Check the UTC time window, page size from 1 to 50, and cursor.");
    }
}

