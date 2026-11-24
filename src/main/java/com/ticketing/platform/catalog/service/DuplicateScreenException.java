package com.ticketing.platform.catalog.service;

public class DuplicateScreenException extends RuntimeException {
    public DuplicateScreenException() {
        super("A screen with that name already exists in this venue.");
    }
}

