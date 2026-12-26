package com.parking.service;

import com.parking.model.CustomerType;
import com.parking.model.ParkingSpot;
import com.parking.model.SpotSize;
import com.parking.model.SpotStatus;
import com.parking.model.SpotZoneType;
import com.parking.model.Vehicle;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Strategy Pattern #2: Chiến lược phân bổ ô đỗ thông minh theo loại khách, xe điện EV,
 * Quota bảo vệ cư dân và chia ô động Multi-Slot (3 xe máy / 1 ô MEDIUM).
 */
public interface SpotAllocationStrategy {

    record AllocationContext(
            String vipDedicatedSpotId,
            String reservedSpotId,
            int residentQuotaHoldOnFloor2,
            int currentMixedAvailableOnFloor2
    ) {}

    Optional<ParkingSpot> allocate(Vehicle vehicle,
                                   CustomerType customerType,
                                   List<ParkingSpot> allSpots,
                                   AllocationContext ctx);

    String getStrategyName();

    boolean supportsMultiSlotMotorcycles();

    // --------------------------------------------------- Strategy 1: Hybrid Smart + Multi-Slot (Recommended)

    class SmartHybridAllocationStrategy implements SpotAllocationStrategy {
        @Override
        public Optional<ParkingSpot> allocate(Vehicle vehicle, CustomerType customerType,
                                              List<ParkingSpot> allSpots, AllocationContext ctx) {
            // 1. Khách VIP cố định -> ưu tiên tuyệt đối đúng ô gắn khóa gập của mình
            if (customerType == CustomerType.VIP && ctx.vipDedicatedSpotId() != null) {
                Optional<ParkingSpot> vipSpot = allSpots.stream()
                        .filter(s -> s.getSpotId().equalsIgnoreCase(ctx.vipDedicatedSpotId()))
                        .filter(s -> s.canFit(vehicle, false))
                        .findFirst();
                if (vipSpot.isPresent()) return vipSpot;
            }

            // 2. Khách Đặt chỗ trước -> vào đúng ô RESERVED đã giữ
            if (customerType == CustomerType.PRE_BOOKING && ctx.reservedSpotId() != null) {
                Optional<ParkingSpot> booked = allSpots.stream()
                        .filter(s -> s.getSpotId().equalsIgnoreCase(ctx.reservedSpotId()))
                        .filter(s -> s.canFit(vehicle, false))
                        .findFirst();
                if (booked.isPresent()) return booked;
            }

            // 3. Xe điện (EV) -> ưu tiên bất kỳ ô có lắp trụ sạc EV đúng cỡ (kể cả ô vừa được lắp thêm trụ DC/AC!)
            if (vehicle.isElectric()) {
                Optional<ParkingSpot> evSpot = allSpots.stream()
                        .filter(ParkingSpot::hasEvCharger)
                        .filter(s -> s.getSize() == vehicle.requiredSize())
                        .filter(s -> s.canFit(vehicle, false))
                        .filter(s -> s.getZoneType() == SpotZoneType.EV_CHARGING
                                || isAllowedForCustomer(s, customerType, ctx, false))
                        .min(Comparator
                                .comparingInt((ParkingSpot s) -> s.isEvFastDcCharger() ? 0 : 1)
                                .thenComparingInt(ParkingSpot::getFloor)
                                .thenComparing(ParkingSpot::getSpotId));
                if (evSpot.isPresent()) return evSpot;
            }

            // 4. Khách Cư dân -> ưu tiên khu RESIDENT_ONLY (Tầng 3) hoặc MIXED_QUOTA (Tầng 2) cho ô tô
            if (customerType == CustomerType.RESIDENT || customerType == CustomerType.VIP) {
                if (vehicle.requiredSize() == SpotSize.MEDIUM) {
                    Optional<ParkingSpot> residentBay = allSpots.stream()
                            .filter(s -> s.getZoneType() == SpotZoneType.MIXED_QUOTA
                                    || s.getZoneType() == SpotZoneType.RESIDENT_ONLY)
                            .filter(s -> s.canFit(vehicle, false))
                            .min(Comparator.comparingInt((ParkingSpot s) -> s.getZoneType() == SpotZoneType.MIXED_QUOTA ? 0 : 1)
                                    .thenComparing(ParkingSpot::getSpotId));
                    if (residentBay.isPresent()) return residentBay;
                }
            }

            // 5. Xe máy -> tìm ô SMALL STANDARD trước; nếu hết, gom tối đa 3 xe máy vào 1 ô MEDIUM đang có xe máy (Multi-slot)
            if (vehicle.requiredSize() == SpotSize.SMALL) {
                Optional<ParkingSpot> smallFree = allSpots.stream()
                        .filter(s -> s.getSize() == SpotSize.SMALL && s.getZoneType() == SpotZoneType.STANDARD)
                        .filter(s -> s.canFit(vehicle, false))
                        .min(Comparator.comparing(ParkingSpot::getSpotId));
                if (smallFree.isPresent()) return smallFree;

                // Ưu tiên ghép thêm vào ô MEDIUM đã có 1-2 xe máy (tránh chiếm thêm ô ô tô mới! Không tốn thêm ô trống Quota)
                Optional<ParkingSpot> sharedMotoBay = allSpots.stream()
                        .filter(s -> s.supportsMultiSlotMotorcycles() && s.isOccupied() && s.canAcceptAdditionalMotorcycle())
                        .filter(s -> isAllowedForCustomer(s, customerType, ctx, true))
                        .min(Comparator.comparing(ParkingSpot::getSpotId));
                if (sharedMotoBay.isPresent()) return sharedMotoBay;

                // Nếu chưa có ô nào đang chia sẻ, mở 1 ô MEDIUM trống (tôn trọng Quota cư dân)
                Optional<ParkingSpot> newSharedBay = allSpots.stream()
                        .filter(s -> s.supportsMultiSlotMotorcycles() && !s.isOccupied())
                        .filter(s -> s.canFit(vehicle, true))
                        .filter(s -> isAllowedForCustomer(s, customerType, ctx, false))
                        .min(Comparator.comparingInt(ParkingSpot::getFloor).thenComparing(ParkingSpot::getSpotId));
                if (newSharedBay.isPresent()) return newSharedBay;
            }

            // 6. Ô tô / Xe tải hoặc fallback thông thường (không xâm phạm VIP/RESERVED/EV của xe xăng/RESIDENT_ONLY)
            return allSpots.stream()
                    .filter(s -> s.canFit(vehicle, false))
                    .filter(s -> isAllowedForCustomer(s, customerType, ctx, false))
                    .filter(s -> vehicle.isElectric() || s.getZoneType() != SpotZoneType.EV_CHARGING)
                    .min(Comparator.comparingInt((ParkingSpot s) -> s.getSize().getLevel())
                            .thenComparingInt(ParkingSpot::getFloor)
                            .thenComparing(ParkingSpot::getSpotId));
        }

        private boolean isAllowedForCustomer(ParkingSpot spot, CustomerType customerType,
                                             AllocationContext ctx, boolean joiningOccupiedSharedBay) {
            if (spot.getZoneType() == SpotZoneType.VIP_DEDICATED) {
                return false; // Đã xử lý ở bước 1 cho đúng chủ VIP
            }
            if (spot.getZoneType() == SpotZoneType.RESERVED_BAY) {
                return customerType == CustomerType.PRE_BOOKING && spot.getStatus() == SpotStatus.RESERVED;
            }
            if (spot.getZoneType() == SpotZoneType.RESIDENT_ONLY) {
                return customerType == CustomerType.RESIDENT || customerType == CustomerType.VIP;
            }
            if (spot.getZoneType() == SpotZoneType.MIXED_QUOTA
                    && (customerType == CustomerType.TRANSIENT || customerType == CustomerType.PRE_BOOKING)) {
                // Nếu ghép thêm xe máy vào ô đã có xe máy thì không làm giảm số ô trống của Cư dân
                if (joiningOccupiedSharedBay) {
                    return true;
                }
                // Bảo vệ Quota giữ chỗ cho Cư dân trên Tầng 2!
                return ctx.currentMixedAvailableOnFloor2() > ctx.residentQuotaHoldOnFloor2();
            }
            return true;
        }

        @Override
        public String getStrategyName() {
            return "Hybrid Thông minh (EV + Quota + 3 Xe máy/Ô tô)";
        }

        @Override
        public boolean supportsMultiSlotMotorcycles() {
            return true;
        }
    }

    // --------------------------------------------------- Strategy 2: Strict Size (No Upward Spillover)

    class StrictSizeAllocationStrategy implements SpotAllocationStrategy {
        @Override
        public Optional<ParkingSpot> allocate(Vehicle vehicle, CustomerType customerType,
                                              List<ParkingSpot> allSpots, AllocationContext ctx) {
            if (customerType == CustomerType.VIP && ctx.vipDedicatedSpotId() != null) {
                Optional<ParkingSpot> vip = allSpots.stream()
                        .filter(s -> s.getSpotId().equalsIgnoreCase(ctx.vipDedicatedSpotId()))
                        .filter(s -> s.canFit(vehicle, false)).findFirst();
                if (vip.isPresent()) return vip;
            }
            if (customerType == CustomerType.PRE_BOOKING && ctx.reservedSpotId() != null) {
                Optional<ParkingSpot> res = allSpots.stream()
                        .filter(s -> s.getSpotId().equalsIgnoreCase(ctx.reservedSpotId()))
                        .filter(s -> s.canFit(vehicle, false)).findFirst();
                if (res.isPresent()) return res;
            }
            return allSpots.stream()
                    .filter(s -> s.getSize() == vehicle.requiredSize())
                    .filter(s -> s.canFit(vehicle, false))
                    .filter(s -> s.getZoneType() != SpotZoneType.VIP_DEDICATED)
                    .filter(s -> s.getZoneType() != SpotZoneType.RESERVED_BAY)
                    .filter(s -> vehicle.isElectric() || s.getZoneType() != SpotZoneType.EV_CHARGING)
                    .filter(s -> s.getZoneType() != SpotZoneType.RESIDENT_ONLY
                            || customerType == CustomerType.RESIDENT || customerType == CustomerType.VIP)
                    .filter(s -> !(s.getZoneType() == SpotZoneType.MIXED_QUOTA
                            && (customerType == CustomerType.TRANSIENT || customerType == CustomerType.PRE_BOOKING)
                            && ctx.currentMixedAvailableOnFloor2() <= ctx.residentQuotaHoldOnFloor2()))
                    .min(Comparator.comparingInt((ParkingSpot s) -> (vehicle.isElectric() && s.getZoneType() == SpotZoneType.EV_CHARGING) ? 0 : 1)
                            .thenComparingInt(ParkingSpot::getFloor)
                            .thenComparing(ParkingSpot::getSpotId));
        }

        @Override
        public String getStrategyName() {
            return "Đúng cỡ tuyệt đối (Cấm tràn tầng)";
        }

        @Override
        public boolean supportsMultiSlotMotorcycles() {
            return false;
        }
    }

    // --------------------------------------------------- Strategy 3: Classic Best-Fit Overflow

    class BestFitOverflowAllocationStrategy implements SpotAllocationStrategy {
        @Override
        public Optional<ParkingSpot> allocate(Vehicle vehicle, CustomerType customerType,
                                              List<ParkingSpot> allSpots, AllocationContext ctx) {
            if (customerType == CustomerType.VIP && ctx.vipDedicatedSpotId() != null) {
                Optional<ParkingSpot> vip = allSpots.stream()
                        .filter(s -> s.getSpotId().equalsIgnoreCase(ctx.vipDedicatedSpotId()))
                        .filter(s -> s.canFit(vehicle, false)).findFirst();
                if (vip.isPresent()) return vip;
            }
            if (customerType == CustomerType.PRE_BOOKING && ctx.reservedSpotId() != null) {
                Optional<ParkingSpot> res = allSpots.stream()
                        .filter(s -> s.getSpotId().equalsIgnoreCase(ctx.reservedSpotId()))
                        .filter(s -> s.canFit(vehicle, false)).findFirst();
                if (res.isPresent()) return res;
            }
            return allSpots.stream()
                    .filter(s -> s.canFit(vehicle, false))
                    .filter(s -> s.getZoneType() != SpotZoneType.VIP_DEDICATED)
                    .filter(s -> s.getZoneType() != SpotZoneType.RESERVED_BAY)
                    .filter(s -> vehicle.isElectric() || s.getZoneType() != SpotZoneType.EV_CHARGING)
                    .filter(s -> s.getZoneType() != SpotZoneType.RESIDENT_ONLY
                            || customerType == CustomerType.RESIDENT || customerType == CustomerType.VIP)
                    .filter(s -> !(s.getZoneType() == SpotZoneType.MIXED_QUOTA
                            && (customerType == CustomerType.TRANSIENT || customerType == CustomerType.PRE_BOOKING)
                            && ctx.currentMixedAvailableOnFloor2() <= ctx.residentQuotaHoldOnFloor2()))
                    .min(Comparator.comparingInt((ParkingSpot s) -> s.getSize().getLevel())
                            .thenComparingInt(ParkingSpot::getFloor)
                            .thenComparing(ParkingSpot::getSpotId));
        }

        @Override
        public String getStrategyName() {
            return "Best-Fit tràn tầng truyền thống";
        }

        @Override
        public boolean supportsMultiSlotMotorcycles() {
            return false;
        }
    }
}
