package com.ticketing.platform.catalog.domain;

public class InvalidEventException extends RuntimeException {
    public InvalidEventException() {
        super("Provide a title up to 150 characters, language up to 40 characters, "
                + "description up to 2000 characters, supported type, and duration of 1-600 minutes.");
    }
}
