# TÀI LIỆU PHÂN TÍCH & THIẾT KẾ HỆ THỐNG UML

**Môn học:** Lập trình Hướng đối tượng — Object-Oriented Programming (`IT3100E / IT3100 / IT3103` — SoICT, HUST)  
**Đề tài:** Hệ thống Quản lý và Mô phỏng Bãi đỗ xe Thông minh đa tầng (**Smart Parking Simulator**)  
**Công nghệ:** Java 17, Java Swing, SQLite JDBC (`3.45.1.0`), JUnit 5 (`5.10.0`)

---

## Mục lục
1. [Kiến trúc phân tầng & Biểu đồ Gói (Package Architecture)](#1-kiến-trúc-phân-tầng--biểu-đồ-gói-package-architecture)
2. [Biểu đồ Use Case & Đặc tả chức năng](#2-biểu-đồ-use-case--đặc-tả-chức-năng)
3. [Biểu đồ Lớp chi tiết (Class Diagrams)](#3-biểu-đồ-lớp-chi-tiết-class-diagrams)
4. [Biểu đồ Tuần tự (Sequence Diagrams)](#4-biểu-đồ-tuần-tự-sequence-diagrams)
5. [Biểu đồ Trạng thái (State Machine Diagrams)](#5-biểu-đồ-trạng-thái-state-machine-diagrams)
6. [Biểu đồ Hoạt động (Activity Diagrams)](#6-biểu-đồ-hoạt-động-activity-diagrams)
7. [Thiết kế Cơ sở dữ liệu (ER Diagram)](#7-thiết-kế-cơ-sở-dữ-liệu-er-diagram)
8. [Ánh xạ 4 Trụ cột OOP & Design Patterns vào Mã nguồn](#8-ánh-xạ-4-trụ-cột-oop--design-patterns-vào-mã-nguồn)

---

## 1. Kiến trúc phân tầng & Biểu đồ Gói (Package Architecture)

Hệ thống được tổ chức theo **kiến trúc 3 tầng tách biệt nghiêm ngặt** (UI – Service – Data) kết hợp với **Dependency Inversion**:
- **`com.parking` (`App`)**: Điểm khởi chạy trung tâm (Composition Root), khởi tạo và kết nối 3 tầng.
- **`com.parking.ui`**: Giao diện Swing (`MainFrame`, `FloorGridPanel`, `SpotButton`, `SpotDetailDialog`, `UiTheme`, `UiIcons`) và bộ điều phối mô phỏng (`SimulationController` dùng `javax.swing.Timer`).
- **`com.parking.service`**: Xử lý nghiệp vụ cốt lõi (`ParkingService`), chiến lược tính phí (`FeeStrategy`, `HourlyFee`, `FlatFee`), đồng hồ ảo (`SimClock`) và bộ thống kê (`Stats`). **Tuyệt đối không import Swing.**
- **`com.parking.event`**: Giao diện sự kiện `ParkingListener` (Observer Pattern) giúp `ParkingService` thông báo ngược ra `Stats` và `MainFrame` mà không phụ thuộc vào UI.
- **`com.parking.factory`**: `VehicleFactory` (Factory Pattern) tập trung việc tạo `Vehicle` và sinh biển số ngẫu nhiên.
- **`com.parking.data`**: Trừu tượng hóa lưu trữ qua `SessionRepository` và hiện thực SQLite qua `SqliteSessionRepository`, `DatabaseManager`.
- **`com.parking.model`**: Các thực thể nghiệp vụ (`SpotSize`, `Vehicle`, `Motorcycle`, `Car`, `Truck`, `ParkingSpot`, `ParkingSession`).

```mermaid
flowchart TB
    App["com.parking (App - Bootstrap)"]

    subgraph UI["Tầng Giao diện & Mô phỏng (com.parking.ui)"]
        MainFrame["MainFrame, FloorGridPanel, SpotButton, SpotDetailDialog"]
        SimCtrl["SimulationController"]
    end

    subgraph Event["Sự kiện (com.parking.event)"]
        Listener["«interface» ParkingListener"]
    end

    subgraph Factory["Khởi tạo đối tượng (com.parking.factory)"]
        VFactory["VehicleFactory"]
    end

    subgraph Service["Tầng Nghiệp vụ (com.parking.service)"]
        PService["ParkingService"]
        Fee["FeeStrategy / HourlyFee / FlatFee"]
        Clock["SimClock"]
        Stats["Stats"]
    end

    subgraph Data["Tầng Lưu trữ (com.parking.data)"]
        Repo["«interface» SessionRepository"]
        SqliteRepo["SqliteSessionRepository & DatabaseManager"]
    end

    subgraph Model["Tầng Mô hình Miền (com.parking.model)"]
        Models["SpotSize, Vehicle, Motorcycle, Car, Truck, ParkingSpot, ParkingSession"]
    end

    App --> UI
    App --> Service
    App --> Data

    MainFrame --> PService
    MainFrame --> SimCtrl
    MainFrame --> VFactory
    MainFrame -.->|implements| Listener
    SimCtrl --> PService
    SimCtrl --> VFactory
    SimCtrl --> Clock

    PService --> Repo
    PService --> Fee
    PService --> Listener
    PService --> VFactory
    PService --> Stats
    Stats -.->|implements| Listener

    SqliteRepo -.->|implements| Repo

    UI --> Model
    Service --> Model
    Data --> Model
    Factory --> Model
    Event --> Model
```

---

## 2. Biểu đồ Use Case & Đặc tả chức năng

### Các tác nhân (Actors)
1. **Nhân viên Vận hành (Operator):** Thao tác thủ công (Check-in, Check-out, xem chi tiết ô), bật/tạm dừng mô phỏng, chỉnh tốc độ (`1x`, `2x`, `5x`), đổi biểu phí và theo dõi thống kê/nhật ký.
2. **Động cơ Mô phỏng (Simulation System):** Tác nhân tự động (`SimulationController` chạy định kỳ mỗi `500ms`), dịch chuyển `SimClock`, sinh luồng xe vào và tự động trả xe khi hết giờ đỗ dự kiến.
3. **CSDL SQLite (Database):** Hệ thống lưu trữ phụ trợ (`parking.db`) ghi nhận danh sách 60 ô đỗ, phiên đang đỗ và lịch sử trả xe.

```mermaid
flowchart LR
    Operator((Nhân viên Vận hành))
    SimSystem((Động cơ Mô phỏng))
    Database((CSDL SQLite))

    subgraph System["Hệ thống Quản lý & Mô phỏng Bãi đỗ xe"]
        UC1(["UC1: Check-in xe vào bãi"])
        UC2(["UC2: Check-out & Thu phí"])
        UC3(["UC3: Điều khiển mô phỏng"])
        UC4(["UC4: Đổi chiến lược tính phí"])
        UC5(["UC5: Giám sát KPI, Nhật ký & Lịch sử"])
        UC6(["UC6: Khôi phục phiên đỗ khi khởi động"])

        UC1 -.->|"include"| UC1a(["Tìm ô trống nhỏ nhất vừa cỡ - canFit"])
        UC2 -.->|"include"| UC2a(["Tính cước qua FeeStrategy"])
    end

    Operator --> UC1
    Operator --> UC2
    Operator --> UC3
    Operator --> UC4
    Operator --> UC5

    SimSystem --> UC1
    SimSystem --> UC2

    UC1 --> Database
    UC2 --> Database
    UC5 --> Database
    UC6 --> Database
```

### Bảng đặc tả tóm tắt Use Case

| Mã UC | Tên Use Case | Tác nhân | Luồng xử lý chính |
| :--- | :--- | :--- | :--- |
| **UC1** | Check-in xe vào bãi | Operator, Simulation | Nhận `Vehicle` + `entryTime` -> kiểm tra trùng biển số trong bãi -> tìm ô trống tối ưu (`canFit` + cỡ nhỏ nhất, tầng thấp nhất, mã nhỏ nhất) -> lưu SQLite -> `occupy(vehicle)` -> phát `onVehicleParked` (hoặc `onLotFull` nếu đầy). |
| **UC2** | Check-out & Thu phí | Operator, Simulation | Chọn ô (`spotId`) hoặc biển số -> tính tiền theo `FeeStrategy` hiện hành -> cập nhật `exit_time` & `fee` xuống SQLite -> đóng `ParkingSession`, gọi `spot.release()` -> phát `onVehicleLeft`. |
| **UC3** | Điều khiển mô phỏng | Operator | Nhấn `Bắt đầu mô phỏng` / `Tạm dừng mô phỏng` trên `MainFrame`, chuyển tốc độ `1x`, `2x`, `5x` qua `SimulationController`. |
| **UC4** | Đổi chiến lược tính phí | Operator | Chọn `HourlyFee` hoặc `FlatFee` trên ComboBox -> `ParkingService.setFeeStrategy(...)` -> áp dụng ngay cho các lượt Check-out tiếp theo. |
| **UC5** | Giám sát & Báo cáo | Operator, SQLite | Theo dõi 5 thẻ KPI từ `Stats` (tổng ô, ô trống, đang đỗ + % lấp đầy, doanh thu + lượt/TB phút, số xe bị từ chối), tab Nhật ký thời gian thực và tab Lịch sử từ SQLite. |
| **UC6** | Khôi phục trạng thái | Hệ thống, SQLite | Khi `App` khởi động: nạp 60 ô từ bảng `spots`, nạp các phiên `exit_time IS NULL` vào RAM, đồng bộ `SimClock` để không bị lùi giờ. |

---

## 3. Biểu đồ Lớp chi tiết (Class Diagrams)

Để tránh rối mắt và thể hiện rõ quan hệ giữa các lớp, biểu đồ lớp được tách thành 3 góc nhìn: **(3.1) Tầng Model & Factory**, **(3.2) Tầng Service, Event & Data**, và **(3.3) Tầng UI & Điều phối**.

### 3.1. Class Diagram — Tầng Model & Factory (`model` + `factory`)

```mermaid
classDiagram
    direction TB

    class SpotSize {
        <<enumeration>>
        SMALL
        MEDIUM
        LARGE
        -int level
        -String displayName
        +getLevel() int
        +getDisplayName() String
        +canFit(SpotSize required) boolean
    }

    class Vehicle {
        <<abstract>>
        -String licensePlate
        +Vehicle(String licensePlate)
        +getLicensePlate() String
        +requiredSize()* SpotSize
        +getVehicleType()* String
        +equals(Object o) boolean
        +hashCode() int
        +toString() String
    }

    class Motorcycle {
        +Motorcycle(String licensePlate)
        +requiredSize() SpotSize
        +getVehicleType() String
    }

    class Car {
        +Car(String licensePlate)
        +requiredSize() SpotSize
        +getVehicleType() String
    }

    class Truck {
        +Truck(String licensePlate)
        +requiredSize() SpotSize
        +getVehicleType() String
    }

    class VehicleFactory {
        -Random RANDOM$
        -String[] PROVINCE_CODES$
        -String LETTERS$
        -VehicleFactory()
        +createVehicle(String vehicleType, String licensePlate)$ Vehicle
        +createVehicle(SpotSize size, String licensePlate)$ Vehicle
        +randomVehicle()$ Vehicle
        +randomLicensePlate(SpotSize size)$ String
    }

    class ParkingSpot {
        -String spotId
        -int floor
        -SpotSize size
        -boolean occupied
        -Vehicle currentVehicle
        +ParkingSpot(String spotId, int floor, SpotSize size)
        +getSpotId() String
        +getFloor() int
        +getSize() SpotSize
        +isOccupied() boolean
        +getCurrentVehicle() Vehicle
        +canFit(Vehicle vehicle) boolean
        +occupy(Vehicle vehicle) void
        +release() Vehicle
    }

    class ParkingSession {
        -long sessionId
        -String licensePlate
        -String vehicleType
        -String spotId
        -LocalDateTime entryTime
        -LocalDateTime exitTime
        -Long fee
        +ParkingSession(long sessionId, String licensePlate, String vehicleType, String spotId, LocalDateTime entryTime)
        +ParkingSession(long sessionId, String licensePlate, String vehicleType, String spotId, LocalDateTime entryTime, LocalDateTime exitTime, Long fee)
        +isActive() boolean
        +completeSession(LocalDateTime exitTime, long calculatedFee) void
        +getDurationMinutes(LocalDateTime currentTime) long
    }

    Vehicle <|-- Motorcycle : Kế thừa
    Vehicle <|-- Car : Kế thừa
    Vehicle <|-- Truck : Kế thừa

    VehicleFactory ..> Motorcycle : tạo
    VehicleFactory ..> Car : tạo
    VehicleFactory ..> Truck : tạo
    VehicleFactory ..> SpotSize : dùng

    ParkingSpot o-- SpotSize : có kích thước
    ParkingSpot o-- "0..1" Vehicle : đang chứa
    ParkingSession ..> ParkingSpot : tham chiếu spotId
```

### 3.2. Class Diagram — Tầng Service, Strategy, Observer & Repository (`service` + `event` + `data`)

```mermaid
classDiagram
    direction TB

    class ParkingService {
        -SessionRepository repo
        -FeeStrategy currentFeeStrategy
        -Map~String, ParkingSpot~ spotsById
        -Map~String, ParkingSession~ activeBySpotId
        -CopyOnWriteArrayList~ParkingListener~ listeners
        -AtomicLong nextSessionId
        -Stats stats
        +ParkingService(SessionRepository repo, FeeStrategy defaultFeeStrategy)
        +setStats(Stats stats) void
        +getStats() Stats
        +setFeeStrategy(FeeStrategy feeStrategy) void
        +getFeeStrategy() FeeStrategy
        +addListener(ParkingListener listener) void
        +removeListener(ParkingListener listener) void
        +tick(LocalDateTime currentTime) void
        +checkIn(Vehicle vehicle, LocalDateTime entryTime) boolean
        +findBestAvailableSpot(Vehicle vehicle) Optional~ParkingSpot~
        +checkOut(String spotId, LocalDateTime exitTime) ParkingSession
        +getAllSpots() List~ParkingSpot~
        +getOccupiedSpots() List~ParkingSpot~
        +findSpotById(String spotId) Optional~ParkingSpot~
        +getActiveSessionBySpotId(String spotId) Optional~ParkingSession~
        +getHistorySessions(int limit) List~ParkingSession~
    }

    class FeeStrategy {
        <<interface>>
        +calculateFee(LocalDateTime entryTime, LocalDateTime exitTime, SpotSize vehicleSize) long
        +getStrategyName() String
    }

    class HourlyFee {
        -long smallRatePerHour
        -long mediumRatePerHour
        -long largeRatePerHour
        -Duration freeDuration
        +HourlyFee()
        +HourlyFee(long small, long medium, long large, Duration freeDuration)
        +calculateFee(LocalDateTime entryTime, LocalDateTime exitTime, SpotSize vehicleSize) long
        +getStrategyName() String
    }

    class FlatFee {
        -long smallFee
        -long mediumFee
        -long largeFee
        +FlatFee()
        +FlatFee(long small, long medium, long large)
        +calculateFee(LocalDateTime entryTime, LocalDateTime exitTime, SpotSize vehicleSize) long
        +getStrategyName() String
    }

    class ParkingListener {
        <<interface>>
        +onVehicleParked(ParkingSpot spot, ParkingSession session) void
        +onVehicleLeft(ParkingSpot spot, ParkingSession session) void
        +onLotFull(Vehicle rejectedVehicle) void
        +onClockTick(LocalDateTime currentTime) void
    }

    class Stats {
        -int totalSpots
        -int occupiedSpots
        -long totalRevenue
        -int servedCount
        -long totalDurationMinutes
        -int rejectedCount
        -double occupancyRate
        +getAvailableSpots() int
        +getAverageDurationMinutes() double
        +getOccupancyRate() double
        +onVehicleParked(ParkingSpot spot, ParkingSession session) void
        +onVehicleLeft(ParkingSpot spot, ParkingSession session) void
        +onLotFull(Vehicle rejectedVehicle) void
        +onClockTick(LocalDateTime currentTime) void
    }

    class SimClock {
        -LocalDateTime currentVirtualTime
        +SimClock()
        +SimClock(LocalDateTime initialTime)
        +getCurrentTime() LocalDateTime
        +advance(int minutes) void
        +format() String
        +format(String pattern) String
    }

    class SessionRepository {
        <<interface>>
        +initDatabase() void
        +seedDefaultSpotsIfEmpty() void
        +loadAllSpots() List~ParkingSpot~
        +save(ParkingSession session) void
        +update(ParkingSession session) void
        +findActiveSessionBySpotId(String spotId) Optional~ParkingSession~
        +findActiveSessionByLicensePlate(String licensePlate) Optional~ParkingSession~
        +findAllActiveSessions() List~ParkingSession~
        +findHistorySessions(int limit) List~ParkingSession~
        +findMaxActiveEntryTime() Optional~LocalDateTime~
    }

    class SqliteSessionRepository {
        +initDatabase() void
        +seedDefaultSpotsIfEmpty() void
        +loadAllSpots() List~ParkingSpot~
        +save(ParkingSession session) void
        +update(ParkingSession session) void
        +findActiveSessionBySpotId(String spotId) Optional~ParkingSession~
        +findActiveSessionByLicensePlate(String licensePlate) Optional~ParkingSession~
        +findAllActiveSessions() List~ParkingSession~
        +findHistorySessions(int limit) List~ParkingSession~
    }

    class DatabaseManager {
        -String DEFAULT_DATABASE_URL$
        -String databaseUrl$
        +setDatabaseUrl(String url)$ void
        +resetDatabaseUrl()$ void
        +getConnection()$ Connection
        +enableWAL()$ void
    }

    FeeStrategy <|.. HourlyFee : implements
    FeeStrategy <|.. FlatFee : implements
    ParkingListener <|.. Stats : implements
    SessionRepository <|.. SqliteSessionRepository : implements

    ParkingService o-- FeeStrategy : Strategy
    ParkingService o-- SessionRepository : Repository
    ParkingService o-- "0..*" ParkingListener : Observer
    ParkingService --> Stats : đồng bộ chỉ số
    SqliteSessionRepository ..> DatabaseManager : lấy Connection
```

### 3.3. Class Diagram — Tầng Giao diện & Khởi chạy (`App` + `ui`)

```mermaid
classDiagram
    direction TB

    class App {
        +main(String[] args)$ void
    }

    class MainFrame {
        -ParkingService parkingService
        -SimulationController simController
        -SimClock simClock
        -FloorGridPanel floorGridPanel
        -FeeStrategy hourlyStrategy
        -FeeStrategy flatStrategy
        +MainFrame(ParkingService service, SimulationController simCtrl, SimClock clock)
        +refreshAllUi() void
        +onVehicleParked(ParkingSpot spot, ParkingSession session) void
        +onVehicleLeft(ParkingSpot spot, ParkingSession session) void
        +onLotFull(Vehicle rejectedVehicle) void
        +onClockTick(LocalDateTime currentTime) void
    }

    class SimulationController {
        -ParkingService parkingService
        -SimClock simClock
        -Timer timer
        -Map~String, LocalDateTime~ scheduledExits
        -int speedFactor
        +SimulationController(ParkingService service, SimClock clock)
        +start() void
        +pause() void
        +setSpeed(int speedFactor) void
        +getSpeed() int
        +isRunning() boolean
        -onTick() void
    }

    class FloorGridPanel {
        -JTabbedPane tabbedPane
        -Map~String, SpotButton~ buttonsById
        +FloorGridPanel(List~ParkingSpot~ spots, Consumer~ParkingSpot~ onSpotClicked)
        +refreshSpot(ParkingSpot spot) void
        +refreshAll(List~ParkingSpot~ spots) void
        +focusFloor(int floor) void
    }

    class SpotButton {
        -ParkingSpot spot
        -boolean hovered
        +SpotButton(ParkingSpot spot)
        +getSpot() ParkingSpot
        +updateSpot(ParkingSpot spot) void
        +formatVehicleLabel(String vehicleType)$ String
    }

    class SpotDetailDialog {
        +SpotDetailDialog(JFrame owner, ParkingSpot spot, ParkingSession session, LocalDateTime currentTime, FeeStrategy feeStrategy, Runnable onConfirmCheckOut)
    }

    class UiTheme {
        +installSystemLookAndFeel()$ void
        +formatVnd(long amount)$ String
        +formatDuration(long minutes)$ String
    }

    class UiIcons {
        +vehicleIcon(SpotSize size, int px, Color color)$ Icon
        +clockIcon(int px, Color color)$ Icon
        +playIcon(int px, Color color)$ Icon
        +pauseIcon(int px, Color color)$ Icon
        +dotIcon(int px, Color color)$ Icon
    }

    App ..> SqliteSessionRepository : tạo
    App ..> SimClock : tạo
    App ..> ParkingService : tạo
    App ..> Stats : tạo
    App ..> SimulationController : tạo
    App ..> MainFrame : tạo

    MainFrame ..|> ParkingListener : implements
    MainFrame *-- FloorGridPanel : chứa
    MainFrame --> SimulationController : điều khiển
    MainFrame ..> SpotDetailDialog : mở popup
    MainFrame ..> UiTheme : dùng style
    MainFrame ..> UiIcons : dùng icon

    FloorGridPanel *-- "60" SpotButton : quản lý
    SpotButton ..> UiIcons : vẽ icon
    SpotDetailDialog ..> UiTheme : định dạng
```

---

## 4. Biểu đồ Tuần tự (Sequence Diagrams)

### 4.1. Luồng Khởi động & Khôi phục trạng thái (`App.main`)

```mermaid
sequenceDiagram
    actor User as Người dùng
    participant App
    participant Repo as SqliteSessionRepository
    participant Clock as SimClock
    participant Service as ParkingService
    participant Stats
    participant UI as MainFrame

    User->>App: Khởi chạy ứng dụng
    App->>Repo: initDatabase() & seedDefaultSpotsIfEmpty()
    Repo-->>App: Bảng spots (60 ô) & sessions sẵn sàng
    App->>Repo: findMaxActiveEntryTime()
    Repo-->>App: Optional<LocalDateTime> maxEntry
    App->>Clock: new SimClock(max(now, maxEntry))
    App->>Service: new ParkingService(repo, new HourlyFee())
    activate Service
    Service->>Repo: loadAllSpots()
    Service->>Repo: findAllActiveSessions()
    Service->>Service: restoreActiveSessions() & initializeSessionIdSequence()
    Service-->>App: Khôi phục xong 60 ô + xe đang đỗ
    deactivate Service
    App->>Stats: new Stats()
    App->>Service: setStats(stats) & addListener(stats)
    App->>UI: invokeLater -> new MainFrame(service, simCtrl, simClock)
    App->>Service: addListener(mainFrame)
    UI-->>User: Hiển thị cửa sổ Console (60 ô + KPI đồng bộ)
```

### 4.2. Luồng Check-in xe vào bãi (Manual hoặc Simulation)

```mermaid
sequenceDiagram
    actor Caller as MainFrame / SimulationController
    participant Service as ParkingService
    participant Spot as ParkingSpot
    participant Repo as SessionRepository
    participant Stats
    participant UI as MainFrame

    Caller->>Service: checkIn(vehicle, entryTime)
    activate Service
    Service->>Service: isVehicleParked(licensePlate)
    Service->>Service: findBestAvailableSpot(vehicle)
    alt Không còn ô trống phù hợp
        Service->>Stats: onLotFull(vehicle)
        Service->>UI: onLotFull(vehicle)
        UI-->>Caller: Ghi log đỏ BÃI ĐẦY & cập nhật KPI từ chối
        Service-->>Caller: return false
    else Tìm thấy ô trống tối ưu
        Service->>Repo: save(session)
        Note right of Repo: Ghi DB trước khi sửa RAM để giữ nhất quán
        Service->>Spot: occupy(vehicle)
        Service->>Stats: onVehicleParked(spot, session)
        Service->>UI: onVehicleParked(spot, session)
        UI-->>Caller: Tô đỏ SpotButton, cập nhật KPI & ghi log xanh
        Service-->>Caller: return true
    end
    deactivate Service
```

### 4.3. Luồng Check-out & Tính phí qua Strategy Pattern

```mermaid
sequenceDiagram
    actor Caller as MainFrame / SpotDetailDialog / SimCtrl
    participant Service as ParkingService
    participant Strategy as FeeStrategy (Hourly/Flat)
    participant Repo as SessionRepository
    participant Session as ParkingSession
    participant Spot as ParkingSpot
    participant Stats
    participant UI as MainFrame

    Caller->>Service: checkOut(spotId, exitTime)
    activate Service
    Service->>Strategy: calculateFee(entryTime, exitTime, vehicleSize)
    Strategy-->>Service: fee (VND)
    Service->>Repo: update(closedSnapshot)
    Note right of Repo: Cập nhật exit_time và fee vào SQLite trước
    Service->>Session: completeSession(exitTime, fee)
    Service->>Spot: release()
    Service->>Stats: onVehicleLeft(spot, session)
    Service->>UI: onVehicleLeft(spot, session)
    UI-->>Caller: Đổi SpotButton sang xanh TRỐNG, cập nhật KPI & bảng Lịch sử
    Service-->>Caller: return session
    deactivate Service
```

### 4.4. Luồng Vòng lặp Mô phỏng tự động (`SimulationController.onTick`)

```mermaid
sequenceDiagram
    participant Timer as Swing Timer (500ms)
    participant SimCtrl as SimulationController
    participant Clock as SimClock
    participant Service as ParkingService
    participant Factory as VehicleFactory

    Timer->>SimCtrl: ActionEvent -> onTick()
    activate SimCtrl
    SimCtrl->>Clock: advance(speedFactor)
    SimCtrl->>Clock: getCurrentTime()
    Clock-->>SimCtrl: currentTime
    SimCtrl->>Service: tick(currentTime)
    Note over Service: Phát onClockTick(currentTime) tới Stats và MainFrame

    opt Xác suất 60% có xe mới đến
        SimCtrl->>Factory: randomVehicle()
        Factory-->>SimCtrl: Vehicle (50% Moto, 40% Car, 10% Truck)
        SimCtrl->>Service: checkIn(incomingVehicle, currentTime)
        opt Check-in thành công
            SimCtrl->>SimCtrl: Hẹn giờ ra ngẫu nhiên (+30..180 phút) vào scheduledExits
        end
    end

    loop Với từng ô trong scheduledExits có giờ ra <= currentTime
        SimCtrl->>Service: checkOut(spotId, currentTime)
    end
    deactivate SimCtrl
```

---

## 5. Biểu đồ Trạng thái (State Machine Diagrams)

### 5.1. Vòng đời của một Ô đỗ (`ParkingSpot`)

```mermaid
stateDiagram-v2
    [*] --> Trong : "Khởi tạo ParkingSpot(spotId, floor, size)"
    Trong --> CoXe : "occupy(vehicle) [canFit(vehicle) == true]"
    CoXe --> Trong : "release() -> trả về Vehicle"

    note right of Trong
        occupied = false
        currentVehicle = null
    end note

    note right of CoXe
        occupied = true
        currentVehicle != null
    end note
```

### 5.2. Vòng đời của một Phiên gửi xe (`ParkingSession`) & Bộ mô phỏng (`SimulationController`)

```mermaid
stateDiagram-v2
    [*] --> Active : "checkIn() tạo phiên (exitTime = null, fee = null)"
    Active --> Completed : "completeSession(exitTime, fee) khi checkOut()"
    Completed --> [*] : "Lưu lịch sử vĩnh viễn trong SQLite"
```

```mermaid
stateDiagram-v2
    [*] --> ManualMode : "Khởi động (Timer dừng)"
    ManualMode --> Simulating : "start() -> syncExistingOccupiedSpots() & timer.start()"
    Simulating --> ManualMode : "pause() -> timer.stop()"
```

---

## 6. Biểu đồ Hoạt động (Activity Diagrams)

### 6.1. Thuật toán chọn ô trống tối ưu (Best-Fit + Tràn tầng)

```mermaid
flowchart TD
    Start(["Bắt đầu findBestAvailableSpot(vehicle)"])
    Filter["Lọc 60 ô thỏa spot.canFit(vehicle): !occupied và size >= requiredSize"]
    Sort["Sắp xếp ứng viên tăng dần: 1. size.getLevel(), 2. floor, 3. spotId"]
    HasSpot{"Còn ít nhất 1 ô?"}
    ReturnSpot(["Trả về ô đầu tiên (Best-Fit)"])
    ReturnEmpty(["Trả về Optional.empty() -> kích hoạt onLotFull"])

    Start --> Filter --> Sort --> HasSpot
    HasSpot -- "Có" --> ReturnSpot
    HasSpot -- "Không" --> ReturnEmpty
```

*(Lưu ý: Trên sơ đồ trên, tiêu chí lọc kiểm tra `!occupied` và `spot.size.ordinal() >= vehicle.requiredSize().ordinal()`. Nhờ vậy Xe máy ưu tiên vào Tầng 1 `SMALL`, hết Tầng 1 mới tự tràn lên Tầng 2 `MEDIUM` và Tầng 3 `LARGE`; Ô tô chỉ vào Tầng 2 hoặc tràn lên Tầng 3; Xe tải chỉ vào Tầng 3.)*

### 6.2. Quy trình tính cước theo giờ (`HourlyFee.calculateFee`)

```mermaid
flowchart TD
    A(["Nhận entryTime, exitTime, vehicleSize"])
    B{"Input hợp lệ và exitTime >= entryTime?"}
    Err(["Ném IllegalArgumentException"])
    C["parked = Duration.between(entryTime, exitTime)"]
    D{"parked <= freeDuration (mặc định 15 phút)?"}
    Free(["Trả về 0 VND"])
    E["billable = parked - freeDuration"]
    F["Làm tròn lên block 1 giờ: hours = (totalSeconds + 3599) / 3600"]
    G["Nhân đơn giá theo cỡ xe (5k / 20k / 40k) bằng Math.multiplyExact"]
    Ret(["Trả về tổng phí (VND)"])

    A --> B
    B -- "Sai" --> Err
    B -- "Đúng" --> C --> D
    D -- "Đúng" --> Free
    D -- "Sai" --> E --> F --> G --> Ret
```

---

## 7. Thiết kế Cơ sở dữ liệu (ER Diagram)

Dữ liệu lưu tại `parking.db` (SQLite) gồm 2 bảng chính, liên kết qua khóa ngoại `spot_id`:

```mermaid
erDiagram
    SPOTS ||--o{ SESSIONS : "1 ô có thể có nhiều lượt gửi theo thời gian"

    SPOTS {
        TEXT spot_id PK "Mã ô (VD: F1-01, F2-12, F3-05)"
        INTEGER floor "Số tầng (1, 2, 3)"
        TEXT size "SMALL | MEDIUM | LARGE"
    }

    SESSIONS {
        INTEGER session_id PK "Mã phiên gửi xe"
        TEXT license_plate "Biển số xe đã chuẩn hóa"
        TEXT vehicle_type "MOTORCYCLE | CAR | TRUCK"
        TEXT spot_id FK "Tham chiếu SPOTS(spot_id)"
        TEXT entry_time "ISO-8601 LocalDateTime"
        TEXT exit_time "NULL nếu đang đỗ, ISO-8601 nếu đã ra"
        INTEGER fee "Phí VND (NULL nếu đang đỗ)"
    }
```

**Ràng buộc toàn vẹn quan trọng trong [SqliteSessionRepository.java](file:///home/larisha/Downloads/Parking_Simulator_OOP/src/main/java/com/parking/data/SqliteSessionRepository.java#L30-L55):**
- Bật `PRAGMA foreign_keys = ON` và chế độ `PRAGMA journal_mode = WAL` trong `DatabaseManager`.
- Tạo chỉ mục duy nhất có điều kiện `idx_active_spot ON sessions(spot_id) WHERE exit_time IS NULL` để **cấm tuyệt đối** 2 phiên cùng đang hoạt động chiếm chung 1 ô đỗ ở mức CSDL.

---

## 8. Ánh xạ 4 Trụ cột OOP & Design Patterns vào Mã nguồn

| Khái niệm | Vị trí cài đặt trong Project | Vai trò thực tế |
| :--- | :--- | :--- |
| **Encapsulation (Đóng gói)** | `Vehicle`, `ParkingSpot`, `ParkingSession` | Dữ liệu `private`; bảo vệ bất biến nghiệp vụ (`occupy`, `release`, `completeSession`, chuẩn hóa biển số). |
| **Abstraction (Trừu tượng)** | `Vehicle` (abstract), `FeeStrategy`, `SessionRepository`, `ParkingListener` | Tách biệt phần "làm gì" khỏi "làm như thế nào", giúp thay SQLite bằng `InMemorySessionRepository` khi Unit Test. |
| **Inheritance (Kế thừa)** | `Motorcycle`, `Car`, `Truck` kế thừa `Vehicle`; `SpotButton` kế thừa `JButton` | Tái sử dụng logic chung ở lớp cha, chỉ cài đặt phần đặc thù ở lớp con. |
| **Polymorphism (Đa hình)** | `vehicle.requiredSize()`, `feeStrategy.calculateFee(...)`, `listener.onVehicleParked(...)` | Cùng một lời gọi hàm nhưng hành vi tự động thay đổi theo đối tượng thực tế lúc runtime. |
| **Strategy Pattern** | `FeeStrategy` → `HourlyFee`, `FlatFee` | Hoán đổi công thức tính tiền trực tiếp lúc ứng dụng đang chạy mà không sửa `ParkingService`. |
| **Observer Pattern** | `ParkingService` → `ParkingListener` (`Stats`, `MainFrame`) | Tách hoàn toàn tầng `service` khỏi UI Swing; tự động đồng bộ KPI, lưới 60 ô và nhật ký. |
| **Repository Pattern** | `SessionRepository` → `SqliteSessionRepository` + `DatabaseManager` | Đóng gói toàn bộ câu lệnh SQL JDBC khỏi tầng nghiệp vụ. |
| **Factory Pattern** | `VehicleFactory` | Tập trung logic khởi tạo `Motorcycle`/`Car`/`Truck` theo loại xe, kích thước hoặc sinh ngẫu nhiên kèm biển số VN. |


---

## 9. Cập nhật Kiến trúc Phiên bản Nâng cao (v2 — Digital Twin, 4 Nhóm khách & Kinh tế P&L/ROI)

Phiên bản v2 mở rộng toàn diện hệ thống theo chuẩn vận hành thực tiễn ngoài thị trường mà vẫn giữ nguyên kiến trúc phân tầng sạch (`ui` không dính vào `service`/`economics`/`data`):

### 9.1. Cấu trúc CSDL SQLite 7 bảng (ER mở rộng)

```mermaid
erDiagram
    SPOTS ||--o{ SESSIONS : "1 ô có thể phục vụ nhiều phiên (hỗ trợ Multi-slot slot_index 0..2)"
    SPOTS ||--o{ RESERVATIONS : "Ô đặt chỗ trước (F1-17..20)"
    SUBSCRIPTIONS ||--o| SPOTS : "VIP cố định (F2-16..20)"

    SPOTS {
        TEXT spot_id PK
        INTEGER floor
        TEXT size
        TEXT zone_type "STANDARD | EV_CHARGING | RESERVED_BAY | MIXED_QUOTA | VIP_DEDICATED | RESIDENT_ONLY"
        TEXT status "AVAILABLE | RESERVED | OCCUPIED | MAINTENANCE | VIOLATION | ECO_SHUTDOWN"
        INTEGER has_floor_lock
        INTEGER has_ev_charger
        TEXT dedicated_plate
    }

    SUBSCRIPTIONS {
        INTEGER sub_id PK
        TEXT apartment_code
        TEXT card_id UK
        TEXT license_plate
        TEXT customer_type "RESIDENT | VIP"
        INTEGER monthly_fee
        TEXT valid_until
        TEXT assigned_spot_id
        INTEGER vehicle_locked "Vehicle Lock chống trộm"
        INTEGER monthly_ev_bill
    }

    RESERVATIONS {
        INTEGER reservation_id PK
        TEXT booking_code UK
        TEXT license_plate
        TEXT spot_id FK
        TEXT expires_at
        INTEGER deposit_fee
        TEXT status "ACTIVE | FULFILLED | EXPIRED_NO_SHOW"
    }

    BLACKLIST {
        TEXT license_plate PK
        TEXT reason
        TEXT created_at
    }

    INCIDENTS {
        INTEGER incident_id PK
        TEXT timestamp
        TEXT type "THEFT_ATTEMPT_LOCKED | EV_SPOT_VIOLATION | RESERVED_VIOLATION | WRONG_SPOT | ANTI_PASSBACK..."
        TEXT severity
        TEXT spot_id
        TEXT license_plate
        INTEGER resolved
    }

    AUDIT_LOGS {
        INTEGER log_id PK
        TEXT timestamp
        TEXT operator_role "OPERATOR | ADMIN"
        TEXT action
        TEXT target
        TEXT reason
    }
```

### 9.2. Bổ sung Design Patterns & Modules mới
- **`com.parking.model`**: Thêm `CustomerType`, `SpotZoneType`, `SpotStatus`, `SessionState`, `PaymentMethod`, `SensingTier`, `OperatorRole`, `Chargeable`, `ElectricCar`, `ElectricMotorcycle`, `Subscription`, `Reservation`, `Incident`, `AuditLogEntry`, `BlacklistEntry`, `Receipt` (**Builder Pattern**).
- **`com.parking.service`**:
  - `ProgressiveTieredFee` (Lũy tiến + Trần ngày Daily Cap + Phụ thu qua đêm).
  - `BillingCalculator` (**Decorator Pattern**: `MonthlyPassDecorator`, `EvChargingDecorator`, `VoucherDiscountDecorator`, `PenaltyDecorator`, `DepositDeductionDecorator`).
  - `SpotAllocationStrategy` (**Strategy Pattern #2**: `SmartHybridAllocationStrategy` hỗ trợ Multi-Slot 3 xe máy/1 ô MEDIUM + Quota cư dân + ưu tiên EV/VIP, `StrictSizeAllocationStrategy`, `BestFitOverflowAllocationStrategy`).
- **`com.parking.economics`**: `FinancialAnalyzer` (P&L thực: Gross Revenue − OPEX − Leakage = Net Profit, RevPAS, tiết kiệm điện ECO) và `WhatIfRoiSimulator` (So sánh hoàn vốn ROI 4 gói phần cứng trên cùng kịch bản 24h).
- **`com.parking.ui`**: Thêm `SimVehicleEntity`, `LiveParkingCanvasPanel` (Digital Twin 2D 30 FPS với thực thể xe chạy thật, quẹt thẻ 2FA, barie nâng/hạ, khóa gập, trụ sạc EV & báo động Vehicle Lock), `AnalyticsAndRoiPanel` (Biểu đồ Java2D + Bảng ROI), và `OperationsHubPanel` (Quản trị Cư dân/VIP, Đặt chỗ, Sự cố, Blacklist, AuditLog).
