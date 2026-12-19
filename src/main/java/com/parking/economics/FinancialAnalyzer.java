package com.parking.economics;

import com.parking.model.SensingTier;
import com.parking.model.Subscription;
import com.parking.service.Stats;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Bộ phân tích Kinh tế & Lãi/Lỗ thời gian thực (P&L Analyzer):
 * Tách rõ Doanh thu gộp, OPEX (Nhân sự, Điện hầm có chế độ ECO, Giá vốn điện EV, Bảo trì gói phần cứng, Phí cổng TT),
 * Lợi nhuận ròng (Net Profit), RevPAS và Chi phí cơ hội (Lost Revenue).
 */
public class FinancialAnalyzer {
    public static final long STAFF_HOURLY_WAGE_VND = 35_000L;
    public static final long FLOOR_ELECTRICITY_PER_HOUR_VND = 18_000L;
    public static final long EV_ELECTRICITY_COGS_PER_KWH_VND = 2_850L;

    public record PnLSnapshot(
            long grossTransientRevenue,
            long proratedSubscriptionRevenue,
            long evAndIdleRevenue,
            long penaltyAndDepositRevenue,
            long totalGrossRevenue,
            long staffingCost,
            long floorElectricityCost,
            long evElectricityCogs,
            long hardwareOpexCost,
            long paymentGatewayCost,
            long totalOpex,
            long netProfit,
            double profitMarginPct,
            long revPasDailyVnd,
            long ecoElectricitySavedVnd,
            long lostRevenueFromRejections,
            long estimatedLeakageVnd
    ) {}

    public PnLSnapshot computeSnapshot(Stats stats,
                                       List<Subscription> subscriptions,
                                       SensingTier sensingTier,
                                       double simulatedHours,
                                       int activeFloorsCount,
                                       boolean floor3EcoMode) {
        return computeSnapshot(stats, subscriptions, sensingTier, simulatedHours,
                activeFloorsCount, floor3EcoMode, LocalDateTime.now());
    }

    public PnLSnapshot computeSnapshot(Stats stats,
                                       List<Subscription> subscriptions,
                                       SensingTier sensingTier,
                                       double simulatedHours,
                                       int activeFloorsCount,
                                       boolean floor3EcoMode,
                                       LocalDateTime referenceTime) {
        LocalDateTime now = referenceTime != null ? referenceTime : LocalDateTime.now();
        double effectiveHours = Math.max(1.0, simulatedHours);
        double daysFraction = effectiveHours / 24.0;
        double monthFraction = effectiveHours / (24.0 * 30.0);

        // Chỉ tính doanh thu vé tháng từ các hợp đồng CÒN HẠN (isValidAt), loại bỏ hợp đồng đã hết hạn!
        long monthlySubSum = subscriptions == null ? 0L : subscriptions.stream()
                .filter(sub -> sub.isValidAt(now))
                .mapToLong(Subscription::getMonthlyFee)
                .sum();
        long proratedSub = Math.round(monthlySubSum * monthFraction);

        // Cộng thêm doanh thu điện EV ghi sổ căn hộ của Cư dân/VIP (khớp với evElectricityCogs trong OPEX!)
        long residentMonthlyEvBilled = subscriptions == null ? 0L : subscriptions.stream()
                .mapToLong(Subscription::getMonthlyEvBillVnd)
                .sum();

        long sessionAndNoShowTotal = stats.getTotalRevenue();
        long evAndIdle = stats.getTotalEvRevenue() + residentMonthlyEvBilled;
        long penaltiesAndDeposits = stats.getTotalPenaltyRevenue() + stats.getNoShowDepositRevenue();
        long transientParking = Math.max(0L, sessionAndNoShowTotal - stats.getTotalEvRevenue() - penaltiesAndDeposits);
        long totalGross = sessionAndNoShowTotal + proratedSub + residentMonthlyEvBilled;

        // OPEX
        long staffing = Math.round(sensingTier.getRequiredManualStaffPerShift() * STAFF_HOURLY_WAGE_VND * effectiveHours);
        int openFloors = Math.max(1, activeFloorsCount);
        long floorElec = Math.round(openFloors * FLOOR_ELECTRICITY_PER_HOUR_VND * effectiveHours);
        long ecoSaved = floor3EcoMode ? Math.round(FLOOR_ELECTRICITY_PER_HOUR_VND * effectiveHours) : 0L;
        long evCogs = Math.round(stats.getTotalEvKwh() * EV_ELECTRICITY_COGS_PER_KWH_VND);
        long hwMaint = Math.round(sensingTier.getMonthlyMaintenanceVnd() * monthFraction);
        long gateway = stats.getTotalGatewayFees();
        long leakage = Math.round(transientParking * sensingTier.getRevenueLeakageRate());

        long totalOpex = staffing + floorElec + evCogs + hwMaint + gateway;
        long netProfit = totalGross - totalOpex - leakage;
        double margin = totalGross > 0 ? (netProfit * 100.0) / totalGross : 0.0;
        int spots = Math.max(1, stats.getTotalSpots());
        long revPasDaily = Math.round((totalGross / Math.max(0.05, daysFraction)) / spots);

        return new PnLSnapshot(
                transientParking,
                proratedSub,
                evAndIdle,
                penaltiesAndDeposits,
                totalGross,
                staffing,
                floorElec,
                evCogs,
                hwMaint,
                gateway,
                totalOpex,
                netProfit,
                margin,
                revPasDaily,
                ecoSaved,
                stats.getEstimatedLostRevenue(),
                leakage
        );
    }
}
