package com.ticketing.platform.catalog.domain;

import java.math.BigDecimal;

public record InventoryPricing(long standardPriceMinor, long premiumPriceMinor, String currency) {
    public InventoryPricing {
        if (!"INR".equals(currency) || standardPriceMinor < 1 || standardPriceMinor > 10_000_000
                || premiumPriceMinor < standardPriceMinor || premiumPriceMinor > 10_000_000) {
            throw new InvalidInventoryPricingException();
        }
    }

    public static InventoryPricing from(BigDecimal standard, BigDecimal premium, String currency) {
        if (standard == null || premium == null) throw new InvalidInventoryPricingException();
        try {
            return new InventoryPricing(standard.longValueExact(), premium.longValueExact(), currency);
        } catch (ArithmeticException ex) {
            throw new InvalidInventoryPricingException();
        }
    }

    public long priceFor(SeatType type) {
        if (type == null) throw new InvalidInventoryPricingException();
        return switch (type) {
            case STANDARD -> standardPriceMinor;
            case PREMIUM -> premiumPriceMinor;
        };
    }
}
