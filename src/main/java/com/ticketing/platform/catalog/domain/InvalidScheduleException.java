package com.ticketing.platform.catalog.domain;

public class InvalidScheduleException extends RuntimeException {
    public InvalidScheduleException() {
        super("Use an explicit UTC offset and whole-second precision for a future show "
                + "within 365 days, a 0-120 minute turnaround, and a valid listing window "
                + "of at most 31 days.");
    }
}

