package com.parking.model;

/**
 * Phân khu chức năng của ô đỗ theo cấu trúc 3 tầng phức hợp (TTTM + Chung cư).
 */
public enum SpotZoneType {
    STANDARD("Thường (Vãng lai)", false, false),
    EV_CHARGING("Trạm sạc EV", false, true),
    RESERVED_BAY("Đặt chỗ trước", true, false),
    MIXED_QUOTA("Ô dùng chung (ưu tiên cư dân)", false, false),
    VIP_DEDICATED("VIP Cố định 24/7", true, false),
    RESIDENT_ONLY("Riêng Cư dân", false, false);

    private final String displayName;
    private final boolean defaultFloorLock;
    private final boolean defaultEvCharger;

    SpotZoneType(String displayName, boolean defaultFloorLock, boolean defaultEvCharger) {
        this.displayName = displayName;
        this.defaultFloorLock = defaultFloorLock;
        this.defaultEvCharger = defaultEvCharger;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean hasDefaultFloorLock() {
        return defaultFloorLock;
    }

    public boolean hasDefaultEvCharger() {
        return defaultEvCharger;
    }
}
