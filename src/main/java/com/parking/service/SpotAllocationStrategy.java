package com.parking.service;

import com.parking.model.CustomerType;
import com.parking.model.ParkingSpot;
import com.parking.model.SpotSize;
import com.parking.model.SpotStatus;
import com.parking.model.Vehicle;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

public interface SpotAllocationStrategy {
    record AllocationRequest(
            Vehicle vehicle,
            CustomerType customerType,
            boolean hasReservation,
            boolean needsEvCharging,
            int preferredFloor,
            int residentQuotaRemainingF2,
            int currentMotorcyclesInSpot
    ) {}

    Optional<ParkingSpot> allocate(List<ParkingSpot> spots, AllocationRequest req);

    final class SmartHybrid implements SpotAllocationStrategy {
        @Override
        public Optional<ParkingSpot> allocate(List<ParkingSpot> spots, AllocationRequest req) {
            return spots.stream()
                    .filter(s -> isEligible(s, req))
                    .min(Comparator
                            .comparingInt((ParkingSpot s) -> score(s, req))
                            .thenComparingInt(ParkingSpot::getFloor)
                            .thenComparingInt(ParkingSpot::getSlotIndex));
        }

        private boolean isEligible(ParkingSpot s, AllocationRequest req) {
            if (req.customerType() == CustomerType.RESIDENT && s.getFloor() == 2 && req.residentQuotaRemainingF2() <= 0) {
                return false;
            }
            if (isMotorcycle(req.vehicle())) {
                if (s.getSize() == SpotSize.SMALL && s.getStatus() == SpotStatus.AVAILABLE) return true;
                if (s.getSize() == SpotSize.MEDIUM && req.currentMotorcyclesInSpot() < 3
                        && (s.getStatus() == SpotStatus.AVAILABLE || s.getStatus() == SpotStatus.OCCUPIED)) {
                    return true;
                }
                return false;
            }
            return s.getStatus() == SpotStatus.AVAILABLE && sizeFits(req.vehicle(), s.getSize());
        }

        private int score(ParkingSpot s, AllocationRequest req) {
            int p = 0;
            if (req.customerType() == CustomerType.VIP && s.isVipLock()) p -= 50;
            if (req.hasReservation() && s.isReserved()) p -= 30;
            if (req.needsEvCharging() && s.hasEvCharger()) p -= 25;
            if (s.getFloor() == req.preferredFloor()) p -= 10;
            return p;
        }
    }

    final class StrictSize implements SpotAllocationStrategy {
        @Override
        public Optional<ParkingSpot> allocate(List<ParkingSpot> spots, AllocationRequest req) {
            SpotSize required = requiredSize(req.vehicle());
            return spots.stream()
                    .filter(s -> s.getFloor() == req.preferredFloor())
                    .filter(s -> s.getStatus() == SpotStatus.AVAILABLE)
                    .filter(s -> s.getSize() == required)
                    .findFirst();
        }
    }

    final class BestFitOverflow implements SpotAllocationStrategy {
        @Override
        public Optional<ParkingSpot> allocate(List<ParkingSpot> spots, AllocationRequest req) {
            return spots.stream()
                    .filter(s -> s.getStatus() == SpotStatus.AVAILABLE)
                    .filter(s -> sizeFits(req.vehicle(), s.getSize()))
                    .min(Comparator
                            .comparingInt((ParkingSpot s) -> s.getSize().ordinal())
                            .thenComparingInt(s -> Math.abs(s.getFloor() - req.preferredFloor()))
                            .thenComparingInt(ParkingSpot::getSlotIndex));
        }
    }

    private static boolean isMotorcycle(Vehicle v) {
        String n = v.getClass().getSimpleName();
        return n.contains("Motorcycle");
    }

    private static SpotSize requiredSize(Vehicle v) {
        String n = v.getClass().getSimpleName();
        if (n.contains("Motorcycle")) return SpotSize.SMALL;
        if (n.contains("Truck")) return SpotSize.LARGE;
        return SpotSize.MEDIUM;
    }

    private static boolean sizeFits(Vehicle v, SpotSize spotSize) {
        return spotSize.ordinal() >= requiredSize(v).ordinal();
    }
}