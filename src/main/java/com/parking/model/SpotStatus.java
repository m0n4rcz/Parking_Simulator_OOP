package com.parking.model;

/**
 * Vòng đời trạng thái đầy đủ của một ô đỗ xe thực tế (State Machine).
 */
public enum SpotStatus {
    AVAILABLE("Trống"),
    RESERVED("Đã đặt trước"),
    OCCUPIED("Đang có xe"),
    MAINTENANCE("Đang bảo trì"),
    VIOLATION("Vi phạm đỗ sai"),
    ECO_SHUTDOWN("Đóng tiết kiệm ECO");

    private final String displayName;

    SpotStatus(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
