# Ghi chú nhanh để trả lời thầy (dễ hiểu + đúng file/dòng)

Mỗi mục chỉ gồm: **Cách nói ngắn gọn với thầy** và **Chỗ xem trong code**.

---

## 1. Các gói thiết bị (plan) có bị khóa cứng ở 60 ô không?
- **Nói với thầy:** Không ạ. 60 ô chỉ là mốc chuẩn mặc định. Khi đổi số ô, số tầng hay số làn cổng, hệ thống tự nhân tỷ lệ (`tổng số ô / 60`) để tính lại số thiết bị và chi phí tương ứng.
- **Xem ở:**
  - `src/main/java/com/parking/model/HardwareConfiguration.java`
    - Dòng `102`: hàm `fromPresetScaled(...)`
    - Dòng `111`: `spotScale = spots / 60.0`
    - Dòng `120–161`: công thức cho 4 gói (`GATE_ONLY`, `ZONE_COUNTER`, `HYBRID_SMART`, `FULL_PGS`)
  - Đơn giá 11 thiết bị: `src/main/java/com/parking/model/HardwareDeviceType.java`
    - Dòng `8`: Camera biển số (`LPR_CAMERA`)
    - Dòng `53`: Camera báo trống từng ô (`PGS_SPOT_CAMERA`)
    - Dòng `98`: Trụ sạc nhanh DC 60kW (`EV_CHARGER_DC_FAST`)

---

## 2. Đổi số ô / số tầng thì bãi xe chia ô thế nào?
- **Nói với thầy:** Hệ thống ưu tiên giữ **tỉ lệ xe máy cao** giống bãi xe ở Việt Nam. Tầng 1 chỉ chừa vài ô xe lớn, phần còn lại cho xe máy và xe máy điện; nếu bãi từ 4 tầng trở lên thì tầng 4 cũng được bố trí thêm khu xe máy.
- **Xem ở:**
  - `src/main/java/com/parking/service/ParkingService.java`
    - Dòng `621`: hàm `resizeGarageLayout(...)`
    - Dòng `765–845`: chia ô xe máy / xe lớn / cư dân / sạc điện cho từng tầng.

---

## 3. Xe được sinh ra ngẫu nhiên như thế nào?
- **Nói với thầy:** Hệ thống quay số ngẫu nhiên từ 0 đến 99 để chọn loại xe theo tỉ lệ đô thị Việt Nam: **35% xe máy xăng, 13% xe máy điện, 28% ô tô xăng, 16% ô tô điện, 8% xe tải**. Riêng khi chạy mô phỏng trên màn hình, **22%** là xe cư dân/VIP, **4%** là xe trong danh sách chặn để kiểm tra an ninh cổng, còn **74%** là xe vãng lai.
- **Xem ở:**
  - Tỉ lệ loại xe: `src/main/java/com/parking/factory/VehicleFactory.java`, dòng `62–72`
  - Tỉ lệ cư dân / chặn / vãng lai: `src/main/java/com/parking/web/WebSimulationEngine.java`, dòng `1205–1225`

---

## 4. Lãi ròng và thời gian hoàn vốn tính bằng công thức nào?
- **Nói với thầy:**
  - **Lãi ròng / tháng** = `Doanh thu - Chi phí vận hành - Thất thoát`
  - **Chi phí vận hành** gồm: lương nhân viên (`35.000 ₫/giờ`), điện hầm (`18.000 ₫/giờ/tầng`), giá vốn điện sạc (`2.850 ₫/kWh`), bảo trì thiết bị và phí thanh toán.
  - **Thời gian hoàn vốn** = `Chi phí đầu tư thiết bị / Lãi ròng mỗi tháng`.
- **Xem ở:**
  - Hằng số đơn giá vận hành: `src/main/java/com/parking/economics/FinancialAnalyzer.java`, dòng `17–19`
  - Công thức cộng/trừ: `src/main/java/com/parking/economics/WhatIfRoiSimulator.java`, dòng `306–312`
  - 2 kịch bản lưu lượng (Ngày thường `1.0x`, Cuối tuần `1.45x`): `WhatIfRoiSimulator.java`, dòng `19–20`

---

## 5. Khóa chống trộm & duyệt cổng thủ công hoạt động thế nào?
- **Nói với thầy:**
  - Nếu xe cư dân/VIP đã bật **khóa chống trộm** thì dù vào cổng không mang thẻ, hệ thống vẫn gắn cờ khóa vào phiên gửi để chặn tại cổng ra. Chỉ **Quản trị viên** mới được mở khóa cưỡng bức.
  - Ở chế độ **Duyệt cổng thủ công (1x)**, xe chạy tới barie sẽ **dừng chờ** cho đến khi nhân viên bấm **Cho vào / Từ chối** hoặc **Xác nhận thu & Mở barie**.
- **Xem ở:**
  - Kế thừa khóa từ hợp đồng khi vào cổng: `src/main/java/com/parking/service/ParkingService.java`, dòng `1441–1446`
  - Chặn tại barie ra nếu đang khóa: `src/main/java/com/parking/service/ParkingService.java`, dòng `1903`
  - Duyệt cổng thủ công: `src/main/java/com/parking/web/WebSimulationEngine.java`, dòng `597` (`setManualGateMode`) và dòng `610` (`decidePendingGate`)

---

## 6. Bốn biểu đồ trên Web lấy dữ liệu từ đâu?
- **Nói với thầy:** Toàn bộ biểu đồ vẽ trực tiếp bằng SVG từ dữ liệu thật của hệ thống:
  1. **Dòng tiền 36 tháng:** lấy từ `-Chi phí đầu tư + (số tháng × Lãi ròng)`. Đường đỏ ngang ở mức `0 ₫` là mốc hòa vốn.
  2. **Doanh thu theo nhóm khách:** cộng dồn các phiên gửi xe đã hoàn tất trong CSDL (gồm cả tiền điện sạc).
  3. **Phụ tải trạm sạc (kW):** vẽ 3 đường là *Nhu cầu sạc*, *Thực cấp*, và *Giới hạn trạm điện* để thấy lúc hệ thống tự hạ công suất chống quá tải.
  4. **So sánh 3 thuật toán xếp ô:** chạy cùng 1 tập xe ngẫu nhiên qua 3 chiến lược để so số lượt phục vụ được.
- **Xem ở:**
  - `src/main/resources/web/charts.js`
    - Dòng `23`: làm tròn mốc trục Y (`niceScale`)
    - Dòng `54`: biểu đồ Dòng tiền 36 tháng (`renderCashflow`)
    - Dòng `135`: biểu đồ Doanh thu theo nhóm khách (`renderCustomerRevenue`)
    - Dòng `195`: biểu đồ Phụ tải trạm sạc (`renderEvPowerChart`)

---

## 7. Biểu đồ tải điện (kW) tính và hoạt động ra sao?
- **Nói với thầy:** Mỗi lần đồng hồ mô phỏng chạy qua 1 nhịp (hoặc khi bật/tắt sạc, đổi giới hạn trạm điện, khởi động server), hệ thống cộng tổng công suất các trụ đang có xe sạc:
  - **Nhu cầu sạc (`requestedKw`):** tổng công suất định mức của tất cả trụ đang sạc (xe máy điện `2 kW`, ô tô AC `22 kW`, sạc nhanh DC `60 kW`).
  - **Thực cấp (`allocatedKw`):** công suất sau khi bộ cân tải `EvLoadBalancer` giới hạn để **không vượt quá trạm điện** (`limitKw`). Nếu nhu cầu lớn hơn giới hạn, hệ thống tự hạ dòng sạc và đánh dấu `throttled = true` (điểm màu vàng trên biểu đồ).
  - Biểu đồ giữ lại **24 điểm đo gần nhất** trong bộ nhớ để vẽ 3 đường theo thời gian.
- **Xem ở:**
  - Ghi nhận mẫu tải điện (giữ 24 điểm): `src/main/java/com/parking/service/ParkingService.java`, dòng `460–473` (`recordEvPowerSample`)
  - Ghi mẫu khi khởi động server: `src/main/java/com/parking/web/WebServerApp.java`, dòng `38`
  - Vẽ 3 đường trên biểu đồ: `src/main/resources/web/charts.js`, dòng `195` (`renderEvPowerChart`)

