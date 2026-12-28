package com.parking.model;

/**
 * Vòng đời trạng thái đầy đủ của một ô đỗ xe thực tế (State Machine).
 */
public enum SpotStatus {
    AVAILABLE("Open"),
    RESERVED("Reserved"),
    OCCUPIED("Occupied"),
    MAINTENANCE("Maintenance"),
    VIOLATION("Wrong Spot"),
    ECO_SHUTDOWN("Eco Off");

    private final String displayName;

    SpotStatus(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
