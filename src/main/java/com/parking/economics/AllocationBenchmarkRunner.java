package com.parking.economics;

import com.parking.model.Car;
import com.parking.model.CustomerType;
import com.parking.model.ElectricCar;
import com.parking.model.ElectricMotorcycle;
import com.parking.model.Motorcycle;
import com.parking.model.ParkingSpot;
import com.parking.model.SpotSize;
import com.parking.model.SpotStatus;
import com.parking.model.SpotZoneType;
import com.parking.model.Truck;
import com.parking.model.Vehicle;
import com.parking.service.FeeStrategy;
import com.parking.service.ProgressiveTieredFee;
import com.parking.service.SpotAllocationStrategy;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Random;

/**
 * Bộ thực nghiệm đối chứng (in-memory, tất định theo seed) so sánh 3 chiến lược
 * {@link SpotAllocationStrategy} trên cùng một tập lượt xe với cấu hình linh hoạt
 * số tầng (1–5) và các nhóm khách hàng (Cư dân / VIP / Đặt trước).
 */
public final class AllocationBenchmarkRunner {

    public record BenchmarkConfig(
            int vehicleCount,
            int floorCount,
            int evSharePct,
            int residentHold,
            boolean enableResident,
            boolean enableVip,
            boolean enablePreBooking,
            long seed
    ) {
        public static BenchmarkConfig defaults(int vehicleCount, int evSharePct, long seed) {
            return new BenchmarkConfig(vehicleCount, 3, evSharePct, 4, true, false, false, seed);
        }
    }

    public record BenchmarkResult(
            String strategyKey,
            String strategyName,
            int servedCount,
            int rejectedCount,
            double serviceRatePct,
            double avgOccupancyPct,
            double peakOccupancyPct,
            int evChargedCount,
            int motoSharedSavedCarBays,
            long estimatedRevenueVnd
    ) {}

    public record BenchmarkReport(
            int vehicleCount,
            int floorCount,
            int totalSpots,
            long seed,
            int evSharePct,
            int residentHold,
            boolean enableResident,
            boolean enableVip,
            boolean enablePreBooking,
            String summaryText,
            List<BenchmarkResult> results
    ) {}

    private record ArrivalEvent(
            int arrivalMinute,
            int durationMinutes,
            Vehicle vehicle,
            CustomerType customerType
    ) {}

    private record ActiveStay(
            int exitMinute,
            Vehicle vehicle,
            ParkingSpot spot
    ) {}

    private AllocationBenchmarkRunner() {
    }

    public static BenchmarkReport run(int vehicleCount, int evSharePct, long seed) {
        return run(new BenchmarkConfig(vehicleCount, 3, evSharePct, 4, true, false, false, seed));
    }

    public static BenchmarkReport run(BenchmarkConfig rawCfg) {
        int totalVehicles = Math.max(60, Math.min(2000, rawCfg.vehicleCount()));
        int floors = Math.max(1, Math.min(5, rawCfg.floorCount()));
        int evPct = Math.max(5, Math.min(80, rawCfg.evSharePct()));
        int hold = rawCfg.enableResident() ? Math.max(0, Math.min(10, rawCfg.residentHold())) : 0;
        BenchmarkConfig cfg = new BenchmarkConfig(
                totalVehicles, floors, evPct, hold,
                rawCfg.enableResident(), rawCfg.enableVip(), rawCfg.enablePreBooking(), rawCfg.seed());

        List<ParkingSpot> templateSpots = buildGarage(cfg);
        int totalSpots = templateSpots.size();
        List<ArrivalEvent> arrivals = generateWorkload(cfg);
        FeeStrategy feeStrategy = new ProgressiveTieredFee();

        List<SpotAllocationStrategy> strategies = List.of(
                new SpotAllocationStrategy.SmartHybridAllocationStrategy(),
                new SpotAllocationStrategy.StrictSizeAllocationStrategy(),
                new SpotAllocationStrategy.BestFitOverflowAllocationStrategy()
        );
        String[] keys = {"HYBRID", "STRICT", "BEST_FIT"};
        String[] labels = {"Kết hợp thông minh", "Đúng kích cỡ ô", "Tự động tràn tầng"};

        List<BenchmarkResult> results = new ArrayList<>();
        for (int i = 0; i < strategies.size(); i++) {
            results.add(simulateStrategy(keys[i], labels[i], strategies.get(i), arrivals, feeStrategy, cfg));
        }

        BenchmarkResult hybrid = results.get(0);
        BenchmarkResult strict = results.get(1);
        int extraServed = hybrid.servedCount() - strict.servedCount();
        long extraRev = hybrid.estimatedRevenueVnd() - strict.estimatedRevenueVnd();

        String profileNote = String.format("%d tầng (%d ô)", floors, totalSpots);
        String summary;
        if (extraServed >= 0) {
            summary = String.format(
                    "Bãi %s · %d lượt xe: Kết hợp thông minh phục vụ nhiều hơn Đúng kích cỡ ô %d lượt (+%.1f%%), chênh lệch doanh thu %s%s.",
                    profileNote, totalVehicles, extraServed,
                    hybrid.serviceRatePct() - strict.serviceRatePct(),
                    extraRev >= 0 ? "+" : "", String.format("%,d ₫", extraRev));
        } else {
            summary = String.format(
                    "Bãi %s · %d lượt xe: tỷ lệ phục vụ cao nhất đạt %.1f%%.",
                    profileNote, totalVehicles,
                    results.stream().mapToDouble(BenchmarkResult::serviceRatePct).max().orElse(0.0));
        }

        return new BenchmarkReport(
                totalVehicles, floors, totalSpots, cfg.seed(), evPct, hold,
                cfg.enableResident(), cfg.enableVip(), cfg.enablePreBooking(), summary, results);
    }

    private static BenchmarkResult simulateStrategy(String key,
                                                    String label,
                                                    SpotAllocationStrategy strategy,
                                                    List<ArrivalEvent> arrivals,
                                                    FeeStrategy feeStrategy,
                                                    BenchmarkConfig cfg) {
        List<ParkingSpot> spots = buildGarage(cfg);
        PriorityQueue<ActiveStay> active = new PriorityQueue<>(Comparator.comparingInt(ActiveStay::exitMinute));
        LocalDateTime origin = LocalDateTime.of(2026, 12, 26, 7, 0);

        int served = 0;
        int rejected = 0;
        int evCharged = 0;
        int motoSavedBays = 0;
        long revenue = 0L;
        double occSum = 0.0;
        double peakOcc = 0.0;

        for (ArrivalEvent ev : arrivals) {
            while (!active.isEmpty() && active.peek().exitMinute() <= ev.arrivalMinute()) {
                ActiveStay done = active.poll();
                done.spot().releaseVehicle(done.vehicle().getLicensePlate());
            }

            String vipSpot = null;
            if (ev.customerType() == CustomerType.VIP && cfg.enableVip()) {
                vipSpot = spots.stream()
                        .filter(s -> s.getZoneType() == SpotZoneType.VIP_DEDICATED && !s.isOccupied())
                        .map(ParkingSpot::getSpotId).findFirst().orElse(null);
            }
            String reservedSpot = null;
            if (ev.customerType() == CustomerType.PRE_BOOKING && cfg.enablePreBooking()) {
                reservedSpot = spots.stream()
                        .filter(s -> s.getZoneType() == SpotZoneType.RESERVED_BAY && !s.isOccupied())
                        .map(ParkingSpot::getSpotId).findFirst().orElse(null);
                if (reservedSpot != null) {
                    String rId = reservedSpot;
                    spots.stream().filter(s -> s.getSpotId().equals(rId)).findFirst()
                            .ifPresent(s -> s.reserveFor(ev.vehicle().getLicensePlate()));
                }
            }

            int mixedAvailF2 = (int) spots.stream()
                    .filter(s -> s.getFloor() == 2 && s.getZoneType() == SpotZoneType.MIXED_QUOTA
                            && !s.isOccupied() && s.getStatus() == SpotStatus.AVAILABLE)
                    .count();
            SpotAllocationStrategy.AllocationContext ctx = new SpotAllocationStrategy.AllocationContext(
                    vipSpot, reservedSpot, cfg.residentHold(), mixedAvailF2);

            Optional<ParkingSpot> pick = strategy.allocate(ev.vehicle(), ev.customerType(), spots, ctx);
            if (pick.isEmpty()) {
                if (reservedSpot != null) {
                    String rId = reservedSpot;
                    spots.stream().filter(s -> s.getSpotId().equals(rId) && !s.isOccupied()).findFirst()
                            .ifPresent(ParkingSpot::clearReservation);
                }
                rejected++;
            } else {
                ParkingSpot spot = pick.get();
                boolean allowMulti = strategy.supportsMultiSlotMotorcycles()
                        && spot.supportsMultiSlotMotorcycles()
                        && ev.vehicle().requiredSize() == SpotSize.SMALL;
                boolean joiningExisting = allowMulti && spot.isOccupied() && spot.canAcceptAdditionalMotorcycle();
                if (joiningExisting) motoSavedBays++;

                spot.occupy(ev.vehicle(), allowMulti);
                active.add(new ActiveStay(ev.arrivalMinute() + ev.durationMinutes(), ev.vehicle(), spot));
                served++;

                if (ev.vehicle().isElectric() && spot.hasEvCharger()) {
                    evCharged++;
                }

                LocalDateTime tIn = origin.plusMinutes(ev.arrivalMinute());
                LocalDateTime tOut = tIn.plusMinutes(ev.durationMinutes());
                long fee = feeStrategy.calculateFee(tIn, tOut, ev.vehicle().requiredSize());
                if (ev.vehicle().isElectric() && spot.hasEvCharger()) {
                    fee += Math.round((ev.durationMinutes() / 60.0) * 18.0 * 3_500L);
                }
                revenue += fee;
            }

            long usedSpots = spots.stream().filter(ParkingSpot::isOccupied).count();
            double occPct = spots.isEmpty() ? 0.0 : (usedSpots * 100.0) / spots.size();
            occSum += occPct;
            if (occPct > peakOcc) peakOcc = occPct;
        }

        double serviceRate = arrivals.isEmpty() ? 0.0 : (served * 100.0) / arrivals.size();
        double avgOcc = arrivals.isEmpty() ? 0.0 : occSum / arrivals.size();
        return new BenchmarkResult(
                key, label, served, rejected,
                round1(serviceRate), round1(avgOcc), round1(peakOcc),
                evCharged, motoSavedBays, revenue);
    }

    private static List<ArrivalEvent> generateWorkload(BenchmarkConfig cfg) {
        int count = cfg.vehicleCount();
        Random rng = new Random(cfg.seed());
        List<ArrivalEvent> list = new ArrayList<>(count);
        int minute = 0;

        for (int i = 0; i < count; i++) {
            double phase = (double) i / count;
            int step = (phase > 0.15 && phase < 0.40) || (phase > 0.55 && phase < 0.85)
                    ? (1 + rng.nextInt(3))
                    : (2 + rng.nextInt(5));
            minute += step;

            int typeRoll = rng.nextInt(100);
            boolean ev = rng.nextInt(100) < cfg.evSharePct();
            String plate = String.format("30B-%03d.%02d", 100 + (i % 899), rng.nextInt(100));
            Vehicle v;
            int duration;
            if (typeRoll < 46) {
                v = ev ? new ElectricMotorcycle("29M" + (i % 9) + "-" + String.format("%03d.%02d", i % 999, rng.nextInt(100)))
                        : new Motorcycle("29B" + (i % 9) + "-" + String.format("%03d.%02d", i % 999, rng.nextInt(100)));
                duration = 90 + rng.nextInt(210);
            } else if (typeRoll < 90 || cfg.floorCount() < 3) {
                v = ev ? new ElectricCar(plate) : new Car(plate);
                duration = 110 + rng.nextInt(250);
            } else {
                v = new Truck(String.format("29D-%03d.%02d", 100 + (i % 899), rng.nextInt(100)));
                duration = 80 + rng.nextInt(180);
            }

            // Phân bổ nhóm khách theo cấu hình thực tế của bãi
            CustomerType ct = CustomerType.TRANSIENT;
            int custRoll = rng.nextInt(100);
            if (cfg.enableVip() && v.requiredSize() == SpotSize.MEDIUM && custRoll < 8) {
                ct = CustomerType.VIP;
            } else if (cfg.enablePreBooking() && v.requiredSize() == SpotSize.MEDIUM && custRoll >= 8 && custRoll < 18) {
                ct = CustomerType.PRE_BOOKING;
            } else if (cfg.enableResident() && custRoll >= 68) {
                ct = CustomerType.RESIDENT;
            }
            list.add(new ArrivalEvent(minute, duration, v, ct));
        }
        return list;
    }

    private static List<ParkingSpot> buildGarage(BenchmarkConfig cfg) {
        List<ParkingSpot> spots = new ArrayList<>();
        // Tầng 1: 20 ô
        for (int i = 1; i <= 12; i++) {
            spots.add(new ParkingSpot(String.format("F1-%02d", i), 1, SpotSize.SMALL, SpotZoneType.STANDARD, false, false, null));
        }
        for (int i = 13; i <= 16; i++) {
            spots.add(new ParkingSpot(String.format("F1-%02d", i), 1, SpotSize.SMALL, SpotZoneType.EV_CHARGING, false, true, null));
        }
        for (int i = 17; i <= 20; i++) {
            spots.add(new ParkingSpot(String.format("F1-%02d", i), 1, SpotSize.MEDIUM,
                    cfg.enablePreBooking() ? SpotZoneType.RESERVED_BAY : SpotZoneType.STANDARD,
                    cfg.enablePreBooking(), false, null));
        }
        // Tầng 2: 25 ô
        if (cfg.floorCount() >= 2) {
            for (int i = 1; i <= 15; i++) {
                spots.add(new ParkingSpot(String.format("F2-%02d", i), 2, SpotSize.MEDIUM,
                        cfg.enableResident() ? SpotZoneType.MIXED_QUOTA : SpotZoneType.STANDARD, false, false, null));
            }
            for (int i = 16; i <= 20; i++) {
                spots.add(new ParkingSpot(String.format("F2-%02d", i), 2, SpotSize.MEDIUM,
                        cfg.enableVip() ? SpotZoneType.VIP_DEDICATED : SpotZoneType.STANDARD,
                        cfg.enableVip(), false, null));
            }
            for (int i = 21; i <= 25; i++) {
                spots.add(new ParkingSpot(String.format("F2-%02d", i), 2, SpotSize.MEDIUM, SpotZoneType.EV_CHARGING, false, true, null));
            }
        }
        // Tầng 3: 15 ô
        if (cfg.floorCount() >= 3) {
            for (int i = 1; i <= 10; i++) {
                spots.add(new ParkingSpot(String.format("F3-%02d", i), 3, SpotSize.LARGE, SpotZoneType.STANDARD, false, false, null));
            }
            for (int i = 11; i <= 15; i++) {
                spots.add(new ParkingSpot(String.format("F3-%02d", i), 3, SpotSize.MEDIUM,
                        cfg.enableResident() ? SpotZoneType.RESIDENT_ONLY : SpotZoneType.STANDARD, false, false, null));
            }
        }
        // Tầng 4–5 (nếu mở rộng)
        for (int fl = 4; fl <= cfg.floorCount(); fl++) {
            for (int i = 1; i <= 16; i++) {
                spots.add(new ParkingSpot(String.format("F%d-%02d", fl, i), fl, SpotSize.MEDIUM,
                        cfg.enableResident() ? SpotZoneType.MIXED_QUOTA : SpotZoneType.STANDARD, false, false, null));
            }
            for (int i = 17; i <= 20; i++) {
                spots.add(new ParkingSpot(String.format("F%d-%02d", fl, i), fl, SpotSize.MEDIUM, SpotZoneType.EV_CHARGING, false, true, null));
            }
        }
        return spots;
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}
