package com.parking.model;

/**
 * Các gói cấp độ phần cứng ngoài thị trường (phục vụ bài toán CAPEX/OPEX và What-If ROI).
 */
public enum SensingTier {
    GATE_ONLY("Gói 1: Gate-Only (Chỉ cổng LPR)", 120_000_000L, 2_000_000L, 2, 0.35, 0.06),
    ZONE_COUNTER("Gói 2: Cảm biến ram dốc + QR", 220_000_000L, 3_200_000L, 1, 0.70, 0.025),
    HYBRID_SMART("Gói Đề xuất: Hybrid 3 tầng", 340_000_000L, 4_500_000L, 1, 0.94, 0.01),
    FULL_PGS("Gói 3: Full Camera PGS 60 ô", 580_000_000L, 7_500_000L, 1, 0.99, 0.005);

    private final String displayName;
    private final long capexVnd;
    private final long monthlyMaintenanceVnd;
    private final int requiredManualStaffPerShift;
    private final double violationDetectionRate;
    private final double revenueLeakageRate;

    SensingTier(String displayName,
                long capexVnd,
                long monthlyMaintenanceVnd,
                int requiredManualStaffPerShift,
                double violationDetectionRate,
                double revenueLeakageRate) {
        this.displayName = displayName;
        this.capexVnd = capexVnd;
        this.monthlyMaintenanceVnd = monthlyMaintenanceVnd;
        this.requiredManualStaffPerShift = requiredManualStaffPerShift;
        this.violationDetectionRate = violationDetectionRate;
        this.revenueLeakageRate = revenueLeakageRate;
    }

    public String getDisplayName() {
        return displayName;
    }

    public long getCapexVnd() {
        return capexVnd;
    }

    public long getMonthlyMaintenanceVnd() {
        return monthlyMaintenanceVnd;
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
