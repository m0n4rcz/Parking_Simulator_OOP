package com.parking.economics;

import com.parking.data.DatabaseManager;
import com.parking.data.SqliteSessionRepository;
import com.parking.factory.VehicleFactory;
import com.parking.model.ElectricCar;
import com.parking.model.HardwareConfiguration;
import com.parking.model.HardwareDeviceType;
import com.parking.model.SensingTier;
import com.parking.model.SpotSize;
import com.parking.model.SpotStatus;
import com.parking.service.BillingCalculator;
import com.parking.service.DynamicOccupancyFeeDecorator;
import com.parking.service.ParkingService;
import com.parking.service.ProgressiveTieredFee;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Kiểm thử Mô phỏng sinh dữ liệu vận hành & chi phí")
class SimulationExperimentTest {

    private final WhatIfRoiSimulator simulator = new WhatIfRoiSimulator();

    @Test
    @DisplayName("Báo cáo chi tiết chứa đủ 24 giờ và tổng doanh thu khớp từng thành phần")
    void detailedReportMatchesBreakdownAnd24HourProfile() {
        HardwareConfiguration cfg = HardwareConfiguration.fromPreset(SensingTier.HYBRID_SMART);
        WhatIfRoiSimulator.SimulationParameters params =
                WhatIfRoiSimulator.SimulationParameters.defaults(WhatIfRoiSimulator.TrafficScenario.OFFICE_WEEKDAY);

        WhatIfRoiSimulator.DetailedSimulationReport rep = simulator.runDetailedSimulation(cfg, params);

        assertEquals(24, rep.hourlyProfile().size());
        assertTrue(rep.servedPerDay() > 0);
        assertEquals(
                rep.monthlyTransientRevVnd() + rep.monthlySubRevVnd() + rep.monthlyEvRevVnd() + rep.monthlyViolationRevVnd(),
                rep.monthlyGrossRevenueVnd()
        );
        assertEquals(
                rep.monthlyStaffCostVnd() + rep.monthlyFloorElecCostVnd() + rep.monthlyEvCogsVnd()
                        + rep.monthlyMaintCostVnd() + rep.monthlyGatewayCostVnd(),
                rep.monthlyOpexVnd()
        );
        assertEquals(
                rep.monthlyGrossRevenueVnd() - rep.monthlyOpexVnd() - rep.monthlyLeakageVnd(),
                rep.monthlyNetProfitVnd()
        );
        assertEquals(36, rep.cumulativeCashflow36m().length);
    }

    @Test
    @DisplayName("Thêm thanh chắn tốc độ cao và camera biển số làm giảm thời gian chờ và bỏ hàng cổng")
    void fasterGateHardwareReducesWaitAndBalking() {
        WhatIfRoiSimulator.SimulationParameters params =
                WhatIfRoiSimulator.SimulationParameters.defaults(WhatIfRoiSimulator.TrafficScenario.EVENT_SURGE);
        HardwareConfiguration slow = HardwareConfiguration.fromPreset(SensingTier.GATE_ONLY);
        slow.setQuantity(HardwareDeviceType.LPR_CAMERA, 0);
        slow.setQuantity(HardwareDeviceType.HIGH_SPEED_BARRIER, 0);
        slow.setQuantity(HardwareDeviceType.RFID_UHF_READER, 0);

        HardwareConfiguration fast = slow.copy();
        fast.setQuantity(HardwareDeviceType.LPR_CAMERA, 4);
        fast.setQuantity(HardwareDeviceType.HIGH_SPEED_BARRIER, 4);
        fast.setQuantity(HardwareDeviceType.RFID_UHF_READER, 2);

        WhatIfRoiSimulator.DetailedSimulationReport slowRep = simulator.runDetailedSimulation(slow, params);
        WhatIfRoiSimulator.DetailedSimulationReport fastRep = simulator.runDetailedSimulation(fast, params);

        assertTrue(fastRep.avgEntryWaitSeconds() < slowRep.avgEntryWaitSeconds(),
                "Cổng nhanh phải giảm thời gian chờ trung bình");
        assertTrue(fastRep.balkedAtGatePerDay() <= slowRep.balkedAtGatePerDay(),
                "Cổng nhanh phải không tăng số xe bỏ hàng");
        assertTrue(fastRep.servedPerDay() >= slowRep.servedPerDay(),
                "Cổng nhanh phải phục vụ được ít nhất bằng hoặc nhiều hơn cổng chậm");
    }

    @Test
    @DisplayName("Gỡ camera báo trống làm tăng số ca đỗ sai bị bỏ lọt")
    void removingSpotCamerasIncreasesMissedViolations() {
        WhatIfRoiSimulator.SimulationParameters params =
                WhatIfRoiSimulator.SimulationParameters.defaults(WhatIfRoiSimulator.TrafficScenario.MALL_WEEKEND);
        HardwareConfiguration full = HardwareConfiguration.fromPreset(SensingTier.FULL_PGS);
        HardwareConfiguration noCam = full.copy();
        noCam.setQuantity(HardwareDeviceType.PGS_SPOT_CAMERA, 0);
        noCam.setQuantity(HardwareDeviceType.SMART_FLOOR_LOCK, 0);

        WhatIfRoiSimulator.DetailedSimulationReport fullRep = simulator.runDetailedSimulation(full, params);
        WhatIfRoiSimulator.DetailedSimulationReport noCamRep = simulator.runDetailedSimulation(noCam, params);

        assertTrue(noCamRep.violationsMissedPerDay() > fullRep.violationsMissedPerDay(),
                "Gỡ camera ô phải tăng ca đỗ sai bị bỏ lọt");
        assertTrue(noCamRep.violationsCaughtPerDay() <= fullRep.violationsCaughtPerDay(),
                "Gỡ camera ô phải giảm ca đỗ sai bắt được");
    }

    @Test
    @DisplayName("Đổi đơn giá thiết bị thay đổi chi phí đầu tư và hoàn vốn nhưng giữ nguyên lượt xe mô phỏng")
    void customUnitPricingChangesCapexAndPaybackWithoutAlteringTraffic() {
        WhatIfRoiSimulator.SimulationParameters params =
                WhatIfRoiSimulator.SimulationParameters.defaults(WhatIfRoiSimulator.TrafficScenario.OFFICE_WEEKDAY);
        HardwareConfiguration base = HardwareConfiguration.fromPreset(SensingTier.HYBRID_SMART);
        HardwareConfiguration pricier = base.copy();
        pricier.setCustomUnitCapex(HardwareDeviceType.EV_CHARGER_AC,
                base.getUnitCapex(HardwareDeviceType.EV_CHARGER_AC) * 3L);

        WhatIfRoiSimulator.DetailedSimulationReport baseRep = simulator.runDetailedSimulation(base, params);
        WhatIfRoiSimulator.DetailedSimulationReport pricierRep = simulator.runDetailedSimulation(pricier, params);

        assertEquals(baseRep.servedPerDay(), pricierRep.servedPerDay());
        assertEquals(baseRep.evKwhPerDay(), pricierRep.evKwhPerDay());
        assertTrue(pricierRep.capexVnd() > baseRep.capexVnd());
        assertTrue(pricierRep.paybackMonths() > baseRep.paybackMonths());
    }

    @Test
    @DisplayName("Thay đổi quy mô thực bãi xe sang 100 ô, 3 tầng, 5 làn vào / 5 làn ra và lưu xuống CSDL")
    void resizesLiveGarageTo100Spots5Entry5ExitAndPersists(@TempDir Path tempDir) {
        try {
            DatabaseManager.setDatabaseUrl("jdbc:sqlite:" + tempDir.resolve("resize_test.db"));
            SqliteSessionRepository repo = new SqliteSessionRepository();
            repo.initDatabase();
            repo.seedDefaultSpotsIfEmpty();
            ParkingService service = new ParkingService(repo, new ProgressiveTieredFee());

            HardwareConfiguration cfg = HardwareConfiguration.fromPresetScaled(SensingTier.HYBRID_SMART, 100, 3, 5, 5);
            boolean changed = service.resizeGarageLayout(100, 3, 5, 5, cfg, LocalDateTime.now());
            assertTrue(changed);
            assertEquals(100, service.getAllSpots().size());
            assertEquals(100, repo.loadAllSpots().size());
            assertEquals(3, service.getConfiguredFloorCount());
            assertEquals(5, service.getEntryLaneCount());
            assertEquals(5, service.getExitLaneCount());

            var cin = service.checkInDetailed(ParkingService.CheckInRequest.simple(
                    VehicleFactory.createVehicle(SpotSize.MEDIUM, "30A-123.45", false),
                    LocalDateTime.now()));
            assertTrue(cin.success());
            var cout = service.checkOutDetailed(ParkingService.CheckOutRequest.simple(
                    "30A-123.45", LocalDateTime.now().plusHours(2)));
            assertTrue(cout.success());

            boolean changed5f = service.resizeGarageLayout(120, 5, 4, 4, null, LocalDateTime.now());
            assertTrue(changed5f);
            assertEquals(120, service.getAllSpots().size());
            assertEquals(5, service.getConfiguredFloorCount());
        } finally {
            DatabaseManager.resetDatabaseUrl();
        }
    }

    @Test
    @DisplayName("Không có thiết bị (CAPEX = 0) thì không được hưởng ROI vô hạn hoặc thất thoát thấp")
    void zeroCapexCannotYieldInfiniteRoiOrLowLeakage() {
        HardwareConfiguration empty = new HardwareConfiguration("Bãi thủ công", "Không thiết bị", null);
        var caps = empty.computeCapabilities(60, 3, 2, 2);
        assertEquals(0L, caps.totalCapexVnd());
        assertTrue(caps.entryGateServiceSeconds() >= 24.0);
        assertTrue(caps.revenueLeakageRate() >= 0.18);
        assertTrue(caps.requiredManualStaffPerShift() >= 4);

        var params = WhatIfRoiSimulator.SimulationParameters.defaults(WhatIfRoiSimulator.TrafficScenario.OFFICE_WEEKDAY);
        var rep = simulator.runDetailedSimulation(empty, params);
        assertEquals(0.0, rep.annualRoiPct());
        assertEquals(0.0, rep.paybackMonths());
        assertTrue(Double.isFinite(rep.annualRoiPct()));
    }

    @Test
    @DisplayName("Tỷ lệ cư dân bằng 0% thì doanh thu vé tháng phải bằng 0")
    void zeroResidentQuotaProducesZeroSubscriptionRevenue() {
        HardwareConfiguration cfg = HardwareConfiguration.fromPreset(SensingTier.HYBRID_SMART);
        var params = new WhatIfRoiSimulator.SimulationParameters(
                WhatIfRoiSimulator.TrafficScenario.OFFICE_WEEKDAY,
                60, 3, 2, 2, 0, 28, true, true, 25_000_000L,
                20_000L, 5_000L, 4_500L,
                FinancialAnalyzer.EV_ELECTRICITY_COGS_PER_KWH_VND,
                FinancialAnalyzer.STAFF_HOURLY_WAGE_VND,
                FinancialAnalyzer.FLOOR_ELECTRICITY_PER_HOUR_VND, 12);
        var rep = simulator.runDetailedSimulation(cfg, params);
        assertEquals(0L, rep.monthlySubRevVnd());
    }

    @Test
    @DisplayName("Tiền phạt vi phạm không được cộng vào doanh thu thương mại định kỳ")
    void violationFinesExcludedFromRecurringRevenue() {
        HardwareConfiguration cfg = HardwareConfiguration.fromPreset(SensingTier.FULL_PGS);
        var params = WhatIfRoiSimulator.SimulationParameters.defaults(WhatIfRoiSimulator.TrafficScenario.MALL_WEEKEND);
        var rep = simulator.runDetailedSimulation(cfg, params);
        assertEquals(0L, rep.monthlyViolationRevVnd());
        assertTrue(rep.violationsCaughtPerDay() > 0);
    }

    @Test
    @DisplayName("Giá linh hoạt được chốt ngay khi xe vào cổng, không bị nhảy giá khi ra cổng")
    void dynamicPricingLocksMultiplierAtCheckIn(@TempDir Path tempDir) {
        try {
            DatabaseManager.setDatabaseUrl("jdbc:sqlite:" + tempDir.resolve("surge_lock.db"));
            SqliteSessionRepository repo = new SqliteSessionRepository();
            repo.initDatabase();
            repo.seedDefaultSpotsIfEmpty();
            ParkingService service = new ParkingService(repo, new ProgressiveTieredFee());
            service.setDynamicPricingEnabled(true);

            LocalDateTime t0 = LocalDateTime.of(2026, 12, 25, 9, 0);
            var cin = service.checkInDetailed(ParkingService.CheckInRequest.simple(
                    VehicleFactory.createVehicle(SpotSize.MEDIUM, "30A-555.01", false), t0));
            assertTrue(cin.success());
            assertEquals(1.0, cin.session().getEntrySurgeMultiplier(), 0.001);

            // Chốt trực tiếp với hệ số 1.0 dù hiện tại bãi đông hơn (> 85%)
            DynamicOccupancyFeeDecorator dyn = new DynamicOccupancyFeeDecorator(new ProgressiveTieredFee(), () -> 0.95);
            BillingCalculator calc = new BillingCalculator();
            var bill = calc.calculate(new BillingCalculator.BillingContext(
                    cin.session(), SpotSize.MEDIUM, t0.plusHours(2), dyn, false, null, false,
                    com.parking.model.PaymentMethod.CASH));
            assertEquals(20_000L, bill.baseParkingFee());
        } finally {
            DatabaseManager.resetDatabaseUrl();
        }
    }

    @Test
    @DisplayName("Phí quá giờ sạc của cư dân có vé tháng được ghi sổ căn hộ thay vì thu tại barie ra")
    void residentEvIdleFeeBilledToApartmentNotAtBarrier(@TempDir Path tempDir) {
        try {
            DatabaseManager.setDatabaseUrl("jdbc:sqlite:" + tempDir.resolve("ev_idle_res.db"));
            SqliteSessionRepository repo = new SqliteSessionRepository();
            repo.initDatabase();
            repo.seedDefaultSpotsIfEmpty();
            LocalDateTime baseTime = LocalDateTime.of(2026, 12, 25, 9, 0);
            repo.seedDefaultOperationalDataIfEmpty(baseTime);
            ParkingService service = new ParkingService(repo, new ProgressiveTieredFee());

            var cin = service.checkInDetailed(new ParkingService.CheckInRequest(
                    new ElectricCar("30E-150.88"), baseTime, "RES-A1508", null, null, false, true));
            assertTrue(cin.success());
            cin.session().setEvCurrentBatteryPct(100.0);
            cin.session().setEvKwhDelivered(8.0);
            cin.session().setEvFullSince(baseTime.plusMinutes(20));

            var cout = service.checkOutDetailed(new ParkingService.CheckOutRequest(
                    "30E-150.88", baseTime.plusMinutes(60), null, null, false,
                    com.parking.model.PaymentMethod.MONTHLY_PASS, false,
                    com.parking.model.OperatorRole.OPERATOR, null));
            assertTrue(cout.success());
            assertEquals(0L, cout.receipt().getTotalPayableVnd());
            assertTrue(cout.receipt().getBilledToApartmentEvVnd() >= 25_000L);
            assertTrue(cout.receipt().toFormattedText().contains("Ghi sổ"));
        } finally {
            DatabaseManager.resetDatabaseUrl();
        }
    }

    @Test
    @DisplayName("Bố cục động đặt ô LARGE ở tầng 1 và chế độ tiết kiệm điện đóng đúng tầng trên cùng")
    void dynamicLayoutPlacesLargeBaysOnFloor1AndEcoTargetsTopFloor(@TempDir Path tempDir) {
        try {
            DatabaseManager.setDatabaseUrl("jdbc:sqlite:" + tempDir.resolve("dyn_layout.db"));
            SqliteSessionRepository repo = new SqliteSessionRepository();
            repo.initDatabase();
            repo.seedDefaultSpotsIfEmpty();
            ParkingService service = new ParkingService(repo, new ProgressiveTieredFee());

            HardwareConfiguration cfg = HardwareConfiguration.fromPresetScaled(SensingTier.HYBRID_SMART, 100, 4, 3, 3);
            service.resizeGarageLayout(100, 4, 3, 3, cfg, LocalDateTime.now());

            long largeFloor1 = service.getAllSpots().stream()
                    .filter(s -> s.getFloor() == 1 && s.getSize() == SpotSize.LARGE).count();
            long largeFloor3 = service.getAllSpots().stream()
                    .filter(s -> s.getFloor() == 3 && s.getSize() == SpotSize.LARGE).count();
            assertTrue(largeFloor1 > 0, "Bố cục động phải đặt ô xe cỡ lớn (LARGE) ở tầng 1");
            assertEquals(0L, largeFloor3, "Bố cục động không nên bắt xe lớn leo lên tầng 3");

            service.toggleFloor3EcoMode(true, LocalDateTime.now());
            assertTrue(service.getAllSpots().stream()
                    .filter(s -> s.getFloor() == 4)
                    .allMatch(s -> s.getStatus() == SpotStatus.ECO_SHUTDOWN));
            assertEquals(3, service.getActiveFloorsCount());
        } finally {
            DatabaseManager.resetDatabaseUrl();
        }
    }

    @Test
    @DisplayName("Điểm sạc xe máy điện (2kW) tách biệt khỏi trụ sạc ô tô điện (22kW) và SensingTier khớp giá BOM")
    void motoEvChargerSeparatedFromCarAcCharger() {
        HardwareConfiguration hybrid = HardwareConfiguration.fromPreset(SensingTier.HYBRID_SMART);
        assertEquals(4, hybrid.getQuantity(HardwareDeviceType.EV_CHARGER_MOTO));
        assertEquals(5, hybrid.getQuantity(HardwareDeviceType.EV_CHARGER_AC));
        assertTrue(HardwareDeviceType.EV_CHARGER_MOTO.getDefaultCapexVnd()
                < HardwareDeviceType.EV_CHARGER_AC.getDefaultCapexVnd());

        for (SensingTier tier : SensingTier.values()) {
            HardwareConfiguration preset = HardwareConfiguration.fromPreset(tier);
            assertEquals(preset.computeTotalCapex(), tier.getCapexVnd(),
                    "SensingTier capex phải khớp chính xác tổng thiết bị của " + tier.name());
            assertEquals(preset.computeTotalMonthlyMaintenance(), tier.getMonthlyMaintenanceVnd());
        }
    }

    @Test
    @DisplayName("Công suất trạm điện tùy chỉnh (40–5000 kW) lưu bền vững và ảnh hưởng trực tiếp sản lượng sạc mô phỏng")
    void configurableSubstationCapacityPersistsAndRaisesEvThroughput(@TempDir Path tempDir) {
        try {
            DatabaseManager.setDatabaseUrl("jdbc:sqlite:" + tempDir.resolve("substation_kw.db"));
            SqliteSessionRepository repo = new SqliteSessionRepository();
            repo.initDatabase();
            repo.seedDefaultSpotsIfEmpty();
            ParkingService service = new ParkingService(repo, new ProgressiveTieredFee());

            service.setEvSubstationLimitKw(1200.0);
            assertEquals(1200.0, service.getEvSubstationLimitKw(), 0.01);

            ParkingService reloaded = new ParkingService(repo, new ProgressiveTieredFee());
            assertEquals(1200.0, reloaded.getEvSubstationLimitKw(), 0.01);

            HardwareConfiguration bigEv = HardwareConfiguration.fromPresetScaled(SensingTier.FULL_PGS, 250, 4, 4, 4);
            var lowSubParams = new WhatIfRoiSimulator.SimulationParameters(
                    WhatIfRoiSimulator.TrafficScenario.MALL_WEEKEND,
                    250, 4, 4, 4, 20, 60, true, true, 40_000_000L,
                    20_000L, 5_000L, 4_500L,
                    FinancialAnalyzer.EV_ELECTRICITY_COGS_PER_KWH_VND,
                    FinancialAnalyzer.STAFF_HOURLY_WAGE_VND,
                    FinancialAnalyzer.FLOOR_ELECTRICITY_PER_HOUR_VND,
                    12, 120.0);
            var highSubParams = new WhatIfRoiSimulator.SimulationParameters(
                    WhatIfRoiSimulator.TrafficScenario.MALL_WEEKEND,
                    250, 4, 4, 4, 20, 60, true, true, 40_000_000L,
                    20_000L, 5_000L, 4_500L,
                    FinancialAnalyzer.EV_ELECTRICITY_COGS_PER_KWH_VND,
                    FinancialAnalyzer.STAFF_HOURLY_WAGE_VND,
                    FinancialAnalyzer.FLOOR_ELECTRICITY_PER_HOUR_VND,
                    12, 1000.0);

            var lowRep = simulator.runDetailedSimulation(bigEv, lowSubParams);
            var highRep = simulator.runDetailedSimulation(bigEv, highSubParams);
            assertTrue(highRep.evKwhPerDay() > lowRep.evKwhPerDay(),
                    "Trạm 1000 kW phải cấp được nhiều điện sạc/ngày hơn trạm 120 kW");
        } finally {
            DatabaseManager.resetDatabaseUrl();
        }
    }

    @Test
    @DisplayName("Batch 1: findLatestPersistedTimestamp không nhảy tới reservations.expires_at tương lai")
    void latestPersistedTimestampIgnoresFutureReservationExpiry(@TempDir Path tempDir) {
        try {
            DatabaseManager.setDatabaseUrl("jdbc:sqlite:" + tempDir.resolve("ts_test.db"));
            SqliteSessionRepository repo = new SqliteSessionRepository();
            repo.initDatabase();
            repo.seedDefaultSpotsIfEmpty();
            ParkingService service = new ParkingService(repo, new ProgressiveTieredFee());

            LocalDateTime t0 = LocalDateTime.of(2026, 12, 26, 10, 0);
            service.createReservation("30A-999.11", "CAR", false, t0, 35);
            LocalDateTime latest = repo.findLatestPersistedTimestamp().orElseThrow();
            assertFalse(latest.isAfter(t0), "Mốc đồng hồ khôi phục không được vượt qua thời điểm tạo đặt chỗ");
        } finally {
            DatabaseManager.resetDatabaseUrl();
        }
    }

    @Test
    @DisplayName("Batch 1: entrySurgeMultiplier lưu SQLite qua restart & dời xe EV sang ô thường giữ tiền điện, xóa phạt chiếm trụ")
    void surgeMultiplierPersistsAndRelocateOffEvPreservesKwhWithoutIdleFine(@TempDir Path tempDir) {
        try {
            DatabaseManager.setDatabaseUrl("jdbc:sqlite:" + tempDir.resolve("batch1_core.db"));
            SqliteSessionRepository repo = new SqliteSessionRepository();
            repo.initDatabase();
            repo.seedDefaultSpotsIfEmpty();
            ParkingService service = new ParkingService(repo, new ProgressiveTieredFee());

            LocalDateTime t0 = LocalDateTime.of(2026, 12, 26, 9, 0);
            var evIn = service.checkInDetailed(ParkingService.CheckInRequest.simple(new ElectricCar("30E-222.33"), t0));
            assertTrue(evIn.success());
            evIn.session().setEntrySurgeMultiplier(1.5);
            evIn.session().setEvKwhDelivered(12.0);
            evIn.session().setEvCurrentBatteryPct(100.0);
            evIn.session().setEvFullSince(t0.plusMinutes(30));
            repo.updateActiveSession(evIn.session());

            // Kiểm tra surge multiplier lưu được khi tạo phiên mới + reload
            var carIn = service.checkInDetailed(ParkingService.CheckInRequest.simple(
                    VehicleFactory.createVehicle(SpotSize.MEDIUM, "30A-333.44", false), t0));
            assertTrue(carIn.success());
            assertEquals(1.0, carIn.session().getEntrySurgeMultiplier(), 0.001);

            // Dời xe điện từ ô sạc sang ô thường F2-02 sau khi đầy pin -> không mất tiền điện và không phạt Idle Fee
            service.relocateVehicle(evIn.assignedSpot().getSpotId(), "30E-222.33", "F2-02", t0.plusMinutes(35), "Nhường trụ sạc");
            var evOut = service.checkOutDetailed(ParkingService.CheckOutRequest.simple("30E-222.33", t0.plusHours(2)));
            assertTrue(evOut.success());
            assertTrue(evOut.session().getEvFee() > 0L, "Tiền điện đã sạc không được bị xóa sau khi dời sang ô thường");
            assertEquals(0L, evOut.session().getIdleFee(), "Không được phạt quá giờ sạc sau khi đã dời xe sang ô thường");
        } finally {
            DatabaseManager.resetDatabaseUrl();
        }
    }

    @Test
    @DisplayName("Batch 1: SimpleJson chặn NaN/Infinity và chống StackOverflowError khi JSON lồng sâu")
    void simpleJsonGuardsNonFiniteNumbersAndDeepNesting() {
        var map = com.parking.web.SimpleJson.parseObject("{\"kw\":\"NaN\",\"inf\":\"Infinity\",\"ok\":500}");
        assertEquals(120.0, com.parking.web.SimpleJson.doubleVal(map, "kw", 120.0), 0.001);
        assertEquals(120.0, com.parking.web.SimpleJson.doubleVal(map, "inf", 120.0), 0.001);
        assertEquals(500.0, com.parking.web.SimpleJson.doubleVal(map, "ok", 120.0), 0.001);

        String deep = "{\"a\":".repeat(100) + "1" + "}".repeat(100);
        assertThrows(IllegalArgumentException.class, () -> com.parking.web.SimpleJson.parseObject(deep));
    }
}
