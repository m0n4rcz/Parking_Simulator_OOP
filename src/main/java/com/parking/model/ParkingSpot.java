package com.parking.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Biểu diễn một ô đỗ xe thông minh trong bãi phức hợp 3 tầng.
 * Hỗ trợ:
 * - State Machine đầy đủ (AVAILABLE, RESERVED, OCCUPIED, MAINTENANCE, VIOLATION, ECO_SHUTDOWN)
 * - Phân khu chức năng (STANDARD, EV_CHARGING, RESERVED_BAY, MIXED_QUOTA, VIP_DEDICATED, RESIDENT_ONLY)
 * - Khóa gập mặt đất (Smart Floor Lock) cho ô VIP/Đặt trước và trụ sạc RFID cho ô EV
 * - Đa sức chứa động (Dynamic Multi-Slot): 1 ô MEDIUM thường có thể chứa tối đa 3 xe máy
 */
public class ParkingSpot {
    public static final int MULTI_SLOT_MOTO_LIMIT = 3;

    private final String spotId;
    private final int floor;
    private final SpotSize size;
    private SpotZoneType zoneType;
    private SpotStatus status;
    private boolean hasFloorLock;
    private boolean hasEvCharger;
    private boolean evFastDcCharger;
    private boolean hasPgsCamera;
    private boolean floorLockRaised;
    private boolean evChargerActive;
    private String dedicatedPlate;
    private String reservedForPlate;
    private String violationNote;
    private final List<Vehicle> parkedVehicles = new ArrayList<>();

    public ParkingSpot(String spotId, int floor, SpotSize size) {
        this(spotId, floor, size, SpotZoneType.STANDARD, false, false, null, floor == 1, false);
    }

    public ParkingSpot(String spotId,
                       int floor,
                       SpotSize size,
                       SpotZoneType zoneType,
                       boolean hasFloorLock,
                       boolean hasEvCharger,
                       String dedicatedPlate) {
        this(spotId, floor, size, zoneType, hasFloorLock, hasEvCharger, dedicatedPlate, floor == 1, false);
    }

    public ParkingSpot(String spotId,
                       int floor,
                       SpotSize size,
                       SpotZoneType zoneType,
                       boolean hasFloorLock,
                       boolean hasEvCharger,
                       String dedicatedPlate,
                       boolean hasPgsCamera,
                       boolean evFastDcCharger) {
        if (spotId == null || spotId.trim().isEmpty()) {
            throw new IllegalArgumentException("Mã ô đỗ không được để trống!");
        }
        if (floor < 1) {
            throw new IllegalArgumentException("Số tầng phải lớn hơn hoặc bằng 1!");
        }
        if (size == null) {
            throw new IllegalArgumentException("Kích thước ô đỗ không được null!");
        }
        this.spotId = spotId.trim().toUpperCase();
        this.floor = floor;
        this.size = size;
        this.zoneType = zoneType != null ? zoneType : SpotZoneType.STANDARD;
        this.hasFloorLock = hasFloorLock;
        this.hasEvCharger = hasEvCharger;
        this.evFastDcCharger = hasEvCharger && evFastDcCharger;
        this.hasPgsCamera = hasPgsCamera;
        this.dedicatedPlate = (dedicatedPlate != null && !dedicatedPlate.isBlank())
                ? Vehicle.normalizeDisplayPlate(dedicatedPlate)
                : null;
        this.status = SpotStatus.AVAILABLE;
        this.floorLockRaised = hasFloorLock;
        this.evChargerActive = false;
    }

    public String getSpotId() {
        return spotId;
    }

    public int getFloor() {
        return floor;
    }

    public SpotSize getSize() {
        return size;
    }

    public SpotZoneType getZoneType() {
        return zoneType;
    }

    public void setZoneType(SpotZoneType zoneType) {
        if (zoneType != null) {
            this.zoneType = zoneType;
        }
    }

    public SpotStatus getStatus() {
        return status;
    }

    public boolean hasFloorLock() {
        return hasFloorLock;
    }

    public void setHasFloorLock(boolean hasFloorLock) {
        this.hasFloorLock = hasFloorLock;
        this.floorLockRaised = hasFloorLock && !isOccupied();
    }

    public boolean hasEvCharger() {
        return hasEvCharger;
    }

    public void setHasEvCharger(boolean hasEvCharger) {
        this.hasEvCharger = hasEvCharger;
        if (!hasEvCharger) {
            this.evChargerActive = false;
            this.evFastDcCharger = false;
        }
    }

    public boolean isEvFastDcCharger() {
        return hasEvCharger && evFastDcCharger;
    }

    public void setEvFastDcCharger(boolean evFastDcCharger) {
        this.evFastDcCharger = this.hasEvCharger && evFastDcCharger;
    }

    public boolean hasPgsCamera() {
        return hasPgsCamera;
    }

    public void setHasPgsCamera(boolean hasPgsCamera) {
        this.hasPgsCamera = hasPgsCamera;
    }

    public boolean isFloorLockRaised() {
        return floorLockRaised;
    }

    public void setFloorLockRaised(boolean raised) {
        if (hasFloorLock) {
            this.floorLockRaised = raised;
        }
    }

    public boolean isEvChargerActive() {
        return evChargerActive;
    }

    public void setEvChargerActive(boolean evChargerActive) {
        this.evChargerActive = hasEvCharger && evChargerActive;
    }

    public String getDedicatedPlate() {
        return dedicatedPlate;
    }

    public void setDedicatedPlate(String dedicatedPlate) {
        this.dedicatedPlate = (dedicatedPlate != null && !dedicatedPlate.isBlank())
                ? Vehicle.normalizeDisplayPlate(dedicatedPlate)
                : null;
    }

    public String getReservedForPlate() {
        return reservedForPlate;
    }

    public String getViolationNote() {
        return violationNote;
    }

    public boolean isOccupied() {
        return !parkedVehicles.isEmpty();
    }

    public Vehicle getCurrentVehicle() {
        return parkedVehicles.isEmpty() ? null : parkedVehicles.get(0);
    }

    public List<Vehicle> getParkedVehicles() {
        return Collections.unmodifiableList(parkedVehicles);
    }

    public int getParkedCount() {
        return parkedVehicles.size();
    }

    /**
     * Sức chứa tối đa theo chế độ multi-slot (1 ô MEDIUM thường/hỗn hợp chứa tối đa 3 xe máy).
     */
    public boolean supportsMultiSlotMotorcycles() {
        return size == SpotSize.MEDIUM
                && !hasEvCharger
                && !hasFloorLock
                && zoneType != SpotZoneType.VIP_DEDICATED
                && zoneType != SpotZoneType.RESERVED_BAY;
    }

    public boolean canAcceptAdditionalMotorcycle() {
        if (!supportsMultiSlotMotorcycles()) {
            return false;
        }
        if (status != SpotStatus.OCCUPIED && status != SpotStatus.AVAILABLE) {
            return false;
        }
        if (parkedVehicles.isEmpty()) {
            return true;
        }
        boolean allSmall = parkedVehicles.stream().allMatch(v -> v.requiredSize() == SpotSize.SMALL);
        return allSmall && parkedVehicles.size() < MULTI_SLOT_MOTO_LIMIT;
    }

    /**
     * Kiểm tra ô có sẵn sàng đón xe theo chế độ tiêu chuẩn (1 xe / 1 ô).
     */
    public boolean canFit(Vehicle vehicle) {
        return canFit(vehicle, false);
    }

    /**
     * Kiểm tra ô có thể nhận xe hay không (hỗ trợ chế độ multi-slot 3 xe máy / 1 ô MEDIUM).
     */
    public boolean canFit(Vehicle vehicle, boolean allowMultiSlotMoto) {
        if (vehicle == null) {
            return false;
        }
        if (status == SpotStatus.MAINTENANCE || status == SpotStatus.ECO_SHUTDOWN || status == SpotStatus.VIOLATION) {
            return false;
        }
        if (!this.size.canFit(vehicle.requiredSize())) {
            return false;
        }
        if (status == SpotStatus.RESERVED) {
            return reservedForPlate != null
                    && Vehicle.canonicalPlate(reservedForPlate).equals(vehicle.getCanonicalPlate());
        }
        if (parkedVehicles.isEmpty()) {
            return true;
        }
        if (allowMultiSlotMoto && vehicle.requiredSize() == SpotSize.SMALL) {
            return canAcceptAdditionalMotorcycle();
        }
        return false;
    }

    public void reserveFor(String licensePlate) {
        if (isOccupied()) {
            throw new IllegalStateException("Ô đỗ " + spotId + " đang có xe, không thể đặt trước!");
        }
        if (status == SpotStatus.MAINTENANCE || status == SpotStatus.ECO_SHUTDOWN) {
            throw new IllegalStateException("Ô đỗ " + spotId + " đang bảo trì/tắt ECO!");
        }
        this.reservedForPlate = Vehicle.normalizeDisplayPlate(licensePlate);
        this.status = SpotStatus.RESERVED;
        if (hasFloorLock) {
            this.floorLockRaised = true;
        }
    }

    public void clearReservation() {
        this.reservedForPlate = null;
        if (!isOccupied() && status == SpotStatus.RESERVED) {
            this.status = SpotStatus.AVAILABLE;
        }
        if (!isOccupied() && hasFloorLock) {
            this.floorLockRaised = true;
        }
    }

    public void setMaintenance(boolean maintenance) {
        if (maintenance && isOccupied()) {
            throw new IllegalStateException("Không thể chuyển ô đang có xe sang chế độ bảo trì!");
        }
        if (maintenance) {
            this.reservedForPlate = null;
            this.violationNote = null;
            this.status = SpotStatus.MAINTENANCE;
        } else if (this.status == SpotStatus.MAINTENANCE) {
            this.status = SpotStatus.AVAILABLE;
        }
    }

    public void setEcoShutdown(boolean eco) {
        if (eco && isOccupied()) {
            return; // Xe đang đỗ vẫn giữ nguyên, chỉ khóa các ô trống của tầng
        }
        if (eco && status == SpotStatus.AVAILABLE) {
            this.status = SpotStatus.ECO_SHUTDOWN;
        } else if (!eco && status == SpotStatus.ECO_SHUTDOWN) {
            this.status = SpotStatus.AVAILABLE;
        }
    }

    public void flagViolation(String note) {
        this.violationNote = note;
        this.status = SpotStatus.VIOLATION;
    }

    public void clearViolation() {
        this.violationNote = null;
        if (isOccupied()) {
            this.status = SpotStatus.OCCUPIED;
        } else if (reservedForPlate != null) {
            this.status = SpotStatus.RESERVED;
        } else {
            this.status = SpotStatus.AVAILABLE;
        }
    }

    /**
     * Gán xe vào ô đỗ (hỗ trợ cả tiêu chuẩn 1 xe và multi-slot 3 xe máy).
     */
    public void occupy(Vehicle vehicle) {
        occupy(vehicle, false);
    }

    public void occupy(Vehicle vehicle, boolean allowMultiSlotMoto) {
        if (vehicle == null) {
            throw new IllegalArgumentException("Không thể gán phương tiện null vào ô đỗ!");
        }
        if (!this.size.canFit(vehicle.requiredSize())) {
            throw new IllegalArgumentException(String.format(
                    "Ô đỗ cỡ %s không đủ sức chứa phương tiện %s yêu cầu cỡ %s!",
                    this.size, vehicle.getVehicleType(), vehicle.requiredSize()));
        }
        if (status == SpotStatus.MAINTENANCE || status == SpotStatus.ECO_SHUTDOWN || status == SpotStatus.VIOLATION) {
            throw new IllegalStateException("Ô đỗ " + spotId + " hiện không mở đón xe (" + status.getDisplayName() + ")!");
        }
        if (status == SpotStatus.RESERVED && reservedForPlate != null
                && !Vehicle.canonicalPlate(reservedForPlate).equals(vehicle.getCanonicalPlate())) {
            throw new IllegalStateException("Ô đỗ " + spotId + " đang được đặt trước cho xe " + reservedForPlate + "!");
        }
        if (!parkedVehicles.isEmpty()) {
            boolean canShare = allowMultiSlotMoto
                    && vehicle.requiredSize() == SpotSize.SMALL
                    && canAcceptAdditionalMotorcycle();
            if (!canShare) {
                throw new IllegalStateException("Ô đỗ " + spotId + " hiện đã có xe đang đỗ!");
            }
        }
        parkedVehicles.add(vehicle);
        this.reservedForPlate = null;
        this.status = SpotStatus.OCCUPIED;
        if (hasFloorLock) {
            this.floorLockRaised = false; // Hạ khóa gập cho xe đỗ
        }
    }

    /**
     * Cho phép cưỡng bức ghi nhận xe đỗ vi phạm (mô phỏng xe thật tự ý đỗ vào ô cấm/đặt trước).
     */
    public void occupyWithViolation(Vehicle vehicle, String violationReason) {
        if (vehicle == null) {
            throw new IllegalArgumentException("vehicle không được null");
        }
        if (status == SpotStatus.MAINTENANCE || status == SpotStatus.ECO_SHUTDOWN) {
            throw new IllegalStateException("Ô đỗ " + spotId + " đang bảo trì/tắt ECO!");
        }
        if (!parkedVehicles.isEmpty()) {
            throw new IllegalStateException("Ô đỗ " + spotId + " đã có xe!");
        }
        parkedVehicles.add(vehicle);
        this.violationNote = violationReason;
        this.status = SpotStatus.VIOLATION;
        if (hasFloorLock) {
            this.floorLockRaised = false;
        }
    }

    /**
     * Đánh dấu ô đang có xe sang trạng thái đỗ sai (dùng khi nhân viên kiểm tra thủ công).
     */
    public void markViolation(String violationReason) {
        if (parkedVehicles.isEmpty()) {
            throw new IllegalStateException("Ô đỗ " + spotId + " chưa có xe để ghi nhận đỗ sai.");
        }
        this.violationNote = violationReason;
        this.status = SpotStatus.VIOLATION;
    }

    /**
     * Giải phóng ô đỗ khi xe rời đi (xe đầu tiên hoặc duy nhất).
     */
    public Vehicle release() {
        if (parkedVehicles.isEmpty()) {
            throw new IllegalStateException("Ô đỗ " + spotId + " đang trống, không thể giải phóng!");
        }
        Vehicle departed = parkedVehicles.remove(0);
        updateStateAfterRelease();
        return departed;
    }

    /**
     * Giải phóng đúng 1 xe theo biển số (quan trọng khi ô MEDIUM chứa nhiều xe máy).
     */
    public Vehicle releaseVehicle(String licensePlate) {
        if (parkedVehicles.isEmpty()) {
            throw new IllegalStateException("Ô đỗ " + spotId + " đang trống, không thể giải phóng!");
        }
        String target = Vehicle.canonicalPlate(licensePlate);
        for (int i = 0; i < parkedVehicles.size(); i++) {
            if (parkedVehicles.get(i).getCanonicalPlate().equals(target)) {
                Vehicle departed = parkedVehicles.remove(i);
                updateStateAfterRelease();
                return departed;
            }
        }
        throw new IllegalStateException("Không tìm thấy xe " + licensePlate + " tại ô " + spotId);
    }

    private void updateStateAfterRelease() {
        if (parkedVehicles.isEmpty()) {
            this.evChargerActive = false;
            this.violationNote = null;
            this.status = (reservedForPlate != null) ? SpotStatus.RESERVED : SpotStatus.AVAILABLE;
            if (hasFloorLock) {
                this.floorLockRaised = true; // Nâng lại khóa gập bảo vệ ô VIP/Đặt trước
            }
        } else {
            this.status = SpotStatus.OCCUPIED;
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        ParkingSpot that = (ParkingSpot) o;
        return Objects.equals(spotId, that.spotId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(spotId);
    }

    @Override
    public String toString() {
        return String.format("ParkingSpot{id='%s', tầng=%d, cỡ=%s, khu=%s, trạng_thái=%s, số_xe=%d}",
                spotId, floor, size, zoneType, status, parkedVehicles.size());
    }
}
