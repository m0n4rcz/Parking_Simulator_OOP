package com.parking.ui;

import com.parking.economics.WhatIfRoiSimulator;
import com.parking.factory.VehicleFactory;
import com.parking.model.BlacklistEntry;
import com.parking.model.CustomerType;
import com.parking.model.ElectricCar;
import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.PaymentMethod;
import com.parking.model.Reservation;
import com.parking.model.SpotSize;
import com.parking.model.SpotStatus;
import com.parking.model.Subscription;
import com.parking.model.Vehicle;
import com.parking.service.ParkingService;
import com.parking.service.SimClock;

import javax.swing.Timer;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Bộ điều phối Mô phỏng Thực thể Thực (Real-Entity Digital Twin Simulation Engine).
 * Hỗ trợ:
 * - Xếp hàng barie giữ khoảng cách thật (bumper-to-bumper headway, không đè chồng xe)
 * - Lưu lượng theo khung giờ thực tế + 3 kịch bản (Văn phòng / TTTM / Sự kiện)
 * - Đảo chiều làn tự động, 5 kịch bản Demo 1 chạm tự focus đúng tầng trên Canvas 2D
 * - Quản lý vòng đời Timer sạch sẽ (pause / shutdown).
 */
public class SimulationController {
    private static final int LOGIC_TICK_MS = 500;
    private static final int ANIM_TICK_MS = 33;
    private static final int MAX_ACTIVE_ANIM_VEHICLES = 14;
    private static final double QUEUE_HEADWAY_PX = 48.0;

    private final ParkingService parkingService;
    private final SimClock simClock;
    private final Timer logicTimer;
    private final Timer animTimer;
    private final Random random = new Random();
    private final AtomicLong entitySeq = new AtomicLong(1L);

    private final Map<String, LocalDateTime> scheduledExitsByPlate = new HashMap<>();
    private final CopyOnWriteArrayList<SimVehicleEntity> activeEntities = new CopyOnWriteArrayList<>();

    private int speedFactor = 1;
    private WhatIfRoiSimulator.TrafficScenario scenario = WhatIfRoiSimulator.TrafficScenario.OFFICE_WEEKDAY;
    private boolean reversibleLanesEnabled = true;

    private double entryGuestBarrier = 0.0;
    private double entryResBarrier = 0.0;
    private double exit1Barrier = 0.0;
    private double exit2Barrier = 0.0;
    private int entryGuestScanFlash = 0;
    private int entryResScanFlash = 0;
    private int exitScanFlash = 0;
    private int exitLockAlarmFlash = 0;
    private int rampFloor2Pulse = 0;
    private boolean rampFloor2Entering = true;
    private int rampFloor3Pulse = 0;
    private boolean rampFloor3Entering = true;
    private String lastHardwareTelemetry = "Hệ thống Barie, LPR, Đầu đọc UHF/RFID & Ram dốc đang sẵn sàng...";
    private Runnable onAnimationFrame;
    private Consumer<Integer> onAutoFocusFloor;

    public static final double CANVAS_W = 1000.0;
    public static final double CANVAS_H = 520.0;

    public SimulationController(ParkingService parkingService, SimClock simClock) {
        this.parkingService = Objects.requireNonNull(parkingService, "parkingService không được null");
        this.simClock = Objects.requireNonNull(simClock, "simClock không được null");
        this.logicTimer = new Timer(LOGIC_TICK_MS, e -> onLogicTick());
        this.animTimer = new Timer(ANIM_TICK_MS, e -> onAnimFrame());
        this.animTimer.start();
    }

    public void setOnAnimationFrame(Runnable callback) {
        this.onAnimationFrame = callback;
    }

    public void setOnAutoFocusFloor(Consumer<Integer> callback) {
        this.onAutoFocusFloor = callback;
    }

    public void start() {
        syncExistingActiveSessions();
        if (!animTimer.isRunning()) {
            animTimer.start();
        }
        if (!logicTimer.isRunning()) {
            logicTimer.start();
        }
    }

    public void pause() {
        if (logicTimer.isRunning()) {
            logicTimer.stop();
        }
    }

    /**
     * Dừng toàn bộ Timer (kể cả vòng lặp animation 30 FPS) khi đóng cửa sổ ứng dụng.
     */
    public void shutdown() {
        if (logicTimer.isRunning()) logicTimer.stop();
        if (animTimer.isRunning()) animTimer.stop();
    }

    public void setSpeed(int speedFactor) {
        if (speedFactor <= 0) throw new IllegalArgumentException("Hệ số tốc độ phải > 0");
        this.speedFactor = speedFactor;
    }

    public int getSpeed() { return speedFactor; }
    public boolean isRunning() { return logicTimer.isRunning(); }

    public WhatIfRoiSimulator.TrafficScenario getScenario() { return scenario; }
    public void setScenario(WhatIfRoiSimulator.TrafficScenario scenario) {
        if (scenario != null) this.scenario = scenario;
    }

    public boolean isReversibleLanesEnabled() { return reversibleLanesEnabled; }
    public void setReversibleLanesEnabled(boolean enabled) { this.reversibleLanesEnabled = enabled; }

    public String getLaneConfigurationLabel() {
        int hour = simClock.getCurrentTime().getHour();
        if (!reversibleLanesEnabled) return "Cố định: 2 Vào / 2 Ra";
        if (hour >= 7 && hour <= 10) return "Đảo làn Sáng: 3 Vào / 1 Ra";
        if (hour >= 17 && hour <= 20) return "Đảo làn Chiều: 1 Vào / 3 Ra";
        return "Cân bằng: 2 Vào / 2 Ra";
    }

    public List<SimVehicleEntity> getActiveEntities() { return activeEntities; }
    public double getEntryGuestBarrier() { return entryGuestBarrier; }
    public double getEntryResBarrier() { return entryResBarrier; }
    public double getExit1Barrier() { return exit1Barrier; }
    public double getExit2Barrier() { return exit2Barrier; }
    public int getEntryGuestScanFlash() { return entryGuestScanFlash; }
    public int getEntryResScanFlash() { return entryResScanFlash; }
    public int getExitScanFlash() { return exitScanFlash; }
    public int getExitLockAlarmFlash() { return exitLockAlarmFlash; }
    public int getRampFloor2Pulse() { return rampFloor2Pulse; }
    public boolean isRampFloor2Entering() { return rampFloor2Entering; }
    public int getRampFloor3Pulse() { return rampFloor3Pulse; }
    public boolean isRampFloor3Entering() { return rampFloor3Entering; }
    public String getLastHardwareTelemetry() { return lastHardwareTelemetry; }

    public int getEntryQueueCount() {
        return (int) activeEntities.stream()
                .filter(e -> e.getPhase() == SimVehicleEntity.Phase.APPROACHING_ENTRY
                        || e.getPhase() == SimVehicleEntity.Phase.AT_ENTRY_SCAN)
                .count();
    }

    public int getExitQueueCount() {
        return (int) activeEntities.stream()
                .filter(e -> e.getPhase() == SimVehicleEntity.Phase.DRIVING_TO_EXIT
                        || e.getPhase() == SimVehicleEntity.Phase.AT_EXIT_SCAN)
                .count();
    }

    private void syncExistingActiveSessions() {
        LocalDateTime now = simClock.getCurrentTime();
        for (ParkingSession s : parkingService.getAllActiveSessions()) {
            String plate = s.getLicensePlate();
            if (!scheduledExitsByPlate.containsKey(plate)) {
                int extra = 20 + random.nextInt(120);
                scheduledExitsByPlate.put(plate, now.plusMinutes(extra));
            }
        }
    }

    private void autoFocusFloor(int floor) {
        if (onAutoFocusFloor != null && floor >= 1 && floor <= 3) {
            onAutoFocusFloor.accept(floor);
        }
    }

    // --------------------------------------------------------- 5 Kịch bản Demo 1 chạm (tự focus đúng tầng!)

    public void triggerDemoResident2FaAndLock() {
        LocalDateTime now = simClock.getCurrentTime();
        Optional<Subscription> candidate = parkingService.getAllSubscriptions().stream()
                .filter(s -> s.getCustomerType() == CustomerType.RESIDENT && s.isValidAt(now))
                .filter(s -> parkingService.findSessionForQuery(s.getLicensePlate()) == null)
                .filter(s -> !isVehicleAlreadyAnimated(s.getLicensePlate()))
                .findFirst();
        if (candidate.isPresent()) {
            Subscription sub = candidate.get();
            Vehicle v = VehicleFactory.createVehicle(sub.getVehicleType(), sub.getLicensePlate());
            autoFocusFloor(v.requiredSize() == SpotSize.SMALL ? 1 : 2);
            spawnEnteringVehicle(v, CustomerType.RESIDENT, sub.getCardId(), null, true, false);
            lastHardwareTelemetry = "[DEMO 2FA] Cư dân " + sub.getApartmentCode() + " (" + sub.getLicensePlate()
                    + ") đang tiến vào làn 2FA quẹt thẻ " + sub.getCardId();
        } else {
            triggerDemoVehicleLockTheftBlock();
        }
    }

    public void triggerDemoEvCharging() {
        Vehicle ev = new ElectricCar(VehicleFactory.randomLicensePlate(SpotSize.MEDIUM, true, random));
        autoFocusFloor(2); // Ô sạc ô tô điện ở Tầng 2 (F2-21..F2-25)
        spawnEnteringVehicle(ev, CustomerType.TRANSIENT, null, null, false, false);
        lastHardwareTelemetry = "[DEMO EV] Ô tô điện " + ev.getLicensePlate() + " tiến vào -> ưu tiên ô sạc Tầng 2 & quẹt trụ sạc!";
    }

    public void triggerDemoVipOrPreBooking() {
        LocalDateTime now = simClock.getCurrentTime();
        Optional<Subscription> vip = parkingService.getAllSubscriptions().stream()
                .filter(s -> s.getCustomerType() == CustomerType.VIP && s.isValidAt(now))
                .filter(s -> parkingService.findSessionForQuery(s.getLicensePlate()) == null)
                .filter(s -> !isVehicleAlreadyAnimated(s.getLicensePlate()))
                .findFirst();
        if (vip.isPresent()) {
            Subscription sub = vip.get();
            Vehicle v = VehicleFactory.createVehicle(sub.getVehicleType(), sub.getLicensePlate());
            autoFocusFloor(2); // Ô VIP cố định ở Tầng 2 (F2-16..F2-20)
            spawnEnteringVehicle(v, CustomerType.VIP, sub.getCardId(), null, true, false);
            lastHardwareTelemetry = "[DEMO VIP] Xe VIP " + sub.getLicensePlate() + " đang tới làn 2FA để hạ khóa gập " + sub.getAssignedSpotId();
            return;
        }
        String plate = VehicleFactory.randomLicensePlate(SpotSize.MEDIUM, false, random);
        try {
            Reservation r = parkingService.createReservation(plate, "CAR", false, now, 30);
            autoFocusFloor(1); // Ô Đặt chỗ trước ở Tầng 1 (F1-17..F1-20)
            Vehicle v = VehicleFactory.createVehicle("CAR", plate);
            spawnEnteringVehicle(v, CustomerType.PRE_BOOKING, r.getBookingCode(), r.getBookingCode(), false, false);
            lastHardwareTelemetry = "[DEMO ĐẶT CHỖ] Đơn " + r.getBookingCode() + " tại " + r.getSpotId() + " — Xe vào hạ khóa gập!";
        } catch (RuntimeException ex) {
            lastHardwareTelemetry = "[DEMO ĐẶT CHỖ] " + ex.getMessage();
        }
    }

    public void triggerDemoRogueViolation() {
        Vehicle rogueCar = VehicleFactory.createVehicle(SpotSize.MEDIUM,
                VehicleFactory.randomLicensePlate(SpotSize.MEDIUM, false, random), false);
        autoFocusFloor(2);
        spawnEnteringVehicle(rogueCar, CustomerType.TRANSIENT, null, null, false, true);
        lastHardwareTelemetry = "[DEMO VI PHẠM] Xe xăng " + rogueCar.getLicensePlate() + " đang chạy vào (kịch bản đỗ sai / cướp ô EV-Đặt trước)!";
    }

    public void triggerDemoVehicleLockTheftBlock() {
        LocalDateTime now = simClock.getCurrentTime();
        List<ParkingSession> active = parkingService.getAllActiveSessions();
        if (active.isEmpty()) {
            lastHardwareTelemetry = "[DEMO LOCK] Chưa có xe nào trong bãi để bật Vehicle Lock!";
            return;
        }
        ParkingSession victim = active.stream()
                .filter(s -> !isVehicleAlreadyAnimated(s.getLicensePlate()))
                .filter(s -> s.getCustomerType() == CustomerType.RESIDENT || s.getCustomerType() == CustomerType.VIP)
                .findFirst()
                .orElseGet(() -> active.stream()
                        .filter(s -> !isVehicleAlreadyAnimated(s.getLicensePlate()))
                        .findFirst().orElse(active.get(0)));
        autoFocusFloor(victim.getFloorNumber());
        parkingService.lockSessionTemporarilyForDemo(victim.getLicensePlate(), now, "Demo bật Vehicle Lock chống trộm (tạm thời)");
        spawnExitingVehicle(victim, true);
        lastHardwareTelemetry = "[DEMO CHỐNG TRỘM] Bật Vehicle Lock tạm cho " + victim.getLicensePlate() + " -> Thử chạy ra cổng ra!";
    }

    // --------------------------------------------------------- Logic Tick

    private void onLogicTick() {
        simClock.advance(speedFactor);
        LocalDateTime now = simClock.getCurrentTime();
        parkingService.tick(now);

        double hourFactor = WhatIfRoiSimulator.hourlyDemandFactor(now.getHour());
        double arrivalProb = Math.min(0.82, 0.36 * hourFactor * scenario.getDemandMultiplier());

        int maxQueue = reversibleLanesEnabled && now.getHour() >= 7 && now.getHour() <= 10 ? 7 : 5;
        if (activeEntities.size() < MAX_ACTIVE_ANIM_VEHICLES && random.nextDouble() < arrivalProb) {
            if (getEntryQueueCount() >= maxQueue) {
                Vehicle balked = VehicleFactory.randomVehicle(random);
                parkingService.getStats().recordQueueBalk(balked);
                lastHardwareTelemetry = "[HÀNG ĐỢI DÀI] Xe " + balked.getLicensePlate() + " bỏ đi (Balking) do kẹt barie vào!";
            } else {
                spawnNextRealisticArrival(now);
            }
        }

        // Đặt chỗ trước (70% đến đúng giờ, 30% thành No-Show tự hủy thu cọc)
        if (random.nextDouble() < 0.06) {
            long activeResCount = parkingService.getAllReservations().stream().filter(Reservation::isActive).count();
            if (activeResCount < 2) {
                String plate = VehicleFactory.randomLicensePlate(SpotSize.MEDIUM, false, random);
                try {
                    Reservation r = parkingService.createReservation(plate, "CAR", false, now, 25);
                    lastHardwareTelemetry = "[ĐẶT CHỖ] Đơn " + r.getBookingCode() + " giữ ô " + r.getSpotId() + " (" + plate + ") trong 25p";
                    if (random.nextDouble() < 0.70) {
                        Vehicle bookedCar = VehicleFactory.createVehicle("CAR", plate);
                        spawnEnteringVehicle(bookedCar, CustomerType.PRE_BOOKING, r.getBookingCode(), r.getBookingCode(), false, false);
                    }
                } catch (RuntimeException ignored) {
                }
            }
        }

        List<String> duePlates = new ArrayList<>();
        for (Map.Entry<String, LocalDateTime> entry : scheduledExitsByPlate.entrySet()) {
            if (!now.isBefore(entry.getValue())) {
                duePlates.add(entry.getKey());
            }
        }
        for (String plate : duePlates) {
            scheduledExitsByPlate.remove(plate);
            ParkingSession session = parkingService.findSessionForQuery(plate);
            if (session != null && !isVehicleAlreadyAnimated(plate)) {
                if (session.getCustomerType() == CustomerType.TRANSIENT && session.getPaidAt() == null
                        && random.nextDouble() < parkingService.getHardwareCapabilities().payOnFootAdoptionRate()) {
                    try {
                        parkingService.payOnFoot(plate, PaymentMethod.QR_TRANSFER,
                                random.nextDouble() < 0.25 ? "MALL2H" : null, now);
                    } catch (RuntimeException ignored) {
                    }
                }
                spawnExitingVehicle(session, false);
            }
        }
    }

    private void spawnNextRealisticArrival(LocalDateTime now) {
        int roll = random.nextInt(100);
        if (roll < 22) {
            List<Subscription> candidates = parkingService.getAllSubscriptions().stream()
                    .filter(s -> parkingService.findSessionForQuery(s.getLicensePlate()) == null)
                    .filter(s -> !isVehicleAlreadyAnimated(s.getLicensePlate()))
                    .toList();
            if (!candidates.isEmpty()) {
                Subscription chosen = candidates.get(random.nextInt(candidates.size()));
                Vehicle v = VehicleFactory.createVehicle(chosen.getVehicleType(), chosen.getLicensePlate());
                spawnEnteringVehicle(v, chosen.getCustomerType(), chosen.getCardId(), null, true, false);
                return;
            }
        }
        if (roll >= 22 && roll < 26) {
            List<BlacklistEntry> bl = parkingService.getBlacklist();
            if (!bl.isEmpty()) {
                BlacklistEntry entry = bl.get(random.nextInt(bl.size()));
                if (!isVehicleAlreadyAnimated(entry.getLicensePlate())) {
                    Vehicle v = VehicleFactory.createVehicle("CAR", entry.getLicensePlate());
                    spawnEnteringVehicle(v, CustomerType.TRANSIENT, null, null, false, false);
                    return;
                }
            }
        }
        Vehicle incoming = VehicleFactory.randomVehicle(random);
        if (isVehicleAlreadyAnimated(incoming.getLicensePlate())) return;
        boolean rogue = !incoming.isElectric() && random.nextDouble() < 0.11;
        spawnEnteringVehicle(incoming, CustomerType.TRANSIENT, null, null, false, rogue);
    }

    public boolean isVehicleAlreadyAnimated(String plate) {
        String c = Vehicle.canonicalPlate(plate);
        return activeEntities.stream().anyMatch(e -> e.getVehicle().getCanonicalPlate().equals(c));
    }

    public boolean spawnEnteringVehicle(Vehicle vehicle,
                                        CustomerType type,
                                        String cardId,
                                        String bookingCode,
                                        boolean useResidentLane,
                                        boolean rogue) {
        if (vehicle == null || isVehicleAlreadyAnimated(vehicle.getLicensePlate())) {
            return false;
        }
        double laneY = useResidentLane ? 345.0 : 155.0;
        double minX = 18.0;
        for (SimVehicleEntity other : activeEntities) {
            if (other.isEntering() && other.isUseResidentLane() == useResidentLane
                    && (other.getPhase() == SimVehicleEntity.Phase.APPROACHING_ENTRY
                    || other.getPhase() == SimVehicleEntity.Phase.AT_ENTRY_SCAN)) {
                minX = Math.min(minX, other.getX() - QUEUE_HEADWAY_PX);
            }
        }
        SimVehicleEntity entity = new SimVehicleEntity(
                entitySeq.getAndIncrement(), vehicle, type, cardId, bookingCode,
                true, useResidentLane, rogue, minX, laneY);
        entity.setActionBubble(useResidentLane ? "[2FA] Tới làn thẻ..." : "[LPR] Tới làn vé...", false);
        entity.addWaypoint(145.0, laneY);
        activeEntities.add(entity);
        return true;
    }

    public boolean spawnExitingVehicle(ParkingSession session, boolean forceLockTest) {
        if (session == null || isVehicleAlreadyAnimated(session.getLicensePlate())) {
            return false;
        }
        Vehicle v = VehicleFactory.createVehicle(session.getVehicleType(), session.getLicensePlate());
        double[] spotPos = computeSpotCanvasCoords(session.getSpotId());
        boolean useResGate = session.getCustomerType() == CustomerType.RESIDENT
                || session.getCustomerType() == CustomerType.VIP;
        SimVehicleEntity entity = new SimVehicleEntity(
                entitySeq.getAndIncrement(), v, session.getCustomerType(),
                session.getCardId(), session.getTicketCode(),
                false, useResGate, false, spotPos[0], spotPos[1]);
        entity.setTargetFloor(session.getFloorNumber());
        entity.setTargetSpotId(session.getSpotId());
        entity.setForceLockTest(forceLockTest);
        double exitY = useResGate ? 345.0 : 155.0;
        entity.setActionBubble(session.getPaidAt() != null ? "[Pay-on-Foot] Ra cổng" : "Rời ô " + session.getSpotId(), false);
        entity.addWaypoint(765.0, spotPos[1]);
        entity.addWaypoint(765.0, exitY);
        entity.addWaypoint(838.0, exitY);
        activeEntities.add(entity);
        return true;
    }

    // --------------------------------------------------------- 30 FPS Animation with Headway Queue Control

    private void onAnimFrame() {
        double closeStep = 0.030 * parkingService.getHardwareCapabilities().barrierSpeedMultiplier();
        entryGuestBarrier = Math.max(0.0, entryGuestBarrier - closeStep);
        entryResBarrier = Math.max(0.0, entryResBarrier - closeStep);
        exit1Barrier = Math.max(0.0, exit1Barrier - closeStep);
        exit2Barrier = Math.max(0.0, exit2Barrier - closeStep);
        if (entryGuestScanFlash > 0) entryGuestScanFlash--;
        if (entryResScanFlash > 0) entryResScanFlash--;
        if (exitScanFlash > 0) exitScanFlash--;
        if (exitLockAlarmFlash > 0) exitLockAlarmFlash--;
        if (rampFloor2Pulse > 0) rampFloor2Pulse--;
        if (rampFloor3Pulse > 0) rampFloor3Pulse--;

        double speedMult = Math.min(2.4, 0.9 + speedFactor * 0.3);
        Iterator<SimVehicleEntity> it = activeEntities.iterator();
        while (it.hasNext()) {
            SimVehicleEntity entity = it.next();
            // Giữ khoảng cách an toàn khi xếp hàng trước barie vào/ra (không chồng đè xe!)
            if (isBlockedByVehicleAhead(entity)) {
                continue;
            }
            boolean arrived = entity.stepMovement(speedMult);
            if (!arrived) continue;

            handleEntityReachedWaypoint(entity);
            if (entity.getPhase() == SimVehicleEntity.Phase.FINISHED) {
                activeEntities.remove(entity);
            }
        }

        if (onAnimationFrame != null) {
            onAnimationFrame.run();
        }
    }

    private boolean isBlockedByVehicleAhead(SimVehicleEntity e) {
        if (e.getPhase() == SimVehicleEntity.Phase.APPROACHING_ENTRY) {
            for (SimVehicleEntity other : activeEntities) {
                if (other == e) continue;
                if (other.isEntering() && other.isUseResidentLane() == e.isUseResidentLane()
                        && (other.getPhase() == SimVehicleEntity.Phase.APPROACHING_ENTRY
                        || other.getPhase() == SimVehicleEntity.Phase.AT_ENTRY_SCAN)
                        && other.getX() > e.getX()
                        && (other.getX() - e.getX()) < QUEUE_HEADWAY_PX) {
                    return true;
                }
            }
        } else if (e.getPhase() == SimVehicleEntity.Phase.DRIVING_TO_EXIT && e.getX() > 755.0) {
            for (SimVehicleEntity other : activeEntities) {
                if (other == e) continue;
                if (!other.isEntering() && other.isUseResidentLane() == e.isUseResidentLane()
                        && (other.getPhase() == SimVehicleEntity.Phase.DRIVING_TO_EXIT
                        || other.getPhase() == SimVehicleEntity.Phase.AT_EXIT_SCAN)
                        && other.getX() > e.getX()
                        && Math.abs(other.getY() - e.getY()) < 22.0
                        && (other.getX() - e.getX()) < QUEUE_HEADWAY_PX) {
                    return true;
                }
            }
        }
        return false;
    }

    private void handleEntityReachedWaypoint(SimVehicleEntity e) {
        LocalDateTime now = simClock.getCurrentTime();
        switch (e.getPhase()) {
            case APPROACHING_ENTRY -> {
                e.setPhase(SimVehicleEntity.Phase.AT_ENTRY_SCAN);
                double entrySec = parkingService.getHardwareCapabilities().entryGateServiceSeconds();
                int pause = (int) Math.round(entrySec * 3.2);
                e.setPauseFramesRemaining(Math.max(8, pause / Math.max(1, speedFactor)));
                if (e.isUseResidentLane()) {
                    entryResScanFlash = 24;
                    e.setActionBubble("[2FA] Quẹt " + (e.getCardId() != null ? e.getCardId() : "THẺ") + " + LPR", false);
                } else {
                    entryGuestScanFlash = 24;
                    String label = (e.getBookingCode() != null)
                            ? "[BOOK] " + e.getBookingCode() + " + LPR"
                            : "[LPR] Quét biển + Cấp vé";
                    e.setActionBubble(label, false);
                }
            }
            case AT_ENTRY_SCAN -> {
                ParkingService.CheckInOutcome outcome;
                try {
                    outcome = parkingService.checkInDetailed(new ParkingService.CheckInRequest(
                            e.getVehicle(), now, e.getCardId(), e.getBookingCode(), null, e.isSimulateRogue(), true));
                } catch (RuntimeException ex) {
                    outcome = new ParkingService.CheckInOutcome(false, null, null, ex.getMessage(), "ERR");
                }

                if (outcome.success() && outcome.assignedSpot() != null) {
                    e.setGateApproved(true);
                    ParkingSpot spot = outcome.assignedSpot();
                    ParkingSession sess = outcome.session();
                    e.setTargetFloor(spot.getFloor());
                    e.setTargetSpotId(spot.getSpotId());

                    if (e.isUseResidentLane()) entryResBarrier = 1.0;
                    else entryGuestBarrier = 1.0;

                    if (spot.getFloor() == 2) {
                        rampFloor2Pulse = 28;
                        rampFloor2Entering = true;
                    } else if (spot.getFloor() == 3) {
                        rampFloor3Pulse = 28;
                        rampFloor3Entering = true;
                    }

                    int stayMins = 30 + random.nextInt(140);
                    scheduledExitsByPlate.put(sess.getLicensePlate(), now.plusMinutes(stayMins));

                    if ((sess.getCustomerType() == CustomerType.RESIDENT || sess.getCustomerType() == CustomerType.VIP)
                            && random.nextDouble() < 0.20) {
                        parkingService.toggleVehicleLockByOwnerApp(sess.getLicensePlate(), true, now, "Cư dân bật Vehicle Lock qua App");
                    }

                    double[] spotXY = computeSpotCanvasCoords(spot.getSpotId());
                    e.setPhase(SimVehicleEntity.Phase.DRIVING_TO_SPOT);
                    e.addWaypoint(238.0, e.getY());
                    e.addWaypoint(238.0, spotXY[1]);
                    e.addWaypoint(spotXY[0], spotXY[1]);

                    boolean isViolation = spot.getStatus() == SpotStatus.VIOLATION;
                    String moveBubble = isViolation
                            ? "[!] " + sess.getViolationType() + " -> " + spot.getSpotId()
                            : (spot.hasEvCharger() && e.getVehicle().isElectric()
                            ? "[EV] Tới trụ sạc " + spot.getSpotId()
                            : (spot.hasFloorLock() ? "[VIP] Hạ khóa " + spot.getSpotId()
                            : "-> Đỗ " + spot.getSpotId()));
                    e.setActionBubble(moveBubble, isViolation);
                    lastHardwareTelemetry = "[" + outcome.gateActionTag() + "] " + e.getVehicle().getLicensePlate()
                            + " -> Ô " + spot.getSpotId() + " (Tầng " + spot.getFloor() + ")";
                } else {
                    e.setGateApproved(false);
                    e.setPhase(SimVehicleEntity.Phase.REJECTED_UTURN);
                    e.setActionBubble("[X] " + outcome.gateActionTag(), true);
                    e.addWaypoint(110.0, e.getY() + 34.0);
                    e.addWaypoint(-45.0, e.getY() + 34.0);
                    lastHardwareTelemetry = "[CHẶN CỔNG] " + e.getVehicle().getLicensePlate() + " — " + outcome.message();
                }
            }
            case DRIVING_TO_SPOT -> {
                e.setPhase(SimVehicleEntity.Phase.AT_SPOT_ACTION);
                e.setPauseFramesRemaining(Math.max(10, 18 / Math.max(1, speedFactor)));
                ParkingSpot spot = parkingService.findSpotById(e.getTargetSpotId()).orElse(null);
                if (spot != null && spot.hasEvCharger() && e.getVehicle().isElectric()) {
                    e.setActionBubble("[EV] Quẹt trụ sạc " + spot.getSpotId(), false);
                } else if (spot != null && spot.hasFloorLock()) {
                    e.setActionBubble("[OK] Khóa gập đã hạ · " + spot.getSpotId(), false);
                } else if (spot != null && spot.getStatus() == SpotStatus.VIOLATION) {
                    e.setActionBubble("[!] VI PHẠM TẠI " + spot.getSpotId(), true);
                } else {
                    e.setActionBubble("[OK] Đã đỗ " + e.getTargetSpotId(), false);
                }
            }
            case AT_SPOT_ACTION -> e.setPhase(SimVehicleEntity.Phase.FINISHED);

            case DRIVING_TO_EXIT -> {
                e.setPhase(SimVehicleEntity.Phase.AT_EXIT_SCAN);
                double exitSec = parkingService.getHardwareCapabilities().exitGateServiceSeconds();
                int pause = (int) Math.round(exitSec * 3.0);
                e.setPauseFramesRemaining(Math.max(8, pause / Math.max(1, speedFactor)));
                exitScanFlash = 24;
                e.setActionBubble(e.isUseResidentLane() ? "[2FA] Ra + Check Lock" : "[LPR] Kiểm tra & Thu phí", false);
            }
            case AT_EXIT_SCAN -> {
                ParkingSession active = parkingService.findSessionForQuery(e.getVehicle().getLicensePlate());
                if (active == null) {
                    e.setPhase(SimVehicleEntity.Phase.FINISHED);
                    return;
                }
                PaymentMethod pm = (active.getCustomerType() == CustomerType.RESIDENT || active.getCustomerType() == CustomerType.VIP)
                        ? PaymentMethod.MONTHLY_PASS
                        : (active.getPaidAt() != null ? active.getPaymentMethod()
                        : (random.nextDouble() < 0.65 ? PaymentMethod.QR_TRANSFER : PaymentMethod.CASH));
                boolean lostTicket = active.getCustomerType() == CustomerType.TRANSIENT && random.nextDouble() < 0.03;

                ParkingService.CheckOutOutcome out;
                try {
                    out = parkingService.checkOutDetailed(new ParkingService.CheckOutRequest(
                            active.getLicensePlate(), now, null, active.getVoucherCode(),
                            lostTicket, pm, false, parkingService.getCurrentOperatorRole(), null));
                } catch (RuntimeException ex) {
                    lastHardwareTelemetry = "[LỖI CỔNG RA] " + active.getLicensePlate() + " — " + ex.getMessage();
                    e.setPhase(SimVehicleEntity.Phase.FINISHED);
                    return;
                }

                if (out.blockedByVehicleLock()) {
                    exitLockAlarmFlash = 45;
                    e.setPhase(SimVehicleEntity.Phase.REJECTED_UTURN);
                    e.setActionBubble("[LOCK!] VEHICLE LOCK CHẶN RA!", true);
                    double[] backPos = computeSpotCanvasCoords(active.getSpotId());
                    e.addWaypoint(765.0, e.getY());
                    e.addWaypoint(backPos[0], backPos[1]);
                    lastHardwareTelemetry = "[BÁO ĐỘNG CHỐNG TRỘM] " + active.getLicensePlate() + " bật Vehicle Lock -> Barie KHÓA CỨNG!";
                    if (!e.isForceLockTest()) {
                        scheduledExitsByPlate.put(active.getLicensePlate(), now.plusMinutes(25));
                    }
                } else if (out.success()) {
                    if (e.isUseResidentLane()) exit2Barrier = 1.0;
                    else exit1Barrier = 1.0;

                    if (e.getTargetFloor() == 2) {
                        rampFloor2Pulse = 28;
                        rampFloor2Entering = false;
                    } else if (e.getTargetFloor() == 3) {
                        rampFloor3Pulse = 28;
                        rampFloor3Entering = false;
                    }
                    long gateFee = out.receipt() != null ? out.receipt().getTotalPayableVnd()
                            : (out.session().getFee() != null ? out.session().getFee() : 0L);
                    e.setPhase(SimVehicleEntity.Phase.EXITING_OUT);
                    e.setActionBubble(active.getPaidAt() != null && gateFee == 0
                            ? "[OK] PoF · 0 ₫" : "[OK] Thu " + UiTheme.formatVnd(gateFee), false);
                    e.addWaypoint(CANVAS_W + 60.0, e.getY());
                    lastHardwareTelemetry = "[RA CỔNG] " + active.getLicensePlate() + " rời " + active.getSpotId()
                            + " · Thu tại cổng: " + UiTheme.formatVnd(gateFee);
                } else {
                    e.setPhase(SimVehicleEntity.Phase.FINISHED);
                }
            }
            case REJECTED_UTURN -> {
                // Nếu là xe trong mô phỏng bình thường bị chặn bởi Vehicle Lock (không phải nút demo cố tình), chủ xe mở trên App sau khi lùi về ô
                if (!e.isEntering() && !e.isForceLockTest()) {
                    ParkingSession active = parkingService.findSessionForQuery(e.getVehicle().getLicensePlate());
                    if (active != null && active.isVehicleLocked()) {
                        parkingService.toggleVehicleLockByOwnerApp(active.getLicensePlate(), false, now, "Chính chủ mở khóa trên App sau cảnh báo");
                    }
                }
                e.setPhase(SimVehicleEntity.Phase.FINISHED);
            }
            case EXITING_OUT -> e.setPhase(SimVehicleEntity.Phase.FINISHED);
            default -> e.setPhase(SimVehicleEntity.Phase.FINISHED);
        }
    }

    public static double[] computeSpotCanvasCoords(String spotId) {
        int index = 0;
        if (spotId != null && spotId.contains("-")) {
            try {
                index = Math.max(0, Integer.parseInt(spotId.substring(spotId.indexOf('-') + 1)) - 1);
            } catch (NumberFormatException ignored) {
            }
        }
        int cols = 5;
        int row = index / cols;
        int col = index % cols;
        double startX = 305.0;
        double startY = 102.0;
        double cellW = 88.0;
        double cellH = 74.0;
        return new double[]{startX + col * cellW + 40.0, startY + row * cellH + 32.0};
    }
}
