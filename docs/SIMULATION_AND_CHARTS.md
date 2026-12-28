# Thuật toán sinh xe, Tính toán phương án & Biểu đồ

Tài liệu mô tả cách **ParkSim** sinh dòng phương tiện, chạy mô phỏng 12 ngày, tính toán các chỉ số tài chính (CapEx, OpEx, thất thoát, lãi ròng, hoàn vốn), cân tải điện EV, đối chứng 3 thuật toán xếp ô và dựng các biểu đồ trực quan.

Nguồn đối chiếu trong code:
- `src/main/java/com/parking/factory/VehicleFactory.java`
- `src/main/java/com/parking/web/WebSimulationEngine.java`
- `src/main/java/com/parking/economics/FinancialAnalyzer.java`
- `src/main/java/com/parking/economics/WhatIfRoiSimulator.java`
- `src/main/java/com/parking/economics/AllocationBenchmarkRunner.java`
- `src/main/resources/web/charts.js`

---

## 1. Thuật toán sinh phương tiện

### 1.1. Cơ cấu loại xe (`VehicleFactory.randomVehicle`)
Mỗi lần sinh xe ngẫu nhiên lấy số `roll` trong `[0, 99]`:

| Khoảng `roll` | Tỉ lệ | Loại xe | Cỡ ô | Điện? |
| :--- | :---: | :--- | :---: | :---: |
| `0..34` | **35%** | Xe máy xăng (`Motorcycle`) | `SMALL` | Không |
| `35..47` | **13%** | Xe máy điện (`ElectricMotorcycle`) | `SMALL` | Có |
| `48..75` | **28%** | Ô tô xăng (`Car`) | `MEDIUM` | Không |
| `76..91` | **16%** | Ô tô điện (`ElectricCar`) | `MEDIUM` | Có |
| `92..99` | **8%** | Xe tải (`Truck`) | `LARGE` | Không |

- Biển số được sinh theo định dạng biển Việt Nam với 8 mã tỉnh mẫu (`29, 30, 31, 15, 43, 51, 59, 99`).

### 1.2. Cơ cấu luồng xe đến cổng trong mô phỏng trực quan (`WebSimulationEngine.spawnNextArrival`)
1. **22%** chọn xe cư dân/VIP đang có hợp đồng và chưa ở trong bãi.
2. **4%** chọn xe trong danh sách chặn (`blacklist`) để minh họa kiểm tra an ninh cổng vào.
3. **74%** sinh xe vãng lai bằng `VehicleFactory.randomVehicle(rng)`.
   - Trong số xe xăng vãng lai, có **11%** xác suất mô phỏng hành vi **đỗ sai khu vực** (`rogue`).

### 1.3. Kịch bản lưu lượng (`WhatIfRoiSimulator.TrafficScenario`)

| Kịch bản | Hệ số lưu lượng (`demandMultiplier`) | Tỉ lệ xe điện mặc định |
| :--- | :---: | :---: |
| `OFFICE_WEEKDAY` — Ngày thường Văn phòng + Chung cư | `1.00×` | `25%` |
| `MALL_WEEKEND` — Cuối tuần TTTM (Cao điểm) | `1.45×` | `35%` |

---

## 2. Công thức tính toán tài chính (P&L & ROI)

### 2.1. Hằng số chi phí cơ sở (`FinancialAnalyzer`)
- Lương nhân sự trực: **35.000 ₫ / giờ / người**
- Điện hầm cơ bản: **18.000 ₫ / giờ / tầng mở**
- Giá vốn điện sạc EV: **2.850 ₫ / kWh**

### 2.2. Các công thức chính
```text
Doanh thu gộp (monthlyGross)
  = Phí gửi xe vãng lai
  + Doanh thu vé tháng phân bổ theo thời gian
  + Doanh thu điện sạc EV & phí quá giờ sạc
  + Tiền phạt đỗ sai, mất vé & tiền cọc quá hạn

Chi phí vận hành (monthlyOpex)
  = Chi phí nhân sự
  + Chi phí điện hầm (đã trừ tiết kiệm ECO nếu bật)
  + Giá vốn điện sạc EV (số kWh × 2.850 ₫)
  + Chi phí bảo trì thiết bị hàng tháng
  + Phí cổng thanh toán

Thất thoát ước tính (monthlyLeakage)
  = monthlyGross × revenueLeakageRate (phụ thuộc số camera LPR / PGS / Kiosk)

Lãi ròng (monthlyNet)
  = monthlyGross - monthlyOpex - monthlyLeakage

Thời gian hoàn vốn (paybackMonths)
  = 0              (nếu CapEx = 0)
  = CapEx / monthlyNet   (nếu monthlyNet > 0)
  = 999 (Chưa hoàn vốn)  (nếu monthlyNet <= 0)
```

*(Trên giao diện Web, nếu có chênh lệch giữa `Thu - Chi` và `Lãi ròng` do `monthlyLeakage`, hệ thống hiển thị tường minh mục `Khấu trừ` để phép tính cộng/trừ khớp trực quan.)*

### 2.3. Đánh giá hiệu quả đầu tư tăng thêm (`Marginal ROI`)
Khi thử thêm/bớt 1 loại thiết bị:
- `deltaNet = after.monthlyNet - base.monthlyNet`
- `payback = addedCapex / deltaNet` (khi `addedCapex > 0` và `deltaNet > 0`)
- Ngưỡng khuyến nghị:
  - `payback <= 18 tháng`: Rất nên đầu tư (hoàn vốn nhanh).
  - `18 < payback <= 36 tháng`: Nên cân nhắc (hoàn vốn trung hạn).
  - `payback > 36 tháng` hoặc không tăng lãi ròng: Cân nhắc kỹ trước khi đầu tư.

---

## 3. Thuật toán cân tải sạc xe điện (`EvLoadBalancer`)

Mỗi chu kỳ thời gian mô phỏng, hệ thống gom toàn bộ xe điện đang sạc (`ChargingDemand`) và phân bổ công suất thực cấp sao cho tổng tải **không vượt quá giới hạn trạm điện** (`40–5.000 kW`):

- **3 mức trụ sạc:** Xe máy điện `2 kW` · Ô tô AC `22 kW` · Sạc nhanh DC `60 kW`.
- **3 chế độ điều phối:**
  1. `Priority` *(mặc định)*: Ưu tiên cấp điện trước cho xe **VIP**, sau đó đến xe có **% pin thấp nhất**.
  2. `Equal Share`: Chia đều tổng công suất khả dụng của trạm cho mọi trụ đang sạc.
  3. `Unlimited`: Cấp đúng công suất định mức từng trụ (dùng để kiểm tra tải đỉnh).

Biểu giá điện sạc 3 khung giờ:
- Cao điểm (`17h–20h`): `5.500 ₫ / kWh`
- Bình thường: `4.500 ₫ / kWh`
- Thấp điểm (`22h–6h`): `3.200 ₫ / kWh`
- Phí quá giờ cắm sạc (sau khi đạt 100% quá 15 phút): `1.000 ₫ / phút`.

---

## 4. Đối chứng 3 thuật toán xếp ô (`AllocationBenchmarkRunner`)

Chạy cùng một tập xe ngẫu nhiên (cố định `seed = 2026` để tái lập kết quả) qua 3 chiến lược `SpotAllocationStrategy`:

1. **`SmartHybridAllocationStrategy`:** Ưu tiên ô vừa cỡ; khi ô xe máy đầy, cho phép ghép tối đa **3 xe máy vào 1 ô ô tô (`MEDIUM`)**.
2. **`StrictSizeAllocationStrategy`:** Mỗi loại xe chỉ vào đúng cỡ ô tương ứng, không tràn ô lớn hơn.
3. **`BestFitOverflowAllocationStrategy`:** Cho xe nhỏ tràn lên ô lớn hơn khi hết chỗ nhưng vẫn giữ riêng ô dự phòng cư dân.

Đầu ra so sánh:
- `servedCount` / `rejectedCount` (lượt phục vụ / từ chối)
- `serviceRatePct` (tỷ lệ phục vụ `%`)
- `avgOccupancyPct` (lấp đầy trung bình `%`)
- `estimatedRevenueVnd` (doanh thu ước tính)
- `motoSharedSavedCarBays` (số ô ô tô tiết kiệm được nhờ ghép 3 xe máy/ô)

---

## 5. Cách tính & dựng 4 biểu đồ trên Web (`charts.js`)

| Biểu đồ | Hàm dựng | Dữ liệu đầu vào | Nguyên tắc hiển thị |
| :--- | :--- | :--- | :--- |
| **Dòng tiền tích lũy (36 tháng)** | `renderCashflow` | Mảng `cashflow36m` của từng phương án (`tháng t = -CapEx + t × monthlyNet`) | Trục Y làm tròn đẹp qua `niceScale()`; đường đỏ nét đứt tại mốc `0 ₫` (hòa vốn); tự khử trùng đường `★ Cấu hình đang chọn` nếu trùng với 1 gói có sẵn. |
| **Doanh thu theo nhóm khách** | `renderCustomerRevenue` | `stats.revenueByCustomerType` (`TRANSIENT`, `RESIDENT`, `VIP`, `PRE_BOOKING`) | Tổng hợp các phiên đã hoàn tất trong CSDL SQLite hiện tại (gồm cả phí gửi và tiền điện sạc). |
| **So sánh thuật toán xếp ô** | `renderBenchmarkBars` | Kết quả từ `/api/benchmark/allocation` | Thanh ngang tỷ lệ phục vụ (`0–100%`) cho 3 chiến lược trên cùng một tập xe đầu vào. |
| **Phụ tải trạm sạc (kW)** | `renderEvPowerChart` | Lịch sử mẫu `(time, requestedKw, allocatedKw, limitKw, throttled)` | Đường xanh dương liền = thực cấp; đường vàng nét đứt = nhu cầu; đường đỏ nét đứt = giới hạn trạm điện. Điểm chuyển vàng khi đang chia tải. |
