package com.parking;

import com.parking.data.SessionRepository;
import com.parking.data.SqliteSessionRepository;
import com.parking.service.FeeStrategy;
import com.parking.service.ParkingService;
import com.parking.service.ProgressiveTieredFee;
import com.parking.service.SimClock;
import com.parking.service.Stats;
import com.parking.ui.MainFrame;
import com.parking.ui.SimulationController;
import com.parking.ui.UiTheme;

import javax.swing.SwingUtilities;
import java.time.LocalDateTime;

/**
 * Điểm khởi chạy trung tâm (Composition Root) kết nối 3 tầng:
 * Data (SQLite 7 bảng) -> Service (ParkingService, Billing Decorators, Economics) -> UI (Digital Twin Swing).
 */
public class App {

    public static void main(String[] args) {
        // 1. Tầng Data: Khởi tạo CSDL 7 bảng, migrate tự động và nạp sơ đồ 60 ô + dữ liệu Cư dân/VIP/Blacklist mẫu
        SessionRepository repo = new SqliteSessionRepository();
        repo.initDatabase();
        repo.seedDefaultSpotsIfEmpty();

        // 2. Khởi tạo SimClock an toàn (tránh lùi giờ so với bất kỳ mốc thời gian nào đã lưu trong DB)
        LocalDateTime initialTime = LocalDateTime.now();
        LocalDateTime latestPersisted = repo.findLatestPersistedTimestamp().orElse(null);
        if (latestPersisted != null && latestPersisted.isAfter(initialTime)) {
            initialTime = latestPersisted;
        }
        repo.seedDefaultOperationalDataIfEmpty(initialTime);
        SimClock simClock = new SimClock(initialTime);

        // 3. Tầng Service & Thống kê (tự động khôi phục lịch sử doanh thu từ SQLite)
        FeeStrategy defaultFeeStrategy = new ProgressiveTieredFee();
        ParkingService parkingService = new ParkingService(repo, defaultFeeStrategy);
        Stats stats = new Stats();
        parkingService.setStats(stats);
        parkingService.addListener(stats);

        // 4. Tầng UI & Động cơ mô phỏng thực thể thực 30 FPS
        SwingUtilities.invokeLater(() -> {
            UiTheme.installSystemLookAndFeel();
            SimulationController simController = new SimulationController(parkingService, simClock);
            MainFrame mainFrame = new MainFrame(parkingService, simController, simClock);
            simController.setOnAnimationFrame(mainFrame::onSimulationFrame);
            parkingService.addListener(mainFrame);
            mainFrame.setVisible(true);
        });
    }
}
