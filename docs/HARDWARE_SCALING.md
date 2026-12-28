# Quy tắc co giãn thiết bị & Chi phí (Hardware Scaling)

Tài liệu tổng hợp toàn bộ đơn giá mặc định của **11 thiết bị phần cứng** và công thức tự động co giãn số lượng thiết bị khi thay đổi quy mô bãi xe trong `ParkSim`.

Nguồn đối chiếu trong code:
- `src/main/java/com/parking/model/HardwareDeviceType.java`
- `src/main/java/com/parking/model/HardwareConfiguration.java` (`fromPresetScaled`)

---

## 1. Biến đầu vào khi co giãn quy mô

| Ký hiệu | Ý nghĩa | Ràng buộc tối thiểu |
| :--- | :--- | :--- |
| `spots` | Tổng số ô đỗ (`totalSpots`) | `max(10, totalSpots)` |
| `fl` | Số tầng (`floors`) | `max(1, floors)` |
| `entryLanes` | Số làn vào | `>= 1` |
| `exitLanes` | Số làn ra | `>= 1` |
| `lanes` | Tổng số làn (`entryLanes + exitLanes`) | `max(2, entryLanes + exitLanes)` |
| `spotScale` | Hệ số tỉ lệ so với mốc chuẩn 60 ô | `spots / 60.0` |

*(Ghi chú: 60 ô chỉ là mốc chuẩn mặc định để quy đổi tỉ lệ, không phải giới hạn cứng.)*

---

## 2. Danh mục 11 thiết bị & Đơn giá mặc định

| Mã thiết bị | Tên hiển thị | Nhóm | Phạm vi | Đầu tư (CapEx) | Bảo trì / tháng | Công suất (W) |
| :--- | :--- | :--- | :--- | ---: | ---: | ---: |
| `LPR_CAMERA` | Camera AI LPR (Biển số) | Cổng & Làn | Làn | 28.000.000 ₫ | 350.000 ₫ | 25 W |
| `RFID_UHF_READER` | Đầu đọc UHF/eTag tầm xa | Cổng & Làn | Làn | 18.000.000 ₫ | 200.000 ₫ | 15 W |
| `HIGH_SPEED_BARRIER` | Barie tốc độ cao 1.5s | Cổng & Làn | Làn | 24.000.000 ₫ | 300.000 ₫ | 120 W |
| `PAY_ON_FOOT_KIOSK` | Kiosk Pay-on-Foot / VietQR | Cổng & Làn | Bãi | 55.000.000 ₫ | 600.000 ₫ | 180 W |
| `RAMP_ZONE_SENSOR` | Cảm biến Ram dốc + LED tầng | Trong hầm | Tầng | 32.000.000 ₫ | 350.000 ₫ | 60 W |
| `PGS_SPOT_CAMERA` | Camera PGS từng ô (LED) | Trong hầm | Ô | 5.500.000 ₫ | 75.000 ₫ | 12 W |
| `SMART_FLOOR_LOCK` | Khóa gập mặt đất (VIP/Đặt) | Trong hầm | Ô | 6.500.000 ₫ | 90.000 ₫ | 8 W |
| `ECO_LIGHTING_CONTROLLER` | Đèn & Thông gió ECO tự động | Trong hầm | Tầng | 26.000.000 ₫ | 250.000 ₫ | 10 W |
| `EV_CHARGER_MOTO` | Điểm sạc xe máy điện (2kW) | Hạ tầng EV | Ô | 3.500.000 ₫ | 50.000 ₫ | 2.000 W |
| `EV_CHARGER_AC` | Trụ sạc ô tô điện (11–22kW) | Hạ tầng EV | Ô | 22.000.000 ₫ | 320.000 ₫ | 22.000 W |
| `EV_CHARGER_DC_FAST` | Trụ sạc nhanh ô tô điện (60kW) | Hạ tầng EV | Ô | 95.000.000 ₫ | 1.100.000 ₫ | 60.000 W |

*(Người dùng có thể ghi đè đơn giá đầu tư và bảo trì riêng qua `customUnitCapex` / `customMonthlyMaint` trên tab Thiết bị & Chi phí.)*

---

## 3. Công thức tự động tính số lượng thiết bị cho 4 gói cấu hình

| Thiết bị | Tiết kiệm (`GATE_ONLY`) | Tiêu chuẩn (`ZONE_COUNTER`) | Tối ưu theo khu (`HYBRID_SMART`) | Giám sát 100% (`FULL_PGS`) |
| :--- | :--- | :--- | :--- | :--- |
| `LPR_CAMERA` | `max(1, entryLanes)` | `max(2, ceil(lanes × 0.6))` | `lanes` | `lanes` |
| `RFID_UHF_READER` | `max(1, entryLanes / 2)` | `max(1, entryLanes)` | `max(1, entryLanes)` | `lanes` |
| `HIGH_SPEED_BARRIER` | `0` | `max(2, lanes / 2)` | `lanes` | `lanes` |
| `PAY_ON_FOOT_KIOSK` | `0` | `max(1, ceil(spots / 90))` | `max(1, ceil(spots / 50))` | `max(2, ceil(spots / 45))` |
| `RAMP_ZONE_SENSOR` | `0` | `fl` | `fl` | `fl` |
| `PGS_SPOT_CAMERA` | `0` | `0` | `max(5, round(spots / 3))` | `spots` |
| `SMART_FLOOR_LOCK` | `0` | `max(2, round(4 × spotScale))` | `max(4, round(9 × spotScale))` | `max(6, round(12 × spotScale))` |
| `ECO_LIGHTING_CONTROLLER` | `0` | `fl >= 2 ? 1 : 0` | `max(1, fl / 2)` | `fl` |
| `EV_CHARGER_MOTO` | `max(1, round(1 × spotScale))` | `max(1, round(2 × spotScale))` | `max(2, round(4 × spotScale))` | `max(2, round(4 × spotScale))` |
| `EV_CHARGER_AC` | `max(1, round(1 × spotScale))` | `max(1, round(3 × spotScale))` | `max(2, round(5 × spotScale))` | `max(3, round(6 × spotScale))` |
| `EV_CHARGER_DC_FAST` | `0` | `0` | `0` | `max(2, round(4 × spotScale))` |

*Lưu ý: Phép chia số nguyên trong Java (`entryLanes / 2`, `lanes / 2`, `fl / 2`) tự động làm tròn xuống.*

---

## 4. Ví dụ quy đổi thực tế theo 3 quy mô bãi

### Gói Tối ưu theo khu (`HYBRID_SMART`)

| Thiết bị | 60 ô · 3 tầng · 2 vào/2 ra | 120 ô · 4 tầng · 2 vào/2 ra | 240 ô · 5 tầng · 4 vào/4 ra |
| :--- | :---: | :---: | :---: |
| `LPR_CAMERA` | 4 | 4 | 8 |
| `RFID_UHF_READER` | 2 | 2 | 4 |
| `HIGH_SPEED_BARRIER` | 4 | 4 | 8 |
| `PAY_ON_FOOT_KIOSK` | 2 | 3 | 5 |
| `RAMP_ZONE_SENSOR` | 3 | 4 | 5 |
| `PGS_SPOT_CAMERA` | 20 | 40 | 80 |
| `SMART_FLOOR_LOCK` | 9 | 18 | 36 |
| `ECO_LIGHTING_CONTROLLER` | 1 | 2 | 2 |
| `EV_CHARGER_MOTO` | 4 | 8 | 16 |
| `EV_CHARGER_AC` | 5 | 10 | 20 |
| `EV_CHARGER_DC_FAST` | 0 | 0 | 0 |

---

## 5. Quy tắc bố trí ô đỗ khi đổi quy mô (`ParkingService.resizeGarageLayout`)

- **Mốc cổ điển (`60 ô · 3 tầng`):**
  - Tầng 1: 55% xe máy thường, 15% xe máy điện, 15% đặt trước, phần còn lại ô tô thường.
  - Tầng 2: Ô tô dùng chung (`MIXED_QUOTA`), VIP (tối đa 5 ô), trụ sạc ô tô EV (20%).
  - Tầng 3: 60% xe lớn (`LARGE`), 40% riêng cư dân (`RESIDENT_ONLY`).
- **Quy mô động (`floors >= 2`, khác 60×3):**
  - **Tầng 1:** Giữ tối thiểu ô xe lớn (`min(3, max(2, round(totalSpots × 5%)))`), phần còn lại ưu tiên xe máy thường (~65%) + xe máy điện (~20%) + đặt trước (~15%).
  - **Tầng 2 (và tầng 5–6):** Dùng chung cư dân/vãng lai (`MIXED_QUOTA`), VIP ở tầng 2, trụ sạc ô tô EV (~20%).
  - **Tầng 3:** Khu cư dân riêng (`RESIDENT_ONLY` ~40%) + dùng chung (~60%).
  - **Tầng 4 (khi `floors >= 4`):** Bổ sung thêm khu xe máy (~65% thường + ~15% điện) để giữ tỉ lệ xe máy sát thực tế Việt Nam.
