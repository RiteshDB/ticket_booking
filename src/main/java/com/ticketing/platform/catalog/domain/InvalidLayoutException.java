package com.ticketing.platform.catalog.domain;

public class InvalidLayoutException extends RuntimeException {
    public InvalidLayoutException() {
        super("Use a nonblank screen name up to 80 characters, 1-26 rows, "
                + "1-40 seats per row, at most 1000 seats, and a supported seat type.");
    }
}
