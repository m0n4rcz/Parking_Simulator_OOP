package com.parking.model;

import java.time.LocalDateTime;

/**
 * Biển số nằm trong danh sách đen (Blacklist) - xe nợ phí, vi phạm nặng hoặc gây mất an ninh.
 */
public class BlacklistEntry {
    private final String licensePlate;
    private final String reason;
    private final LocalDateTime createdAt;

    public BlacklistEntry(String licensePlate, String reason, LocalDateTime createdAt) {
        if (licensePlate == null || licensePlate.isBlank()) {
            throw new IllegalArgumentException("Biển số Blacklist không được để trống!");
        }
        String normalized = Vehicle.normalizeDisplayPlate(licensePlate);
        if (Vehicle.canonicalPlate(normalized).length() < 4) {
            throw new IllegalArgumentException("Biển số Blacklist không hợp lệ (quá ngắn): " + licensePlate);
        }
        if (createdAt == null) {
            throw new IllegalArgumentException("Thời gian thêm Blacklist không được null!");
        }
        this.licensePlate = normalized;
        this.reason = (reason != null && !reason.isBlank()) ? reason.trim() : "Vi phạm quy định bãi xe";
        this.createdAt = createdAt;
    }

    public String getLicensePlate() { return licensePlate; }
    public String getCanonicalPlate() { return Vehicle.canonicalPlate(licensePlate); }
    public String getReason() { return reason; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
