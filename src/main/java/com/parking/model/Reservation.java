package com.parking.model;

import java.time.LocalDateTime;

/**
 * Đơn đặt chỗ trước (Pre-Booking) gắn với ô RESERVED và khóa gập mặt đất.
 * Có thời hạn giữ chỗ (expiresAt): quá giờ không tới sẽ tự chuyển EXPIRED_NO_SHOW, thu phí cọc và nhả ô.
 */
public class Reservation {
    public enum Status {
        ACTIVE("Đang giữ chỗ"),
        FULFILLED("Đã nhận chỗ"),
        EXPIRED_NO_SHOW("Hủy do quá giờ (No-show)"),
        CANCELLED("Đã hủy");

        private final String displayName;

        Status(String displayName) {
            this.displayName = displayName;
        }

        public String getDisplayName() {
            return displayName;
        }
    }

    private final long reservationId;
    private final String bookingCode;
    private final String licensePlate;
    private final String vehicleType;
    private final boolean electric;
    private String spotId;
    private final LocalDateTime createdAt;
    private final LocalDateTime expiresAt;
    private final long depositFee;
    private Status status;

    public Reservation(long reservationId,
                       String bookingCode,
                       String licensePlate,
                       String vehicleType,
                       boolean electric,
                       String spotId,
                       LocalDateTime createdAt,
                       LocalDateTime expiresAt,
                       long depositFee,
                       Status status) {
        this.reservationId = reservationId;
        this.bookingCode = bookingCode != null ? bookingCode.trim().toUpperCase() : String.format("BK-%04d", reservationId);
        this.licensePlate = Vehicle.normalizeDisplayPlate(licensePlate);
        this.vehicleType = vehicleType != null ? vehicleType.trim().toUpperCase() : "CAR";
        this.electric = electric;
        this.spotId = spotId != null ? spotId.trim().toUpperCase() : "";
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.depositFee = Math.max(0L, depositFee);
        this.status = status != null ? status : Status.ACTIVE;
    }

    public long getReservationId() { return reservationId; }
    public String getBookingCode() { return bookingCode; }
    public String getLicensePlate() { return licensePlate; }
    public String getCanonicalPlate() { return Vehicle.canonicalPlate(licensePlate); }
    public String getVehicleType() { return vehicleType; }
    public boolean isElectric() { return electric; }
    public String getSpotId() { return spotId; }
    public void setSpotId(String spotId) { this.spotId = spotId.trim().toUpperCase(); }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public long getDepositFee() { return depositFee; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }

    public boolean isActive() {
        return status == Status.ACTIVE;
    }

    public boolean isExpiredAt(LocalDateTime now) {
        return isActive() && expiresAt != null && now != null && now.isAfter(expiresAt);
    }
}
