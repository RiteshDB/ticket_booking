package com.ticketing.platform.catalog.domain;

public class InvalidVenueException extends RuntimeException {
    public InvalidVenueException() {
        super("Unsupported venue time zone.");
    }
}

