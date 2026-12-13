package com.ticketing.platform.catalog.service;

public class InvalidDiscoveryQueryException extends RuntimeException {
    public InvalidDiscoveryQueryException() {
        super("Check the discovery filters, UTC time window, page size from 1 to 50, and cursor.");
    }
}

