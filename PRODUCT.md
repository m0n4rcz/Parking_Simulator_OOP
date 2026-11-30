# Product

<!-- impeccable:product-schema 1 -->

## Platform

desktop (Java 17 Swing)

## Users

Nhân viên vận hành bãi đỗ xe (Operator) và giảng viên/hội đồng chấm đồ án OOP (SoICT - HUST) cần thao tác trực tiếp cả hai chế độ: quản lý thủ công từng lượt xe ra/vào và giám sát mô phỏng luồng xe tự động theo thời gian thực.

## Product Purpose

Phần mềm Quản lý và Mô phỏng Bãi đỗ xe Thông minh đa tầng (Smart Parking Simulator) với 60 ô đỗ chia 3 tầng (Tầng 1: 20 ô SMALL cho xe máy; Tầng 2: 25 ô MEDIUM cho ô tô con; Tầng 3: 15 ô LARGE cho xe tải/xe khách). Phần mềm minh họa trọn vẹn 4 trụ cột OOP, kiến trúc 3 tầng tách biệt (UI – Service – Data), các mẫu thiết kế Strategy / Observer / Factory, và lưu trữ bền vững bằng SQLite.

## Positioning

Kết hợp đồng thời vận hành thủ công (Manual check-in/check-out theo ô hoặc biển số) và động cơ mô phỏng tự động dựa trên đồng hồ ảo `SimClock` (tua tốc độ 1x, 2x, 5x), tự động khôi phục trạng thái xe đang đỗ từ SQLite khi khởi động lại ứng dụng mà không bị sai lệch thời gian đỗ hay mất dữ liệu.

## Operating Context

- Vận hành trong môi trường desktop Windows (JVM 17), dùng tiếng Việt có dấu rõ nét, dễ quan sát trực tiếp trên màn hình laptop hoặc máy chiếu khi thuyết trình bảo vệ đồ án.
- Ba tầng tách biệt nghiêm ngặt: tầng `service` không import Swing; UI giao tiếp với `ParkingService` thông qua `ParkingListener` (Observer) và đọc chỉ số từ `Stats`.
- Cả chế độ Thủ công và Tự động đều dùng mốc thời gian từ `SimClock.getCurrentTime()` thay vì `LocalDateTime.now()`.
- Định hướng giao diện đã chốt với người dùng: phong cách **Trung tâm điều hành Sáng (Light Console)** tương phản cao; bố cục **3 Tab theo tầng** bên trái, **Bảng điều khiển & Nhật ký** bên phải, và **Thanh KPI + Đồng hồ ảo** ở trên cùng.

## Capabilities and Constraints

- **Check-in thủ công:** Nhập biển số, chọn loại xe (`MOTORCYCLE`, `CAR`, `TRUCK`), tự động gán ô trống nhỏ nhất vừa kích cỡ (`SpotSize.canFit`).
- **Check-out:** Bấm trực tiếp vào ô đang có xe trên lưới để xem chi tiết phiên gửi xe và làm thủ tục trả xe/thu phí, hoặc check-out nhanh theo ô/biển số.
- **Điều khiển mô phỏng:** Start / Pause, chọn tốc độ 1x / 2x / 5x (`SimulationController`), đổi chiến lược tính phí trực tiếp (`HourlyFee` vs `FlatFee`).
- **Giám sát thời gian thực:** Hiển thị tổng chỗ, chỗ trống, đang đỗ, tỷ lệ lấp đầy (%), tổng doanh thu (VND), số lượt bị từ chối khi bãi đầy, nhật ký sự kiện tự động cuộn kèm mốc thời gian ảo, và lịch sử phiên đã hoàn thành.
- **Lưu trữ SQLite (`parking.db`):** Bảng `spots` (60 ô) và `sessions` (trạng thái active/history).

## Product Principles

1. **Rõ trạng thái trong nháy mắt (Scanability First):** Ô trống, ô có xe, loại phương tiện và cảnh báo hết chỗ phải phân biệt rõ ngay khi nhìn lướt qua lưới 60 ô.
2. **Thao tác vận hành nhanh gọn (Operate Mode):** Check-in, Check-out, Start/Pause, đổi tốc độ và đổi chiến lược phí luôn nằm ngay tầm tay trên bảng điều khiển, hạn chế hộp thoại rườm rà.
3. **Nhất quán thời gian và số liệu:** Mọi sự kiện hiển thị trên dashboard, lưới ô đỗ và nhật ký đều đồng bộ tuyệt đối qua `ParkingListener` và `SimClock`.
4. **Kiên cố trước lỗi nhập liệu:** Báo lỗi rõ ràng bằng tiếng Việt khi biển số trống, xe đã ở trong bãi hoặc thao tác sai trạng thái.
