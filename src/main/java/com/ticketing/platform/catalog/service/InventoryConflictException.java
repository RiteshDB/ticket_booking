package com.ticketing.platform.catalog.service;

public class InventoryConflictException extends RuntimeException {
    private final String code;

    private InventoryConflictException(String code, String detail) {
        super(detail);
        this.code = code;
    }

    public String getCode() { return code; }
    public static InventoryConflictException notReady() {
        return new InventoryConflictException("INVENTORY_NOT_READY",
                "This show's seat inventory has not been initialized.");
    }
    public static InventoryConflictException pricingLocked() {
        return new InventoryConflictException("INVENTORY_PRICING_LOCKED",
                "Inventory already exists with different pricing; it cannot be replaced.");
    }
    public static InventoryConflictException notFuture() {
        return new InventoryConflictException("SHOW_ALREADY_STARTED",
                "Cannot initialize new inventory for a show that has started.");
    }
    public static InventoryConflictException invalidLayout() {
        return new InventoryConflictException("PHYSICAL_LAYOUT_INVALID",
                "The screen's physical seat layout is incomplete or inconsistent.");
    }
    public static InventoryConflictException inconsistent() {
        return new InventoryConflictException("INVENTORY_INCONSISTENT",
                "The stored inventory is inconsistent; automatic regeneration is disabled.");
    }
}
