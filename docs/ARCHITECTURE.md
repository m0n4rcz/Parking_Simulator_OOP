# Kiến trúc Hệ thống & Tài liệu Bảo vệ Đồ án — ParkTwin

Tài liệu này tóm tắt kiến trúc hướng đối tượng, các mẫu thiết kế (GoF Design Patterns) thực sự có trong mã nguồn, mô hình toán học vận hành và gợi ý trả lời câu hỏi phản biện hội đồng.

## 1. Các Mẫu Thiết kế (Design Patterns) trong mã nguồn

| STT | Mẫu thiết kế | Vị trí cài đặt | Mục đích & Lợi ích OOP |
|---|---|---|---|
| 1 | **Strategy Pattern #1** | `FeeStrategy` → `ProgressiveTieredFee`, `HourlyFee`, `FlatFee` | Thay đổi công thức tính cước gửi xe lúc runtime mà không sửa `ParkingService` (Open/Closed Principle). |
| 2 | **Strategy Pattern #2** | `SpotAllocationStrategy` → `SmartHybridAllocationStrategy`, `StrictSizeAllocationStrategy`, `BestFitOverflowAllocationStrategy` | Hoán đổi thuật toán xếp ô (chia ô xe máy, giữ chỗ cư dân, ưu tiên sạc nhanh). |
| 3 | **Strategy Pattern #3** | `EvLoadBalancer` → `PriorityWeightedLoadBalancer`, `EqualShareLoadBalancer`, `UnlimitedLoadBalancer` | Cân bằng tải công suất trạm sạc xe điện khi vượt ngưỡng trạm biến áp (`kW`). |
| 4 | **Decorator Pattern #1** | `BillingCalculator` (`FeeDecorator` pipeline) | Cộng dồn phụ thu, sạc điện, quá giờ sạc, giảm giá, cọc đặt trước theo từng lớp độc lập. |
| 5 | **Decorator Pattern #2** | `DynamicOccupancyFeeDecorator` | Bọc động quanh bất kỳ `FeeStrategy` nào để nhân hệ số giá theo tỷ lệ lấp đầy bãi (`×1.0 / ×1.2 / ×1.5`). |
| 6 | **Factory Pattern** | `VehicleFactory` | Chuẩn hóa khởi tạo `Motorcycle`, `ElectricMotorcycle`, `Car`, `ElectricCar`, `Truck`. |
| 7 | **Observer Pattern** | `ParkingListener` (`Stats`, UI Swing, Web Telemetry) | Tách rời hoàn toàn logic nghiệp vụ khỏi lớp hiển thị; nhiều giao diện cùng lắng nghe sự kiện. |
| 8 | **Repository Pattern** | `SessionRepository` → `SqliteSessionRepository` | Ẩn chi tiết JDBC/SQLite phía sau interface để dễ kiểm thử với DB tạm (`@TempDir`). |
| 9 | **Builder Pattern** | `Receipt.Builder` | Tạo biên lai gửi xe bất biến (immutable) có định dạng chi tiết từng khoản. |
| 10 | **Strategy Pattern #4** | `PlateOcrEngine` → `JavaPlateRecognizer` | Nhận diện biển số xe từ ảnh cổng vào thuần Java 17 (Otsu + Connected Components + NCC), dễ thay bằng engine AI/ONNX bên ngoài. |

## 2. Sơ đồ Lớp Cốt lõi (Class Diagram)

```mermaid
classDiagram
    class ParkingService {
        -SessionRepository repo
        -FeeStrategy currentFeeStrategy
        -SpotAllocationStrategy allocationStrategy
        -EvLoadBalancer evLoadBalancer
        -double evSubstationLimitKw
        -boolean dynamicPricingEnabled
        +checkInDetailed(CheckInRequest) CheckInOutcome
        +checkOutDetailed(CheckOutRequest) CheckOutOutcome
        +tick(LocalDateTime)
        +computeEvPowerAllocation() PowerAllocationSnapshot
        +flagManualViolation(spotId, plate, now)
    }

    class FeeStrategy {
        <<interface>>
        +calculateFee(entry, exit, size) long
        +getStrategyName() String
    }
    class DynamicOccupancyFeeDecorator {
        -FeeStrategy delegate
        -DoubleSupplier occupancyRateSupplier
        +currentMultiplier() double
    }
    class SpotAllocationStrategy {
        <<interface>>
        +allocate(vehicle, customer, spots, ctx) Optional~ParkingSpot~
        +supportsMultiSlotMotorcycles() boolean
    }
    class EvLoadBalancer {
        <<interface>>
        +allocate(demands, maxSubstationKw) PowerAllocationSnapshot
    }
    class SessionRepository {
        <<interface>>
        +save(session, slotIndex)
        +findAllActiveSessions() List
        +updateSpotState(spot)
    }

    ParkingService --> SessionRepository
    ParkingService --> FeeStrategy
    ParkingService --> SpotAllocationStrategy
    ParkingService --> EvLoadBalancer
    DynamicOccupancyFeeDecorator ..|> FeeStrategy
    DynamicOccupancyFeeDecorator --> FeeStrategy : delegate
    ProgressiveTieredFee ..|> FeeStrategy
    HourlyFee ..|> FeeStrategy
    FlatFee ..|> FeeStrategy
    SmartHybridAllocationStrategy ..|> SpotAllocationStrategy
    StrictSizeAllocationStrategy ..|> SpotAllocationStrategy
    BestFitOverflowAllocationStrategy ..|> SpotAllocationStrategy
    PriorityWeightedLoadBalancer ..|> EvLoadBalancer
    EqualShareLoadBalancer ..|> EvLoadBalancer
    UnlimitedLoadBalancer ..|> EvLoadBalancer
```

## 3. Luồng Xử lý Check-in & Cân bằng Tải Trạm Sạc (Sequence Diagram)

```mermaid
sequenceDiagram
    participant UI as Giao diện Web / Swing
    participant API as ParkingApiServer
    participant SVC as ParkingService
    participant BAL as EvLoadBalancer
    participant DB as SqliteSessionRepository

    UI->>API: POST /api/checkin (plate, vehicleType, card)
    API->>SVC: checkInDetailed(req)
    SVC->>SVC: Kiểm tra danh sách chặn / đặt chỗ / gói cư dân
    SVC->>SVC: allocationStrategy.allocate(...)
    SVC->>DB: save(session, slotIndex) + updateSpotState(spot)
    SVC-->>API: CheckInOutcome (spot, session, gateActionTag)
    API-->>UI: 200 OK (cập nhật sơ đồ & thông báo)

    loop Mỗi chu kỳ SimClock tick()
        SVC->>BAL: allocate(activeChargingDemands, evSubstationLimitKw)
        BAL-->>SVC: PowerAllocationSnapshot (allocatedKwBySpot)
        SVC->>DB: updateActiveSession(evPct, evKwh)
    end
```

## 4. Các Mô hình Toán học & Thực nghiệm Định lượng

### 4.1 Cân bằng tải trạm sạc (Weighted Water-Filling)
Khi tổng công suất yêu cầu $\sum P^{\max}_i > P_{\text{substation}}$, thuật toán `PriorityWeightedLoadBalancer` tính trọng số cho từng trụ đang sạc:

$$w_i = \left(1 + \frac{100 - \text{SoC}_i}{100}\right) \cdot \gamma_i \cdot \tau_i$$

Trong đó:
- $\text{SoC}_i \in [0, 100]$: phần trăm pin hiện tại (pin càng thấp trọng số càng lớn).
- $\gamma_i$: hệ số nhóm khách (`VIP = 1.35`, `RESIDENT = 1.15`, `TRANSIENT = 1.0`).
- $\tau_i$: hệ số giảm dòng cuối chu kỳ (`0.65` nếu $\text{SoC}_i \ge 85\%$, ngược lại `1.0`).

Thuật toán phân bổ lặp (water-filling): nếu trụ nào nhận phần vượt trần vật lý $P^{\max}_i$, kẹp ở $P^{\max}_i$ và phân phối lại phần dư cho các trụ chưa bão hòa. Đảm bảo $0 \le P_i \le P^{\max}_i$ và $\sum P_i \le P_{\text{substation}}$.

### 4.2 Định giá linh hoạt theo tỷ lệ lấp đầy
$$\text{Phí cuối} = \text{round}_{1000}\big(\text{Phí gốc} \times m(r)\big), \quad m(r) = \begin{cases} 1.0 & r < 70\% \\ 1.2 & 70\% \le r \le 85\% \\ 1.5 & r > 85\% \end{cases}$$

Với $r$ là tỷ lệ số ô đang có xe trên tổng số ô bãi.

### 4.3 Thực nghiệm đối chứng 3 thuật toán xếp ô (`AllocationBenchmarkRunner`)
- Sinh tất định tập lượt xe (cùng `seed = 2026`) gồm xe máy/xe máy điện/ô tô/ô tô điện/xe tải với 2 đợt cao điểm.
- Hỗ trợ tùy chỉnh linh hoạt **số tầng (1–5 tầng / 20–100 ô)**, **tỷ lệ xe điện**, **số ô giữ cư dân**, và bật/tắt độc lập 3 nhóm khách (**Cư dân**, **Khách VIP**, **Đặt chỗ trước**) để phản ánh đúng các bãi công cộng không có VIP/đặt chỗ.
- Chạy độc lập trong bộ nhớ trên cả 3 chiến lược (`HYBRID`, `STRICT`, `BEST_FIT`), đo chính xác *số lượt phục vụ*, *từ chối*, *tỷ lệ phục vụ (%)*, *tỷ lệ lấp đầy TB/đỉnh*, *số ô ô tô tiết kiệm được nhờ ghép 3 xe máy*, và *doanh thu ước tính*.

### 4.4 Nhận diện biển số thuần Java 17 (`JavaPlateRecognizer`)
- Pipeline 4 bước không cần thư viện ngoài (thời gian xử lý thực tế **10–52 ms/ảnh**):
  1. Định vị vùng biển số theo mặt nạ màu nền (Trắng dân sự, Vàng kinh doanh, Xanh công vụ) và mật độ chuyển biên ngang.
  2. Nhị phân hóa tự động **Otsu** và phân biệt bố cục **1 dòng** (ô tô dài) / **2 dòng** (xe máy, ô tô vuông).
  3. Phân tách ký tự bằng **Connected Components**, loại bỏ khung viền, đinh ốc, dấu chấm, dấu gạch ngang.
  4. So khớp mẫu `16×24` chuẩn hóa bằng **Normalized Cross-Correlation (NCC)** kết hợp ràng buộc vị trí ngữ pháp biển số Việt Nam (`XXY-XXX.XX` / `XXY1-XXX.XX`).
- Kết quả kiểm thử trên 4 mẫu sinh bởi `SamplePlateGenerator`: `30A-458.29` (91.1%), `30E-619.45` (92.4%), `29B1-604.82` (90.4%), `29D-382.16` (90.9%). Ảnh trơn không có biển trả `recognized = false` (không bịa biển).

### 4.5 Kiểm thử tải đa luồng (`ConcurrentParkingStressTest`)
- Bật chế độ **SQLite WAL** (`PRAGMA journal_mode = WAL`) + khóa `synchronized` trên `ParkingService` + **Unique Partial Index** trên bảng `sessions` (`idx_active_spot_slot`, `idx_active_plate` với `WHERE exit_time IS NULL`).
- Chạy 32 luồng bắn đồng thời (gồm 8 luồng cố tình gửi trùng cùng biển số `30A-555.00`). Khẳng định: 0 trùng ô, 0 trùng biển số đang gửi, số bản ghi RAM khớp tuyệt đối SQLite.

## 5. 10 Câu hỏi Phản biện Hội đồng & Gợi ý Trả lời

1. **Ngoài kế thừa cơ bản, đồ án áp dụng Design Pattern nào thực chất?**
   - Hệ thống dùng 9 mẫu thiết kế thực tế (bảng mục 1), nổi bật nhất là **3 Strategy** (`FeeStrategy`, `SpotAllocationStrategy`, `EvLoadBalancer`) và **2 Decorator** (`BillingCalculator` pipeline + `DynamicOccupancyFeeDecorator`).
2. **Tại sao phải dùng `DynamicOccupancyFeeDecorator` thay vì viết thêm `if/else` trong `ProgressiveTieredFee`?**
   - Vì nếu viết `if/else`, khi thêm một công thức tính phí mới phải sửa lặp lại cả 3 class. Dùng Decorator cho phép bật/tắt giá linh hoạt với **bất kỳ** chiến lược phí gốc nào lúc runtime.
3. **Thuật toán cân bằng tải xe điện đảm bảo không vượt trần công suất bằng cách nào?**
   - Dùng water-filling lặp trong `PriorityWeightedLoadBalancer`: tính trọng số theo pin còn thiếu + nhóm khách + giảm dòng trên 85%, kẹp trần từng trụ rồi phân bổ lại phần dư; đã có unit test `evLoadBalancerCapsPowerAndPrioritizesLowSocVip` xác minh.
4. **Vì sao biết chắc thuật toán `Kết hợp thông minh` tốt hơn `Đúng kích cỡ ô`?**
   - Không khẳng định cảm tính mà có module `AllocationBenchmarkRunner` chạy cùng một tập 300 xe tất định theo `seed` trên cả 3 chiến lược và vẽ biểu đồ đối chứng trực tiếp trên màn hình *Tài chính & Hoàn vốn*.
5. **Nếu 2 xe cùng vào 1 ô tại đúng 1 mili-giây thì sao?**
   - Bảo vệ 2 lớp: `synchronized` tại tầng service + `UNIQUE INDEX` một phần tại SQLite WAL (`WHERE exit_time IS NULL`). Đã kiểm chứng bằng `ConcurrentParkingStressTest` với 32 luồng đồng thời.
6. **Tại sao đổi gói thiết bị lại làm thay đổi hành vi báo đỗ sai?**
   - Vì mỗi ô lưu trực tiếp trạng thái phần cứng (`hasPgsCamera`, `hasFloorLock`, `hasEvCharger`). Không có camera/khóa sàn → hệ thống không tự phát hiện mà hiển thị `CHƯA BÁO` để nhân viên kiểm tra thủ công; có camera → tự báo + phụ thu; có khóa sàn → chặn vật lý từ đầu.
7. **Hệ thống có bị phụ thuộc cứng vào Swing hay Web không?**
   - Không. Lõi `com.parking.service`, `com.parking.model`, `com.parking.economics` hoàn toàn headless và giao tiếp ra ngoài qua `ParkingListener` (Observer) + `SessionRepository` (Repository), nên chạy song song được cả desktop Swing lẫn Web HTTP server không dependency nặng.
8. **Nếu thêm một loại thiết bị mới (ví dụ máy rửa xe hoặc trạm đổi pin) thì sửa bao nhiêu chỗ?**
   - Thêm 1 enum entry vào `HardwareDeviceType` (có sẵn đơn giá, bảo trì, công suất, tác động), mọi bảng chi phí, biểu đồ và bộ xuất báo cáo tự động cập nhật.
9. **Số liệu trong tab *Tài chính & Hoàn vốn* có bị mâu thuẫn với *Kết quả phiên mô phỏng* không?**
   - Đã tách thành 2 khối rõ ràng: khối trên là dự báo theo tháng / 36 tháng (cùng engine với modal *So sánh 4 gói*), khối dưới là kết quả tạm tính của các lượt xe đã hoàn tất ra cổng trong phiên mô phỏng hiện tại.
10. **Hạn chế hiện tại và hướng phát triển tiếp theo?**
    - Nhận diện biển số hiện chạy bằng xử lý ảnh cổ điển thuần Java (`JavaPlateRecognizer`, đã bổ sung phóng to bicubic, xóa khung viền dính biên bằng BFS, xoay phẳng đường dòng, khử nghiêng xiên ngang bằng phương sai chiếu dọc, và mẫu đa phông nén ngang `0.68 / 0.85 / 1.0` nên đọc chính xác cả ảnh thực tế xe máy 2 dòng nghiêng/xiên như `29AC-886.88` ở mức `95.0%`). Nhờ thiết kế `PlateOcrEngine` (Strategy Pattern #4), có thể gắn thêm microservice AI (YOLO + EasyOCR) cho ảnh ban đêm/mưa nặng mà không sửa lõi nghiệp vụ; ngoài ra có thể nâng cấp HTTP polling sang Server-Sent Events (SSE) và bổ sung đăng nhập/phân quyền mật khẩu khi triển khai thực tế.

## 6. Kiến trúc Mô phỏng sinh dữ liệu tài chính (Simulation-Driven Cost & ROI Pipeline)

Thay vì tính công thức tài chính tức thì tách rời khỏi mô phỏng, hệ thống thực thi chuỗi nhân quả khép kín:

1. **Đầu vào:** Người dùng thay đổi số lượng thiết bị, đơn giá đầu tư/bảo trì hoặc quy mô bãi (`20–1000` ô, `1–6` tầng, số làn vào/ra, tỷ lệ xe điện). Mọi thay đổi khiến mã dấu vân tay cấu hình (`fingerprint`) khác lần chạy gần nhất → các chỉ số lợi nhuận và hoàn vốn chuyển sang trạng thái **`Chưa mô phỏng`** / **`Chờ mô phỏng`**.
2. **Động cơ mô phỏng:**
   - **Mô phỏng nhanh 12 ngày (`WhatIfRoiSimulator.runDetailedSimulation`)**: chạy cùng hạt giống tất định theo từng ngày (`0–23h`) mô phỏng hàng đợi cổng vào (M/M/c xấp xỉ + bỏ hàng khi quá tải), năng lực quay vòng trụ sạc AC/DC (`kWh/ngày`), phát hiện/bỏ lọt đỗ sai theo camera ô thực tế và lấp đầy theo giờ.
   - **Mô phỏng trên sơ đồ (`WebSimulationEngine.startGuidedDayRun`)**: chạy trực quan 12 giờ vận hành trên sơ đồ 2D với thanh tiến độ và bộ đếm xe vào/bỏ hàng/sạc điện/doanh thu tạm thời theo thời gian thực.
3. **Đầu ra & Đối chứng A/B:** Doanh thu, chi phí nhân sự, điện hầm, vốn điện sạc, bảo trì, thất thoát, lãi ròng và thời gian hoàn vốn được **suy trực tiếp** từ dữ liệu vận hành do mô phỏng tạo ra. Mỗi lần mô phỏng được lưu vào lịch sử (`#1`, `#2`, `#3`...) để so sánh song song giữa các phương án.
