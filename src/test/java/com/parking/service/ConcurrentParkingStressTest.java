package com.parking.service;

import com.parking.data.DatabaseManager;
import com.parking.data.SqliteSessionRepository;
import com.parking.economics.AllocationBenchmarkRunner;
import com.parking.model.Car;
import com.parking.model.CustomerType;
import com.parking.model.ParkingSpot;
import com.parking.model.PaymentMethod;
import com.parking.model.SpotSize;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Kiểm thử đồng thời đa luồng, Cân bằng tải EV, Giá linh hoạt & Đối chứng xếp ô")
class ConcurrentParkingStressTest {

    @TempDir
    Path tempDir;

    private SqliteSessionRepository repo;
    private ParkingService service;
    private LocalDateTime baseTime;

    @BeforeEach
    void setUp() throws Exception {
        Path dbFile = tempDir.resolve("stress_test.db");
        DatabaseManager.setDatabaseUrl("jdbc:sqlite:" + dbFile.toAbsolutePath());
        DatabaseManager.enableWAL();
        repo = new SqliteSessionRepository();
        repo.initDatabase();
        repo.seedDefaultSpotsIfEmpty();
        baseTime = LocalDateTime.of(2026, 12, 26, 8, 0);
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
    @DisplayName("Stress test 32 luồng đồng thời: 0 trùng ô, 0 trùng biển số đang gửi, RAM khớp SQLite")
    void concurrentCheckInProducesNoDuplicateSpotsOrPlates() throws Exception {
        int threads = 32;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger dupAccepted = new AtomicInteger();
        AtomicInteger okCount = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        // 24 xe khác nhau + 8 request cố tình gửi trùng biển 30A-555.00
        for (int i = 0; i < threads; i++) {
            final int idx = i;
            final String plate = (idx >= 24)
                    ? "30A-555.00"
                    : String.format("30X-%03d.%02d", 100 + idx, idx);
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    ParkingService.CheckInOutcome out = service.checkInDetailed(
                            new ParkingService.CheckInRequest(new Car(plate), baseTime.plusSeconds(idx), null, null, null, false, false));
                    if (out.success()) {
                        okCount.incrementAndGet();
                        if (idx >= 24) dupAccepted.incrementAndGet();
                    }
                } catch (Exception ignored) {
                    // Các luồng trùng biển số có thể bị chặn sớm
                }
            }));
        }

        ready.await();
        start.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdownNow();

        assertTrue(dupAccepted.get() <= 1, "Không được chấp nhận quá 1 xe trùng biển 30A-555.00 cùng lúc");
        assertTrue(okCount.get() >= 10, "Phải tiếp nhận thành công các xe hợp lệ khi còn chỗ");

        var ramActive = service.getAllActiveSessions();
        var dbActive = repo.findAllActiveSessions();
        assertEquals(dbActive.size(), ramActive.size(), "Số phiên đang gửi giữa RAM và SQLite phải khớp tuyệt đối");

        Set<String> seenSpots = new HashSet<>();
        Set<String> seenPlates = new HashSet<>();
        for (var sess : ramActive) {
            assertTrue(seenSpots.add(sess.getSpotId()), "Phát hiện trùng ô đỗ ô tô: " + sess.getSpotId());
            assertTrue(seenPlates.add(sess.getLicensePlate()), "Phát hiện trùng biển số đang gửi: " + sess.getLicensePlate());
        }
    }

    @Test
    @DisplayName("EvLoadBalancer: 3 trụ DC 60kW trên trạm 100kW không vượt ngưỡng & ưu tiên pin thấp/VIP")
    void evLoadBalancerCapsPowerAndPrioritizesLowSocVip() {
        List<EvLoadBalancer.ChargingDemand> demands = List.of(
                new EvLoadBalancer.ChargingDemand("F2-21", "30A-888.88", CustomerType.VIP, 20.0, 60.0),
                new EvLoadBalancer.ChargingDemand("F2-22", "30E-222.22", CustomerType.TRANSIENT, 50.0, 60.0),
                new EvLoadBalancer.ChargingDemand("F2-23", "30K-333.33", CustomerType.TRANSIENT, 90.0, 60.0)
        );

        EvLoadBalancer priority = new EvLoadBalancer.PriorityWeightedLoadBalancer();
        var pSnap = priority.allocate(demands, 100.0);
        assertTrue(pSnap.throttled());
        assertEquals(180.0, pSnap.totalRequestedKw(), 0.1);
        assertTrue(pSnap.totalAllocatedKw() <= 100.1, "Tổng công suất cấp không được vượt giới hạn 100kW");
        double vipKw = pSnap.allocatedKwBySpot().get("F2-21");
        double midKw = pSnap.allocatedKwBySpot().get("F2-22");
        double highKw = pSnap.allocatedKwBySpot().get("F2-23");
        assertTrue(vipKw > midKw && midKw > highKw, "Xe VIP pin thấp phải nhận công suất cao hơn xe thường pin cao");

        EvLoadBalancer equal = new EvLoadBalancer.EqualShareLoadBalancer();
        var eSnap = equal.allocate(demands, 100.0);
        assertTrue(eSnap.throttled());
        assertTrue(eSnap.totalAllocatedKw() <= 100.1);
        assertEquals(eSnap.allocatedKwBySpot().get("F2-21"), eSnap.allocatedKwBySpot().get("F2-23"), 0.2);

        EvLoadBalancer unlimited = new EvLoadBalancer.UnlimitedLoadBalancer();
        var uSnap = unlimited.allocate(demands, 100.0);
        assertFalse(uSnap.throttled());
        assertEquals(180.0, uSnap.totalAllocatedKw(), 0.1);
    }

    @Test
    @DisplayName("DynamicOccupancyFeeDecorator: bọc đúng 3 ngưỡng <70% (×1.0), 70-85% (×1.2), >85% (×1.5)")
    void dynamicPricingAppliesCorrectMultipliers() {
        AtomicReference<Double> occ = new AtomicReference<>(0.50);
        FeeStrategy base = new HourlyFee();
        DynamicOccupancyFeeDecorator dec = new DynamicOccupancyFeeDecorator(base, occ::get);

        LocalDateTime tIn = LocalDateTime.of(2026, 12, 26, 9, 0);
        LocalDateTime tOut = tIn.plusHours(2);
        long baseFee = base.calculateFee(tIn, tOut, SpotSize.MEDIUM);

        assertEquals(1.0, dec.currentMultiplier());
        assertEquals(baseFee, dec.calculateFee(tIn, tOut, SpotSize.MEDIUM));

        occ.set(0.75);
        assertEquals(1.2, dec.currentMultiplier());
        assertEquals(Math.round((baseFee * 1.2) / 1000.0) * 1000L, dec.calculateFee(tIn, tOut, SpotSize.MEDIUM));

        occ.set(0.92);
        assertEquals(1.5, dec.currentMultiplier());
        assertEquals(Math.round((baseFee * 1.5) / 1000.0) * 1000L, dec.calculateFee(tIn, tOut, SpotSize.MEDIUM));

        // Đảm bảo tích hợp mượt với ParkingService
        service.setDynamicPricingEnabled(true);
        service.setFeeStrategy(new ProgressiveTieredFee());
        assertTrue(service.isDynamicPricingEnabled());
        assertTrue(service.getBaseFeeStrategy() instanceof ProgressiveTieredFee);
    }

    @Test
    @DisplayName("AllocationBenchmarkRunner: tất định theo seed và Kết hợp thông minh >= Đúng kích cỡ ô")
    void benchmarkIsDeterministicAndHybridOutperformsOrMatchesStrict() {
        var rep1 = AllocationBenchmarkRunner.run(300, 28, 2026L);
        var rep2 = AllocationBenchmarkRunner.run(300, 28, 2026L);
        assertEquals(3, rep1.results().size());
        assertEquals(rep1.results().get(0).servedCount(), rep2.results().get(0).servedCount());
        assertEquals(rep1.results().get(0).estimatedRevenueVnd(), rep2.results().get(0).estimatedRevenueVnd());

        var hybrid = rep1.results().get(0);
        var strict = rep1.results().get(1);
        assertTrue(hybrid.servedCount() >= strict.servedCount(),
                "Kết hợp thông minh phải phục vụ >= Đúng kích cỡ ô trên cùng tập 300 lượt xe");
        assertTrue(hybrid.motoSharedSavedCarBays() >= 0);
        assertNotNull(rep1.summaryText());
    }

    @Test
    @DisplayName("Cấu hình linh hoạt số tầng và nhóm khách (không VIP / không đặt trước) hoạt động chính xác")
    void configurableFloorsAndCustomerGroupsWork() {
        var rep = AllocationBenchmarkRunner.run(
                new AllocationBenchmarkRunner.BenchmarkConfig(240, 2, 25, 0, false, false, false, 2026L));
        assertEquals(2, rep.floorCount());
        assertEquals(45, rep.totalSpots());
        assertEquals(0, rep.residentHold());
        assertFalse(rep.enableVip());
        assertFalse(rep.enablePreBooking());

        // Trên ParkingService trực tiếp: tắt VIP & đặt trước, chỉ mở 2 tầng
        service.resetToCleanDemoState(baseTime);
        assertTrue(service.getEvPowerHistory().size() >= 6, "Phải có sẵn lịch sử tải điện ban đầu");

        service.configureGarageProfile(2, true, false, false, baseTime);
        assertEquals(2, service.getActiveFloorCount());
        assertFalse(service.isEnableVipGroup());
        assertFalse(service.isEnablePreBookingGroup());
        assertEquals(com.parking.model.SpotZoneType.MIXED_QUOTA,
                service.findSpotById("F2-17").orElseThrow().getZoneType());
        assertEquals(com.parking.model.SpotZoneType.STANDARD,
                service.findSpotById("F1-17").orElseThrow().getZoneType());
        assertEquals(com.parking.model.SpotStatus.ECO_SHUTDOWN,
                service.findSpotById("F3-05").orElseThrow().getStatus());
    }
}
