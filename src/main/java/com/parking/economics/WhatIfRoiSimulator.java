package com.parking.economics;

import com.parking.model.SensingTier;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Động cơ So sánh A/B & Hoàn vốn (What-If ROI & Payback Simulator).
 * Chạy mô phỏng nhanh 24h ảo trên cùng 1 hạt giống ngẫu nhiên (deterministic seed) cho 4 gói phần cứng
 * để chủ đầu tư so sánh CAPEX, OPEX, Lợi nhuận ròng/tháng và Thời gian hoàn vốn (tháng).
 */
public class WhatIfRoiSimulator {

    public enum TrafficScenario {
        OFFICE_WEEKDAY("Ngày thường Văn phòng + Chung cư", 1.0, 0.25),
        MALL_WEEKEND("Cuối tuần TTTM (Cao điểm)", 1.45, 0.35),
        EVENT_SURGE("Sự kiện lớn / Lễ hội (Quá tải)", 1.80, 0.45);

        private final String displayName;
        private final double demandMultiplier;
        private final double violationRateFactor;

        TrafficScenario(String displayName, double demandMultiplier, double violationRateFactor) {
            this.displayName = displayName;
            this.demandMultiplier = demandMultiplier;
            this.violationRateFactor = violationRateFactor;
        }

        public String getDisplayName() { return displayName; }
        public double getDemandMultiplier() { return demandMultiplier; }
        public double getViolationRateFactor() { return violationRateFactor; }

        @Override
        public String toString() { return displayName; }
    }

    public record TierRoiResult(
            SensingTier tier,
            long capexVnd,
            long monthlyGrossRevenueVnd,
            long monthlyOpexVnd,
            long monthlyLeakageVnd,
            long monthlyNetProfitVnd,
            double annualRoiPct,
            double paybackMonths,
            int servedPerDay,
            int rejectedPerDay,
            int violationsCaughtPerDay,
            boolean recommended
    ) {}

    public List<TierRoiResult> runComparison(TrafficScenario scenario,
                                             int residentQuotaPct,
                                             boolean enableEcoFloor,
                                             boolean enableMultiSlotMoto,
                                             long monthlySubRevenueVnd) {
        List<TierRoiResult> rawResults = new ArrayList<>();
        long bestScore = Long.MIN_VALUE;
        SensingTier bestTier = SensingTier.HYBRID_SMART;

        for (SensingTier tier : SensingTier.values()) {
            TierRoiResult r = simulateOneTier(tier, scenario, residentQuotaPct, enableEcoFloor, enableMultiSlotMoto, monthlySubRevenueVnd);
            rawResults.add(r);
            // Điểm đánh giá cân bằng lợi nhuận ròng & thời gian hoàn vốn
            long score = r.monthlyNetProfitVnd() - Math.round(r.capexVnd() / 36.0);
            if (score > bestScore) {
                bestScore = score;
                bestTier = tier;
            }
        }

        List<TierRoiResult> finalResults = new ArrayList<>();
        for (TierRoiResult r : rawResults) {
            finalResults.add(new TierRoiResult(
                    r.tier(), r.capexVnd(), r.monthlyGrossRevenueVnd(), r.monthlyOpexVnd(),
                    r.monthlyLeakageVnd(), r.monthlyNetProfitVnd(), r.annualRoiPct(), r.paybackMonths(),
                    r.servedPerDay(), r.rejectedPerDay(), r.violationsCaughtPerDay(),
                    r.tier() == bestTier
            ));
        }
        return finalResults;
    }

    private TierRoiResult simulateOneTier(SensingTier tier,
                                          TrafficScenario scenario,
                                          int residentQuotaPct,
                                          boolean enableEcoFloor,
                                          boolean enableMultiSlotMoto,
                                          long monthlySubRevenueVnd) {
        Random rng = new Random(20261214L); // Cùng 1 seed để so sánh công bằng giữa 4 gói!
        int totalSpots = 60;
        int effectiveCapacity = enableMultiSlotMoto ? totalSpots + 16 : totalSpots;
        int residentQuotaSlots = Math.max(5, Math.round(totalSpots * (residentQuotaPct / 100.0f)));
        int occupied = 12;
        int servedDay = 0;
        int rejectedDay = 0;
        int violationsCaught = 0;
        long dailyTransientRev = 0L;
        long dailyEvRev = 0L;
        long dailyViolationRev = 0L;
        double dailyEvKwh = 0.0;

        // Hiệu quả dẫn đường giúp tăng vòng quay xe ở gói có cảm biến tầng / PGS
        double turnoverBoost = switch (tier) {
            case GATE_ONLY -> 0.90;
            case ZONE_COUNTER -> 1.02;
            case HYBRID_SMART -> 1.12;
            case FULL_PGS -> 1.18;
        };

        for (int hour = 0; hour < 24; hour++) {
            double curve = hourlyDemandFactor(hour) * scenario.getDemandMultiplier() * turnoverBoost;
            int arrivals = (int) Math.round(curve * (8 + rng.nextInt(5)));
            int departures = Math.min(occupied, (int) Math.round(occupied * (0.22 + rng.nextDouble() * 0.18)));
            occupied -= departures;

            for (int i = 0; i < arrivals; i++) {
                boolean isResident = rng.nextDouble() < (residentQuotaPct / 100.0);
                boolean isEv = rng.nextDouble() < 0.28;
                int limit = isResident ? effectiveCapacity : Math.max(10, effectiveCapacity - residentQuotaSlots / 2);

                if (occupied >= limit) {
                    rejectedDay++;
                    continue;
                }
                occupied++;
                servedDay++;

                if (!isResident) {
                    int stayHours = 1 + rng.nextInt(4);
                    boolean isCar = rng.nextDouble() < 0.55;
                    long baseFee = isCar ? Math.min(150_000L, 20_000L + Math.max(0, stayHours - 2) * 15_000L)
                            : Math.min(30_000L, 5_000L + Math.max(0, stayHours - 2) * 3_000L);
                    if (hour >= 22 || hour < 6) {
                        baseFee += isCar ? 30_000L : 10_000L;
                    }
                    dailyTransientRev += baseFee;
                }

                if (isEv) {
                    double kwh = 4.0 + rng.nextDouble() * 14.0;
                    dailyEvKwh += kwh;
                    dailyEvRev += Math.round(kwh * 4_500L);
                }

                // Vi phạm đỗ sai / cướp chỗ / ICEing
                if (rng.nextDouble() < 0.06 * scenario.getViolationRateFactor()) {
                    if (rng.nextDouble() < tier.getViolationDetectionRate()) {
                        violationsCaught++;
                        dailyViolationRev += 100_000L;
                    }
                }
            }
        }

        long monthlyGross = (dailyTransientRev + dailyEvRev + dailyViolationRev) * 30L + monthlySubRevenueVnd;
        long monthlyStaff = tier.getRequiredManualStaffPerShift() * FinancialAnalyzer.STAFF_HOURLY_WAGE_VND * 24L * 30L;
        int openFloorHoursPerDay = enableEcoFloor ? (3 * 16 + 2 * 8) : (3 * 24);
        long monthlyElec = openFloorHoursPerDay * FinancialAnalyzer.FLOOR_ELECTRICITY_PER_HOUR_VND * 30L;
        long monthlyEvCogs = Math.round(dailyEvKwh * FinancialAnalyzer.EV_ELECTRICITY_COGS_PER_KWH_VND * 30.0);
        long monthlyGateway = Math.round(dailyTransientRev * 30L * 0.008);
        long monthlyOpex = monthlyStaff + monthlyElec + monthlyEvCogs + tier.getMonthlyMaintenanceVnd() + monthlyGateway;
        long monthlyLeakage = Math.round((dailyTransientRev * 30L) * tier.getRevenueLeakageRate());
        long monthlyNet = monthlyGross - monthlyOpex - monthlyLeakage;

        double annualRoi = tier.getCapexVnd() > 0 ? (monthlyNet * 12.0 * 100.0) / tier.getCapexVnd() : 0.0;
        double paybackMonths = monthlyNet > 0 ? (double) tier.getCapexVnd() / monthlyNet : 999.0;

        return new TierRoiResult(
                tier,
                tier.getCapexVnd(),
                monthlyGross,
                monthlyOpex,
                monthlyLeakage,
                monthlyNet,
                annualRoi,
                paybackMonths,
                servedDay,
                rejectedDay,
                violationsCaught,
                false
        );
    }

    public static double hourlyDemandFactor(int hour) {
        if (hour >= 7 && hour <= 9) return 1.55;   // Cao điểm sáng đi làm
        if (hour >= 11 && hour <= 13) return 1.20; // Giờ ăn trưa
        if (hour >= 17 && hour <= 19) return 1.65; // Cao điểm tan tầm / TTTM tối
        if (hour >= 20 && hour <= 21) return 1.05;
        if (hour >= 23 || hour <= 5) return 0.22;  // Ban đêm thấp điểm
        return 0.85;
    }
}
