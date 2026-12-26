package com.parking.economics;

import com.parking.data.DatabaseManager;
import com.parking.data.SqliteSessionRepository;
import com.parking.model.Car;
import com.parking.model.ElectricCar;
import com.parking.model.HardwareConfiguration;
import com.parking.model.HardwareDeviceType;
import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.PaymentMethod;
import com.parking.model.SensingTier;
import com.parking.model.SpotStatus;
import com.parking.model.SpotZoneType;
import com.parking.service.ParkingService;
import com.parking.service.ProgressiveTieredFee;
import com.parking.service.Stats;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Kiểm thử Lắp ghép Thiết bị Mô-đun, Sạc nhanh DC, ROI Monte Carlo & Xuất Proposal")
class ModularHardwareAndRoiTest {

    @TempDir
    Path tempDir;

    private SqliteSessionRepository repo;
    private ParkingService service;
    private LocalDateTime baseTime;

    @BeforeEach
    void setUp() {
        Path dbFile = tempDir.resolve("modular_hw_test.db");
        DatabaseManager.setDatabaseUrl("jdbc:sqlite:" + dbFile.toAbsolutePath());
        repo = new SqliteSessionRepository();
        repo.initDatabase();
        repo.seedDefaultSpotsIfEmpty();
        baseTime = LocalDateTime.of(2026, 12, 25, 9, 0);
        repo.seedDefaultOperationalDataIfEmpty(baseTime);

        service = new ParkingService(repo, new ProgressiveTieredFee());
        Stats stats = new Stats();
        service.setStats(stats);
        service.addListener(stats);
    }

    @AfterEach
    void tearDown() {
        DatabaseManager.resetDatabaseUrl();
    }

    @Test
    @DisplayName("HardwareConfiguration: Tính đúng CAPEX preset, sửa đơn giá tùy chỉnh, withAddedDevice bất biến & suy diễn tốc độ cổng")
    void hardwareConfigurationPricingAndCapabilities() {
        HardwareConfiguration gateOnly = HardwareConfiguration.fromPreset(SensingTier.GATE_ONLY);
        HardwareConfiguration fullPgs = HardwareConfiguration.fromPreset(SensingTier.FULL_PGS);

        assertTrue(fullPgs.computeTotalCapex() > gateOnly.computeTotalCapex());
        assertTrue(fullPgs.computeTotalMonthlyMaintenance() > gateOnly.computeTotalMonthlyMaintenance());

        // Tùy chỉnh đơn giá & khôi phục mặc định
        long defaultLpr = HardwareDeviceType.LPR_CAMERA.getDefaultCapexVnd();
        gateOnly.setCustomUnitCapex(HardwareDeviceType.LPR_CAMERA, 20_000_000L);
        assertEquals(20_000_000L, gateOnly.getUnitCapex(HardwareDeviceType.LPR_CAMERA));
        gateOnly.resetDefaultPricing();
        assertEquals(defaultLpr, gateOnly.getUnitCapex(HardwareDeviceType.LPR_CAMERA));

        // withAddedDevice không làm biến đổi bản gốc
        int baseBarriers = gateOnly.getQuantity(HardwareDeviceType.HIGH_SPEED_BARRIER);
        HardwareConfiguration upgraded = gateOnly.withAddedDevice(HardwareDeviceType.HIGH_SPEED_BARRIER, 4)
                .withAddedDevice(HardwareDeviceType.LPR_CAMERA, 2)
                .withAddedDevice(HardwareDeviceType.PAY_ON_FOOT_KIOSK, 2);
        assertEquals(baseBarriers, gateOnly.getQuantity(HardwareDeviceType.HIGH_SPEED_BARRIER));
        assertEquals(baseBarriers + 4, upgraded.getQuantity(HardwareDeviceType.HIGH_SPEED_BARRIER));

        var baseCaps = gateOnly.computeCapabilities(60, 3, 2, 2);
        var upgCaps = upgraded.computeCapabilities(60, 3, 2, 2);
        assertTrue(upgCaps.entryGateServiceSeconds() < baseCaps.entryGateServiceSeconds());
        assertTrue(upgCaps.exitGateServiceSeconds() < baseCaps.exitGateServiceSeconds());
        assertTrue(upgCaps.revenueLeakageRate() < baseCaps.revenueLeakageRate());
        assertTrue(upgCaps.barrierSpeedMultiplier() > baseCaps.barrierSpeedMultiplier());
    }

    @Test
    @DisplayName("ParkingService + SQLite: Lắp DC 60kW / Khóa gập / PGS lên ô, lưu bền vững sau khi mở lại DB & chặn thao tác sai")
    void configureSpotHardwarePersistsAndValidates() {
        // Không cho phép lắp sạc nhanh DC 60kW lên ô xe máy SMALL
        assertThrows(IllegalArgumentException.class,
                () -> service.configureSpotHardware("F1-01", true, true, false, true, baseTime));

        // Lắp trụ sạc nhanh DC 60kW + khóa gập + camera PGS lên ô F2-01 (MEDIUM)
        ParkingSpot updated = service.configureSpotHardware("F2-01", true, true, true, true, baseTime);
        assertTrue(updated.hasEvCharger());
        assertTrue(updated.isEvFastDcCharger());
        assertTrue(updated.hasFloorLock());
        assertTrue(updated.hasPgsCamera());

        // Check-in ô tô điện vào F2-01 đang sạc -> không được gỡ trụ sạc
        ParkingService.CheckInOutcome in = service.checkInDetailed(new ParkingService.CheckInRequest(
                new ElectricCar("30E-111.22"), baseTime, null, null, "F2-01", false, true));
        assertTrue(in.success());
        assertTrue(in.session().isEvCardSwiped());
        assertThrows(IllegalStateException.class,
                () -> service.configureSpotHardware("F2-01", false, false, true, true, baseTime.plusMinutes(5)));

        // Khởi tạo lại ParkingService từ cùng file SQLite -> dữ liệu thiết bị được giữ nguyên
        ParkingService reloaded = new ParkingService(repo, new ProgressiveTieredFee());
        ParkingSpot f201 = reloaded.findSpotById("F2-01").orElseThrow();
        assertTrue(f201.hasEvCharger());
        assertTrue(f201.isEvFastDcCharger());
        assertTrue(f201.hasFloorLock());
        assertTrue(f201.hasPgsCamera());
        assertTrue(reloaded.getHardwareConfig().getQuantity(HardwareDeviceType.EV_CHARGER_DC_FAST) >= 1);
    }

    @Test
    @DisplayName("EV Charging: Ô lắp trụ sạc nhanh DC 60kW nạp điện nhanh hơn hẳn trụ AC 22kW trong 30 phút")
    void fastDcChargesMuchFasterThanAc() {
        // F2-21 mặc định là AC 22kW, nâng F2-22 thành DC 60kW
        service.configureSpotHardware("F2-22", true, true, false, false, baseTime);

        ParkingService.CheckInOutcome acIn = service.checkInDetailed(new ParkingService.CheckInRequest(
                new ElectricCar("30E-222.01"), baseTime, null, null, "F2-21", false, true));
        ParkingService.CheckInOutcome dcIn = service.checkInDetailed(new ParkingService.CheckInRequest(
                new ElectricCar("30E-222.02"), baseTime, null, null, "F2-22", false, true));
        assertTrue(acIn.success());
        assertTrue(dcIn.success());

        // Cố định mức pin khởi điểm giống nhau để so sánh công bằng
        acIn.session().setEvCurrentBatteryPct(20.0);
        dcIn.session().setEvCurrentBatteryPct(20.0);

        service.tick(baseTime);
        service.tick(baseTime.plusMinutes(30));

        ParkingSession acSession = service.findSessionForQuery("30E-222.01");
        ParkingSession dcSession = service.findSessionForQuery("30E-222.02");
        assertTrue(dcSession.getEvKwhDelivered() > acSession.getEvKwhDelivered() * 2.0,
                "Trụ DC 60kW phải nạp gấp >2 lần trụ AC 22kW trong 30 phút");
        assertTrue(dcSession.getEvCurrentBatteryPct() > acSession.getEvCurrentBatteryPct());
    }

    @Test
    @DisplayName("WhatIfRoiSimulator: Quy mô lớn 200 ô, khoảng tin cậy Monte Carlo, dòng tiền 36 tháng & ROI biên")
    void dynamicScaleMonteCarloAndMarginalRoi() {
        WhatIfRoiSimulator sim = new WhatIfRoiSimulator();
        WhatIfRoiSimulator.SimulationParameters params = new WhatIfRoiSimulator.SimulationParameters(
                WhatIfRoiSimulator.TrafficScenario.MALL_WEEKEND,
                200, 4, 2, 2, 25, 35,
                true, true, 120_000_000L,
                20_000L, 5_000L, 4_500L, 2_850L, 35_000L, 18_000L, 10
        );

        HardwareConfiguration baseLowTech = HardwareConfiguration.fromPresetScaled(SensingTier.GATE_ONLY, 200, 4, 2, 2);
        baseLowTech.setQuantity(HardwareDeviceType.LPR_CAMERA, 0);

        List<WhatIfRoiSimulator.ConfigRoiResult> results = sim.compareCustomAgainstPresets(baseLowTech, params);
        assertEquals(5, results.size()); // 4 preset + 1 custom
        assertEquals(1, results.stream().filter(WhatIfRoiSimulator.ConfigRoiResult::recommended).count());

        for (WhatIfRoiSimulator.ConfigRoiResult r : results) {
            assertEquals(36, r.cumulativeCashflow36m().length);
            assertTrue(r.netProfitMinVnd() <= r.monthlyNetProfitVnd());
            assertTrue(r.monthlyNetProfitVnd() <= r.netProfitMaxVnd());
        }

        WhatIfRoiSimulator.MarginalDeviceImpact addLpr = sim.evaluateMarginalDeviceImpact(
                baseLowTech, params, HardwareDeviceType.LPR_CAMERA, 4);
        assertEquals(4 * HardwareDeviceType.LPR_CAMERA.getDefaultCapexVnd(), addLpr.addedCapexVnd());
        assertTrue(addLpr.deltaWaitSeconds() < 0, "Thêm 4 camera LPR cho bãi 200 ô thiếu LPR phải giảm thời gian chờ cổng");
        assertTrue(addLpr.deltaMonthlyLeakageSavedVnd() > 0, "Thêm 4 camera LPR phải giảm thất thoát doanh thu");
    }

    @Test
    @DisplayName("ProposalReportExporter: Xuất HTML có SVG dòng tiền 36 tháng và CSV BOM mở chuẩn Excel")
    void exportProposalHtmlAndCsv() throws Exception {
        WhatIfRoiSimulator sim = new WhatIfRoiSimulator();
        HardwareConfiguration cfg = HardwareConfiguration.fromPreset(SensingTier.HYBRID_SMART);
        cfg.setProjectName("TTTM Riverside Plaza — Demo B2B");
        WhatIfRoiSimulator.SimulationParameters params = WhatIfRoiSimulator.SimulationParameters.defaults(
                WhatIfRoiSimulator.TrafficScenario.MALL_WEEKEND);
        List<WhatIfRoiSimulator.ConfigRoiResult> comparisons = sim.compareCustomAgainstPresets(cfg, params);
        List<WhatIfRoiSimulator.MarginalDeviceImpact> marginals = List.of(
                sim.evaluateMarginalDeviceImpact(cfg, params, HardwareDeviceType.EV_CHARGER_DC_FAST, 2)
        );

        Path htmlFile = tempDir.resolve("proposal.html");
        Path csvFile = tempDir.resolve("bom_roi.csv");
        ProposalReportExporter.exportProposalHtml(htmlFile.toFile(), cfg, params, comparisons, marginals);
        ProposalReportExporter.exportBomAndRoiCsv(csvFile.toFile(), cfg, comparisons);

        String html = Files.readString(htmlFile, StandardCharsets.UTF_8);
        assertTrue(html.contains("TTTM Riverside Plaza — Demo B2B"));
        assertTrue(html.contains("<svg"));
        assertTrue(html.contains("Danh mục Thiết bị &amp; Dự toán Chi phí"));
        assertTrue(html.contains("Hiệu quả khi lắp thêm thiết bị"));

        String csv = Files.readString(csvFile, StandardCharsets.UTF_8);
        assertTrue(csv.startsWith("\uFEFF"), "CSV phải có UTF-8 BOM để Excel hiển thị đúng tiếng Việt");
        assertTrue(csv.contains("Camera nhận diện biển số"));
        assertTrue(csv.contains("PHẦN 2: SO SÁNH HIỆU QUẢ ĐẦU TƯ"));
    }

    @Test
    @DisplayName("EV Overflow, Lắp nhanh trụ DC 60kW & Reset Demo State hoạt động chính xác")
    void evOverflowQuickInstallAndResetDemo() {
        // Lấp đầy cả 5 trụ EV ô tô mặc định F2-21..F2-25
        for (int i = 1; i <= 5; i++) {
            ParkingService.CheckInOutcome in = service.checkInDetailed(new ParkingService.CheckInRequest(
                    new ElectricCar("30E-500.0" + i), baseTime, null, null, "F2-2" + i, false, true));
            assertTrue(in.success());
            assertTrue(in.session().isEvCardSwiped());
        }

        // Xe điện thứ 6 phải tràn sang ô không sạc với thông báo rõ ràng
        ParkingService.CheckInOutcome overflow = service.checkInDetailed(new ParkingService.CheckInRequest(
                new ElectricCar("30E-500.06"), baseTime, null, null, null, false, true));
        assertTrue(overflow.success());
        assertFalse(overflow.session().isEvCardSwiped());
        assertTrue(overflow.gateActionTag().contains("HẾT TRỤ EV"));
        assertTrue(overflow.message().contains("KHÔNG sạc"));

        // Lắp nhanh trụ DC 60kW vào 1 ô trống Tầng 2 -> xe điện thứ 7 được xếp thẳng vào trụ mới đó!
        ParkingSpot newDc = service.quickInstallEvChargerOnAvailableBay(true, baseTime);
        assertTrue(newDc.hasEvCharger());
        assertTrue(newDc.isEvFastDcCharger());

        ParkingService.CheckInOutcome seventh = service.checkInDetailed(new ParkingService.CheckInRequest(
                new ElectricCar("30E-500.07"), baseTime, null, null, null, false, true));
        assertTrue(seventh.success());
        assertEquals(newDc.getSpotId(), seventh.assignedSpot().getSpotId());
        assertTrue(seventh.session().isEvCardSwiped());

        // Reset Demo State: có doanh thu lịch sử dương, 8 xe đang đỗ & còn trống 3/5 trụ EV F2
        service.resetToCleanDemoState(baseTime);
        assertTrue(service.getStats().getTotalRevenue() > 0);
        assertEquals(8, service.getAllActiveSessions().size());
        long freeEvF2 = service.getAllSpots().stream()
                .filter(s -> s.getFloor() == 2 && s.hasEvCharger() && !s.isOccupied())
                .count();
        assertEquals(3, freeEvF2);
    }

    @Test
    @DisplayName("Phát hiện và chặn đỗ sai phụ thuộc đúng thiết bị lắp trên ô (không camera, có camera, có khóa sàn)")
    void wrongSpotDetectionDependsOnSpotHardware() {
        // 1. Gói Cơ bản (0 camera ô, 0 khóa sàn) + đảm bảo F2-23 là ô sạc ô tô không camera/khóa
        service.applyHardwareConfigurationToGarage(HardwareConfiguration.fromPreset(SensingTier.GATE_ONLY), true, baseTime);
        assertEquals(0, service.getAllSpots().stream().filter(ParkingSpot::hasPgsCamera).count());
        assertEquals(0, service.getAllSpots().stream().filter(ParkingSpot::hasFloorLock).count());
        service.configureSpotHardware("F2-23", true, false, false, false, baseTime);

        ParkingService.CheckInOutcome undetectedEvIn = null;
        for (int i = 0; i < 40; i++) {
            ParkingService.CheckInOutcome out = service.checkInDetailed(new ParkingService.CheckInRequest(
                    new Car("30A-900." + String.format("%02d", i)), baseTime, null, null, null, true, true));
            if (out.success() && out.assignedSpot() != null && out.assignedSpot().hasEvCharger()) {
                undetectedEvIn = out;
                break;
            }
            if (out.success() && out.session() != null) {
                service.checkOutDetailed(new ParkingService.CheckOutRequest(
                        out.session().getLicensePlate(), baseTime.plusMinutes(5), null, null, false,
                        PaymentMethod.QR_TRANSFER, false, null, null));
            }
        }
        assertNotNull(undetectedEvIn, "Xe xăng phải có thể đỗ lọt vào ô sạc không có camera/khóa sàn");
        assertEquals("CHƯA CÓ CAMERA Ô", undetectedEvIn.gateActionTag());
        assertEquals(SpotStatus.OCCUPIED, undetectedEvIn.assignedSpot().getStatus());
        assertNull(undetectedEvIn.session().getViolationType());
        long autoEvIncidents = service.getRecentIncidents().stream()
                .filter(inc -> "EV_SPOT_VIOLATION".equals(inc.getType()))
                .count();
        assertEquals(0, autoEvIncidents, "Không có camera thì không được tự báo đỗ sai");

        long billBeforeFlag = service.previewBill(
                undetectedEvIn.session(), baseTime.plusMinutes(30), null, false, PaymentMethod.QR_TRANSFER).totalPayable();

        // Nhân viên kiểm tra thủ công -> gắn cờ đỗ sai & cộng phụ thu +100.000 ₫
        String flagged = service.flagManualViolation(
                undetectedEvIn.assignedSpot().getSpotId(), undetectedEvIn.session().getLicensePlate(), baseTime.plusMinutes(10));
        assertEquals("EV_SPOT_VIOLATION", flagged);
        assertEquals(SpotStatus.VIOLATION, undetectedEvIn.assignedSpot().getStatus());
        assertEquals("EV_SPOT_VIOLATION", undetectedEvIn.session().getViolationType());
        long billAfterFlag = service.previewBill(
                undetectedEvIn.session(), baseTime.plusMinutes(30), null, false, PaymentMethod.QR_TRANSFER).totalPayable();
        assertEquals(100_000L, billAfterFlag - billBeforeFlag);

        // 2. Gói Kết hợp (20 camera ưu tiên khu sạc EV, VIP, đặt trước) -> F2-23 có camera & tự phát hiện
        service.resetToCleanDemoState(baseTime);
        ParkingSpot f223 = service.findSpotById("F2-23").orElseThrow();
        assertTrue(f223.hasPgsCamera(), "Gói Kết hợp phải ưu tiên gắn camera cho ô sạc EV tầng 2");

        ParkingService.CheckInOutcome detectedEvIn = null;
        for (int i = 0; i < 40; i++) {
            ParkingService.CheckInOutcome out = service.checkInDetailed(new ParkingService.CheckInRequest(
                    new Car("30B-800." + String.format("%02d", i)), baseTime, null, null, null, true, true));
            if (out.success() && out.assignedSpot() != null && out.assignedSpot().hasEvCharger()) {
                detectedEvIn = out;
                break;
            }
            if (out.success() && out.session() != null) {
                service.checkOutDetailed(new ParkingService.CheckOutRequest(
                        out.session().getLicensePlate(), baseTime.plusMinutes(5), null, null, false,
                        PaymentMethod.QR_TRANSFER, false, null, null));
            }
        }
        assertNotNull(detectedEvIn, "Xe xăng đỗ sai vào ô sạc có camera phải được phát hiện");
        assertEquals("PHÁT HIỆN ĐỖ SAI", detectedEvIn.gateActionTag());
        assertEquals(SpotStatus.VIOLATION, detectedEvIn.assignedSpot().getStatus());
        assertEquals("EV_SPOT_VIOLATION", detectedEvIn.session().getViolationType());
        assertTrue(service.getRecentIncidents().stream().anyMatch(inc -> "EV_SPOT_VIOLATION".equals(inc.getType())));

        // 3. Khóa sàn chặn vật lý -> xe không đỗ lọt vào ô EV có khóa sàn
        service.resetToCleanDemoState(baseTime);
        for (String id : List.of("F2-23", "F2-24", "F2-25")) {
            service.configureSpotHardware(id, true, false, true, true, baseTime);
        }
        boolean sawFloorLockBlock = false;
        for (int i = 0; i < 40; i++) {
            ParkingService.CheckInOutcome out = service.checkInDetailed(new ParkingService.CheckInRequest(
                    new Car("30C-700." + String.format("%02d", i)), baseTime, null, null, null, true, true));
            if (out.success() && "KHÓA SÀN CHẶN".equals(out.gateActionTag())) {
                sawFloorLockBlock = true;
                assertNotEquals(SpotZoneType.EV_CHARGING, out.assignedSpot().getZoneType());
                break;
            }
            if (out.success() && out.session() != null) {
                service.checkOutDetailed(new ParkingService.CheckOutRequest(
                        out.session().getLicensePlate(), baseTime.plusMinutes(5), null, null, false,
                        PaymentMethod.QR_TRANSFER, false, null, null));
            }
        }
        assertTrue(sawFloorLockBlock, "Khóa sàn đang dựng phải chặn xe đỗ sai và đẩy về ô hợp lệ");
        assertFalse(service.findSpotById("F2-23").orElseThrow().isOccupied());
    }
}
