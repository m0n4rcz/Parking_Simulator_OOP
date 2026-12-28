# Smart Parking Operations & Digital Twin System

Đồ án môn học **Object-Oriented Programming (IT3100E - SoICT - HUST)**.  
Hệ thống **Quản lý Vận hành & Mô phỏng Bãi đỗ xe Đa tầng** xây dựng bằng **Java 17**, **Web Console (HTTP Server + HTML5 Canvas 2D tại `http://localhost:8080`)** và **SQLite (8 bảng)**.

## 1. Kiến trúc 4 Nhóm khách hàng & Cấu trúc 3 Tầng Phức hợp (60 ô)

| Tầng | Vai trò | Cơ cấu ô đỗ | Thiết bị & Tối ưu chi phí |
| :--- | :--- | :--- | :--- |
| **Tầng 1** *(20 ô)* | Khu Vãng lai & Dịch vụ nhanh | 12 `SMALL` (Xe máy), 4 `SMALL · EV` (Sạc xe máy điện), 4 `MEDIUM · RESERVED` (Đặt chỗ trước) | Camera PGS từng ô + Trụ sạc RFID + Khóa gập đặt chỗ |
| **Tầng 2** *(25 ô)* | Khu Ô tô chính, Cư dân & VIP | 15 `MEDIUM · MIXED_QUOTA` (Quota Cư dân + Multi-Slot **3 xe máy / 1 ô**), 5 `MEDIUM · VIP`, 5 `MEDIUM · EV` | Cảm biến ram dốc (0 thiết bị ô thường) + Khóa gập VIP + Trụ sạc EV |
| **Tầng 3** *(15 ô)* | Khu Xe lớn, Cư dân riêng & `ECO` | 10 `LARGE` (Xe tải/tràn tầng), 5 `MEDIUM · RESIDENT_ONLY` | Cảm biến ram dốc + Chế độ **`ECO_STANDBY`** đóng tầng tiết kiệm điện |

### 4 Luồng khách hàng đầy đủ
- **Khách Vãng lai:** Quét LPR + cấp mã vé `TKT-xxxx`, kiểm tra Blacklist & Quota cư dân; biểu phí **Lũy tiến TTTM (Trần ngày + Phụ thu đêm 22h–06h)** / Theo giờ / Đồng giá; áp **Voucher TTTM** (`MALL2H`, `CINEMA50`, `QR15`), **Pay-on-Foot** (ân hạn 15p ra cổng), xử lý **Mất vé** và in **Biên lai chi tiết (Receipt)**.
- **Khách Cư dân / Vé tháng:** Xác thực **2FA tại cổng** (Thẻ cư dân/eTag + Biển số LPR khớp hồ sơ căn hộ), kiểm tra hạn phí, **Anti-Passback**, tầng cư dân không cần cảm biến từng ô (đếm ram dốc + Quota), và tính năng **`Vehicle Lock`** (khóa chống trộm 0đ phần cứng — khóa cứng barie cổng ra + báo động đỏ, chỉ **Admin** được mở cưỡng bức có ghi `AuditLog`).
- **Khách đi Xe điện (EV):** `ElectricCar` & `ElectricMotorcycle` ưu tiên xếp ô `EV_CHARGING`, **quẹt thẻ tại trụ sạc** để nạp điện (`kWh` & `% pin` chạy theo `SimClock`), tự tính **`Idle Fee`** (`1,000 ₫/phút`) nếu đầy pin quá 15p không dời xe; xe xăng đỗ nhầm bị cảnh báo `EV_SPOT_VIOLATION` & phạt phụ thu.
- **Khách VIP & Đặt chỗ trước:** Bảo vệ bằng **Khóa gập mặt đất (`Smart Floor Lock`)**; đặt chỗ trước tự hủy **`No-show`** khi quá giờ hẹn, thu cọc và nhả ô; nếu bị xe lạ cướp ô sẽ tự động điều chuyển ô mới cho khách đặt trước.

## 2. Mô phỏng Digital Twin 2D & Bài toán Kinh tế (P&L / ROI)
- **Digital Twin 2D (`LiveParkingCanvasPanel`):** Thực thể xe di chuyển thật ở 30 FPS qua **2 làn vào** (Làn LPR Vãng lai & Làn 2FA Cư dân/VIP) và **2 làn ra** (Pay-on-Foot & Vehicle Lock Guard), thanh barie nâng/hạ, sóng quẹt thẻ/LPR, đèn ram dốc tầng `A→B / B→A`, thanh pin EV, khóa gập VIP và 5 nút **Chạy nhanh kịch bản Demo**.
- **Tài chính P&L, Biểu đồ & What-If ROI (`AnalyticsAndRoiPanel`):** Tính **Lợi nhuận ròng = Doanh thu gộp – OPEX** (nhân sự, điện hầm có tiết kiệm `ECO`, giá vốn điện EV, bảo trì gói phần cứng, phí thanh toán), chỉ số `RevPAS`, **Tiền mất do từ chối/bỏ hàng đợi**, 2 biểu đồ Java2D và bộ so sánh **CAPEX / Lãi ròng / Thời gian hoàn vốn (ROI)** cho 4 gói phần cứng (`Gate-Only`, `Zone-Counter`, `Hybrid Smart`, `Full PGS`).
- **CSDL SQLite 7 bảng:** `spots`, `sessions`, `subscriptions`, `reservations`, `blacklist`, `incidents`, `audit_logs` — tự động migrate từ DB cũ, khôi phục toàn bộ doanh thu & KPI lịch sử khi khởi động lại, hỗ trợ tìm kiếm **Find My Car** và **Xuất báo cáo CSV**.

## 3. Cấu trúc mã nguồn & Design Patterns
- **4 Trụ cột OOP + 6 Design Patterns:**
  - **Strategy Pattern #1 (`FeeStrategy`):** `ProgressiveTieredFee`, `HourlyFee`, `FlatFee`
  - **Strategy Pattern #2 (`SpotAllocationStrategy`):** `SmartHybridAllocationStrategy` (Multi-Slot 3 xe máy/ô + Quota + EV), `StrictSizeAllocationStrategy`, `BestFitOverflowAllocationStrategy`
  - **Decorator Pattern (`BillingCalculator`):** `MonthlyPassDecorator` → `EvChargingDecorator` → `VoucherDiscountDecorator` → `PenaltyDecorator` → `DepositDeductionDecorator`
  - **Observer Pattern (`ParkingListener`):** `Stats`, `WebSimulationEngine`
  - **Repository Pattern (`SessionRepository`):** `SqliteSessionRepository` + `DatabaseManager`
  - **Factory & Builder Patterns:** `VehicleFactory`, `Receipt.Builder`

Xem tài liệu UML chi tiết tại [docs/UML_DESIGN.md](docs/UML_DESIGN.md).

## 4. Yêu cầu & Cách chạy
- **Yêu cầu:** JDK 17+, Maven 3.8+ (hoặc IntelliJ IDEA / VS Code).
- **Chạy kiểm thử đơn vị (43 test cases JUnit 5):**
  ```bash
  mvn test
  ```
- **Chạy ứng dụng:** Chạy `main()` trong [App.java](file:///home/larisha/Downloads/Parking_Simulator_OOP/src/main/java/com/parking/App.java), hoặc đóng gói JAR:
  ```bash
  mvn package
  java -jar target/parking-simulator-1.0.0.jar
  ```
