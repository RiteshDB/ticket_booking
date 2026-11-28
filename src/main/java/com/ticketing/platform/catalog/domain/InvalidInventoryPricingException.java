package com.ticketing.platform.catalog.domain;

public class InvalidInventoryPricingException extends RuntimeException {
    public InvalidInventoryPricingException() {
        super("Use INR and whole minor-unit prices from 1 to 10000000, "
                + "with premium price at least the standard price.");
    }
}

