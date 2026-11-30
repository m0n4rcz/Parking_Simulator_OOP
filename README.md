# Smart Parking Management & Simulation System

Đồ án môn học Lập trình Hướng đối tượng (IT3100 / IT3103 - SoICT - HUST).
Xây dựng phần mềm quản lý và mô phỏng bãi đỗ xe 3 tầng (60 ô đỗ) bằng Java 17, Java Swing và SQLite.

## 1. Chức năng chính
- **Thủ công (Manual):** Check-in (tự chọn ô nhỏ nhất còn trống vừa kích cỡ xe) và Check-out theo ô hoặc biển số.
- **Mô phỏng (Simulation):** Đồng hồ ảo (`SimClock`) kết hợp `SimulationController` sinh luồng xe vào/ra tự động ở tốc độ 1x, 2x, 5x.
- **Tính phí (Strategy):** Hỗ trợ đổi qua lại giữa tính theo giờ (`HourlyFee`, miễn phí 15 phút đầu) và đồng giá (`FlatFee`).
- **Lưu trữ SQLite:** Lưu danh sách ô đỗ và lịch sử phiên gửi xe vào `parking.db`; tự khôi phục xe đang đỗ khi mở lại ứng dụng.

## 2. Cấu trúc thư mục mã nguồn
```text
src/
├── main/java/com/parking/
│   ├── App.java                              # Khởi tạo và kết nối 3 tầng
│   ├── model/                                # SpotSize, Vehicle, Motorcycle, Car, Truck, ParkingSpot, ParkingSession, ModelSelfTest
│   ├── data/                                 # SessionRepository, DatabaseManager, SqliteSessionRepository
│   ├── event/                                # ParkingListener
│   ├── factory/                              # VehicleFactory
│   ├── service/                              # ParkingService, FeeStrategy, HourlyFee, FlatFee, SimClock, Stats
│   └── ui/                                   # MainFrame, FloorGridPanel, SpotButton, SpotDetailDialog, SimulationController, UiTheme, UiIcons
└── test/java/com/parking/
    ├── data/SqliteSessionRepositoryTest.java
    ├── model/ModelTest.java
    └── service/
        ├── FeeStrategyTest.java
        └── ServiceCheckInTest.java
```

## 3. Yêu cầu & Cách chạy
- **Yêu cầu:** JDK 17+, Maven 3.8+ (hoặc mở bằng IntelliJ IDEA).
- **Chạy kiểm thử:**
  ```bash
  mvn test
  ```
- **Chạy ứng dụng:** Mở `src/main/java/com/parking/App.java` trong IDE và chạy `main()`, hoặc đóng gói rồi chạy file JAR:
  ```bash
  mvn package
  java -jar target/parking-simulator-1.0.0.jar
  ```
