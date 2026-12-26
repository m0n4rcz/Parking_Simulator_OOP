package com.parking.economics;

import com.parking.model.HardwareConfiguration;
import com.parking.model.HardwareDeviceType;
import com.parking.model.SensingTier;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Động cơ So sánh A/B, Discrete-Event Queue, Monte Carlo & Phân tích ROI biên từng thiết bị.
 * Giữ nguyên API runComparison(...) cho tương thích ngược, đồng thời bổ sung mô phỏng quy mô động
 * (20–1000 ô, 1–6 tầng, đa làn, tắc nghẽn trụ EV AC/DC) cho cấu hình phần cứng lắp ghép tự do.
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

    public record SimulationParameters(
            TrafficScenario scenario,
            int totalSpots,
            int floorCount,
            int entryLanes,
            int exitLanes,
            int residentQuotaPct,
            int evSharePct,
            boolean enableEcoFloor,
            boolean enableMultiSlotMoto,
            long monthlySubRevenueVnd,
            long carFirstBlockFee,
            long motoFirstBlockFee,
            long evSellPricePerKwh,
            long evBuyPricePerKwh,
            long staffHourlyWage,
            long floorElecPerHour,
            int monteCarloRuns,
            double evSubstationLimitKw
    ) {
        public SimulationParameters(
                TrafficScenario scenario,
                int totalSpots,
                int floorCount,
                int entryLanes,
                int exitLanes,
                int residentQuotaPct,
                int evSharePct,
                boolean enableEcoFloor,
                boolean enableMultiSlotMoto,
                long monthlySubRevenueVnd,
                long carFirstBlockFee,
                long motoFirstBlockFee,
                long evSellPricePerKwh,
                long evBuyPricePerKwh,
                long staffHourlyWage,
                long floorElecPerHour,
                int monteCarloRuns
        ) {
            this(scenario, totalSpots, floorCount, entryLanes, exitLanes, residentQuotaPct, evSharePct,
                    enableEcoFloor, enableMultiSlotMoto, monthlySubRevenueVnd, carFirstBlockFee, motoFirstBlockFee,
                    evSellPricePerKwh, evBuyPricePerKwh, staffHourlyWage, floorElecPerHour, monteCarloRuns, 0.0);
        }

        public static SimulationParameters defaults(TrafficScenario scenario) {
            return new SimulationParameters(
                    scenario != null ? scenario : TrafficScenario.OFFICE_WEEKDAY,
                    60, 3, 2, 2, 30, 28,
                    true, true, 25_000_000L,
                    20_000L, 5_000L,
                    4_500L, FinancialAnalyzer.EV_ELECTRICITY_COGS_PER_KWH_VND,
                    FinancialAnalyzer.STAFF_HOURLY_WAGE_VND,
                    FinancialAnalyzer.FLOOR_ELECTRICITY_PER_HOUR_VND,
                    12,
                    120.0
            );
        }
    }

    public record ConfigRoiResult(
            String configName,
            boolean isCustom,
            long capexVnd,
            long monthlyGrossRevenueVnd,
            long monthlyOpexVnd,
            long monthlyLeakageVnd,
            long monthlyNetProfitVnd,
            long netProfitMinVnd,
            long netProfitMaxVnd,
            double annualRoiPct,
            double paybackMonths,
            double avgEntryWaitSeconds,
            int servedPerDay,
            int rejectedPerDay,
            int balkedAtGatePerDay,
            int violationsCaughtPerDay,
            int evSessionsPerDay,
            long[] cumulativeCashflow36m,
            boolean recommended
    ) {}

    public record HourlySimPoint(
            int hour,
            int arrivals,
            int served,
            int balked,
            double occupancyPct,
            double waitSec
    ) {}

    public record DetailedSimulationReport(
            String configName,
            long capexVnd,
            long monthlyMaintVnd,
            int simulatedDays,
            int totalArrivalsPerDay,
            int servedPerDay,
            int rejectedPerDay,
            int balkedAtGatePerDay,
            double avgEntryWaitSeconds,
            int evSessionsPerDay,
            double evKwhPerDay,
            int violationsCaughtPerDay,
            int violationsMissedPerDay,
            double avgOccupancyPct,
            double peakOccupancyPct,
            List<HourlySimPoint> hourlyProfile,
            long monthlyTransientRevVnd,
            long monthlySubRevVnd,
            long monthlyEvRevVnd,
            long monthlyViolationRevVnd,
            long monthlyGrossRevenueVnd,
            long monthlyStaffCostVnd,
            long monthlyFloorElecCostVnd,
            long monthlyEvCogsVnd,
            long monthlyMaintCostVnd,
            long monthlyGatewayCostVnd,
            long monthlyOpexVnd,
            long monthlyLeakageVnd,
            long monthlyNetProfitVnd,
            double annualRoiPct,
            double paybackMonths,
            long[] cumulativeCashflow36m
    ) {}

    public record MarginalDeviceImpact(
            HardwareDeviceType deviceType,
            int deltaQty,
            long addedCapexVnd,
            long deltaMonthlyGrossVnd,
            long deltaMonthlyOpexVnd,
            long deltaMonthlyLeakageSavedVnd,
            long deltaMonthlyNetProfitVnd,
            double marginalPaybackMonths,
            int deltaBalkingPerDay,
            double deltaWaitSeconds,
            String verdict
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

                // Vi phạm đỗ sai / cướp chỗ / ICEing (chỉ thống kê vận hành, KHÔNG cộng tiền phạt vào doanh thu thương mại định kỳ)
                if (rng.nextDouble() < 0.06 * scenario.getViolationRateFactor()) {
                    if (rng.nextDouble() < tier.getViolationDetectionRate()) {
                        violationsCaught++;
                    }
                }
            }
        }

        long effectiveSubRev = residentQuotaPct <= 0 ? 0L : monthlySubRevenueVnd;
        long monthlyGross = (dailyTransientRev + dailyEvRev + dailyViolationRev) * 30L + effectiveSubRev;
        long monthlyStaff = tier.getRequiredManualStaffPerShift() * FinancialAnalyzer.STAFF_HOURLY_WAGE_VND * 24L * 30L;
        int openFloorHoursPerDay = enableEcoFloor ? (3 * 16 + 2 * 8) : (3 * 24);
        double floorElecScale = Math.max(0.5, (totalSpots / 3.0) / 20.0);
        long monthlyElec = Math.round(openFloorHoursPerDay * FinancialAnalyzer.FLOOR_ELECTRICITY_PER_HOUR_VND * floorElecScale * 30L);
        long monthlyEvCogs = Math.round(dailyEvKwh * FinancialAnalyzer.EV_ELECTRICITY_COGS_PER_KWH_VND * 30.0);
        long monthlyGateway = Math.round(dailyTransientRev * 30L * 0.008);
        long monthlyOpex = monthlyStaff + monthlyElec + monthlyEvCogs + tier.getMonthlyMaintenanceVnd() + monthlyGateway;
        long monthlyLeakage = Math.round((dailyTransientRev * 30L) * tier.getRevenueLeakageRate());
        long monthlyNet = monthlyGross - monthlyOpex - monthlyLeakage;

        long tierCapex = tier.getCapexVnd();
        double annualRoi = tierCapex > 0 ? (monthlyNet * 12.0 * 100.0) / tierCapex : 0.0;
        double paybackMonths = tierCapex == 0 ? 0.0 : (monthlyNet > 0 ? (double) tierCapex / monthlyNet : 999.0);

        return new TierRoiResult(
                tier,
                tierCapex,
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

    public ConfigRoiResult simulateConfiguration(HardwareConfiguration config, SimulationParameters params) {
        return simulateConfigurationInternal(config, params, false);
    }

    public DetailedSimulationReport runDetailedSimulation(HardwareConfiguration config, SimulationParameters params) {
        return executeSimulation(config, params, true).detail();
    }

    private record FullSimOutcome(ConfigRoiResult summary, DetailedSimulationReport detail) {}

    public List<ConfigRoiResult> compareCustomAgainstPresets(HardwareConfiguration customConfig,
                                                             SimulationParameters params) {
        List<ConfigRoiResult> raw = new ArrayList<>();
        long bestScore = Long.MIN_VALUE;
        int bestIdx = 0;

        for (SensingTier tier : SensingTier.values()) {
            HardwareConfiguration scaled = HardwareConfiguration.fromPresetScaled(
                    tier, params.totalSpots(), params.floorCount(), params.entryLanes(), params.exitLanes());
            if (customConfig != null) {
                scaled.copyPricingFrom(customConfig);
            }
            ConfigRoiResult r = simulateConfigurationInternal(scaled, params, false);
            raw.add(r);
        }

        if (customConfig != null) {
            HardwareConfiguration copy = customConfig.copy();
            if (copy.getConfigName().isBlank()) {
                copy.setConfigName("Tự thiết kế (BOM hiện tại)");
            }
            raw.add(simulateConfigurationInternal(copy, params, true));
        }

        for (int i = 0; i < raw.size(); i++) {
            ConfigRoiResult r = raw.get(i);
            long score = r.monthlyNetProfitVnd() - Math.round(r.capexVnd() / 36.0);
            if (score > bestScore) {
                bestScore = score;
                bestIdx = i;
            }
        }

        List<ConfigRoiResult> out = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            ConfigRoiResult r = raw.get(i);
            out.add(new ConfigRoiResult(
                    r.configName(), r.isCustom(), r.capexVnd(), r.monthlyGrossRevenueVnd(),
                    r.monthlyOpexVnd(), r.monthlyLeakageVnd(), r.monthlyNetProfitVnd(),
                    r.netProfitMinVnd(), r.netProfitMaxVnd(), r.annualRoiPct(), r.paybackMonths(),
                    r.avgEntryWaitSeconds(), r.servedPerDay(), r.rejectedPerDay(),
                    r.balkedAtGatePerDay(), r.violationsCaughtPerDay(), r.evSessionsPerDay(),
                    r.cumulativeCashflow36m(), i == bestIdx
            ));
        }
        return out;
    }

    public MarginalDeviceImpact evaluateMarginalDeviceImpact(HardwareConfiguration baseConfig,
                                                             SimulationParameters params,
                                                             HardwareDeviceType type,
                                                             int deltaQty) {
        int qty = Math.max(1, deltaQty);
        HardwareConfiguration upgraded = baseConfig.withAddedDevice(type, qty);

        ConfigRoiResult base = simulateConfigurationInternal(baseConfig, params, true);
        ConfigRoiResult after = simulateConfigurationInternal(upgraded, params, true);

        long addedCapex = Math.max(0L, after.capexVnd() - base.capexVnd());
        long deltaGross = after.monthlyGrossRevenueVnd() - base.monthlyGrossRevenueVnd();
        long deltaOpex = after.monthlyOpexVnd() - base.monthlyOpexVnd();
        long deltaLeakSaved = base.monthlyLeakageVnd() - after.monthlyLeakageVnd();
        long deltaNet = after.monthlyNetProfitVnd() - base.monthlyNetProfitVnd();
        double payback = deltaNet > 0 && addedCapex > 0 ? (double) addedCapex / deltaNet : 999.0;
        int deltaBalk = after.balkedAtGatePerDay() - base.balkedAtGatePerDay();
        double deltaWait = after.avgEntryWaitSeconds() - base.avgEntryWaitSeconds();

        String verdict;
        if (deltaNet <= 0) {
            verdict = "Chưa sinh lời biên (nên cân nhắc lưu lượng cao hơn)";
        } else if (payback <= 18.0) {
            verdict = "RẤT NÊN ĐẦU TƯ — hoàn vốn nhanh (" + String.format("%.1f th", payback) + ")";
        } else if (payback <= 36.0) {
            verdict = "NÊN CÂN NHẮC — hoàn vốn trung hạn (" + String.format("%.1f th", payback) + ")";
        } else {
            verdict = "Hoàn vốn dài (> 36 tháng) — ưu tiên khi dư ngân sách";
        }

        return new MarginalDeviceImpact(
                type, qty, addedCapex, deltaGross, deltaOpex, deltaLeakSaved, deltaNet,
                payback, deltaBalk, deltaWait, verdict
        );
    }

    private ConfigRoiResult simulateConfigurationInternal(HardwareConfiguration config,
                                                          SimulationParameters params,
                                                          boolean isCustom) {
        return executeSimulation(config, params, isCustom).summary();
    }

    private FullSimOutcome executeSimulation(HardwareConfiguration config,
                                             SimulationParameters params,
                                             boolean isCustom) {
        int runs = Math.max(1, Math.min(40, params.monteCarloRuns()));
        int spots = Math.max(10, params.totalSpots());
        int floors = Math.max(1, params.floorCount());
        int entryLanes = Math.max(1, params.entryLanes());
        int exitLanes = Math.max(1, params.exitLanes());
        double scale = spots / 60.0;

        HardwareConfiguration.DerivedCapabilities caps = config.computeCapabilities(spots, floors, entryLanes, exitLanes);

        // Năng lực sạc EV thực tế của hầm (xe máy 2kW quay vòng nhanh, trụ DC 60kW quay vòng nhanh ~2.5x trụ AC 22kW)
        double effectiveEvSlotsPerHour = caps.evMotoChargers() * 1.10 + caps.evAcChargers() * 0.65 + caps.evDcChargers() * 1.85;
        double substationLimitKw = params.evSubstationLimitKw() > 0.0
                ? params.evSubstationLimitKw()
                : Math.max(120.0, spots * 2.0);
        double maxHourEvKwh = substationLimitKw * 0.85;
        double evTariffScale = params.evSellPricePerKwh() > 0 ? (params.evSellPricePerKwh() / 4_500.0) : 1.0;
        double evShare = Math.max(0.05, Math.min(0.75, params.evSharePct() / 100.0));
        double entryCapacityPerHour = entryLanes * (3600.0 / Math.max(2.0, caps.entryGateServiceSeconds()));
        int effectiveCapacity = params.enableMultiSlotMoto() ? (int) Math.round(spots * 1.26) : spots;
        int residentQuotaSlots = Math.max(2, Math.round(spots * (params.residentQuotaPct() / 100.0f)));

        long sumGross = 0L, sumOpex = 0L, sumLeak = 0L, sumNet = 0L;
        long sumTransientRev = 0L, sumSubRev = 0L, sumEvRev = 0L, sumViolationRev = 0L;
        long sumStaffCost = 0L, sumFloorElecCost = 0L, sumEvCogs = 0L, sumMaintCost = 0L, sumGatewayCost = 0L;
        long minNet = Long.MAX_VALUE, maxNet = Long.MIN_VALUE;
        double sumWait = 0.0, sumEvKwh = 0.0, sumAvgOcc = 0.0, sumPeakOcc = 0.0;
        int sumArrivals = 0, sumServed = 0, sumRejected = 0, sumBalked = 0;
        int sumViolationsCaught = 0, sumViolationsMissed = 0, sumEvSess = 0;

        int[] hArrivals = new int[24];
        int[] hServed = new int[24];
        int[] hBalked = new int[24];
        double[] hOccPct = new double[24];
        double[] hWaitSec = new double[24];

        for (int run = 0; run < runs; run++) {
            // Seed cố định theo run giúp mọi cấu hình & phép đo Marginal ROI được so sánh trên CÙNG dòng xe!
            Random rng = new Random(20261225L + run * 7919L);
            int occupied = (int) Math.round(spots * 0.20);
            int servedDay = 0, rejectedDay = 0, balkedDay = 0;
            int violationsCaught = 0, violationsMissed = 0, evSessDay = 0;
            double waitWeightedSec = 0.0;
            double occSum = 0.0, peakOcc = 0.0;
            int arrivedTotal = 0;
            long dailyTransientRev = 0L, dailyEvRev = 0L, dailyViolationRev = 0L;
            double dailyEvKwh = 0.0;

            for (int hour = 0; hour < 24; hour++) {
                double curve = hourlyDemandFactor(hour) * params.scenario().getDemandMultiplier() * caps.turnoverBoostFactor();
                int arrivals = (int) Math.round(curve * scale * (8 + rng.nextInt(5)));
                arrivedTotal += arrivals;

                // Mô phỏng hàng đợi cổng vào (M/M/c xấp xỉ)
                double rho = Math.min(1.45, arrivals / Math.max(1.0, entryCapacityPerHour));
                double hourWaitSec = caps.entryGateServiceSeconds();
                int hourBalked = 0;
                if (rho > 0.65) {
                    double overload = rho - 0.65;
                    hourWaitSec += overload * overload * 95.0;
                }
                if (rho > 0.92) {
                    double balkProb = Math.min(0.45, (rho - 0.92) * 0.80);
                    hourBalked = (int) Math.round(arrivals * balkProb);
                    balkedDay += hourBalked;
                }
                waitWeightedSec += hourWaitSec * arrivals;

                int effectiveArrivals = Math.max(0, arrivals - hourBalked);
                int departures = Math.min(occupied, (int) Math.round(occupied * (0.22 + rng.nextDouble() * 0.18)));
                occupied -= departures;

                int hourServed = 0;
                double hourEvServed = 0.0;
                double hourEvKwh = 0.0;
                long baseHourEvRate = (hour >= 17 && hour <= 20) ? 5_500L : ((hour >= 22 || hour <= 5) ? 3_200L : 4_500L);
                long effectiveHourEvRate = Math.round(baseHourEvRate * evTariffScale);
                for (int i = 0; i < effectiveArrivals; i++) {
                    boolean isResident = rng.nextDouble() < (params.residentQuotaPct() / 100.0);
                    boolean isEv = rng.nextDouble() < evShare;
                    int limit = isResident ? effectiveCapacity : Math.max(5, effectiveCapacity - residentQuotaSlots / 2);

                    if (occupied >= limit) {
                        rejectedDay++;
                        continue;
                    }
                    occupied++;
                    servedDay++;
                    hourServed++;

                    if (!isResident) {
                        int stayHours = 1 + rng.nextInt(4);
                        boolean isCar = rng.nextDouble() < 0.55;
                        long baseFee = isCar
                                ? Math.min(params.carFirstBlockFee() * 7L + 10_000L,
                                        params.carFirstBlockFee() + Math.max(0, stayHours - 2) * 15_000L)
                                : Math.min(params.motoFirstBlockFee() * 6L,
                                        params.motoFirstBlockFee() + Math.max(0, stayHours - 2) * 3_000L);
                        if (hour >= 22 || hour < 6) {
                            baseFee += isCar ? 30_000L : 10_000L;
                        }
                        dailyTransientRev += baseFee;
                    }

                    // Khách EV chỉ sạc được khi còn trụ trống VÀ còn công suất trạm biến áp theo giờ
                    if (isEv && hourEvServed < effectiveEvSlotsPerHour && hourEvKwh < maxHourEvKwh) {
                        hourEvServed += 1.0;
                        evSessDay++;
                        double kwh;
                        if (caps.evAcChargers() == 0 && caps.evDcChargers() == 0 && caps.evMotoChargers() > 0) {
                            kwh = 1.5 + rng.nextDouble() * 2.0;
                        } else if (caps.evDcChargers() > 0 && rng.nextDouble() < 0.45) {
                            kwh = 12.0 + rng.nextDouble() * 20.0;
                        } else {
                            kwh = 4.0 + rng.nextDouble() * 14.0;
                        }
                        kwh = Math.min(kwh, maxHourEvKwh - hourEvKwh);
                        hourEvKwh += kwh;
                        dailyEvKwh += kwh;
                        dailyEvRev += Math.round(kwh * effectiveHourEvRate);
                    }

                    // Chỉ thống kê phát hiện/bỏ lọt vi phạm — KHÔNG tính tiền phạt vào doanh thu thương mại định kỳ
                    if (rng.nextDouble() < 0.06 * params.scenario().getViolationRateFactor()) {
                        if (rng.nextDouble() < caps.violationDetectionRate()) {
                            violationsCaught++;
                        } else {
                            violationsMissed++;
                        }
                    }
                }

                double hourOccPct = Math.min(100.0, (occupied * 100.0) / Math.max(1, effectiveCapacity));
                occSum += hourOccPct;
                if (hourOccPct > peakOcc) peakOcc = hourOccPct;
                hArrivals[hour] += arrivals;
                hServed[hour] += hourServed;
                hBalked[hour] += hourBalked;
                hOccPct[hour] += hourOccPct;
                hWaitSec[hour] += hourWaitSec;
            }

            long monthlyTransientRev = dailyTransientRev * 30L;
            long monthlySubRev = params.residentQuotaPct() <= 0 ? 0L : params.monthlySubRevenueVnd();
            long monthlyEvRev = dailyEvRev * 30L;
            long monthlyViolationRev = dailyViolationRev * 30L;
            long monthlyGross = monthlyTransientRev + monthlySubRev + monthlyEvRev + monthlyViolationRev;

            long monthlyStaff = caps.requiredManualStaffPerShift() * params.staffHourlyWage() * 24L * 30L;
            int ecoFloorsApplied = params.enableEcoFloor() ? caps.ecoFloorCount() : 0;
            int openFloorHoursPerDay = floors * 24 - ecoFloorsApplied * 8;
            openFloorHoursPerDay = Math.max(12, openFloorHoursPerDay);
            double floorElecScale = Math.max(0.5, (spots / (double) floors) / 20.0);
            long monthlyElec = Math.round(openFloorHoursPerDay * params.floorElecPerHour() * floorElecScale * 30L);
            long monthlyEvCogs = Math.round(dailyEvKwh * params.evBuyPricePerKwh() * 30.0);
            long monthlyMaint = caps.monthlyMaintenanceVnd();
            long monthlyGateway = Math.round(monthlyTransientRev * 0.008);
            long monthlyOpex = monthlyStaff + monthlyElec + monthlyEvCogs + monthlyMaint + monthlyGateway;
            long monthlyLeakage = Math.round(monthlyTransientRev * caps.revenueLeakageRate());
            long monthlyNet = monthlyGross - monthlyOpex - monthlyLeakage;

            sumTransientRev += monthlyTransientRev;
            sumSubRev += monthlySubRev;
            sumEvRev += monthlyEvRev;
            sumViolationRev += monthlyViolationRev;
            sumGross += monthlyGross;

            sumStaffCost += monthlyStaff;
            sumFloorElecCost += monthlyElec;
            sumEvCogs += monthlyEvCogs;
            sumMaintCost += monthlyMaint;
            sumGatewayCost += monthlyGateway;
            sumOpex += monthlyOpex;

            sumLeak += monthlyLeakage;
            sumNet += monthlyNet;
            minNet = Math.min(minNet, monthlyNet);
            maxNet = Math.max(maxNet, monthlyNet);
            sumWait += arrivedTotal > 0 ? (waitWeightedSec / arrivedTotal) : caps.entryGateServiceSeconds();
            sumArrivals += arrivedTotal;
            sumServed += servedDay;
            sumRejected += rejectedDay;
            sumBalked += balkedDay;
            sumViolationsCaught += violationsCaught;
            sumViolationsMissed += violationsMissed;
            sumEvSess += evSessDay;
            sumEvKwh += dailyEvKwh;
            sumAvgOcc += occSum / 24.0;
            sumPeakOcc += peakOcc;
        }

        long avgTransientRev = Math.round((double) sumTransientRev / runs);
        long avgSubRev = Math.round((double) sumSubRev / runs);
        long avgEvRev = Math.round((double) sumEvRev / runs);
        long avgViolationRev = Math.round((double) sumViolationRev / runs);
        long avgGross = avgTransientRev + avgSubRev + avgEvRev + avgViolationRev;

        long avgStaffCost = Math.round((double) sumStaffCost / runs);
        long avgFloorElecCost = Math.round((double) sumFloorElecCost / runs);
        long avgEvCogs = Math.round((double) sumEvCogs / runs);
        long avgMaintCost = Math.round((double) sumMaintCost / runs);
        long avgGatewayCost = Math.round((double) sumGatewayCost / runs);
        long avgOpex = avgStaffCost + avgFloorElecCost + avgEvCogs + avgMaintCost + avgGatewayCost;

        long avgLeak = Math.round((double) sumLeak / runs);
        long avgNet = avgGross - avgOpex - avgLeak;
        long capex = caps.totalCapexVnd();
        double annualRoi = capex > 0 ? (avgNet * 12.0 * 100.0) / capex : 0.0;
        double payback = capex == 0 ? 0.0 : (avgNet > 0 ? (double) capex / avgNet : 999.0);

        long[] cashflow = new long[36];
        for (int m = 0; m < 36; m++) {
            cashflow[m] = -capex + avgNet * (m + 1L);
        }

        List<HourlySimPoint> hourlyProfile = new ArrayList<>(24);
        for (int h = 0; h < 24; h++) {
            hourlyProfile.add(new HourlySimPoint(
                    h,
                    Math.round((float) hArrivals[h] / runs),
                    Math.round((float) hServed[h] / runs),
                    Math.round((float) hBalked[h] / runs),
                    Math.round((hOccPct[h] / runs) * 10.0) / 10.0,
                    Math.round((hWaitSec[h] / runs) * 10.0) / 10.0
            ));
        }

        int avgArrivals = Math.round((float) sumArrivals / runs);
        int avgServed = Math.round((float) sumServed / runs);
        int avgRejected = Math.round((float) sumRejected / runs);
        int avgBalked = Math.round((float) sumBalked / runs);
        int avgCaught = Math.round((float) sumViolationsCaught / runs);
        int avgMissed = Math.round((float) sumViolationsMissed / runs);
        int avgEvSess = Math.round((float) sumEvSess / runs);
        double avgEvKwh = Math.round((sumEvKwh / runs) * 10.0) / 10.0;
        double avgWait = sumWait / runs;
        double avgOcc = Math.round((sumAvgOcc / runs) * 10.0) / 10.0;
        double avgPeakOcc = Math.round((sumPeakOcc / runs) * 10.0) / 10.0;

        ConfigRoiResult summary = new ConfigRoiResult(
                config.getConfigName(),
                isCustom,
                capex,
                avgGross,
                avgOpex,
                avgLeak,
                avgNet,
                minNet == Long.MAX_VALUE ? avgNet : minNet,
                maxNet == Long.MIN_VALUE ? avgNet : maxNet,
                annualRoi,
                payback,
                avgWait,
                avgServed,
                avgRejected,
                avgBalked,
                avgCaught,
                avgEvSess,
                cashflow,
                false
        );

        DetailedSimulationReport detail = new DetailedSimulationReport(
                config.getConfigName(),
                capex,
                caps.monthlyMaintenanceVnd(),
                runs,
                avgArrivals,
                avgServed,
                avgRejected,
                avgBalked,
                Math.round(avgWait * 10.0) / 10.0,
                avgEvSess,
                avgEvKwh,
                avgCaught,
                avgMissed,
                avgOcc,
                avgPeakOcc,
                hourlyProfile,
                avgTransientRev,
                avgSubRev,
                avgEvRev,
                avgViolationRev,
                avgGross,
                avgStaffCost,
                avgFloorElecCost,
                avgEvCogs,
                avgMaintCost,
                avgGatewayCost,
                avgOpex,
                avgLeak,
                avgNet,
                Math.round(annualRoi * 10.0) / 10.0,
                payback >= 999.0 ? 999.0 : Math.round(payback * 10.0) / 10.0,
                cashflow
        );

        return new FullSimOutcome(summary, detail);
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
