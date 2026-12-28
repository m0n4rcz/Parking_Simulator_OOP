package com.parking.model;

/**
 * Phân khu chức năng của ô đỗ theo cấu trúc 3 tầng phức hợp (TTTM + Chung cư).
 */
public enum SpotZoneType {
    STANDARD("Regular (Guest)", false, false),
    EV_CHARGING("EV Charging", false, true),
    RESERVED_BAY("Reserved", true, false),
    MIXED_QUOTA("Shared (Resident Priority)", false, false),
    VIP_DEDICATED("VIP Only", true, false),
    RESIDENT_ONLY("Resident Only", false, false);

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
