# Phân tích & Đánh giá Tính Thực tế — Project ParkTwin

> Tài liệu này tổng hợp các bất cập, mâu thuẫn nội bộ và điểm chưa hợp lý về mặt thực tế (vận hành, tài chính, mô phỏng, định vị sản phẩm và kiến trúc) được phát hiện khi rà soát mã nguồn **ParkTwin** (`Parking_Simulator_OOP`).

## Tóm tắt điều hành

ParkTwin có nền tảng kỹ thuật và kiến trúc OOP tốt (Strategy, Decorator, Observer, Repository, Factory, Builder; SQLite WAL; nhận diện biển số thuần Java; mô phỏng Digital Twin 2D). Tuy nhiên, khi đặt dự án vào bối cảnh **triển khai và bán giải pháp bãi đỗ xe thực tế**, vẫn còn 4 nhóm vấn đề lớn cần xử lý:

1. **Khái niệm "4 gói phần cứng cố định" bị gắn cứng với quy mô 60 ô / 3 tầng** — dẫn đến lỗi ép ngược quy mô và chênh lệch lớn giữa giá gói với bảng BOM thực tế.
2. **Mô hình tài chính & ROI còn nhiều giả định lạc quan / thiếu chi phí thực** — có thể sinh lãi ngay cả khi không đầu tư thiết bị (`CAPEX = 0 ₫`), cộng tiền phạt vi phạm vào doanh thu thường xuyên và bỏ sót chi phí xây lắp/trạm biến áp/khấu hao.
3. **Sự tách rời giữa mô phỏng 2D và số liệu tài chính**, đi kèm nhiều vết hardcode `60 ô / 3 tầng / 4 làn` sót lại sau khi thêm chức năng đổi quy mô động.
4. **Một số quy tắc nghiệp vụ bãi xe chưa sát thực tế vận hành** (xe tải lên tầng 3, ghép lẻ xe máy cạnh ô tô, định giá linh hoạt chốt lúc ra cổng, chặn cứng cư dân quên thẻ, dùng chung đơn giá trụ sạc ô tô cho xe máy điện, trộn lẫn công cụ Pre-sales với phần mềm vận hành live).

---

## 1. Phân tích vấn đề "4 gói phần cứng cố định 60 ô" (ví dụ: khách muốn 100 ô)

### 1.1. Nhận định thực tế

Nhận định rằng **"4 gói cố định gắn với quy mô 60 ô sẽ bị sai khi khách chọn quy mô khác (như 100 ô)"** là **hoàn toàn chính xác**. Rà soát mã nguồn cho thấy khái niệm này đang gây ra 3 vấn đề cụ thể:

1. **Bug ép ngược quy mô về 60 ô ngay trên giao diện Web:**
   - Trong [app.js](../src/main/resources/web/app.js#L934-L940), hàm `applyPlanPreset(tier)` (được gọi khi chọn gói ở sidebar hoặc bấm *"Chọn gói này"* trong modal So sánh) đang **hardcode cứng**:
     `totalSpots: 60, floorCount: 3, entryLanes: 2, exitLanes: 2`.
   - Hệ quả: Người dùng cấu hình bãi **100 ô**, mở bảng so sánh 100 ô, rồi bấm chọn gói xong thì toàn bộ bãi bị **ép co ngược về 60 ô / 3 tầng**.
2. **Enum `SensingTier` bị đóng khung cho 60 ô và lệch giá trị gần 2,7 lần so với BOM:**
   - Trong [SensingTier.java](../src/main/java/com/parking/model/SensingTier.java#L6-L10), tên gói và chi phí đầu tư gắn chết với bãi 3 tầng / 60 ô:
     - `GATE_ONLY`: `120.000.000 ₫`
     - `ZONE_COUNTER`: `220.000.000 ₫`
     - `HYBRID_SMART` (`"Gói Đề xuất: Hybrid 3 tầng"`): `340.000.000 ₫`
     - `FULL_PGS` (`"Gói 3: Full Camera PGS 60 ô"`): `580.000.000 ₫`
   - Trong khi đó, tổng đơn giá thực của danh sách thiết bị `FULL_PGS` trong [HardwareConfiguration.java](../src/main/java/com/parking/model/HardwareConfiguration.java#L81-L92) là **1.572.000.000 ₫** (chênh lệch ~2,7 lần so với `580 triệu` khai báo trong enum).
     *(Chi tiết: `4×28 + 4×18 + 4×24 + 2×55 + 3×32 + 60×5,5 + 12×6,5 + 3×26 + 10×22 + 4×95 = 1.572 tr`.)*
3. **Không tự đồng bộ số lượng thiết bị khi thay đổi quy mô:**
   - Trên tab *Thiết bị & Chi phí* ([app.js](../src/main/resources/web/app.js#L1699-L1706)), 4 nút preset có gọi `fromPresetScaled(...)`, nhưng nếu người dùng chọn gói **trước** rồi mới đổi số ô từ `60 → 100` trong mục *Tùy chỉnh quy mô*, số lượng thiết bị **không tự tính lại** — bãi 100 ô vẫn mang cấu hình BOM của 60 ô.
   - Tương tự, [ParkingService.java](../src/main/java/com/parking/service/ParkingService.java#L543-L554) (`setSensingTier`) vẫn gọi `HardwareConfiguration.fromPreset(sensingTier)` bản cứng 60 ô.

### 1.2. Có nên bỏ hoàn toàn chức năng chọn gói không?

- **Nên bỏ "4 gói đóng hộp" theo góc độ nghiệp vụ B2B:** Ngoài thực tế, không nhà cung cấp nào bán 4 gói cố định giá `120tr / 220tr / 340tr / 580tr` cho mọi công trình. Đặc biệt **không nên đặt dropdown "Gói thiết bị" ở sidebar chính** như một công tắc bật/tắt tùy tiện. Cấu hình phần cứng phải bắt nguồn từ số làn cổng, số tầng, số ô và loại hình bãi xe.
- **Không nên bắt người dùng tự nhập tay toàn bộ 10 thiết bị từ số `0`:** Chủ đầu tư hoặc người demo không chuyên kỹ thuật sẽ khó biết một bãi 100 ô / 4 làn cần bao nhiêu camera LPR, cảm biến ram dốc hay máy thanh toán trước.

### 1.3. Quy trình thay thế thực tế hơn (3 bước)

1. **Bước 1 — Khai báo quy mô & mô hình bãi:** Loại hình công trình (Chung cư / TTTM / Văn phòng / Bãi công cộng), tổng số ô, số tầng, số làn vào/ra, tỷ lệ xe điện.
2. **Bước 2 — Gợi ý cấu hình động theo mức tự động hóa (Blueprint / Template):** Cung cấp 4 mức gợi ý chỉ chứa **công thức tỷ lệ** (không gắn giá cứng hay số ô cứng):
   - *Tiết kiệm (Chỉ kiểm soát cổng)*
   - *Tiêu chuẩn (Đếm xe theo tầng)*
   - *Tối ưu theo khu vực (Kết hợp)*
   - *Giám sát 100% từng ô*
   *(Ví dụ: `LPR = số làn`, `Cảm biến ram = số tầng`, `Camera PGS = % số ô` — tự động cập nhật khi đổi từ 60 ô lên 100 ô.)*
3. **Bước 3 — Tùy chỉnh tự do (BOM Editor):** Cho phép thêm/bớt số lượng từng thiết bị và điều chỉnh đơn giá theo báo giá thực tế.

---

## 2. Các bất cập & điểm chưa hợp lý về tính thực tế

### Nhóm A: Mô hình Kinh tế & Bài toán Hoàn vốn (ROI / P&L)

1. **Lỗ hổng "Đầu tư 0 đồng vẫn sinh lãi lớn":**
   - Trong [HardwareConfiguration.java](../src/main/java/com/parking/model/HardwareConfiguration.java#L298-L340), dù người dùng chỉnh toàn bộ 10 thiết bị về số lượng `0` (`CAPEX = 0 ₫`), hệ thống vẫn gán:
     - `entrySec = 14,0s`, `turnoverBoost = 0,88`, `violationDetect = 0,30`, `leakage = 0,065`.
   - Kết quả: Mô phỏng vẫn sinh doanh thu hàng trăm triệu/tháng với ROI vô cực. Ngoài thực tế, không có cổng/barie/thiết bị kiểm soát vé tối thiểu thì bãi không thể vận hành bình thường hay giữ mức thất thoát chỉ 6,5%.

2. **Bỏ sót các khoản chi phí đầu tư và vận hành trọng yếu:**
   - [WhatIfRoiSimulator.java](../src/main/java/com/parking/economics/WhatIfRoiSimulator.java#L531-L547) chỉ cộng giá mua phần cứng thiết bị, bỏ qua:
     - Chi phí thi công, kéo cáp điện/mạng, đảo phân làn, phần mềm/server quản lý.
     - **Nâng cấp trạm biến áp & hạ tầng PCCC cho xe điện:** Lắp 4–10 trụ sạc nhanh DC 60kW (240–600 kW) ngoài thực tế đòi hỏi nâng cấp trạm biến áp (hàng trăm triệu đến hàng tỷ đồng) và hệ thống phòng cháy chữa cháy chuyên dụng.
     - Khấu hao thiết bị (thường 5–7 năm trong môi trường hầm ẩm/ngoài trời), thuế VAT/TNDN và chi phí thuê mặt bằng.

3. **Cộng tiền phạt đỗ sai vào doanh thu thương mại định kỳ:**
   - Trong [WhatIfRoiSimulator.java](../src/main/java/com/parking/economics/WhatIfRoiSimulator.java#L511-L515), mỗi ca vi phạm bị camera phát hiện sẽ cộng thẳng `+100.000 ₫` vào doanh thu mỗi ngày rồi nhân `30` ngày.
   - Thực tế tại Việt Nam, ban quản lý bãi xe rất khó thu đều đặn khoản phạt này như một dòng doanh thu ổn định; vai trò đúng của camera/khóa sàn là **răn đe, giảm vi phạm và bảo vệ doanh thu hợp pháp**.

4. **Chi phí điện hầm và nhân sự chưa phản ánh đúng quy mô bãi:**
   - Điện hầm tính cố định `18.000 ₫/tầng/giờ` ([FinancialAnalyzer.java](../src/main/java/com/parking/economics/FinancialAnalyzer.java#L18)), không phân biệt tầng có **15 ô** hay **200 ô**.
   - Định biên nhân sự ([HardwareConfiguration.java](../src/main/java/com/parking/model/HardwareConfiguration.java#L310-L316)): bãi **1.000 ô / 8 làn** vẫn chỉ tính **1 người/ca** nếu phủ đủ LPR. Thực tế bãi lớn cần thêm nhân sự trực phòng điều khiển, tuần tra hầm, xử lý sự cố/mất vé và phân luồng giờ cao điểm.
   - Đơn giá nhân công `35.000 ₫/giờ` chưa gồm phụ cấp ca đêm (+30%), lễ/Tết (×3), bảo hiểm xã hội (~21,5% phần doanh nghiệp) và quản lý ca.

5. **Mâu thuẫn tham số doanh thu vé tháng & sạc xe điện (EV):**
   - Dù đặt `residentQuotaPct = 0%` (bãi công cộng không có cư dân), [ParkingApiServer.java](../src/main/java/com/parking/web/ParkingApiServer.java#L1620-L1623) và [WhatIfRoiSimulator.java](../src/main/java/com/parking/economics/WhatIfRoiSimulator.java#L532) vẫn cộng doanh thu vé tháng (`subMonthly`, mặc định ~25 triệu × hệ số quy mô ô) vào P&L.
   - `WhatIfRoiSimulator` tính tiền sạc EV theo một mức cố định `4.500 ₫/kWh`, khác với biểu giá 3 khung giờ (`3.200 / 4.500 / 5.500 ₫/kWh`) trong [BillingCalculator.java](../src/main/java/com/parking/service/BillingCalculator.java#L191-L195), đồng thời **không áp dụng giới hạn công suất trạm biến áp (`evSubstationLimitKw`)** khi tính ROI.

---

### Nhóm B: Sự tách rời giữa Mô phỏng 2D và Tài chính + Vết tích hardcode 60 ô / 3 tầng

1. **"Mô phỏng trên sơ đồ" không sử dụng kết quả chạy thực trên sơ đồ để tính tài chính:**
   - Trong [ParkingApiServer.java](../src/main/java/com/parking/web/ParkingApiServer.java#L305-L330), khi kết thúc chế độ *"Mô phỏng trên sơ đồ"*, hàm `completePendingVisualRun()` chỉ lưu `liveStats` làm metadata phụ, còn **toàn bộ chỉ số doanh thu, chi phí, bỏ hàng, điện sạc và hoàn vốn** vẫn gọi lại đúng hàm toán học `roiSimulator.runDetailedSimulation(cfg, params)` (dùng seed cố định).
   - Hệ quả: Để mô phỏng chạy đủ 12 giờ hay bấm *"Hoàn tất & tính kết quả ngay"* ở giây đầu tiên đều cho ra **cùng một bảng kết quả tài chính giống hệt** chế độ *Mô phỏng nhanh*. Điều này dễ gây hiểu nhầm về tính nhân quả của Digital Twin.

2. **Nhiều vị trí vẫn hardcode 3 tầng / 60 ô / 4 làn dù đã hỗ trợ `resizeGarageLayout`:**
   - [ParkingService.java](../src/main/java/com/parking/service/ParkingService.java#L973-L975): `getActiveFloorsCount()` trả về `floor3EcoMode ? 2 : 3` — sai khi bãi có 1, 2, 4, 5 hoặc 6 tầng.
   - [ParkingService.java](../src/main/java/com/parking/service/ParkingService.java#L2163-L2175): Chế độ tiết kiệm điện ECO chỉ đóng cứng **tầng 3** (bãi 2 tầng bật ECO không có tác dụng; bãi 5 tầng lại đóng tầng 3 ở giữa thay vì tầng trên cùng).
   - [ParkingService.java](../src/main/java/com/parking/service/ParkingService.java#L499-L509): Các hàm `isDefaultVipSpot`, `isDefaultReservedSpot`, `isDefaultResidentOnlySpot` kiểm tra mã ô cứng `"F2-16".."F2-20"`, `"F1-17".."F1-20"`, `"F3-11".."F3-15"` — mất tác dụng khi quy mô đổi sang bố cục mã ô khác.
   - [app.js](../src/main/resources/web/app.js#L486-L490): Hàm `renderPlanCapBar()` ở chân sơ đồ vẫn chia cứng `LPR / 4`, `RFID / 2`, `HIGH_SPEED_BARRIER / 4`, `RAMP >= 3` — hiển thị sai tốc độ cổng/trạng thái đếm tầng khi đổi số làn hoặc số tầng.
   - [HardwareConfiguratorPanel.java](../src/main/java/com/parking/ui/HardwareConfiguratorPanel.java#L401-L411) (giao diện Swing): Thay đổi quy mô ô/tầng không gọi resize sơ đồ 2D.

---

### Nhóm C: Nghiệp vụ Vận hành Bãi đỗ xe Thực tế

1. **Xe tải / cỡ lớn (`LARGE`) bị xếp lên Tầng 3:**
   - Trong [ParkingService.java](../src/main/java/com/parking/service/ParkingService.java#L703-L713), chỉ tầng 3 mới được sinh ô `LARGE` (nếu bãi 2 tầng thì không có ô `LARGE` nào).
   - Thực tế do giới hạn chiều cao thông thủy tầng hầm (thường 2,1–2,2m), tải trọng sàn và góc cua ram dốc, xe tải/xe van cỡ lớn **bắt buộc bố trí ở tầng trệt / tầng 1 hoặc khu vực ngoài trời**.

2. **Ghép lẻ 3 xe máy vào 1 ô ô tô (`Multi-Slot`) xen kẽ ngay trong khu ô tô:**
   - Dù hợp lý về mặt thuật toán tối ưu, thực tế vận hành tồn tại rủi ro cao: ô tô lùi chuồng cạnh xe máy dễ va quệt, xe máy đỗ chung ô dễ chặn lối ra của nhau, và **hệ thống camera PGS + đèn LED xanh/đỏ** khó hiển thị rõ trạng thái "hết chỗ ô tô nhưng còn chỗ cho xe máy". Thực tế thường chỉ chuyển đổi theo **cả dãy/cụm ô riêng biệt** có cọc mềm phân luồng theo khung giờ.

3. **Định giá linh hoạt (`DynamicOccupancyFeeDecorator`) chốt hệ số tại lúc xe RA:**
   - Trong [DynamicOccupancyFeeDecorator.java](../src/main/java/com/parking/service/DynamicOccupancyFeeDecorator.java#L28-L43) và [ParkingService.java](../src/main/java/com/parking/service/ParkingService.java#L1799-L1808), hệ số `×1,2` / `×1,5` được tính theo độ đông bãi **tại thời điểm check-out** rồi nhân lên toàn bộ chi phí của cả phiên gửi.
   - Thực tế điều này dễ gây tranh chấp với khách (vào lúc bãi vắng ×1,0 nhưng ra lúc đông lại bị nhân ×1,5 cả phiên) và làm mất ý nghĩa điều tiết giờ cao điểm. Cần **chốt hệ số lúc check-in** hoặc tính theo **khung giờ công bố trước**.

4. **Quy trình Cư dân / Anti-Passback / 2FA quá cứng nhắc:**
   - **Quên thẻ bị chặn cứng tại cổng:** [ParkingService.java](../src/main/java/com/parking/service/ParkingService.java#L1174-L1182) từ chối luôn xe cư dân thiếu thẻ thay vì cho phép chuyển sang lấy vé vãng lai tạm thời — dễ gây ùn tắc toàn bộ hàng xe phía sau.
   - **Chặn hộ gia đình có 2 xe cùng cỡ:** [ParkingService.java](../src/main/java/com/parking/service/ParkingService.java#L1679-L1688) coi 2 xe cùng cỡ của cùng căn hộ ở trong bãi đồng thời là vi phạm Anti-Passback, ngay cả khi hộ đó **mua 2 suất vé tháng hợp lệ**. Anti-Passback thực tế chỉ nên kiểm tra theo **mã thẻ / suất hợp đồng**.

5. **Logic Sạc Xe điện (EV) còn nhiều giả định đơn giản hóa:**
   - **Dùng chung đơn giá trụ sạc ô tô 22 triệu cho xe máy điện:** [HardwareDeviceType.java](../src/main/java/com/parking/model/HardwareDeviceType.java#L80-L88) và [HardwareConfiguration.java](../src/main/java/com/parking/model/HardwareConfiguration.java#L79) gộp chung 4 điểm sạc xe máy điện tầng 1 và 5 trụ sạc ô tô điện tầng 2 vào cùng loại `EV_CHARGER_AC` (22 triệu/trụ, 22kW). Thực tế ổ/trụ sạc xe máy điện chỉ khoảng 1,5–2 kW với chi phí 2–5 triệu/điểm.
   - **Kích hoạt sạc ngay khi qua barie cổng vào:** Ở `checkInDetailed`, phiên xe điện đã chuyển sang `CHARGING_EV` và gán pin ngẫu nhiên `25–65%` trước khi xe thực sự tới ô và cắm súng sạc.
   - **Pin và đường cong sạc cố định:** Mọi ô tô điện đều hardcode dung lượng pin `60 kWh` ([ParkingService.java](../src/main/java/com/parking/service/ParkingService.java#L1041)) và nạp tuyến tính đến 100% (thực tế công suất giảm mạnh khi pin vượt 80%).
   - **Thu `Idle Fee` của cư dân tại barie cổng ra:** [BillingCalculator.java](../src/main/java/com/parking/service/BillingCalculator.java#L142-L159) ghi sổ tiền điện EV cuối tháng cho cư dân nhưng vẫn thu `Idle Fee` ngay tại cổng ra — phá vỡ luồng qua cổng không dừng (eTag).

6. **Nghịch lý thông tin khi không lắp Camera PGS từng ô:**
   - Khi tắt camera PGS (ví dụ cấu hình tối giản chỉ kiểm soát cổng), hệ thống đúng là không tự phạt đỗ sai. Tuy nhiên, phần mềm vẫn biết chính xác xe biển số nào đang nằm ở ô cụ thể nào để hiển thị lên bản đồ và còn tự xóa `Reservation` trên ô đó ([ParkingService.java](../src/main/java/com/parking/service/ParkingService.java#L1350-L1352)). Thực tế, nếu không có cảm biến/camera từng ô thì hệ thống chỉ biết xe đang ở trong bãi (hoặc ở tầng nào nếu có cảm biến ram dốc).

---

### Nhóm D: Định vị Sản phẩm, Bảo mật & Kiến trúc

1. **Trộn lẫn 2 sản phẩm có nhóm người dùng khác nhau:**
   - Ứng dụng ghép chung **Phần mềm vận hành bãi xe trực tiếp** (dành cho nhân viên trực cổng/bảo vệ) với **Công cụ thiết kế & tư vấn đầu tư B2B** (dành cho bộ phận pre-sales/chủ đầu tư).
   - Xung đột trực tiếp: Khi đổi quy mô ở tab *Thiết bị & Chi phí*, hàm `resizeGarageLayout` trong [ParkingService.java](../src/main/java/com/parking/service/ParkingService.java#L589-L601) **xóa sạch toàn bộ phiên xe đang gửi và đơn đặt chỗ hiện tại** trong SQLite. Thực tế cần tách thành 2 chế độ hoặc 2 phân hệ riêng (*Thiết kế & Dự toán* vs *Vận hành trực tiếp*).

2. **Phân quyền (RBAC) mang tính hình thức:**
   - Trên [index.html](../src/main/resources/web/index.html#L72-L78), người dùng có thể tự chuyển dropdown *Vai trò* sang `Quản trị viên` mà không cần mật khẩu/PIN để mở cưỡng bức `Vehicle Lock`. (Hợp lý khi demo đồ án, nhưng cần nêu rõ đây là mô phỏng nếu đưa ra phản biện thực tế.)

3. **Đặt chỗ trước (`Pre-Booking`) chưa có khung giờ hẹn:**
   - Hiện chỉ hỗ trợ giữ chỗ ngay lập tức trong `X` phút với tiền cọc cứng `20.000 ₫`, chưa hỗ trợ đặt theo khung giờ tương lai hay chính sách hoàn/hủy cọc trước giờ hẹn.

4. **Chênh lệch tính năng giữa bản Swing và bản Web:**
   - Giao diện Web đã được bổ sung nhiều nâng cấp (đổi quy mô động, nhận diện biển số OCR, benchmark thuật toán, cân bằng tải sạc EV, định giá linh hoạt), trong khi bản Swing (`HardwareConfiguratorPanel`, `AnalyticsAndRoiPanel`) vẫn còn nhiều giả định cũ của bãi 60 ô.

---

## 3. Tổng hợp ưu tiên & Lộ trình khuyến nghị

| Ưu tiên | Hạng mục | Khuyến nghị xử lý cụ thể |
| :--- | :--- | :--- |
| **Cao (Làm ngay)** | **Bỏ 4 gói cứng 60 ô** | Bỏ dropdown chọn gói ở sidebar và bỏ số liệu CAPEX cứng trong `SensingTier`; chuyển sang **"Gợi ý cấu hình động theo quy mô"** (tự tính lại khi đổi số ô/tầng/làn) và sửa lỗi hardcode `60 ô` trong `applyPlanPreset`. |
| **Cao (Làm ngay)** | **Xóa vết hardcode 3 tầng / 60 ô** | Sửa `getActiveFloorsCount()`, `toggleFloor3EcoMode()` (đóng tầng trên cùng thay vì cứng tầng 3), `isDefaultVipSpot / Reserved / ResidentOnly`, `renderPlanCapBar()` trong `app.js`, và chuyển ô `LARGE` xuống **Tầng 1**. |
| **Cao (Làm ngay)** | **Hiệu chỉnh mô hình ROI** | Chặn kịch bản `CAPEX = 0` vẫn vận hành bình thường; chỉ cộng `subMonthly` khi `residentQuotaPct > 0`; tính điện hầm theo **số ô/diện tích**; tách hoặc bỏ mục "lãi từ tiền phạt đỗ sai"; ghi chú rõ phạm vi CAPEX (chỉ thiết bị, chưa gồm xây lắp/trạm biến áp/PCCC/thuế). |
| **Trung bình** | **Sửa các quy tắc nghiệp vụ dễ bị phản biện** | Chốt hệ số `DynamicOccupancyFeeDecorator` **tại thời điểm check-in**; tách riêng thiết bị `EV_CHARGER_MOTO` (giá thấp) với `EV_CHARGER_AC` ô tô; kiểm tra Anti-Passback theo **mã thẻ/suất hợp đồng**; ghi sổ cả `Idle Fee` cho cư dân. |
| **Trung bình** | **Làm rõ ranh giới Mô phỏng 2D vs ROI** | Hoặc đổi nhãn rõ ràng cho *"Mô phỏng trên sơ đồ"* (minh họa trực quan 1 ngày + dự toán 12 ngày tính kèm), hoặc nối trực tiếp số liệu chạy từ `WebSimulationEngine` sang P&L. Tách rõ 2 chế độ *Thiết kế & Dự toán* và *Vận hành trực tiếp* (kèm cảnh báo xác nhận trước khi resize làm mất phiên đang đỗ). |
