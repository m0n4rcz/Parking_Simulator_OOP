package com.parking;

import com.parking.data.SessionRepository;
import com.parking.data.SqliteSessionRepository;
import com.parking.service.FeeStrategy;
import com.parking.service.HourlyFee;
import com.parking.service.ParkingService;
import com.parking.service.SimClock;
import com.parking.service.Stats;
import com.parking.ui.MainFrame;
import com.parking.ui.SimulationController;
import com.parking.ui.UiTheme;

import javax.swing.SwingUtilities;
import java.time.LocalDateTime;

/**
 * Điểm khởi chạy trung tâm (Bootstrap / Wiring) của toàn bộ ứng dụng.
 * Kết nối trọn vẹn 3 tầng: Data (SQLite) -> Service (ParkingService & Stats) -> UI (Swing MainFrame).
 */
public class App {

    public static void main(String[] args) {
        // 1. Tầng Data: Khởi tạo CSDL SQLite và nạp 60 ô đỗ mặc định nếu bảng trống
        SessionRepository repo = new SqliteSessionRepository();
        repo.initDatabase();
        repo.seedDefaultSpotsIfEmpty();

        // 2. Khởi tạo SimClock an toàn (tránh lùi giờ làm thời gian đỗ âm khi mở lại app)
        LocalDateTime initialTime = LocalDateTime.now();
        LocalDateTime maxEntry = repo.findMaxActiveEntryTime().orElse(null);
        if (maxEntry != null && maxEntry.isAfter(initialTime)) {
            initialTime = maxEntry;
        }
        SimClock simClock = new SimClock(initialTime);

        // 3. Tầng Service & Thống kê (Stats là Observer thuần túy)
        FeeStrategy defaultFeeStrategy = new HourlyFee();
        ParkingService parkingService = new ParkingService(repo, defaultFeeStrategy);
        Stats stats = new Stats();
        parkingService.setStats(stats);
        parkingService.addListener(stats);

        // 4. Tầng UI & Động cơ mô phỏng (chạy trên Swing Event Dispatch Thread)
        SwingUtilities.invokeLater(() -> {
            UiTheme.installSystemLookAndFeel();
            SimulationController simController = new SimulationController(parkingService, simClock);
            MainFrame mainFrame = new MainFrame(parkingService, simController, simClock);
            parkingService.addListener(mainFrame);
            mainFrame.setVisible(true);
        });
    }
}
