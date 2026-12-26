package com.parking.service;

import static org.junit.jupiter.api.Assertions.*;

import com.parking.data.DatabaseManager;
import com.parking.data.SqliteSessionRepository;
import com.parking.economics.FinancialAnalyzer;
import com.parking.economics.WhatIfRoiSimulator;
import com.parking.model.Car;
import com.parking.model.CustomerType;
import com.parking.model.ElectricCar;
import com.parking.model.Motorcycle;
import com.parking.model.OperatorRole;
import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.PaymentMethod;
import com.parking.model.Reservation;
import com.parking.model.SensingTier;
import com.parking.model.SpotSize;
import com.parking.model.SpotStatus;
import com.parking.model.SpotZoneType;
import com.parking.model.Subscription;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@DisplayName("Kiểm thử Trọn bộ 4 Nhóm khách, Vehicle Lock, EV, Đặt chỗ, Multi-Slot & Kinh tế P&L/ROI")
class SmartParkingFlowsTest {

    @TempDir
    Path tempDir;

    private SqliteSessionRepository repo;
    private ParkingService service;
    private Stats stats;
    private LocalDateTime baseTime;

    @BeforeEach
    void setUp() {
        Path dbFile = tempDir.resolve("smart_flows.db");
        DatabaseManager.setDatabaseUrl("jdbc:sqlite:" + dbFile.toAbsolutePath());
        repo = new SqliteSessionRepository();
        repo.initDatabase();
        repo.seedDefaultSpotsIfEmpty();
        baseTime = LocalDateTime.of(2026, 12, 14, 9, 0);
        repo.seedDefaultOperationalDataIfEmpty(baseTime);

        service = new ParkingService(repo, new ProgressiveTieredFee());
        stats = new Stats();
        service.setStats(stats);
        service.addListener(stats);
    }

    @AfterEach
    void tearDown() {
        DatabaseManager.resetDatabaseUrl();
    }

    @Test
    @DisplayName("Biểu phí lũy tiến TTTM áp đúng Trần ngày (Daily Cap) và Phụ thu qua đêm")
    void progressiveFeeAppliesDailyCapAndNightSurcharge() {
        ProgressiveTieredFee fee = new ProgressiveTieredFee();
        // 15 phút đầu miễn phí
        assertEquals(0L, fee.calculateFee(baseTime, baseTime.plusMinutes(15), SpotSize.MEDIUM));
        // 2h ban ngày = 20,000₫
        assertEquals(20_000L, fee.calculateFee(baseTime, baseTime.plusHours(2), SpotSize.MEDIUM));
        // 24h trọn ngày (có 1 đêm) = trần 150,000 + phụ thu đêm 30,000 = 180,000₫ (không phải 480k!)
        assertEquals(180_000L, fee.calculateFee(baseTime, baseTime.plusHours(24), SpotSize.MEDIUM));
    }

    @Test
    @DisplayName("Luồng Cư dân 2FA + Chặn sai thẻ + Vehicle Lock chống trộm & Admin mở cưỡng bức ghi AuditLog")
    void resident2FaAndVehicleLockAntiTheftFlow() {
        // 1. Sai thẻ 2FA -> bị chặn cổng + ghi Incident
        ParkingService.CheckInOutcome badCard = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30A-120.51"), baseTime, "WRONG-CARD", null, null, false, true));
        assertFalse(badCard.success());
        assertEquals("2FA_FAIL", badCard.gateActionTag());

        // 2. Đúng thẻ cư dân RES-A1205-1 -> vào bãi miễn phí lượt
        ParkingService.CheckInOutcome ok = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30A-120.51"), baseTime, "RES-A1205-1", null, null, false, true));
        assertTrue(ok.success());
        assertEquals(CustomerType.RESIDENT, ok.session().getCustomerType());
        assertTrue(ok.session().isFloorOnlyResident());

        // 3. Bật Vehicle Lock -> Thử check-out thường bị KHÓA CỨNG BARIE!
        service.toggleVehicleLock("30A-120.51", true, baseTime.plusMinutes(10), "Bật khóa đêm");
        ParkingService.CheckOutOutcome blocked = service.checkOutDetailed(
                ParkingService.CheckOutRequest.simple("30A-120.51", baseTime.plusHours(2)));
        assertFalse(blocked.success());
        assertTrue(blocked.blockedByVehicleLock());
        assertTrue(service.getRecentIncidents().stream().anyMatch(i -> "THEFT_ATTEMPT_LOCKED".equals(i.getType())));

        // 4. Operator không được mở cưỡng bức, chỉ ADMIN mới được mở cưỡng bức + ghi AuditLog!
        ParkingService.CheckOutOutcome opDenied = service.checkOutDetailed(new ParkingService.CheckOutRequest(
                "30A-120.51", baseTime.plusHours(2), null, null, false,
                PaymentMethod.MONTHLY_PASS, true, OperatorRole.OPERATOR, "Thử mở"));
        assertFalse(opDenied.success());

        ParkingService.CheckOutOutcome adminOk = service.checkOutDetailed(new ParkingService.CheckOutRequest(
                "30A-120.51", baseTime.plusHours(2), null, null, false,
                PaymentMethod.MONTHLY_PASS, true, OperatorRole.ADMIN, "Đã xác minh CCCD chủ xe"));
        assertTrue(adminOk.success());
        assertEquals(0L, adminOk.session().getFee());
        assertTrue(service.getRecentAuditLogs().stream().anyMatch(a -> "FORCE_UNLOCK_EXIT".equals(a.getAction())));
    }

    @Test
    @DisplayName("Luồng Xe điện EV: ưu tiên ô EV, sạc tăng kWh trên SimClock, tính Idle Fee sau đầy pin 15p")
    void evChargingAndIdleFeeFlow() {
        ElectricCar ev = new ElectricCar("30E-555.11");
        ParkingService.CheckInOutcome in = service.checkInDetailed(new ParkingService.CheckInRequest(
                ev, baseTime, null, null, null, false, true));
        assertTrue(in.success());
        assertEquals(SpotZoneType.EV_CHARGING, in.assignedSpot().getZoneType());
        assertTrue(in.session().isEvCardSwiped());

        // Cho pin bắt đầu ở 95% rồi tua SimClock để đạt 100% + quá 25 phút Idle -> phát sinh Idle Fee!
        in.session().setEvCurrentBatteryPct(95.0);
        service.tick(baseTime);
        service.tick(baseTime.plusMinutes(20)); // Đầy 100%
        assertEquals(100.0, in.session().getEvCurrentBatteryPct(), 0.01);
        assertNotNull(in.session().getEvFullSince());

        service.tick(baseTime.plusMinutes(50)); // Dư 30p sau khi đầy -> 15p ân hạn + 15p phạt Idle = 15,000₫
        ParkingService.CheckOutOutcome out = service.checkOutDetailed(new ParkingService.CheckOutRequest(
                ev.getLicensePlate(), baseTime.plusMinutes(50), null, "QR15", false,
                PaymentMethod.QR_TRANSFER, false, OperatorRole.OPERATOR, null));
        assertTrue(out.success());
        assertTrue(out.session().getEvFee() > 0);
        assertEquals(15_000L, out.session().getIdleFee());
        assertNotNull(out.receipt());
        assertTrue(out.receipt().toFormattedText().contains("Phạt Idle trụ EV"));
    }

    @Test
    @DisplayName("Luồng VIP khóa gập 24/7 & Đặt chỗ trước (Nhận chỗ + Auto-Expire No-Show thu cọc)")
    void vipSmartLockAndPreBookingNoShowFlow() {
        // 1. VIP cố định vào đúng ô F2-16 -> hạ khóa gập, ra cổng -> nâng khóa gập lại
        ParkingSpot vipSpot = service.findSpotById("F2-16").orElseThrow();
        assertTrue(vipSpot.hasFloorLock());
        assertTrue(vipSpot.isFloorLockRaised());

        ParkingService.CheckInOutcome vipIn = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30A-888.88"), baseTime, "VIP-001", null, null, false, true));
        assertTrue(vipIn.success());
        assertEquals("F2-16", vipIn.assignedSpot().getSpotId());
        assertFalse(vipSpot.isFloorLockRaised());

        service.checkOut("F2-16", baseTime.plusHours(1));
        assertTrue(vipSpot.isFloorLockRaised());

        // 2. Đặt chỗ trước -> khách không tới sau 20p -> tự hủy No-show, thu cọc 20,000₫, nhả ô!
        Reservation res = service.createReservation("30G-321.00", "CAR", false, baseTime, 20);
        ParkingSpot bookedSpot = service.findSpotById(res.getSpotId()).orElseThrow();
        assertEquals(SpotStatus.RESERVED, bookedSpot.getStatus());

        service.tick(baseTime.plusMinutes(25));
        assertEquals(Reservation.Status.EXPIRED_NO_SHOW, res.getStatus());
        assertEquals(SpotStatus.AVAILABLE, bookedSpot.getStatus());
        assertEquals(20_000L, stats.getNoShowDepositRevenue());
    }

    @Test
    @DisplayName("Multi-Slot 3 Xe máy / 1 Ô MEDIUM, Chặn Blacklist, ECO Tầng 3 và Báo cáo P&L / ROI")
    void multiSlotBlacklistEcoAndRoiAnalytics() {
        // 1. Blacklist bị chặn ngay ở cổng
        ParkingService.CheckInOutcome bl = service.checkInDetailed(
                ParkingService.CheckInRequest.simple(new Car("30A-000.99"), baseTime));
        assertFalse(bl.success());
        assertEquals("BLACKLIST", bl.gateActionTag());

        // 2. Lấp đầy 12 ô SMALL STANDARD trên tầng 1 -> 3 xe máy tiếp theo được gom CHUNG vào 1 ô MEDIUM F2-01!
        for (int i = 1; i <= 12; i++) {
            assertTrue(service.checkIn(new Motorcycle(String.format("29B1-100.%02d", i)), baseTime));
        }
        assertTrue(service.checkIn(new Motorcycle("29B1-200.01"), baseTime));
        assertTrue(service.checkIn(new Motorcycle("29B1-200.02"), baseTime));
        assertTrue(service.checkIn(new Motorcycle("29B1-200.03"), baseTime));

        ParkingSpot sharedBay = service.findSpotById("F2-01").orElseThrow();
        assertEquals(3, sharedBay.getParkedCount());
        assertEquals(3, service.getActiveSessionsBySpotId("F2-01").size());

        // 3. Bật chế độ ECO Tầng 3 -> toàn bộ ô trống Tầng 3 chuyển sang ECO_SHUTDOWN
        service.toggleFloor3EcoMode(true, baseTime.plusMinutes(5));
        assertTrue(service.isFloor3EcoMode());
        assertEquals(SpotStatus.ECO_SHUTDOWN, service.findSpotById("F3-01").orElseThrow().getStatus());

        // 4. P&L & What-If ROI Simulator trả kết quả đầy đủ cho 4 gói phần cứng
        FinancialAnalyzer.PnLSnapshot pnl = new FinancialAnalyzer().computeSnapshot(
                stats, service.getAllSubscriptions(), SensingTier.HYBRID_SMART, 8.0, 2, true);
        assertTrue(pnl.ecoElectricitySavedVnd() > 0);
        assertTrue(pnl.totalGrossRevenue() > 0);

        List<WhatIfRoiSimulator.TierRoiResult> roiList = new WhatIfRoiSimulator().runComparison(
                WhatIfRoiSimulator.TrafficScenario.OFFICE_WEEKDAY, 30, true, true, 25_000_000L);
        assertEquals(4, roiList.size());
        assertEquals(1, roiList.stream().filter(WhatIfRoiSimulator.TierRoiResult::recommended).count());
    }

    @Test
    @DisplayName("Regression: Multi-slot slot_index không crash khi xe 0 ra trước và relocateVehicle giữ đúng DB + Stats")
    void multiSlotSlotIndexReuseAndRelocateRegression() {
        for (int i = 1; i <= 12; i++) {
            assertTrue(service.checkIn(new Motorcycle(String.format("29B1-300.%02d", i)), baseTime));
        }
        // Moto A -> slot_index 0, Moto B -> slot_index 1 tại F2-01
        assertTrue(service.checkIn(new Motorcycle("29B1-400.01"), baseTime));
        assertTrue(service.checkIn(new Motorcycle("29B1-400.02"), baseTime));
        assertEquals(0, service.findSessionForQuery("29B1-400.01").getSlotIndex());
        assertEquals(1, service.findSessionForQuery("29B1-400.02").getSlotIndex());

        // Moto A rời bãi -> Moto C vào lại F2-01 phải lấy lại slot_index=0 (không crash UNIQUE với Moto B ở index=1!)
        service.checkOut("29B1-400.01", baseTime.plusMinutes(30));
        assertTrue(service.checkIn(new Motorcycle("29B1-400.03"), baseTime.plusMinutes(35)));
        assertEquals(0, service.findSessionForQuery("29B1-400.03").getSlotIndex());
        assertEquals(2, service.getActiveSessionsBySpotId("F2-01").size());

        // Điều chuyển Moto C từ F2-01 sang F2-02 -> Stats.occupiedSpots tăng +1 và DB khớp
        int occBefore = stats.getOccupiedSpots();
        service.relocateVehicle("F2-01", "29B1-400.03", "F2-02", baseTime.plusMinutes(40), "Test relocate");
        assertEquals(occBefore + 1, stats.getOccupiedSpots());
        assertEquals("F2-02", service.findSessionForQuery("29B1-400.03").getSpotId());
        assertEquals(1, service.getActiveSessionsBySpotId("F2-01").size());
        assertEquals(1, service.getActiveSessionsBySpotId("F2-02").size());
    }

    @Test
    @DisplayName("Nghiệp vụ thực tế: Cư dân quên thẻ chuyển vé tạm, xe thứ 2 có thẻ riêng hợp lệ, và Pay-on-Foot chốt phí 15p ân hạn")
    void strict2FaAntiPassbackAndPayOnFootFreeze() {
        // 1. Cư dân quên thẻ 2FA -> ghi cảnh báo và cấp vé tạm (TRANSIENT), không khóa cứng cổng vào
        ParkingService.CheckInOutcome noCard = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30A-120.51"), baseTime, "", null, null, false, true));
        assertTrue(noCard.success());
        assertEquals(CustomerType.TRANSIENT, noCard.session().getCustomerType());
        assertEquals("QUÊN THẺ -> VÉ TẠM", noCard.gateActionTag());
        assertTrue(service.getRecentIncidents().stream().anyMatch(i -> "LPR_CARD_MISSING".equals(i.getType())));
        service.checkOut("30A-120.51", baseTime.plusMinutes(10));

        // 2. Xe 1 và xe 2 cùng căn hộ A-1205 nhưng mỗi xe có thẻ tháng riêng -> cả 2 đều vào bằng vé tháng hợp lệ!
        ParkingService.CheckInOutcome car1 = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30A-120.51"), baseTime.plusMinutes(15), "RES-A1205-1", null, null, false, true));
        assertTrue(car1.success());
        assertEquals(CustomerType.RESIDENT, car1.session().getCustomerType());
        assertEquals(PaymentMethod.MONTHLY_PASS, car1.session().getPaymentMethod());

        ParkingService.CheckInOutcome car2 = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30F-120.52"), baseTime.plusMinutes(20), "RES-A1205-2", null, null, false, true));
        assertTrue(car2.success());
        assertEquals(CustomerType.RESIDENT, car2.session().getCustomerType());
        assertEquals(PaymentMethod.MONTHLY_PASS, car2.session().getPaymentMethod());

        // 3. Pay-on-Foot: Vào 09:00, trả trước 11:00 (2h = 20,000đ), ra cổng 11:12 (trong 15p ân hạn dù tổng 2h12m) -> VẪN 20,000đ!
        LocalDateTime tIn = LocalDateTime.of(2026, 12, 14, 9, 0);
        ParkingService.CheckInOutcome guest = service.checkInDetailed(
                ParkingService.CheckInRequest.simple(new Car("30G-555.99"), tIn));
        assertTrue(guest.success());
        long frozen = service.payOnFoot("30G-555.99", PaymentMethod.QR_TRANSFER, null, tIn.plusHours(2));
        assertEquals(20_000L, frozen);

        ParkingService.CheckOutOutcome exitInGrace = service.checkOutDetailed(new ParkingService.CheckOutRequest(
                "30G-555.99", tIn.plusHours(2).plusMinutes(12), null, null, false,
                PaymentMethod.QR_TRANSFER, false, OperatorRole.OPERATOR, null));
        assertTrue(exitInGrace.success());
        assertEquals(20_000L, exitInGrace.session().getFee());
    }

    @Test
    @DisplayName("Regression: EV_IDLE_ALERT nổ ở tốc độ 5x, Stats trừ ô ECO/Bảo trì và chặn đặt trùng biển số")
    void evIdleAt5xStatsUnavailableAndDuplicateReservation() {
        // 1. EV_IDLE_ALERT ở bước nhảy 5 phút (nhảy từ 14 -> 19 phút, bỏ qua 16)
        ElectricCar ev = new ElectricCar("30E-777.88");
        ParkingService.CheckInOutcome in = service.checkInDetailed(
                ParkingService.CheckInRequest.simple(ev, baseTime));
        in.session().setEvCurrentBatteryPct(100.0);
        in.session().setEvFullSince(baseTime);
        service.tick(baseTime.plusMinutes(14));
        service.tick(baseTime.plusMinutes(19));
        assertEquals(1, service.getRecentIncidents().stream().filter(i -> "EV_IDLE_ALERT".equals(i.getType())).count());

        // 2. Bật ECO Tầng 3 (đóng 15 ô) & Bảo trì 1 ô -> Stats.getAvailableSpots() giảm đúng 16 ô!
        int availBefore = stats.getAvailableSpots();
        service.toggleFloor3EcoMode(true, baseTime.plusMinutes(20));
        service.toggleSpotMaintenance("F1-01", true, baseTime.plusMinutes(20), "Test");
        assertEquals(availBefore - 16, stats.getAvailableSpots());

        // 3. Chặn đặt trùng 2 ô cho cùng 1 biển số & xác nhận spots.status trong DB hết kẹt RESERVED sau khi xe vào!
        Reservation r1 = service.createReservation("30A-987.65", "CAR", false, baseTime.plusMinutes(20), 30);
        assertThrows(IllegalStateException.class,
                () -> service.createReservation("30A-987.65", "CAR", false, baseTime.plusMinutes(21), 30));

        ParkingService.CheckInOutcome bookedIn = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30A-987.65"), baseTime.plusMinutes(25), r1.getBookingCode(), r1.getBookingCode(), null, false, true));
        assertTrue(bookedIn.success());
        ParkingSpot loadedFromDb = repo.loadAllSpots().stream()
                .filter(s -> s.getSpotId().equals(r1.getSpotId())).findFirst().orElseThrow();
        assertNotEquals(SpotStatus.RESERVED, loadedFromDb.getStatus());

        // 4. ProgressiveTieredFee tính đêm chính xác phút (21:40 -> 23:05 có 65 phút đêm => 1 đêm)
        ProgressiveTieredFee pf = new ProgressiveTieredFee();
        assertEquals(1L, pf.countOvernightStays(
                LocalDateTime.of(2026, 12, 14, 21, 40),
                LocalDateTime.of(2026, 12, 14, 23, 5)));
    }
}
