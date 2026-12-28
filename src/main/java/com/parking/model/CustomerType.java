package com.parking.model;

/**
 * Phân nhóm 4 đối tượng khách hàng thực tế trong bãi đỗ xe phức hợp.
 */
public enum CustomerType {
    TRANSIENT("Guest"),
    RESIDENT("Resident"),
    VIP("VIP"),
    PRE_BOOKING("Pre-Booked");

    private final String displayName;

    CustomerType(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
