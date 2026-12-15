package com.parking.model;

import java.time.LocalDateTime;

/**
 * Hợp đồng vé tháng Cư dân (RESIDENT) hoặc Khách VIP cố định 24/7 (VIP).
 * Hỗ trợ xác thực 2FA (cardId + licensePlate), hạn đóng phí, bậc xe 1/2, chống dùng trùng (Anti-Passback),
 * khóa chống trộm (Vehicle Lock) và cộng dồn hóa đơn điện sạc EV hàng tháng.
 */
public class Subscription {
    private final long subId;
    private final String apartmentCode;
    private final String holderName;
    private final String cardId;
    private final String licensePlate;
    private final String vehicleType;
    private final boolean electric;
    private final CustomerType customerType; // RESIDENT hoặc VIP
    private final int vehicleRank;           // 1 = xe đầu tiên ưu đãi, 2 = xe thứ hai giá cao hơn
    private final long monthlyFee;
    private LocalDateTime validUntil;
    private String assignedSpotId;           // non-null nếu là VIP cố định 24/7
    private boolean vehicleLocked;           // Vehicle Lock (khóa cổng ra chống trộm)
    private boolean active;
    private long monthlyEvBillVnd;

    public Subscription(long subId,
                        String apartmentCode,
                        String holderName,
                        String cardId,
                        String licensePlate,
                        String vehicleType,
                        boolean electric,
                        CustomerType customerType,
                        int vehicleRank,
                        long monthlyFee,
                        LocalDateTime validUntil,
                        String assignedSpotId,
                        boolean vehicleLocked,
                        boolean active,
                        long monthlyEvBillVnd) {
        this.subId = subId;
        this.apartmentCode = apartmentCode != null ? apartmentCode.trim().toUpperCase() : "N/A";
        this.holderName = holderName != null ? holderName.trim() : "Cư dân";
        this.cardId = cardId != null ? cardId.trim().toUpperCase() : "";
        this.licensePlate = Vehicle.normalizeDisplayPlate(licensePlate);
        this.vehicleType = vehicleType != null ? vehicleType.trim().toUpperCase() : "CAR";
        this.electric = electric;
        this.customerType = (customerType == CustomerType.VIP) ? CustomerType.VIP : CustomerType.RESIDENT;
        this.vehicleRank = Math.max(1, vehicleRank);
        this.monthlyFee = Math.max(0L, monthlyFee);
        this.validUntil = validUntil;
        this.assignedSpotId = (assignedSpotId != null && !assignedSpotId.isBlank())
                ? assignedSpotId.trim().toUpperCase() : null;
        this.vehicleLocked = vehicleLocked;
        this.active = active;
        this.monthlyEvBillVnd = Math.max(0L, monthlyEvBillVnd);
    }

    public long getSubId() { return subId; }
    public String getApartmentCode() { return apartmentCode; }
    public String getHolderName() { return holderName; }
    public String getCardId() { return cardId; }
    public String getLicensePlate() { return licensePlate; }
    public String getCanonicalPlate() { return Vehicle.canonicalPlate(licensePlate); }
    public String getVehicleType() { return vehicleType; }
    public boolean isElectric() { return electric; }
    public CustomerType getCustomerType() { return customerType; }
    public int getVehicleRank() { return vehicleRank; }
    public long getMonthlyFee() { return monthlyFee; }
    public LocalDateTime getValidUntil() { return validUntil; }
    public void setValidUntil(LocalDateTime validUntil) { this.validUntil = validUntil; }
    public String getAssignedSpotId() { return assignedSpotId; }
    public void setAssignedSpotId(String assignedSpotId) { this.assignedSpotId = assignedSpotId; }
    public boolean isVehicleLocked() { return vehicleLocked; }
    public void setVehicleLocked(boolean vehicleLocked) { this.vehicleLocked = vehicleLocked; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public long getMonthlyEvBillVnd() { return monthlyEvBillVnd; }
    public void addMonthlyEvBillVnd(long amount) {
        if (amount > 0) this.monthlyEvBillVnd += amount;
    }

    public boolean isValidAt(LocalDateTime time) {
        return active && validUntil != null && time != null && !time.isAfter(validUntil);
    }

    public boolean matchesCard(String providedCardId) {
        return providedCardId != null && !providedCardId.isBlank()
                && this.cardId.equalsIgnoreCase(providedCardId.trim());
    }
}
