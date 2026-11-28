package com.ticketing.platform.catalog.service;

public class ShowOverlapException extends RuntimeException {
    public ShowOverlapException() {
        super("This screen is already occupied during part of the requested show or turnaround.");
    }
}

