package com.parking.model;

/**
 * Trạng thái vòng đời chi tiết của một phiên gửi xe (không chỉ Active / Completed).
 */
public enum SessionState {
    ROAMING("Đang tìm chỗ"),
    PARKED("Đang đỗ"),
    CHARGING_EV("Đang sạc EV"),
    PAID_EXITING("Đã thanh toán (Ra cổng)"),
    COMPLETED("Đã hoàn tất");

    private final String displayName;

    SessionState(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
