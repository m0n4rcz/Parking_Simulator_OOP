package com.parking.service;

import static org.junit.jupiter.api.Assertions.*;

import com.parking.data.DatabaseManager;
import com.parking.data.SessionRepository;
import com.parking.data.SqliteSessionRepository;
import com.parking.economics.FinancialAnalyzer;
import com.parking.model.BlacklistEntry;
import com.parking.model.Car;
import com.parking.model.CustomerType;
import com.parking.model.ElectricCar;
import com.parking.model.Motorcycle;
import com.parking.model.OperatorRole;
import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.PaymentMethod;
import com.parking.model.Receipt;
import com.parking.model.Reservation;
import com.parking.model.SensingTier;
import com.parking.model.SessionState;
import com.parking.model.SpotSize;
import com.parking.model.SpotStatus;
import com.parking.model.SpotZoneType;
import com.parking.model.Subscription;
import com.parking.economics.ProposalReportExporter;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@DisplayName("Bộ Kiểm thử Hồi quy Bảo mật, Toàn vẹn Dữ liệu, Kế toán & Nghiệp vụ (Audit Regression Suite)")
class SecurityAndIntegrityRegressionTest {

    @TempDir
    Path tempDir;

    private SqliteSessionRepository repo;
    private ParkingService service;
    private Stats stats;
    private LocalDateTime baseTime;

    @BeforeEach
    void setUp() {
        Path dbFile = tempDir.resolve("audit_regression.db");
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

    // --------------------------------------------------- 1. RBAC & Vehicle Lock

    @Test
    @DisplayName("RBAC: OPERATOR không thể tắt Vehicle Lock từ bảng điều khiển; chỉ ADMIN được mở & Demo không khóa vĩnh viễn hợp đồng")
    void rbacPreventsOperatorUnlockingVehicleLock() {
        ParkingService.CheckInOutcome in = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30A-120.51"), baseTime, "RES-A1205-1", null, null, false, true));
        assertTrue(in.success());

        // OPERATOR có thể BẬT khóa bảo vệ
        service.setCurrentOperatorRole(OperatorRole.OPERATOR);
        service.toggleVehicleLock("30A-120.51", true, baseTime.plusMinutes(5), "Khóa bảo vệ");
        assertTrue(service.findSessionForQuery("30A-120.51").isVehicleLocked());

        // Nhưng OPERATOR không được TẮT khóa trên phiên hoặc trên hợp đồng!
        assertThrows(SecurityException.class,
                () -> service.toggleVehicleLock("30A-120.51", false, baseTime.plusMinutes(6), "Thử vượt quyền"));
        Subscription sub = service.findSubscriptionByPlate("30A-120.51").orElseThrow();
        assertThrows(SecurityException.class,
                () -> service.toggleSubscriptionVehicleLock(sub.getSubId(), false, baseTime.plusMinutes(6)));

        // Chuyển sang ADMIN -> mở khóa thành công
        service.setCurrentOperatorRole(OperatorRole.ADMIN);
        service.toggleVehicleLock("30A-120.51", false, baseTime.plusMinutes(7), "Admin xác minh");
        assertFalse(service.findSessionForQuery("30A-120.51").isVehicleLocked());
        assertFalse(service.findSubscriptionByPlate("30A-120.51").orElseThrow().isVehicleLocked());

        // Khóa tạm cho nút Demo không được làm khóa vĩnh viễn hợp đồng trong SQLite
        service.lockSessionTemporarilyForDemo("30A-120.51", baseTime.plusMinutes(8), "Demo lock");
        assertTrue(service.findSessionForQuery("30A-120.51").isVehicleLocked());
        assertFalse(service.findSubscriptionByPlate("30A-120.51").orElseThrow().isVehicleLocked());
    }

    // --------------------------------------------------- 2. Pre-Booking Hijacking

    @Test
    @DisplayName("Bảo mật Đặt chỗ trước: Chặn xe lạ dùng trộm mã Booking của người khác và không làm kẹt ô RESERVED")
    void blocksPreBookingHijackingByWrongPlate() {
        Reservation res = service.createReservation("30G-888.01", "CAR", false, baseTime, 30);
        ParkingSpot reservedSpot = service.findSpotById(res.getSpotId()).orElseThrow();
        assertEquals(SpotStatus.RESERVED, reservedSpot.getStatus());

        // Xe lạ nhập mã BK-xxxx của nạn nhân -> bị chặn BOOKING_MISMATCH
        ParkingService.CheckInOutcome hijack = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30K-999.00"), baseTime.plusMinutes(5), null, res.getBookingCode(), null, false, true));
        assertFalse(hijack.success());
        assertEquals("BOOKING_MISMATCH", hijack.gateActionTag());
        assertTrue(service.getRecentIncidents().stream().anyMatch(i -> "BOOKING_PLATE_MISMATCH".equals(i.getType())));

        // Đơn đặt chỗ và ô RESERVED của nạn nhân vẫn còn nguyên vẹn!
        assertEquals(Reservation.Status.ACTIVE, res.getStatus());
        assertEquals(SpotStatus.RESERVED, reservedSpot.getStatus());

        // Chính chủ đến -> vào đúng ô đặt trước bình thường
        ParkingService.CheckInOutcome legitimate = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30G-888.01"), baseTime.plusMinutes(10), res.getBookingCode(), res.getBookingCode(), null, false, true));
        assertTrue(legitimate.success());
        assertEquals(res.getSpotId(), legitimate.assignedSpot().getSpotId());
        assertEquals(Reservation.Status.FULFILLED, res.getStatus());
    }

    // --------------------------------------------------- 3. Stolen Resident Card 2FA & Symmetric Anti-Passback

    @Test
    @DisplayName("Bảo mật 2FA & Chống trùng thẻ: Chặn xe lạ dùng trộm thẻ, cho phép 2 xe khác thẻ của cùng hộ gia đình")
    void blocksStolenResidentCardAndEnforcesSymmetricAntiPassback() {
        // 1. Xe lạ quẹt thẻ RES-A1205-1 của cư dân -> bị chặn 2FA_FAIL ngay lập tức
        ParkingService.CheckInOutcome stolen = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30X-111.11"), baseTime, "RES-A1205-1", null, null, false, true));
        assertFalse(stolen.success());
        assertEquals("2FA_FAIL", stolen.gateActionTag());

        // 2. Xe 2 (thẻ riêng RES-A1205-2) của căn hộ A-1205 vào TRƯỚC -> được vé tháng RESIDENT
        ParkingService.CheckInOutcome car2First = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30F-120.52"), baseTime.plusMinutes(2), "RES-A1205-2", null, null, false, true));
        assertTrue(car2First.success());
        assertEquals(CustomerType.RESIDENT, car2First.session().getCustomerType());

        // Xe 1 (thẻ riêng RES-A1205-1) cùng căn hộ A-1205 vào SAU -> vẫn được nhận diện là RESIDENT hợp lệ!
        ParkingService.CheckInOutcome car1Second = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30A-120.51"), baseTime.plusMinutes(5), "RES-A1205-1", null, null, false, true));
        assertTrue(car1Second.success());
        assertEquals(CustomerType.RESIDENT, car1Second.session().getCustomerType());
        assertEquals(PaymentMethod.MONTHLY_PASS, car1Second.session().getPaymentMethod());

        // 3. Cư dân quên thẻ -> chuyển sang TRANSIENT, khi ra cổng không bị gán nhầm MONTHLY_PASS và phải trả phí!
        service.checkOut("30A-120.51", baseTime.plusMinutes(10));
        ParkingService.CheckInOutcome forgotCard = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30A-120.51"), baseTime.plusMinutes(15), "", null, null, false, true));
        assertTrue(forgotCard.success());
        assertEquals(CustomerType.TRANSIENT, forgotCard.session().getCustomerType());

        ParkingService.CheckOutOutcome out1 = service.checkOutDetailed(new ParkingService.CheckOutRequest(
                "30A-120.51", baseTime.plusHours(2).plusMinutes(15), null, null, false,
                null, false, OperatorRole.OPERATOR, null));
        assertTrue(out1.success());
        assertEquals(PaymentMethod.CASH, out1.session().getPaymentMethod());
        assertEquals(20_000L, out1.session().getFee());
    }

    // --------------------------------------------------- 4. Pre-Booking Deposit & Pay-on-Foot Accounting

    @Test
    @DisplayName("Kế toán Cọc Đặt chỗ & Pay-on-Foot: Không mất 20k doanh thu cọc, không gộp vào Voucher, cổng thu 0đ khi đã trả PoF")
    void preBookingDepositAndPayOnFootAccountingAreAccurate() {
        // 1. Pre-Booking cọc 20k, đỗ 2h (phí 20k) -> cổng thu thêm 0đ, tổng doanh thu phiên = 20k, discount = 0!
        Reservation res = service.createReservation("30G-444.01", "CAR", false, baseTime, 30);
        ParkingService.CheckInOutcome in = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30G-444.01"), baseTime.plusMinutes(5), res.getBookingCode(), res.getBookingCode(), null, false, true));
        assertTrue(in.success());

        ParkingService.CheckOutOutcome out = service.checkOutDetailed(new ParkingService.CheckOutRequest(
                "30G-444.01", baseTime.plusHours(2), null, null, false,
                PaymentMethod.PREPAID_DEPOSIT, false, OperatorRole.OPERATOR, null));
        assertTrue(out.success());
        assertEquals(0L, out.receipt().getTotalPayableVnd(), "Cổng ra không thu thêm vì đã cấn trừ đủ 20k cọc");
        assertEquals(20_000L, out.session().getFee(), "Doanh thu phiên phải giữ đủ 20k từ tiền cọc");
        assertEquals(0L, out.session().getDiscountFee(), "Tiền cọc không được gộp nhầm vào Voucher giảm giá");
        assertEquals(20_000L, stats.getTotalRevenue());
        assertEquals(0L, stats.getTotalDiscount());

        // 2. Pay-on-Foot trên xe điện EV: tắt trụ sạc & đóng băng Idle Fee trong 15p ân hạn, cổng ra thu 0đ!
        ElectricCar ev = new ElectricCar("30E-666.01");
        ParkingService.CheckInOutcome evIn = service.checkInDetailed(ParkingService.CheckInRequest.simple(ev, baseTime));
        assertTrue(evIn.success());
        evIn.session().setEvCurrentBatteryPct(100.0);
        evIn.session().setEvKwhDelivered(10.0);
        evIn.session().setEvFullSince(baseTime.plusMinutes(50)); // Đầy pin lúc 09:50

        // Trả Pay-on-Foot lúc 10:00 (mới đầy 10p -> 0đ Idle Fee), trụ sạc phải tắt!
        long pofPaid = service.payOnFoot(ev.getLicensePlate(), PaymentMethod.QR_TRANSFER, null, baseTime.plusMinutes(60));
        assertTrue(pofPaid > 0);
        assertFalse(evIn.assignedSpot().isEvChargerActive(), "Pay-on-Foot phải ngắt kích hoạt trụ sạc EV");

        // Ra cổng lúc 10:12 (12p sau PoF <= 15p ân hạn, dù tổng 22p sau khi đầy pin) -> 0đ Idle Fee, thu thêm tại cổng = 0đ!
        ParkingService.CheckOutOutcome evOut = service.checkOutDetailed(new ParkingService.CheckOutRequest(
                ev.getLicensePlate(), baseTime.plusMinutes(72), null, null, false,
                PaymentMethod.QR_TRANSFER, false, OperatorRole.OPERATOR, null));
        assertTrue(evOut.success());
        assertEquals(0L, evOut.session().getIdleFee(), "Trong 15p ân hạn PoF không được nhảy thêm Idle Fee");
        assertEquals(0L, evOut.receipt().getTotalPayableVnd(), "Khách đã trả đủ tại PoF -> thu tại cổng = 0đ");
        assertEquals(pofPaid, evOut.session().getFee(), "Tổng doanh thu phiên khớp số đã trả tại PoF");
        assertTrue(evOut.receipt().toFormattedText().contains("Đã trả tại Pay-on-Foot"));
    }

    // --------------------------------------------------- 5. Restart Persistence: No-Show Revenue, SimClock & Startup Safety

    @Test
    @DisplayName("Toàn vẹn Restart: Khôi phục doanh thu No-Show, chống lùi SimClock (paid_at/exit_time) và không crash startup khi DB lệch trạng thái")
    void restartRestoresNoShowRevenuePreventsClockRewindAndSurvivesStaleSpotStatus() throws Exception {
        // 1. Tạo đơn đặt chỗ quá hạn No-Show (+20k doanh thu)
        Reservation res = service.createReservation("30G-777.01", "CAR", false, baseTime, 20);
        service.tick(baseTime.plusMinutes(25));
        assertEquals(20_000L, stats.getNoShowDepositRevenue());
        assertEquals(20_000L, stats.getTotalRevenue());

        // 2. Tạo 1 phiên đã check-out ở tương lai (+5h) để kiểm tra findLatestPersistedTimestamp()
        service.checkIn(new Car("30A-555.12"), baseTime.plusMinutes(30));
        service.checkOut("30A-555.12", baseTime.plusHours(5));

        // 3. Tạo thêm 1 đơn đặt chỗ mới rồi cố tình ghi đè DB status = MAINTENANCE để mô phỏng dữ liệu cũ bị lệch
        Reservation r2 = service.createReservation("30G-777.02", "CAR", false, baseTime.plusHours(5), 30);
        try (Connection c = DatabaseManager.getConnection(); Statement st = c.createStatement()) {
            st.execute("UPDATE spots SET status = 'MAINTENANCE' WHERE spot_id = '" + r2.getSpotId() + "'");
        }

        // Khởi động lại ParkingService + Stats từ cùng SQLite DB -> KHÔNG crash startup!
        ParkingService restarted = new ParkingService(repo, new ProgressiveTieredFee());
        Stats restoredStats = new Stats();
        restarted.setStats(restoredStats);
        restarted.addListener(restoredStats);

        assertEquals(20_000L, restoredStats.getNoShowDepositRevenue(), "Phải khôi phục doanh thu cọc No-Show từ SQLite");
        assertTrue(restoredStats.getTotalRevenue() >= 85_000L, "Tổng doanh thu khôi phục gồm cả phiên lịch sử + cọc No-Show");
        assertTrue(restarted.getSimulatedHoursElapsed() >= 4.0, "SimulatedHours sau restart phải phản ánh khoảng lịch sử");

        Optional<LocalDateTime> latestTs = repo.findLatestPersistedTimestamp();
        assertTrue(latestTs.isPresent());
        assertEquals(baseTime.plusHours(5), latestTs.get(), "Phải tìm thấy mốc mới nhất (created_at) và không nhảy trước tới expires_at tương lai");
    }

    // --------------------------------------------------- 6. Zone Rules, Relocate, Maintenance Guard & Allocation Strategies

    @Test
    @DisplayName("Phân khu & Điều chuyển: Chặn check-in/relocate trái phân khu, bảo toàn phạt vi phạm, khóa bảo trì ô RESERVED & Strategy Quota")
    void enforcesZoneRulesRelocateIntegrityMaintenanceGuardAndStrategies() {
        // 1. Check-in thủ công xe xăng vãng lai vào ô VIP / EV / RESIDENT_ONLY -> bị chặn ZONE_RESTRICTED
        ParkingService.CheckInOutcome intoVip = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30G-101.01"), baseTime, null, null, "F2-16", false, true));
        assertFalse(intoVip.success());
        assertEquals("ZONE_RESTRICTED", intoVip.gateActionTag());

        ParkingService.CheckInOutcome intoEv = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30G-101.01"), baseTime, null, null, "F2-21", false, true));
        assertFalse(intoEv.success());
        assertEquals("ZONE_RESTRICTED", intoEv.gateActionTag());

        ParkingService.CheckInOutcome intoResOnly = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30G-101.01"), baseTime, null, null, "F3-11", false, true));
        assertFalse(intoResOnly.success());
        assertEquals("ZONE_RESTRICTED", intoResOnly.gateActionTag());

        // 2. Khóa bảo trì ô đang RESERVED -> phải bị chặn
        Reservation res = service.createReservation("30G-101.02", "CAR", false, baseTime, 30);
        assertThrows(IllegalStateException.class,
                () -> service.toggleSpotMaintenance(res.getSpotId(), true, baseTime, "Thử khóa ô đặt chỗ"));

        // 3. Relocate: chặn chuyển xe vãng lai vào ô VIP/RESIDENT_ONLY, bảo toàn violationType & bật lại ECO Tầng 3
        ParkingService.CheckInOutcome guestIn = service.checkInDetailed(
                ParkingService.CheckInRequest.simple(new Car("30G-101.03"), baseTime));
        assertTrue(guestIn.success());
        guestIn.session().setViolationType("EV_SPOT_VIOLATION");

        assertThrows(IllegalStateException.class,
                () -> service.relocateVehicle(guestIn.assignedSpot().getSpotId(), "30G-101.03", "F2-16", baseTime.plusMinutes(5), "Trái khu"));
        assertThrows(IllegalStateException.class,
                () -> service.relocateVehicle(guestIn.assignedSpot().getSpotId(), "30G-101.03", "F3-11", baseTime.plusMinutes(5), "Trái khu"));

        service.relocateVehicle(guestIn.assignedSpot().getSpotId(), "30G-101.03", "F3-01", baseTime.plusMinutes(5), "Dời xe");
        assertEquals("EV_SPOT_VIOLATION", service.findSessionForQuery("30G-101.03").getViolationType(),
                "Điều chuyển xe không được xóa mất phụ thu vi phạm!");

        // Bật ECO tầng 3 rồi dời xe từ F3-01 xuống F2-02 -> F3-01 phải tự chuyển ECO_SHUTDOWN!
        service.toggleFloor3EcoMode(true, baseTime.plusMinutes(6));
        service.relocateVehicle("F3-01", "30G-101.03", "F2-02", baseTime.plusMinutes(7), "Xuống tầng 2");
        assertEquals(SpotStatus.ECO_SHUTDOWN, service.findSpotById("F3-01").orElseThrow().getStatus());

        // 4. Relocate xe điện ra khỏi ô EV -> state phải chuyển về PARKED
        ParkingService.CheckInOutcome evIn = service.checkInDetailed(
                ParkingService.CheckInRequest.simple(new ElectricCar("30E-101.04"), baseTime));
        assertEquals(SessionState.CHARGING_EV, evIn.session().getState());
        service.relocateVehicle(evIn.assignedSpot().getSpotId(), "30E-101.04", "F2-03", baseTime.plusMinutes(10), "Nhường trụ sạc");
        assertEquals(SessionState.PARKED, service.findSessionForQuery("30E-101.04").getState());
        assertFalse(service.findSessionForQuery("30E-101.04").isEvCardSwiped());

        // 5. BestFitOverflowAllocationStrategy cũng phải bảo vệ RESIDENT_ONLY và Quota Tầng 2!
        service.setAllocationStrategy(new SpotAllocationStrategy.BestFitOverflowAllocationStrategy());
        service.setResidentQuotaHold(15); // Giữ toàn bộ Tầng 2 MIXED_QUOTA
        ParkingService.CheckInOutcome overflowGuest = service.checkInDetailed(
                ParkingService.CheckInRequest.simple(new Car("30G-101.05"), baseTime.plusMinutes(12)));
        assertFalse(overflowGuest.success(), "Tầng 3 đang ECO và Tầng 2 chạm Quota -> BestFit không được xâm phạm RESIDENT_ONLY hay Quota!");
    }

    @Test
    @DisplayName("Multi-Slot Quota: Xe máy vẫn được ghép vào ô MEDIUM đã có sẵn 1 xe máy dù Tầng 2 chạm ngưỡng Quota")
    void motorcycleCanJoinExistingSharedBayWhenAtQuotaThreshold() {
        // Lấp hết 12 ô SMALL tầng 1
        for (int i = 1; i <= 12; i++) {
            assertTrue(service.checkIn(new Motorcycle(String.format("29B1-500.%02d", i)), baseTime));
        }
        // Xe máy thứ 13 mở ô F2-01 (còn 14 ô MIXED trống)
        assertTrue(service.checkIn(new Motorcycle("29B1-500.13"), baseTime));
        // Đặt Quota = 14 (chạm ngưỡng, không được mở thêm ô trống mới!)
        service.setResidentQuotaHold(14);
        // Xe máy thứ 14 vẫn PHẢI được ghép vào F2-01 vì không làm giảm thêm ô trống cư dân!
        assertTrue(service.checkIn(new Motorcycle("29B1-500.14"), baseTime));
        assertEquals(2, service.findSpotById("F2-01").orElseThrow().getParkedCount());
    }

    // --------------------------------------------------- 7. Billing, EV Tariff, Overnight & FinancialAnalyzer

    @Test
    @DisplayName("Tính phí: Đếm chính xác từng đêm riêng biệt, chống tràn long, EV giá bình quân gia quyền & VIP EV ghi sổ căn hộ")
    void overnightCountingOverflowGuardWeightedEvTariffAndVipEvBilling() {
        ProgressiveTieredFee pf = new ProgressiveTieredFee();
        // 05:00 -> 23:00 cùng ngày: giao cắt 60p đêm 1 (05-06) + 60p đêm 2 (22-23) => 2 đêm!
        assertEquals(2L, pf.countOvernightStays(
                LocalDateTime.of(2026, 12, 14, 5, 0),
                LocalDateTime.of(2026, 12, 14, 23, 0)));
        // 23:30 ngày 1 -> 23:30 ngày 2: giao cắt 390p đêm 1 + 90p đêm 2 => 2 đêm!
        assertEquals(2L, pf.countOvernightStays(
                LocalDateTime.of(2026, 12, 14, 23, 30),
                LocalDateTime.of(2026, 12, 15, 23, 30)));
        // Đảm bảo O(1) không treo CPU (DoS) với khoảng thời gian 1,000,000 năm!
        long t0 = System.nanoTime();
        long hugeNights = pf.countOvernightStays(
                LocalDateTime.of(2026, 1, 1, 9, 0),
                LocalDateTime.of(1_002_026, 1, 1, 9, 0));
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        assertTrue(hugeNights > 365_000_000L);
        assertTrue(elapsedMs < 500, "countOvernightStays phải chạy O(1), không được treo vòng lặp");

        // EV sạc hoàn toàn trong giờ cao điểm (17:00 -> 20:00, pin đầy lúc 20:00) nhưng ra lúc 22:05 -> không bị né về giá thấp điểm 3,200đ!
        LocalDateTime peakIn = LocalDateTime.of(2026, 12, 14, 17, 0);
        ElectricCar ev = new ElectricCar("30E-808.08");
        ParkingService.CheckInOutcome in = service.checkInDetailed(ParkingService.CheckInRequest.simple(ev, peakIn));
        in.session().setEvKwhDelivered(10.0);
        in.session().setEvCurrentBatteryPct(100.0);
        in.session().setEvFullSince(LocalDateTime.of(2026, 12, 14, 20, 0));

        BillingCalculator.BillingResult bill = service.previewBill(
                in.session(), LocalDateTime.of(2026, 12, 14, 22, 5), null, false, PaymentMethod.QR_TRANSFER);
        assertEquals(55_000L, bill.evFee(), "10 kWh sạc trong giờ cao điểm 17h-20h phải tính 5,500đ/kWh = 55,000đ");

        // VIP EV (30E-999.99 / VIP-002) có căn hộ P-3002 -> ghi sổ điện EV vào hóa đơn tháng của căn hộ!
        ParkingService.CheckInOutcome vipEvIn = service.checkInDetailed(new ParkingService.CheckInRequest(
                new ElectricCar("30E-999.99"), baseTime, "VIP-002", null, null, false, true));
        assertTrue(vipEvIn.success());
        vipEvIn.session().setEvCardSwiped(true);
        vipEvIn.session().setEvKwhDelivered(10.0);
        ParkingService.CheckOutOutcome vipEvOut = service.checkOutDetailed(new ParkingService.CheckOutRequest(
                "30E-999.99", baseTime.plusHours(1), null, null, false,
                PaymentMethod.MONTHLY_PASS, false, OperatorRole.OPERATOR, null));
        assertTrue(vipEvOut.success());
        assertEquals(0L, vipEvOut.session().getFee());
        assertTrue(service.findSubscriptionByPlate("30E-999.99").orElseThrow().getMonthlyEvBillVnd() > 0,
                "VIP EV phải được cộng dồn tiền điện vào hóa đơn căn hộ cuối tháng");
    }

    @Test
    @DisplayName("FinancialAnalyzer: Loại hợp đồng hết hạn khỏi doanh thu vé tháng và cộng doanh thu EV ghi sổ căn hộ vào P&L")
    void financialAnalyzerExcludesExpiredSubsAndIncludesApartmentEvBill() {
        FinancialAnalyzer analyzer = new FinancialAnalyzer();
        List<Subscription> subs = service.getAllSubscriptions();
        // Hợp đồng #13 đã hết hạn 5 ngày trước baseTime
        long validOnlySum = subs.stream().filter(s -> s.isValidAt(baseTime)).mapToLong(Subscription::getMonthlyFee).sum();
        long allActiveSum = subs.stream().filter(Subscription::isActive).mapToLong(Subscription::getMonthlyFee).sum();
        assertTrue(allActiveSum > validOnlySum, "Dữ liệu mẫu phải có ít nhất 1 hợp đồng hết hạn");

        // Cộng giả lập 100k hóa đơn điện EV căn hộ cho 1 cư dân
        subs.get(0).addMonthlyEvBillVnd(100_000L);

        FinancialAnalyzer.PnLSnapshot pnl = analyzer.computeSnapshot(
                stats, subs, SensingTier.HYBRID_SMART, 24.0 * 30.0, 3, false, baseTime);
        assertEquals(validOnlySum, pnl.proratedSubscriptionRevenue(), "Không được tính phí vé tháng của hợp đồng đã hết hạn");
        assertEquals(100_000L, pnl.evAndIdleRevenue(), "Doanh thu EV ghi sổ căn hộ phải được tính vào P&L");
    }

    // --------------------------------------------------- 8. Validation, SQLite Unique Plate, Thread-Safety & CSV Sanitization

    @Test
    @DisplayName("Validation, SQLite idx_active_plate, Receipt đa luồng & Chống CSV Formula Injection")
    void validationsUniquePlateIndexThreadSafeReceiptAndCsvSanitization() throws Exception {
        // 1. Chặn đặt chỗ cho Blacklist và xe tải LARGE
        assertThrows(IllegalStateException.class,
                () -> service.createReservation("30A-000.99", "CAR", false, baseTime, 30));
        assertThrows(IllegalArgumentException.class,
                () -> service.createReservation("29C-999.01", "TRUCK", false, baseTime, 30));

        // 2. Chặn đăng ký trùng biển số & trùng ô VIP cố định
        assertThrows(IllegalArgumentException.class, () -> service.addSubscription(
                "Z-999", "Trùng biển", "RES-NEW-1", "30A-120.51", "CAR", false,
                CustomerType.RESIDENT, 1, 1_400_000L, baseTime.plusDays(30), null, baseTime));
        assertThrows(IllegalArgumentException.class, () -> service.addSubscription(
                "Z-998", "Trùng ô VIP", "VIP-NEW-9", "30A-765.43", "CAR", false,
                CustomerType.VIP, 1, 3_200_000L, baseTime.plusDays(30), "F2-16", baseTime));

        // 3. BlacklistEntry validation
        assertThrows(IllegalArgumentException.class, () -> new BlacklistEntry("12", "Ngắn", baseTime));
        assertThrows(IllegalArgumentException.class, () -> new BlacklistEntry("30A-123.45", "Test", null));

        // 4. ParkingSpot.occupy chặn xe sai biển đỗ vào ô RESERVED
        ParkingSpot spot = new ParkingSpot("F1-17", 1, SpotSize.MEDIUM, SpotZoneType.RESERVED_BAY, true, false, null);
        spot.reserveFor("30A-111.11");
        assertThrows(IllegalStateException.class, () -> spot.occupy(new Car("30A-222.22")));

        // 5. SQLite idx_active_plate chặn 2 phiên active trùng biển số & findActiveSessionByLicensePlate khớp canonical
        ParkingSession s1 = new ParkingSession(9001L, "30A-456.78", "CAR", "F2-01", baseTime);
        ParkingSession s2 = new ParkingSession(9002L, "30A-456.78", "CAR", "F2-02", baseTime.plusMinutes(1));
        repo.save(s1);
        assertThrows(IllegalStateException.class, () -> repo.save(s2));
        assertTrue(repo.findActiveSessionByLicensePlate("30A45678").isPresent());

        // 6. Receipt.toFormattedText() an toàn khi gọi đồng thời từ nhiều luồng
        Receipt sampleReceipt = new Receipt.Builder()
                .ticketCode("TKT-99").licensePlate("30A-123.45").vehicleType("CAR")
                .customerType(CustomerType.TRANSIENT).spotId("F2-01")
                .entryTime(baseTime).exitTime(baseTime.plusHours(2)).durationMinutes(120)
                .strategyName("Test").paymentMethod(PaymentMethod.CASH)
                .addItem("Phí đỗ", 20_000L).totalPayableVnd(20_000L).build();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<String>> tasks = new ArrayList<>();
            for (int i = 0; i < 64; i++) {
                tasks.add(sampleReceipt::toFormattedText);
            }
            for (Future<String> f : pool.invokeAll(tasks)) {
                assertTrue(f.get().contains("20,000 ₫"));
            }
        } finally {
            pool.shutdownNow();
        }

        // 7. Chống CSV Formula Injection
        assertEquals("\"'=CMD|' /C calc'!A0\"", ProposalReportExporter.csvEscape("=CMD|' /C calc'!A0"));
        assertEquals("\"'+1234\"", ProposalReportExporter.csvEscape("+1234"));
        assertEquals("\"'-500\"", ProposalReportExporter.csvEscape("-500"));
        assertEquals("\"'@SUM(A1)\"", ProposalReportExporter.csvEscape("@SUM(A1)"));
        assertEquals("\"30A-123.45\"", ProposalReportExporter.csvEscape("30A-123.45"));
    }

    // --------------------------------------------------- 9. Second-Pass Audit Regression Tests

    @Test
    @DisplayName("Audit vòng 2: Chặn gọi Pay-on-Foot 2 lần (không xóa tiền đã trả), chặn bật EV sau PoF, AuditLog nguyên tử & chống NPE")
    void secondPassAuditPayOnFootDoubleCallAuditAtomicityAndNullGuards() {
        // 1. Gọi payOnFoot lần 2 phải ném lỗi và KHÔNG ghi đè payOnFootPaidAmount về 0
        ElectricCar ev = new ElectricCar("30E-202.02");
        ParkingService.CheckInOutcome evIn = service.checkInDetailed(ParkingService.CheckInRequest.simple(ev, baseTime));
        assertTrue(evIn.success());

        // Thời gian PoF trước giờ vào -> bị chặn
        assertThrows(IllegalArgumentException.class,
                () -> service.payOnFoot(ev.getLicensePlate(), PaymentMethod.QR_TRANSFER, null, baseTime.minusMinutes(5)));

        long firstPaid = service.payOnFoot(ev.getLicensePlate(), PaymentMethod.QR_TRANSFER, null, baseTime.plusHours(2));
        assertTrue(firstPaid >= 20_000L);
        assertThrows(IllegalStateException.class,
                () -> service.payOnFoot(ev.getLicensePlate(), PaymentMethod.QR_TRANSFER, null, baseTime.plusHours(2).plusMinutes(2)));
        assertEquals(firstPaid, evIn.session().getPayOnFootPaidAmount(), "Gọi payOnFoot lần 2 không được ghi đè số tiền đã trả về 0");

        // Không được bật lại sạc EV sau khi đã chốt Pay-on-Foot
        assertThrows(IllegalStateException.class,
                () -> service.swipeEvChargingCard(evIn.assignedSpot().getSpotId(), baseTime.plusHours(2).plusMinutes(3)));

        // 2. FORCE_UNLOCK_EXIT không được ghi AuditLog giả nếu check-out thất bại do tráo thẻ;
        // và khi thành công phải đồng bộ tắt VehicleLock trên cả Subscription!
        ParkingService.CheckInOutcome resIn = service.checkInDetailed(new ParkingService.CheckInRequest(
                new Car("30A-120.51"), baseTime, "RES-A1205-1", null, null, false, true));
        assertTrue(resIn.success());
        service.toggleVehicleLock("30A-120.51", true, baseTime.plusMinutes(5), "Khóa đêm");

        ParkingService.CheckOutOutcome badVerify = service.checkOutDetailed(new ParkingService.CheckOutRequest(
                "30A-120.51", baseTime.plusHours(1), "FAKE-CARD-999", null, false,
                PaymentMethod.MONTHLY_PASS, true, OperatorRole.ADMIN, "Admin thử"));
        assertFalse(badVerify.success());
        assertEquals(0, service.getRecentAuditLogs().stream()
                .filter(a -> "FORCE_UNLOCK_EXIT".equals(a.getAction())).count(),
                "Check-out thất bại do sai thẻ không được ghi AuditLog FORCE_UNLOCK_EXIT");

        ParkingService.CheckOutOutcome adminOk = service.checkOutDetailed(new ParkingService.CheckOutRequest(
                "30A-120.51", baseTime.plusHours(1), "RES-A1205-1", null, false,
                PaymentMethod.MONTHLY_PASS, true, OperatorRole.ADMIN, "Đã xác minh CCCD"));
        assertTrue(adminOk.success());
        assertEquals(1, service.getRecentAuditLogs().stream()
                .filter(a -> "FORCE_UNLOCK_EXIT".equals(a.getAction())).count());
        assertFalse(service.findSubscriptionByPlate("30A-120.51").orElseThrow().isVehicleLocked(),
                "Sau khi Admin mở cưỡng bức thành công, hợp đồng không nên bị kẹt khóa cho lần vào sau");

        // 3. Chống NPE trên các API public với tham số null
        assertFalse(service.swipeEvChargingCard(null, baseTime));
        assertThrows(IllegalArgumentException.class,
                () -> service.relocateVehicle(null, "30A-120.51", "F2-01", baseTime, "test"));
        assertThrows(IllegalArgumentException.class,
                () -> service.toggleSpotMaintenance(null, true, baseTime, "test"));
        assertThrows(IllegalArgumentException.class,
                () -> service.renewSubscription(6L, 30, null));
    }
}
