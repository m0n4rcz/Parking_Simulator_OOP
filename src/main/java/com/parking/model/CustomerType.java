package com.parking.model;

/**
 * Phân nhóm 4 đối tượng khách hàng thực tế trong bãi đỗ xe phức hợp.
 */
public enum CustomerType {
    TRANSIENT("Khách vãng lai"),
    RESIDENT("Cư dân / Vé tháng"),
    VIP("Khách VIP cố định"),
    PRE_BOOKING("Đặt chỗ trước");

    private final String displayName;

    CustomerType(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
