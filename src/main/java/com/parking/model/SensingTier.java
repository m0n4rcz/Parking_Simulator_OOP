package com.parking.model;

/**
 * 4 mức tự động hóa mẫu (không gắn cứng số ô hay số tầng).
 * Chi phí đầu tư và bảo trì được tính trực tiếp từ danh mục thiết bị chuẩn ({@link HardwareConfiguration#fromPreset(SensingTier)})
 * để đảm bảo không lệch số liệu giữa các màn hình.
 */
public enum SensingTier {
    GATE_ONLY("Tiết kiệm (Chỉ kiểm soát cổng)", 2, 0.35, 0.06),
    ZONE_COUNTER("Tiêu chuẩn (Đếm xe theo tầng)", 1, 0.70, 0.025),
    HYBRID_SMART("Tối ưu theo khu vực (Đề xuất)", 1, 0.94, 0.01),
    FULL_PGS("Giám sát 100% từng ô", 1, 0.99, 0.005);

    private final String displayName;
    private final int requiredManualStaffPerShift;
    private final double violationDetectionRate;
    private final double revenueLeakageRate;

    SensingTier(String displayName,
                int requiredManualStaffPerShift,
                double violationDetectionRate,
                double revenueLeakageRate) {
        this.displayName = displayName;
        this.requiredManualStaffPerShift = requiredManualStaffPerShift;
        this.violationDetectionRate = violationDetectionRate;
        this.revenueLeakageRate = revenueLeakageRate;
    }

    public String getDisplayName() {
        return displayName;
    }

    public long getCapexVnd() {
        return HardwareConfiguration.fromPreset(this).computeTotalCapex();
    }

    public long getMonthlyMaintenanceVnd() {
        return HardwareConfiguration.fromPreset(this).computeTotalMonthlyMaintenance();
    }

    public int getRequiredManualStaffPerShift() {
        return requiredManualStaffPerShift;
    }

    public double getViolationDetectionRate() {
        return violationDetectionRate;
    }

    public double getRevenueLeakageRate() {
        return revenueLeakageRate;
    }

    @Override
    public String toString() {
        return displayName;
    }
}
