# Smart Parking Management & Simulation System

Đồ án môn học **Object-Oriented Programming (IT3100E - SoICT - HUST)**.  
Phần mềm quản lý và mô phỏng bãi đỗ xe thông minh 3 tầng (60 ô đỗ) xây dựng bằng **Java 17**, **Java Swing** và **SQLite**.

## 1. Chức năng chính
- **Vận hành thủ công (Manual):** Check-in (tự động chọn ô trống nhỏ nhất vừa kích cỡ xe theo quy tắc Best-Fit & tràn tầng) và Check-out theo ô đỗ hoặc biển số.
- **Mô phỏng tự động (Simulation):** Đồng hồ ảo (`SimClock`) kết hợp `SimulationController` sinh luồng xe vào/ra tự động ở tốc độ `1x`, `2x`, `5x`.
- **Chiến lược tính phí (Strategy Pattern):** Đổi trực tiếp giữa tính theo giờ (`HourlyFee`, miễn phí 15 phút đầu) và đồng giá theo lượt (`FlatFee`).
- **Lưu trữ SQLite:** Lưu danh sách 60 ô đỗ và lịch sử phiên gửi xe vào `parking.db`; tự động khôi phục các xe đang đỗ và đồng bộ `SimClock` khi mở lại ứng dụng.
- **Thiết kế & Tài liệu UML:** Xem chi tiết toàn bộ kiến trúc phân tầng, Use Case, Class Diagram, Sequence Diagram, State Diagram, Activity Diagram và ER Diagram tại [docs/UML_DESIGN.md](docs/UML_DESIGN.md).

## 2. Cấu trúc thư mục mã nguồn
```text
├── docs/
│   └── UML_DESIGN.md                         # Tài liệu phân tích & thiết kế UML đầy đủ
├── pom.xml                                   # Cấu hình Maven (Java 17, SQLite JDBC, JUnit 5, Shade JAR)
├── README.md
└── src/
    ├── main/java/com/parking/
    │   ├── App.java                          # Điểm khởi chạy & kết nối 3 tầng (Data -> Service -> UI)
    │   ├── model/                            # SpotSize, Vehicle, Motorcycle, Car, Truck, ParkingSpot, ParkingSession
    │   ├── factory/                          # VehicleFactory (Factory Pattern)
    │   ├── event/                            # ParkingListener (Observer Interface)
    │   ├── data/                             # SessionRepository, DatabaseManager, SqliteSessionRepository
    │   ├── service/                          # ParkingService, FeeStrategy, HourlyFee, FlatFee, SimClock, Stats
    │   └── ui/                               # MainFrame, FloorGridPanel, SpotButton, SpotDetailDialog, SimulationController, UiTheme, UiIcons
    └── test/java/com/parking/
        ├── data/SqliteSessionRepositoryTest.java
        ├── model/ModelTest.java
        └── service/
            ├── FeeStrategyTest.java
            └── ServiceCheckInTest.java
```

## 3. Yêu cầu & Cách chạy
- **Yêu cầu:** JDK 17+, Maven 3.8+ (hoặc mở bằng IntelliJ IDEA / VS Code).
- **Chạy kiểm thử đơn vị (JUnit 5):**
  ```bash
  mvn test
  ```
- **Chạy ứng dụng:** Chạy `main()` trong `src/main/java/com/parking/App.java`, hoặc đóng gói ra file JAR độc lập để chạy nhẹ nhất:
  ```bash
  mvn package
  java -jar target/parking-simulator-1.0.0.jar
  ```
