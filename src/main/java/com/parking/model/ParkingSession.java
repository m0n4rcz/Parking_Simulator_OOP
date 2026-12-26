package com.parking.model;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;

/**
 * Phiên gửi xe đầy đủ cho hệ thống quản lý bãi xe phức hợp 4 nhóm khách hàng.
 * Lưu đầy đủ mã vé, loại khách, thẻ 2FA, trạng thái vòng đời, Vehicle Lock, sạc EV, Pay-on-Foot và hóa đơn.
 */
public class ParkingSession {
    private final long sessionId;
    private final String licensePlate;
    private final String vehicleType;
    private String spotId;
    private final LocalDateTime entryTime;
    private LocalDateTime exitTime;
    private Long fee;

    // Thông tin nghiệp vụ mở rộng
    private int slotIndex = 0; // Vị trí con trong ô Multi-Slot (0, 1, 2)
    private String ticketCode;
    private CustomerType customerType = CustomerType.TRANSIENT;
    private String cardId;
    private boolean electric;
    private SessionState state = SessionState.PARKED;
    private String suggestedSpotId;
    private int floorNumber = 1;
    private boolean floorOnlyResident; // Tầng cư dân không gắn cảm biến từng ô

    // Bảo mật & An ninh
    private boolean vehicleLocked; // Vehicle Lock (0đ phần cứng)
    private String violationType;  // EV_SPOT_VIOLATION, WRONG_SPOT, RESERVED_VIOLATION...
    private boolean lostTicket;
    private String voucherCode;

    // Trạng thái sạc xe điện (EV)
    private boolean evCardSwiped;
    private double evStartBatteryPct = 35.0;
    private double evCurrentBatteryPct = 35.0;
    private double evKwhDelivered = 0.0;
    private LocalDateTime evFullSince;

    // Pay-on-Foot & Thanh toán chi tiết
    private LocalDateTime paidAt;
    private long payOnFootPaidAmount; // Số tiền đã chốt & thanh toán tại ki-ốt Pay-on-Foot
    private long prepaidDeposit;
    private long parkingFee;
    private long evFee;
    private long idleFee;
    private long penaltyFee;
    private long discountFee;
    private String feeStrategyName;
    private double entrySurgeMultiplier = 1.0;
    private PaymentMethod paymentMethod = PaymentMethod.CASH;
    private String feeBreakdown;

    public ParkingSession(long sessionId, String licensePlate, String vehicleType,
                          String spotId, LocalDateTime entryTime) {
        if (licensePlate == null || licensePlate.trim().isEmpty()) {
            throw new IllegalArgumentException("Biển số xe không được để trống!");
        }
        if (spotId == null || spotId.trim().isEmpty()) {
            throw new IllegalArgumentException("Mã ô đỗ không được để trống!");
        }
        if (entryTime == null) {
            throw new IllegalArgumentException("Thời gian vào không được null!");
        }
        this.sessionId = sessionId;
        this.licensePlate = Vehicle.normalizeDisplayPlate(licensePlate);
        this.vehicleType = vehicleType;
        this.spotId = spotId;
        this.suggestedSpotId = spotId;
        this.entryTime = entryTime;
        this.exitTime = null;
        this.fee = null;
        this.ticketCode = String.format("TKT-%04d", sessionId);
        this.electric = vehicleType != null && vehicleType.toUpperCase().startsWith("ELECTRIC_");
        this.floorNumber = parseFloorFromSpotId(spotId);
    }

    public ParkingSession(long sessionId, String licensePlate, String vehicleType,
                          String spotId, LocalDateTime entryTime, LocalDateTime exitTime, Long fee) {
        this(sessionId, licensePlate, vehicleType, spotId, entryTime);
        this.exitTime = exitTime;
        this.fee = fee;
        if (exitTime != null) {
            this.state = SessionState.COMPLETED;
        }
    }

    private static int parseFloorFromSpotId(String spotId) {
        if (spotId != null && spotId.length() >= 2 && spotId.charAt(0) == 'F' && Character.isDigit(spotId.charAt(1))) {
            return Character.getNumericValue(spotId.charAt(1));
        }
        return 1;
    }

    public long getSessionId() { return sessionId; }
    public String getLicensePlate() { return licensePlate; }
    public String getVehicleType() { return vehicleType; }
    public String getSpotId() { return spotId; }
    public void setSpotId(String spotId) {
        if (spotId != null && !spotId.isBlank()) {
            this.spotId = spotId.trim().toUpperCase();
            this.floorNumber = parseFloorFromSpotId(this.spotId);
        }
    }
    public LocalDateTime getEntryTime() { return entryTime; }
    public LocalDateTime getExitTime() { return exitTime; }
    public Long getFee() { return fee; }

    public int getSlotIndex() { return slotIndex; }
    public void setSlotIndex(int slotIndex) { this.slotIndex = Math.max(0, slotIndex); }

    public String getTicketCode() { return ticketCode; }
    public void setTicketCode(String ticketCode) { this.ticketCode = ticketCode; }

    public CustomerType getCustomerType() { return customerType; }
    public void setCustomerType(CustomerType customerType) {
        if (customerType != null) this.customerType = customerType;
    }

    public String getCardId() { return cardId; }
    public void setCardId(String cardId) { this.cardId = cardId; }

    public boolean isElectric() { return electric; }
    public void setElectric(boolean electric) { this.electric = electric; }

    public SessionState getState() { return state; }
    public void setState(SessionState state) {
        if (state != null) this.state = state;
    }

    public String getSuggestedSpotId() { return suggestedSpotId; }
    public void setSuggestedSpotId(String suggestedSpotId) { this.suggestedSpotId = suggestedSpotId; }

    public int getFloorNumber() { return floorNumber; }
    public void setFloorNumber(int floorNumber) { this.floorNumber = floorNumber; }

    public boolean isFloorOnlyResident() { return floorOnlyResident; }
    public void setFloorOnlyResident(boolean floorOnlyResident) { this.floorOnlyResident = floorOnlyResident; }

    public boolean isVehicleLocked() { return vehicleLocked; }
    public void setVehicleLocked(boolean vehicleLocked) { this.vehicleLocked = vehicleLocked; }

    public String getViolationType() { return violationType; }
    public void setViolationType(String violationType) { this.violationType = violationType; }

    public boolean isLostTicket() { return lostTicket; }
    public void setLostTicket(boolean lostTicket) { this.lostTicket = lostTicket; }

    public String getVoucherCode() { return voucherCode; }
    public void setVoucherCode(String voucherCode) { this.voucherCode = voucherCode; }

    public boolean isEvCardSwiped() { return evCardSwiped; }
    public void setEvCardSwiped(boolean evCardSwiped) { this.evCardSwiped = evCardSwiped; }

    public double getEvStartBatteryPct() { return evStartBatteryPct; }
    public void setEvStartBatteryPct(double evStartBatteryPct) { this.evStartBatteryPct = evStartBatteryPct; }

    public double getEvCurrentBatteryPct() { return evCurrentBatteryPct; }
    public void setEvCurrentBatteryPct(double evCurrentBatteryPct) { this.evCurrentBatteryPct = evCurrentBatteryPct; }

    public double getEvKwhDelivered() { return evKwhDelivered; }
    public void setEvKwhDelivered(double evKwhDelivered) { this.evKwhDelivered = evKwhDelivered; }

    public LocalDateTime getEvFullSince() { return evFullSince; }
    public void setEvFullSince(LocalDateTime evFullSince) { this.evFullSince = evFullSince; }

    public LocalDateTime getPaidAt() { return paidAt; }
    public void setPaidAt(LocalDateTime paidAt) { this.paidAt = paidAt; }

    public long getPayOnFootPaidAmount() { return payOnFootPaidAmount; }
    public void setPayOnFootPaidAmount(long payOnFootPaidAmount) { this.payOnFootPaidAmount = Math.max(0L, payOnFootPaidAmount); }

    public long getPrepaidDeposit() { return prepaidDeposit; }
    public void setPrepaidDeposit(long prepaidDeposit) { this.prepaidDeposit = Math.max(0L, prepaidDeposit); }

    public long getParkingFee() { return parkingFee; }
    public void setParkingFee(long parkingFee) { this.parkingFee = parkingFee; }

    public long getEvFee() { return evFee; }
    public void setEvFee(long evFee) { this.evFee = evFee; }

    public long getIdleFee() { return idleFee; }
    public void setIdleFee(long idleFee) { this.idleFee = idleFee; }

    public long getPenaltyFee() { return penaltyFee; }
    public void setPenaltyFee(long penaltyFee) { this.penaltyFee = penaltyFee; }

    public long getDiscountFee() { return discountFee; }
    public void setDiscountFee(long discountFee) { this.discountFee = discountFee; }

    public String getFeeStrategyName() { return feeStrategyName; }
    public void setFeeStrategyName(String feeStrategyName) { this.feeStrategyName = feeStrategyName; }

    public double getEntrySurgeMultiplier() { return entrySurgeMultiplier; }
    public void setEntrySurgeMultiplier(double entrySurgeMultiplier) {
        this.entrySurgeMultiplier = entrySurgeMultiplier >= 0.5 ? entrySurgeMultiplier : 1.0;
    }

    public PaymentMethod getPaymentMethod() { return paymentMethod; }
    public void setPaymentMethod(PaymentMethod paymentMethod) {
        if (paymentMethod != null) this.paymentMethod = paymentMethod;
    }

    public String getFeeBreakdown() { return feeBreakdown; }
    public void setFeeBreakdown(String feeBreakdown) { this.feeBreakdown = feeBreakdown; }

    public boolean isActive() {
        return exitTime == null;
    }

    public boolean isOverstay(LocalDateTime currentTime) {
        return isActive() && getDurationMinutes(currentTime) >= 24L * 60L;
    }

    public void completeSession(LocalDateTime exitTime, long calculatedFee) {
        if (!isActive()) {
            throw new IllegalStateException("Phiên gửi xe này đã kết thúc trước đó!");
        }
        if (exitTime == null || exitTime.isBefore(this.entryTime)) {
            throw new IllegalArgumentException("Thời gian ra không hợp lệ (phải sau thời gian vào)!");
        }
        if (calculatedFee < 0) {
            throw new IllegalArgumentException("Tiền phí gửi xe không thể âm!");
        }
        this.exitTime = exitTime;
        this.fee = calculatedFee;
        this.state = SessionState.COMPLETED;
    }

    public long getDurationMinutes(LocalDateTime currentTime) {
        LocalDateTime end = (this.exitTime != null) ? this.exitTime : currentTime;
        if (end == null || end.isBefore(entryTime)) {
            return 0;
        }
        return Math.max(0, Duration.between(entryTime, end).toMinutes());
    }

    /**
     * Tính số phút chiếm trụ sạc sau khi pin đầy 100% (cho Idle Fee).
     */
    public long getEvIdleMinutes(LocalDateTime currentTime) {
        if (evFullSince == null) {
            return 0;
        }
        LocalDateTime end = (this.exitTime != null) ? this.exitTime : currentTime;
        if (end == null || end.isBefore(evFullSince)) {
            return 0;
        }
        return Duration.between(evFullSince, end).toMinutes();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        ParkingSession that = (ParkingSession) o;
        return sessionId == that.sessionId;
    }

    @Override
    public int hashCode() {
        return Objects.hash(sessionId);
    }

    @Override
    public String toString() {
        return String.format("ParkingSession{id=%d, ticket='%s', xe='%s' (%s/%s), ô='%s', vào=%s, ra=%s, phí=%s VND}",
                sessionId, ticketCode, licensePlate, vehicleType, customerType, spotId, entryTime,
                exitTime != null ? exitTime.toString() : "ĐANG ĐỖ",
                fee != null ? fee.toString() : "Chưa thanh toán");
    }
}
