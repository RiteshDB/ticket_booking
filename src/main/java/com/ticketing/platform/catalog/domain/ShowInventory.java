package com.ticketing.platform.catalog.domain;

import com.ticketing.platform.common.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "show_inventories")
public class ShowInventory extends BaseEntity {
    @Column(name = "show_id", nullable = false, updatable = false)
    private UUID showId;
    @Column(name = "screen_id", nullable = false, updatable = false)
    private UUID screenId;
    @Column(nullable = false, length = 3, updatable = false)
    private String currency;
    @Column(name = "standard_price_minor", nullable = false, updatable = false)
    private long standardPriceMinor;
    @Column(name = "premium_price_minor", nullable = false, updatable = false)
    private long premiumPriceMinor;
    @Column(name = "seat_count", nullable = false, updatable = false)
    private int seatCount;

    protected ShowInventory() {}

    public ShowInventory(Show show, InventoryPricing pricing, int seatCount) {
        if (show.getId() == null || seatCount < 1 || seatCount > 1000) {
            throw new IllegalArgumentException("Persisted show and bounded seat count required.");
        }
        this.showId = show.getId();
        this.screenId = show.getScreenId();
        this.currency = pricing.currency();
        this.standardPriceMinor = pricing.standardPriceMinor();
        this.premiumPriceMinor = pricing.premiumPriceMinor();
        this.seatCount = seatCount;
    }

    public boolean hasPricing(InventoryPricing pricing) {
        return standardPriceMinor == pricing.standardPriceMinor()
                && premiumPriceMinor == pricing.premiumPriceMinor()
                && currency.equals(pricing.currency());
    }

    public UUID getShowId() { return showId; }
    public UUID getScreenId() { return screenId; }
    public String getCurrency() { return currency; }
    public int getSeatCount() { return seatCount; }
}
