package com.parking.data;

import static org.junit.jupiter.api.Assertions.*;

import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.SpotSize;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@DisplayName("Kiểm thử Tầng Data - SqliteSessionRepository")
class SqliteSessionRepositoryTest {

    @TempDir
    Path tempDir;

    private SqliteSessionRepository repo;

    @BeforeEach
    void setUp() {
        Path dbFile = tempDir.resolve("test_parking.db");
        DatabaseManager.setDatabaseUrl("jdbc:sqlite:" + dbFile.toAbsolutePath());
        repo = new SqliteSessionRepository();
        repo.initDatabase();
        repo.seedDefaultSpotsIfEmpty();
    }

    @AfterEach
    void tearDown() {
        DatabaseManager.resetDatabaseUrl();
    }

    @Test
    @DisplayName("Khởi tạo và seed đúng 60 ô đỗ (20 SMALL, 25 MEDIUM, 15 LARGE) và không nhân bản khi gọi lại")
    void seedsSixtyDefaultSpotsOnce() {
        repo.seedDefaultSpotsIfEmpty();
        List<ParkingSpot> spots = repo.loadAllSpots();

        assertEquals(60, spots.size());
        assertEquals(20, spots.stream().filter(s -> s.getSize() == SpotSize.SMALL).count());
        assertEquals(25, spots.stream().filter(s -> s.getSize() == SpotSize.MEDIUM).count());
        assertEquals(15, spots.stream().filter(s -> s.getSize() == SpotSize.LARGE).count());
    }

    @Test
    @DisplayName("Lưu, truy vấn active và chặn xếp trùng ô đỗ qua idx_active_spot")
    void savesQueriesAndPreventsDoubleActiveSpot() {
        LocalDateTime entry = LocalDateTime.of(2026, 12, 1, 9, 0);
        ParkingSession s1 = new ParkingSession(1L, "29B1-123.45", "MOTORCYCLE", "F1-01", entry);
        repo.save(s1);

        Optional<ParkingSession> bySpot = repo.findActiveSessionBySpotId("F1-01");
        assertTrue(bySpot.isPresent());
        assertEquals("29B1-123.45", bySpot.get().getLicensePlate());

        Optional<ParkingSession> byPlate = repo.findActiveSessionByLicensePlate("29B1-123.45");
        assertTrue(byPlate.isPresent());
        assertEquals("F1-01", byPlate.get().getSpotId());

        // Chỉ mục duy nhất idx_active_spot phải chặn 2 phiên active cùng ô F1-01
        ParkingSession duplicateSpot = new ParkingSession(2L, "29B1-999.99", "MOTORCYCLE", "F1-01", entry.plusMinutes(5));
        assertThrows(IllegalStateException.class, () -> repo.save(duplicateSpot));
    }

    @Test
    @DisplayName("Cập nhật check-out, chuyển sang lịch sử và giải phóng ô cho lượt đỗ mới")
    void updatesSessionMovesToHistoryAndAllowsReuseOfSpot() {
        LocalDateTime t1 = LocalDateTime.of(2026, 12, 1, 8, 0);
        LocalDateTime t2 = LocalDateTime.of(2026, 12, 1, 10, 0);

        ParkingSession s1 = new ParkingSession(10L, "30A-111.22", "CAR", "F2-01", t1);
        repo.save(s1);
        assertEquals(1, repo.findAllActiveSessions().size());
        assertEquals(Optional.of(t1), repo.findMaxActiveEntryTime());

        s1.completeSession(t2, 40_000L);
        repo.update(s1);

        assertTrue(repo.findAllActiveSessions().isEmpty());
        assertTrue(repo.findActiveSessionBySpotId("F2-01").isEmpty());

        List<ParkingSession> history = repo.findHistorySessions(10);
        assertEquals(1, history.size());
        assertEquals(40_000L, history.get(0).getFee());
        assertEquals(t2, history.get(0).getExitTime());

        // Ô F2-01 có thể đón xe mới sau khi phiên cũ đã đóng
        ParkingSession s2 = new ParkingSession(11L, "30A-333.44", "CAR", "F2-01", t2.plusMinutes(10));
        repo.save(s2);
        assertEquals(1, repo.findAllActiveSessions().size());
    }
}
