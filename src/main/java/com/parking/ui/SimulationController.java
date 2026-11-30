package com.parking.ui;

import com.parking.factory.VehicleFactory;
import com.parking.model.ParkingSpot;
import com.parking.model.Vehicle;
import com.parking.service.ParkingService;
import com.parking.service.SimClock;

import javax.swing.Timer;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;

/**
 * Bộ điều phối chế độ mô phỏng tự động sử dụng javax.swing.Timer (500ms/tick).
 * Đặt tại package com.parking.ui để đảm bảo tầng Service không phụ thuộc Swing.
 */
public class SimulationController {
    private static final int TICK_INTERVAL_MS = 500;
    private static final double ARRIVAL_PROBABILITY = 0.60;

    private final ParkingService parkingService;
    private final SimClock simClock;
    private final Timer timer;
    private final Random random;
    private final Map<String, LocalDateTime> scheduledExits;
    private int speedFactor = 1;

    public SimulationController(ParkingService parkingService, SimClock simClock) {
        this.parkingService = Objects.requireNonNull(parkingService, "parkingService không được null");
        this.simClock = Objects.requireNonNull(simClock, "simClock không được null");
        this.random = new Random();
        this.scheduledExits = new HashMap<>();
        this.timer = new Timer(TICK_INTERVAL_MS, e -> onTick());
    }

    public void start() {
        syncExistingOccupiedSpots();
        if (!timer.isRunning()) {
            timer.start();
        }
    }

    public void pause() {
        if (timer.isRunning()) {
            timer.stop();
        }
    }

    public void setSpeed(int speedFactor) {
        if (speedFactor <= 0) {
            throw new IllegalArgumentException("Hệ số tốc độ phải lớn hơn 0");
        }
        this.speedFactor = speedFactor;
    }

    public int getSpeed() {
        return speedFactor;
    }

    public boolean isRunning() {
        return timer.isRunning();
    }

    private void syncExistingOccupiedSpots() {
        LocalDateTime now = simClock.getCurrentTime();
        List<ParkingSpot> occupiedSpots = parkingService.getOccupiedSpots();
        if (occupiedSpots == null) {
            return;
        }
        for (ParkingSpot spot : occupiedSpots) {
            String spotId = spot.getSpotId();
            if (!scheduledExits.containsKey(spotId)) {
                int extraMinutes = 15 + random.nextInt(121);
                scheduledExits.put(spotId, now.plusMinutes(extraMinutes));
            }
        }
    }

    private void onTick() {
        simClock.advance(speedFactor);
        LocalDateTime currentTime = simClock.getCurrentTime();
        parkingService.tick(currentTime);

        if (random.nextDouble() < ARRIVAL_PROBABILITY) {
            Vehicle incomingVehicle = VehicleFactory.randomVehicle();
            boolean parked = false;
            try {
                parked = parkingService.checkIn(incomingVehicle, currentTime);
            } catch (IllegalStateException ignored) {
                // Bỏ qua nếu biển số sinh ngẫu nhiên vô tình trùng xe đang đỗ
            }

            if (parked) {
                String assignedSpotId = findSpotIdByLicensePlate(incomingVehicle.getLicensePlate());
                if (assignedSpotId != null) {
                    int stayMinutes = 30 + random.nextInt(151);
                    scheduledExits.put(assignedSpotId, currentTime.plusMinutes(stayMinutes));
                }
            }
        }

        List<String> spotsToCheckOut = new ArrayList<>();
        for (Map.Entry<String, LocalDateTime> entry : scheduledExits.entrySet()) {
            if (currentTime.isAfter(entry.getValue()) || currentTime.isEqual(entry.getValue())) {
                spotsToCheckOut.add(entry.getKey());
            }
        }

        for (String spotId : spotsToCheckOut) {
            scheduledExits.remove(spotId);
            if (isSpotStillOccupied(spotId)) {
                parkingService.checkOut(spotId, currentTime);
            }
        }
    }

    private String findSpotIdByLicensePlate(String licensePlate) {
        List<ParkingSpot> occupiedSpots = parkingService.getOccupiedSpots();
        if (occupiedSpots == null) {
            return null;
        }
        for (ParkingSpot spot : occupiedSpots) {
            Vehicle v = spot.getCurrentVehicle();
            if (v != null && licensePlate.equals(v.getLicensePlate())) {
                return spot.getSpotId();
            }
        }
        return null;
    }

    private boolean isSpotStillOccupied(String spotId) {
        List<ParkingSpot> occupiedSpots = parkingService.getOccupiedSpots();
        if (occupiedSpots == null) {
            return false;
        }
        for (ParkingSpot spot : occupiedSpots) {
            if (spotId.equals(spot.getSpotId()) && spot.isOccupied()) {
                return true;
            }
        }
        return false;
    }
}