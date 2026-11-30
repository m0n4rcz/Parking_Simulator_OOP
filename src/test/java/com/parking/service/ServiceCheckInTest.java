package com.parking.service;

import static org.junit.jupiter.api.Assertions.*;

import com.parking.data.SessionRepository;
import com.parking.event.ParkingListener;
import com.parking.model.Car;
import com.parking.model.Motorcycle;
import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.SpotSize;
import com.parking.model.Truck;
import com.parking.model.Vehicle;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Kiểm thử Nghiệp vụ ParkingService & Observer Stats")
class ServiceCheckInTest {

    private static class InMemorySessionRepository implements SessionRepository {
        final List<ParkingSpot> spots = new ArrayList<>();
        final Map<Long, ParkingSession> sessions = new LinkedHashMap<>();
        boolean failOnSave = false;
        boolean failOnUpdate = false;

        InMemorySessionRepository() {
            spots.add(new ParkingSpot("F1-01", 1, SpotSize.SMALL));
            spots.add(new ParkingSpot("F2-01", 2, SpotSize.MEDIUM));
            spots.add(new ParkingSpot("F3-01", 3, SpotSize.LARGE));
        }

        @Override public void initDatabase() {}
        @Override public void seedDefaultSpotsIfEmpty() {}

        @Override
        public List<ParkingSpot> loadAllSpots() {
            List<ParkingSpot> copies = new ArrayList<>();
            for (ParkingSpot s : spots) {
                copies.add(new ParkingSpot(s.getSpotId(), s.getFloor(), s.getSize()));
            }
            return copies;
        }

        @Override
        public void save(ParkingSession session) {
            if (failOnSave) {
                throw new IllegalStateException("Simulated save failure");
            }
            if (sessions.containsKey(session.getSessionId())) {
                throw new IllegalStateException("Duplicate sessionId: " + session.getSessionId());
            }
            sessions.put(session.getSessionId(), session);
        }

        @Override
        public void update(ParkingSession session) {
            if (failOnUpdate) {
                throw new IllegalStateException("Simulated update failure");
            }
            sessions.put(session.getSessionId(), session);
        }

        @Override
        public Optional<ParkingSession> findActiveSessionBySpotId(String spotId) {
            return sessions.values().stream()
                    .filter(s -> s.isActive() && s.getSpotId().equals(spotId))
                    .findFirst();
        }

        @Override
        public Optional<ParkingSession> findActiveSessionByLicensePlate(String licensePlate) {
            return sessions.values().stream()
                    .filter(s -> s.isActive() && s.getLicensePlate().equalsIgnoreCase(licensePlate))
                    .findFirst();
        }

        @Override
        public List<ParkingSession> findAllActiveSessions() {
            return sessions.values().stream().filter(ParkingSession::isActive).toList();
        }

        @Override
        public List<ParkingSession> findHistorySessions(int limit) {
            return sessions.values().stream().filter(s -> !s.isActive()).limit(limit).toList();
        }
    }

    private InMemorySessionRepository repo;
    private ParkingService service;
    private Stats stats;
    private LocalDateTime baseTime;

    @BeforeEach
    void setUp() {
        repo = new InMemorySessionRepository();
        service = new ParkingService(repo, new HourlyFee());
        stats = new Stats();
        service.setStats(stats);
        service.addListener(stats);
        baseTime = LocalDateTime.of(2026, 12, 1, 8, 0);
    }

    @Test
    @DisplayName("Chọn ô nhỏ nhất phù hợp (Best-Fit) và tràn sang ô lớn hơn khi ô nhỏ hết")
    void selectsSmallestAvailableSpotAndOverflowsUpward() {
        assertTrue(service.checkIn(new Truck("29H-100.01"), baseTime));
        assertTrue(service.getActiveSessionBySpotId("F3-01").isPresent());

        assertTrue(service.checkIn(new Motorcycle("29B1-100.02"), baseTime));
        assertTrue(service.getActiveSessionBySpotId("F1-01").isPresent());

        // SMALL đã hết -> xe máy tự động tràn sang MEDIUM (F2-01)
        assertTrue(service.checkIn(new Motorcycle("29B1-100.03"), baseTime));
        assertTrue(service.getActiveSessionBySpotId("F2-01").isPresent());

        assertEquals(3, stats.getOccupiedSpots());
        assertEquals(0, stats.getAvailableSpots());
    }

    @Test
    @DisplayName("Phát onLotFull và trả false khi không còn ô vừa cỡ xe")
    void notifiesOnLotFullWhenNoSuitableSpotExists() {
        assertTrue(service.checkIn(new Truck("29H-111.11"), baseTime));
        // Chiếm nốt MEDIUM
        assertTrue(service.checkIn(new Car("30A-222.22"), baseTime));
        // Xe ô tô thứ 2 không vừa SMALL -> bị từ chối dù F1-01 còn trống
        assertFalse(service.checkIn(new Car("30A-333.33"), baseTime));
        assertEquals(1, stats.getRejectedCount());
    }

    @Test
    @DisplayName("Từ chối xe đã có mặt trong bãi với cùng biển số")
    void rejectsDuplicateActiveLicensePlate() {
        assertTrue(service.checkIn(new Car("30A-555.55"), baseTime));
        assertThrows(IllegalStateException.class,
                () -> service.checkIn(new Car("30a-555.55"), baseTime.plusMinutes(5)));
    }

    @Test
    @DisplayName("Check-out tính đúng phí, giải phóng ô và không đếm trùng Stats")
    void checkOutComputesFeeReleasesSpotAndUpdatesStatsOnce() {
        assertTrue(service.checkIn(new Car("30A-777.77"), baseTime));
        ParkingSession closed = service.checkOut("F2-01", baseTime.plusMinutes(75));

        assertFalse(closed.isActive());
        assertEquals(20_000L, closed.getFee());
        assertEquals(0, stats.getOccupiedSpots());
        assertEquals(1, stats.getServedCount());
        assertEquals(20_000L, stats.getTotalRevenue());
        assertTrue(service.getActiveSessionBySpotId("F2-01").isEmpty());

        // Đổi sang FlatFee cho lượt tiếp theo
        service.setFeeStrategy(new FlatFee());
        assertTrue(service.checkIn(new Motorcycle("29B1-888.88"), baseTime.plusHours(2)));
        ParkingSession motoClosed = service.checkOut("F1-01", baseTime.plusHours(2).plusMinutes(5));
        assertEquals(5_000L, motoClosed.getFee());
        assertEquals(25_000L, stats.getTotalRevenue());
        assertEquals(2, stats.getServedCount());
    }

    @Test
    @DisplayName("Khôi phục phiên đang đỗ khi khởi động lại và không trùng session_id")
    void restoresActiveSessionsAndAdvancesSessionIdSequence() {
        assertTrue(service.checkIn(new Motorcycle("29B1-000.01"), baseTime));
        assertTrue(service.checkIn(new Car("30A-000.02"), baseTime));
        service.checkOut("F1-01", baseTime.plusHours(1));

        // Giả lập tắt app mở lại từ cùng repo (1 phiên lịch sử + 1 phiên đang đỗ)
        ParkingService restarted = new ParkingService(repo, new HourlyFee());
        Stats restartedStats = new Stats();
        restarted.setStats(restartedStats);
        restarted.addListener(restartedStats);

        assertEquals(3, restartedStats.getTotalSpots());
        assertEquals(1, restartedStats.getOccupiedSpots());
        assertTrue(restarted.getActiveSessionBySpotId("F2-01").isPresent());

        assertTrue(restarted.checkIn(new Truck("29H-000.03"), baseTime.plusHours(2)));
        assertEquals(2, restartedStats.getOccupiedSpots());
        long newId = restarted.getActiveSessionBySpotId("F3-01").orElseThrow().getSessionId();
        assertTrue(newId >= 3L);
    }

    @Test
    @DisplayName("Bảo toàn trạng thái RAM khi lưu hoặc cập nhật DB gặp lỗi")
    void preservesInMemoryStateWhenRepositoryThrows() {
        repo.failOnSave = true;
        assertThrows(IllegalStateException.class,
                () -> service.checkIn(new Car("30A-999.00"), baseTime));
        assertEquals(0, stats.getOccupiedSpots());
        assertTrue(service.getOccupiedSpots().isEmpty());

        repo.failOnSave = false;
        assertTrue(service.checkIn(new Car("30A-999.00"), baseTime));

        repo.failOnUpdate = true;
        assertThrows(IllegalStateException.class,
                () -> service.checkOut("F2-01", baseTime.plusHours(1)));
        assertEquals(1, stats.getOccupiedSpots());
        assertTrue(service.getActiveSessionBySpotId("F2-01").isPresent());
    }

    @Test
    @DisplayName("tick() phát đúng thời gian ảo tới toàn bộ listener")
    void tickBroadcastsVirtualTimeToListeners() {
        List<LocalDateTime> received = new ArrayList<>();
        service.addListener(new ParkingListener() {
            @Override public void onVehicleParked(ParkingSpot spot, ParkingSession session) {}
            @Override public void onVehicleLeft(ParkingSpot spot, ParkingSession session) {}
            @Override public void onLotFull(Vehicle rejectedVehicle) {}
            @Override public void onClockTick(LocalDateTime currentTime) { received.add(currentTime); }
        });

        LocalDateTime tickTime = baseTime.plusMinutes(15);
        service.tick(tickTime);
        assertEquals(List.of(tickTime), received);
    }
}
