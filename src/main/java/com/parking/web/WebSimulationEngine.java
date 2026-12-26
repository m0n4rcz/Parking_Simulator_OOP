package com.parking.web;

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

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Động cơ mô phỏng thực thể thực headless (không phụ thuộc Swing) phục vụ Web Digital Twin 2D.
 * Chạy trên hệ tọa độ 1000 x 520 đồng nhất với bản desktop; đọc trực tiếp tốc độ barie,
 * thời gian quét cổng và tỷ lệ Pay-on-Foot từ cấu hình phần cứng thực của ParkingService.
 */
public class WebSimulationEngine {
    public static final double CANVAS_W = 1000.0;
    public static final double CANVAS_H = 520.0;
    private static final int MAX_ACTIVE_ENTITIES = 14;
    private static final double QUEUE_HEADWAY_PX = 48.0;

    public enum Phase {
        APPROACHING_ENTRY, AT_ENTRY_SCAN, DRIVING_TO_SPOT, AT_SPOT_ACTION,
        DRIVING_TO_EXIT, AT_EXIT_SCAN, EXITING_OUT, REJECTED_UTURN, FINISHED
    }

    public static final class MovingEntity {
        final long id;
        final Vehicle vehicle;
        final CustomerType customerType;
        final String cardId;
        final String bookingCode;
        boolean entering;
        final boolean useResidentLane;
        final int laneIndex;
        final boolean simulateRogue;
        String preferredSpotId;
        boolean forceLockTest;

        Phase phase;
        double x;
        double y;
        double angleRad;
        int targetFloor = 1;
        String targetSpotId;
        String actionBubble;
        boolean bubbleAlert;
        int pauseFramesRemaining;
        final Deque<double[]> waypoints = new ArrayDeque<>();

        MovingEntity(long id, Vehicle vehicle, CustomerType customerType, String cardId, String bookingCode,
                     boolean entering, boolean useResidentLane, int laneIndex, boolean simulateRogue, double startX, double startY) {
            this.id = id;
            this.vehicle = vehicle;
            this.customerType = customerType != null ? customerType : CustomerType.TRANSIENT;
            this.cardId = cardId;
            this.bookingCode = bookingCode;
            this.entering = entering;
            this.useResidentLane = useResidentLane;
            this.laneIndex = Math.max(0, laneIndex);
            this.simulateRogue = simulateRogue;
            this.x = startX;
            this.y = startY;
            this.phase = entering ? Phase.APPROACHING_ENTRY : Phase.DRIVING_TO_EXIT;
        }

        void addWaypoint(double wx, double wy) {
            waypoints.addLast(new double[]{wx, wy});
        }

        boolean stepMovement(double speedMult) {
            if (pauseFramesRemaining > 0) {
                pauseFramesRemaining--;
                return pauseFramesRemaining == 0;
            }
            if (waypoints.isEmpty()) return true;
            double[] target = waypoints.peekFirst();
            double dx = target[0] - x;
            double dy = target[1] - y;
            double dist = Math.hypot(dx, dy);
            double step = (vehicle.requiredSize() == SpotSize.SMALL ? 6.8 : 5.4) * speedMult;
            if (dist <= step) {
                x = target[0];
                y = target[1];
                waypoints.pollFirst();
                return waypoints.isEmpty();
            }
            angleRad = Math.atan2(dy, dx);
            x += (dx / dist) * step;
            y += (dy / dist) * step;
            return false;
        }

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("plate", vehicle.getLicensePlate());
            m.put("vehicleType", vehicle.getVehicleType());
            m.put("size", vehicle.requiredSize().name());
            m.put("electric", vehicle.isElectric());
            m.put("customerType", customerType.name());
            m.put("phase", phase.name());
            m.put("x", Math.round(x * 10.0) / 10.0);
            m.put("y", Math.round(y * 10.0) / 10.0);
            m.put("angleRad", Math.round(angleRad * 1000.0) / 1000.0);
            m.put("targetFloor", targetFloor);
            m.put("targetSpotId", targetSpotId);
            m.put("entering", entering);
            m.put("useResidentLane", useResidentLane);
            m.put("laneIndex", laneIndex);
            m.put("bubble", actionBubble != null ? actionBubble : vehicle.getLicensePlate());
            m.put("bubbleAlert", bubbleAlert);
            return m;
        }
    }

    private final ParkingService parkingService;
    private final SimClock simClock;
    private final Random random = new Random();
    private final AtomicLong seq = new AtomicLong(1L);
    private final Map<String, LocalDateTime> scheduledExitsByPlate = new HashMap<>();
    private final CopyOnWriteArrayList<MovingEntity> activeEntities = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService scheduler;

    private volatile boolean running = false;
    private volatile int speedFactor = 1;
    private volatile WhatIfRoiSimulator.TrafficScenario scenario = WhatIfRoiSimulator.TrafficScenario.OFFICE_WEEKDAY;
    private volatile boolean reversibleLanesEnabled = true;

    // Guided visual 1-day simulation state
    private volatile boolean guidedActive = false;
    private volatile boolean guidedCompleted = false;
    private volatile String guidedConfigName = "";
    private volatile LocalDateTime guidedStartTime = null;
    private volatile int guidedTargetHours = 12;
    private volatile int guidedProgressPct = 0;
    private volatile double guidedElapsedHours = 0.0;
    private volatile int guidedStartServed = 0;
    private volatile int guidedStartBalked = 0;
    private volatile double guidedStartEvKwh = 0.0;
    private volatile long guidedStartRevenue = 0L;
    private volatile int guidedLiveServed = 0;
    private volatile int guidedLiveBalked = 0;
    private volatile double guidedLiveEvKwh = 0.0;
    private volatile long guidedLiveRevenue = 0L;
    private volatile int guidedCompletedRunId = 0;
    private volatile Runnable onGuidedCompleteCallback = null;

    private static final int MAX_LANES = 8;
    private static final int MAX_FLOORS = 6;
    private final double[] entryBarriers = new double[MAX_LANES];
    private final double[] exitBarriers = new double[MAX_LANES];
    private final int[] entryScanFlashes = new int[MAX_LANES];
    private final int[] exitScanFlashes = new int[MAX_LANES];
    private final int[] floorRampPulses = new int[MAX_FLOORS + 1];
    private final boolean[] floorRampEntering = new boolean[MAX_FLOORS + 1];
    private volatile int exitLockAlarmFlash = 0;
    private volatile int lastDemoFocusFloor = 0;
    private volatile long demoFocusSeq = 0;
    private volatile String lastTelemetry = "Hệ thống sẵn sàng.";
    private volatile Map<String, Object> lastDecision = createDecision(
            "info", "Sẵn sàng", "—", "—", 1,
            List.of("Chọn tình huống thử nhanh hoặc mở Điều khiển cổng để cho xe vào, ra."));

    private final CopyOnWriteArrayList<Map<String, Object>> liveLogs = new CopyOnWriteArrayList<>();

    private static Map<String, Object> createDecision(String tone, String title, String plate, String spotId, int floor, List<String> steps) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tone", tone);
        m.put("title", title);
        m.put("plate", plate);
        m.put("spotId", spotId);
        m.put("floor", floor);
        m.put("steps", steps);
        return m;
    }

    private void resetBarrierAndFlashArrays() {
        for (int i = 0; i < MAX_LANES; i++) {
            entryBarriers[i] = 0.0;
            exitBarriers[i] = 0.0;
            entryScanFlashes[i] = 0;
            exitScanFlashes[i] = 0;
        }
        for (int f = 0; f <= MAX_FLOORS; f++) {
            floorRampPulses[f] = 0;
            floorRampEntering[f] = true;
        }
        exitLockAlarmFlash = 0;
    }

    public synchronized void resetEntitiesForLayoutChange() {
        activeEntities.clear();
        scheduledExitsByPlate.clear();
        resetBarrierAndFlashArrays();
        int totalSpots = parkingService.getAllSpots().size();
        int floors = parkingService.getConfiguredFloorCount();
        int entries = parkingService.getEntryLaneCount();
        int exits = parkingService.getExitLaneCount();
        lastTelemetry = String.format("Đã cập nhật sơ đồ: %d ô · %d tầng · %d làn vào / %d làn ra.",
                totalSpots, floors, entries, exits);
        pushLog("INFO", lastTelemetry);
    }

    public synchronized void clearForDemoReset() {
        running = false;
        guidedActive = false;
        guidedCompleted = false;
        guidedProgressPct = 0;
        guidedElapsedHours = 0.0;
        guidedCompletedRunId = 0;
        onGuidedCompleteCallback = null;
        activeEntities.clear();
        scheduledExitsByPlate.clear();
        liveLogs.clear();
        resetBarrierAndFlashArrays();
        lastTelemetry = "Đã đặt lại bãi xe về trạng thái ban đầu: 8 xe đang gửi, 3/5 trụ sạc còn trống.";
        lastDecision = createDecision(
                "ok", "Đã đặt lại dữ liệu bãi xe", "—", "F2-23", 2,
                List.of("8 xe đang gửi, 3 trụ sạc xe điện còn trống ở tầng 2, 1 đơn đặt chỗ trước ở tầng 1."));
        focusDemoFloor(2);
        pushLog("INFO", lastTelemetry);
    }

    public void setCustomDecision(String tone, String title, String plate, String spotId, int floor, List<String> steps) {
        this.lastDecision = createDecision(tone, title, plate, spotId, floor, steps);
        this.lastTelemetry = title + (spotId != null && !spotId.isBlank() ? " (" + spotId + ")" : "");
    }

    public WebSimulationEngine(ParkingService parkingService, SimClock simClock) {
        this.parkingService = Objects.requireNonNull(parkingService, "parkingService không được null");
        this.simClock = Objects.requireNonNull(simClock, "simClock không được null");
        this.scheduler = Executors.newScheduledThreadPool(2, r -> {
            Thread t = new Thread(r, "web-sim-worker");
            t.setDaemon(true);
            return t;
        });
        this.scheduler.scheduleAtFixedRate(this::safeAnimTick, 50, 50, TimeUnit.MILLISECONDS);
        this.scheduler.scheduleAtFixedRate(this::safeLogicTick, 600, 600, TimeUnit.MILLISECONDS);
        pushLog("INFO", "Hệ thống đã sẵn sàng.");
    }

    public synchronized void start() {
        LocalDateTime now = simClock.getCurrentTime();
        for (ParkingSession s : parkingService.getAllActiveSessions()) {
            scheduledExitsByPlate.putIfAbsent(s.getLicensePlate(), now.plusMinutes(20 + random.nextInt(120)));
        }
        running = true;
        lastTelemetry = "Đang chạy mô phỏng (" + speedFactor + "x · " + scenario.getDisplayName() + ").";
        pushLog("INFO", "Bắt đầu mô phỏng tốc độ " + speedFactor + "x.");
    }

    public synchronized void pause() {
        running = false;
        lastTelemetry = "Đã tạm dừng mô phỏng.";
        pushLog("INFO", "Tạm dừng mô phỏng.");
    }

    public synchronized void startGuidedDayRun(String configName, int targetHours, Runnable onComplete) {
        LocalDateTime now = simClock.getCurrentTime();
        for (ParkingSession s : parkingService.getAllActiveSessions()) {
            scheduledExitsByPlate.putIfAbsent(s.getLicensePlate(), now.plusMinutes(25 + random.nextInt(90)));
        }
        var st = parkingService.getStats();
        this.guidedActive = true;
        this.guidedCompleted = false;
        this.guidedConfigName = configName != null && !configName.isBlank() ? configName : "Tùy chỉnh";
        this.guidedTargetHours = Math.max(4, Math.min(24, targetHours));
        this.guidedStartTime = now;
        this.guidedProgressPct = 0;
        this.guidedElapsedHours = 0.0;
        this.guidedStartServed = st.getServedCount();
        this.guidedStartBalked = st.getRejectedCount();
        this.guidedStartEvKwh = st.getTotalEvKwh();
        this.guidedStartRevenue = st.getTotalRevenue();
        this.guidedLiveServed = 0;
        this.guidedLiveBalked = 0;
        this.guidedLiveEvKwh = 0.0;
        this.guidedLiveRevenue = 0L;
        this.guidedCompletedRunId = 0;
        this.onGuidedCompleteCallback = onComplete;
        this.speedFactor = 5;
        this.running = true;
        // Sinh ngay vài xe ban đầu để sơ đồ chuyển động tức thì
        for (int i = 0; i < 3; i++) {
            if (activeEntities.size() < MAX_ACTIVE_ENTITIES) spawnNextArrival();
        }
        lastTelemetry = "Đang mô phỏng 1 ngày vận hành cho cấu hình \"" + this.guidedConfigName + "\".";
        pushLog("INFO", lastTelemetry);
    }

    public synchronized void finishGuidedDayRunNow(int completedRunId) {
        updateGuidedLiveCounters();
        this.guidedActive = false;
        this.guidedCompleted = true;
        this.guidedProgressPct = 100;
        this.guidedElapsedHours = this.guidedTargetHours;
        this.guidedCompletedRunId = completedRunId;
        this.onGuidedCompleteCallback = null;
        this.running = false;
        lastTelemetry = String.format("Hoàn tất lần mô phỏng #%d — đã tổng hợp dữ liệu vận hành và chi phí.", completedRunId);
        pushLog("INFO", lastTelemetry);
    }

    public synchronized void dismissGuidedBanner() {
        this.guidedCompleted = false;
    }

    public Map<String, Object> getGuidedRunSnapshot() {
        Map<String, Object> g = new LinkedHashMap<>();
        g.put("active", guidedActive);
        g.put("completed", guidedCompleted);
        g.put("configName", guidedConfigName);
        g.put("progressPct", guidedProgressPct);
        g.put("elapsedHours", Math.round(guidedElapsedHours * 10.0) / 10.0);
        g.put("targetHours", guidedTargetHours);
        g.put("liveServed", guidedLiveServed);
        g.put("liveBalked", guidedLiveBalked);
        g.put("liveEvKwh", Math.round(guidedLiveEvKwh * 10.0) / 10.0);
        g.put("liveRevenue", guidedLiveRevenue);
        g.put("completedRunId", guidedCompletedRunId);
        return g;
    }

    private void updateGuidedLiveCounters() {
        var st = parkingService.getStats();
        guidedLiveServed = Math.max(0, st.getServedCount() - guidedStartServed);
        guidedLiveBalked = Math.max(0, st.getRejectedCount() - guidedStartBalked);
        guidedLiveEvKwh = Math.max(0.0, st.getTotalEvKwh() - guidedStartEvKwh);
        guidedLiveRevenue = Math.max(0L, st.getTotalRevenue() - guidedStartRevenue);
    }

    public void shutdown() {
        running = false;
        scheduler.shutdownNow();
    }

    public boolean isRunning() { return running; }
    public int getSpeed() { return speedFactor; }
    public void setSpeed(int speed) { this.speedFactor = Math.max(1, Math.min(10, speed)); }
    public WhatIfRoiSimulator.TrafficScenario getScenario() { return scenario; }
    public void setScenario(WhatIfRoiSimulator.TrafficScenario sc) {
        if (sc != null) this.scenario = sc;
    }

    public String getLaneConfigurationLabel() {
        int en = parkingService.getEntryLaneCount();
        int ex = parkingService.getExitLaneCount();
        return String.format("%d Vào / %d Ra", en, ex);
    }

    public synchronized String triggerDemo(String type) {
        LocalDateTime now = simClock.getCurrentTime();
        String key = type != null ? type.trim().toLowerCase() : "";
        return switch (key) {
            case "resident" -> {
                Optional<Subscription> candidate = parkingService.getAllSubscriptions().stream()
                        .filter(s -> s.getCustomerType() == CustomerType.RESIDENT && s.isValidAt(now))
                        .filter(s -> parkingService.findSessionForQuery(s.getLicensePlate()) == null)
                        .filter(s -> !isAnimated(s.getLicensePlate()))
                        .findFirst();
                if (candidate.isPresent()) {
                    Subscription sub = candidate.get();
                    Vehicle v = VehicleFactory.createVehicle(sub.getVehicleType(), sub.getLicensePlate());
                    focusDemoFloor(v.requiredSize() == SpotSize.SMALL ? 1 : 2);
                    spawnManualEntry(v, CustomerType.RESIDENT, sub.getCardId(), null, null, true, false);
                    yield "Xe cư dân " + sub.getApartmentCode() + " (" + sub.getLicensePlate() + ") đang vào làn thẻ.";
                }
                yield triggerDemo("lock");
            }
            case "ev" -> {
                Vehicle ev = new ElectricCar(VehicleFactory.randomLicensePlate(SpotSize.MEDIUM, true, random));
                long freeEvCars = parkingService.getAllSpots().stream()
                        .filter(s -> s.hasEvCharger() && s.getSize() == SpotSize.MEDIUM && s.getStatus() == SpotStatus.AVAILABLE && !s.isOccupied())
                        .count();
                long totalEvCars = parkingService.getAllSpots().stream()
                        .filter(s -> s.hasEvCharger() && s.getSize() == SpotSize.MEDIUM)
                        .count();
                focusDemoFloor(2);
                spawnManualEntry(ev, CustomerType.TRANSIENT, null, null, null, false, false);
                if (freeEvCars > 0) {
                    yield String.format("Xe điện %s đang vào — còn %d/%d trụ sạc trống tại tầng 2.",
                            ev.getLicensePlate(), freeEvCars, totalEvCars);
                }
                yield String.format("Đã kín %d/%d trụ sạc — xe điện %s sẽ đỗ tại ô thường (không sạc).",
                        totalEvCars, totalEvCars, ev.getLicensePlate());
            }
            case "vip" -> {
                Optional<Subscription> vip = parkingService.getAllSubscriptions().stream()
                        .filter(s -> s.getCustomerType() == CustomerType.VIP && s.isValidAt(now))
                        .filter(s -> parkingService.findSessionForQuery(s.getLicensePlate()) == null)
                        .filter(s -> !isAnimated(s.getLicensePlate()))
                        .findFirst();
                if (vip.isPresent()) {
                    Subscription sub = vip.get();
                    Vehicle v = VehicleFactory.createVehicle(sub.getVehicleType(), sub.getLicensePlate());
                    focusDemoFloor(2);
                    spawnManualEntry(v, CustomerType.VIP, sub.getCardId(), null, null, true, false);
                    yield "Xe VIP " + sub.getLicensePlate() + " đang vào ô " + sub.getAssignedSpotId() + ".";
                }
                String plate = VehicleFactory.randomLicensePlate(SpotSize.MEDIUM, false, random);
                Reservation r = parkingService.createReservation(plate, "CAR", false, now, 30);
                focusDemoFloor(1);
                spawnManualEntry(VehicleFactory.createVehicle("CAR", plate), CustomerType.PRE_BOOKING,
                        r.getBookingCode(), r.getBookingCode(), null, false, false);
                yield "Xe đặt trước " + r.getBookingCode() + " đang vào ô " + r.getSpotId() + ".";
            }
            case "violation" -> {
                Vehicle rogue = VehicleFactory.createVehicle(SpotSize.MEDIUM,
                        VehicleFactory.randomLicensePlate(SpotSize.MEDIUM, false, random), false);
                focusDemoFloor(2);
                spawnManualEntry(rogue, CustomerType.TRANSIENT, null, null, null, false, true);
                yield "Xe " + rogue.getLicensePlate() + " đang vào (tình huống đỗ sai khu vực).";
            }
            case "lock" -> {
                List<ParkingSession> active = parkingService.getAllActiveSessions();
                if (active.isEmpty()) {
                    yield "Chưa có xe trong bãi để kiểm tra khóa chống trộm.";
                }
                ParkingSession victim = active.stream()
                        .filter(s -> !isAnimated(s.getLicensePlate()))
                        .findFirst()
                        .orElse(active.get(0));
                focusDemoFloor(victim.getFloorNumber());
                parkingService.lockSessionTemporarilyForDemo(victim.getLicensePlate(), now, "Bật khóa chống trộm");
                spawnManualExit(victim, true);
                yield "Xe " + victim.getLicensePlate() + " đang bật khóa chống trộm và tiến ra cổng.";
            }
            default -> throw new IllegalArgumentException("Kịch bản không hợp lệ: " + type);
        };
    }

    private void focusDemoFloor(int floor) {
        this.lastDemoFocusFloor = floor;
        this.demoFocusSeq++;
    }

    private int pickEntryLaneIndex(boolean useResidentLane) {
        int count = Math.max(1, Math.min(MAX_LANES, parkingService.getEntryLaneCount()));
        if (count == 1) return 0;
        int resLanes = count >= 4 ? 2 : 1;
        int start = useResidentLane ? (count - resLanes) : 0;
        int end = useResidentLane ? count : (count - resLanes);
        if (start >= end) { start = 0; end = count; }
        int bestLane = start;
        int bestLoad = Integer.MAX_VALUE;
        for (int i = start; i < end; i++) {
            final int li = i;
            int load = (int) activeEntities.stream()
                    .filter(e -> e.entering && e.laneIndex == li
                            && (e.phase == Phase.APPROACHING_ENTRY || e.phase == Phase.AT_ENTRY_SCAN))
                    .count();
            if (load < bestLoad) {
                bestLoad = load;
                bestLane = i;
            }
        }
        return bestLane;
    }

    private int pickExitLaneIndex(boolean useResGate) {
        int count = Math.max(1, Math.min(MAX_LANES, parkingService.getExitLaneCount()));
        if (count == 1) return 0;
        int half = Math.max(1, count / 2);
        int start = useResGate ? half : 0;
        int end = useResGate ? count : half;
        if (start >= end) { start = 0; end = count; }
        int bestLane = start;
        int bestLoad = Integer.MAX_VALUE;
        for (int i = start; i < end; i++) {
            final int li = i;
            int load = (int) activeEntities.stream()
                    .filter(e -> !e.entering && e.laneIndex == li
                            && (e.phase == Phase.DRIVING_TO_EXIT || e.phase == Phase.AT_EXIT_SCAN))
                    .count();
            if (load < bestLoad) {
                bestLoad = load;
                bestLane = i;
            }
        }
        return bestLane;
    }

    public boolean spawnManualEntry(Vehicle vehicle,
                                    CustomerType type,
                                    String cardId,
                                    String bookingCode,
                                    String preferredSpotId,
                                    boolean useResidentLane,
                                    boolean rogue) {
        if (vehicle == null || isAnimated(vehicle.getLicensePlate())) return false;
        int entryCount = Math.max(1, Math.min(MAX_LANES, parkingService.getEntryLaneCount()));
        int laneIdx = pickEntryLaneIndex(useResidentLane);
        double lanePosY = laneY(laneIdx, entryCount);
        double minX = 18.0;
        for (MovingEntity other : activeEntities) {
            if (other.entering && other.laneIndex == laneIdx
                    && (other.phase == Phase.APPROACHING_ENTRY || other.phase == Phase.AT_ENTRY_SCAN)) {
                minX = Math.min(minX, other.x - QUEUE_HEADWAY_PX);
            }
        }
        MovingEntity e = new MovingEntity(seq.getAndIncrement(), vehicle, type, cardId, bookingCode,
                true, useResidentLane, laneIdx, rogue, minX, lanePosY);
        e.preferredSpotId = preferredSpotId;
        e.actionBubble = useResidentLane ? "Vào làn thẻ" : "Vào làn vé";
        e.addWaypoint(145.0, lanePosY);
        activeEntities.add(e);
        return true;
    }

    public boolean spawnManualExit(ParkingSession session, boolean forceLockTest) {
        if (session == null || isAnimated(session.getLicensePlate())) return false;
        Vehicle v = VehicleFactory.createVehicle(session.getVehicleType(), session.getLicensePlate());
        double[] pos = computeSpotCoordsForSpot(session.getSpotId());
        boolean useResGate = session.getCustomerType() == CustomerType.RESIDENT
                || session.getCustomerType() == CustomerType.VIP;
        int exitCount = Math.max(1, Math.min(MAX_LANES, parkingService.getExitLaneCount()));
        int laneIdx = pickExitLaneIndex(useResGate);
        double exitPosY = laneY(laneIdx, exitCount);
        MovingEntity e = new MovingEntity(seq.getAndIncrement(), v, session.getCustomerType(),
                session.getCardId(), session.getTicketCode(), false, useResGate, laneIdx, false, pos[0], pos[1]);
        e.targetFloor = session.getFloorNumber();
        e.targetSpotId = session.getSpotId();
        e.forceLockTest = forceLockTest;
        e.actionBubble = session.getPaidAt() != null ? "Đã thanh toán" : "Rời " + session.getSpotId();
        e.addWaypoint(765.0, pos[1]);
        e.addWaypoint(765.0, exitPosY);
        e.addWaypoint(838.0, exitPosY);
        activeEntities.add(e);
        return true;
    }

    public void pushLog(String level, String message) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("time", simClock.format("HH:mm:ss"));
        entry.put("level", level);
        entry.put("message", message);
        liveLogs.add(0, entry);
        while (liveLogs.size() > 60) {
            liveLogs.remove(liveLogs.size() - 1);
        }
    }

    public Map<String, Object> getTelemetrySnapshot() {
        int entryQ = 0, exitQ = 0;
        List<Map<String, Object>> entityMaps = new ArrayList<>();
        for (MovingEntity e : activeEntities) {
            if (e.phase == Phase.APPROACHING_ENTRY || e.phase == Phase.AT_ENTRY_SCAN) entryQ++;
            if (e.phase == Phase.DRIVING_TO_EXIT || e.phase == Phase.AT_EXIT_SCAN) exitQ++;
            entityMaps.add(e.toMap());
        }
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("running", running);
        snap.put("speed", speedFactor);
        snap.put("scenario", scenario.name());
        snap.put("scenarioLabel", scenario.getDisplayName());
        snap.put("laneConfigLabel", getLaneConfigurationLabel());
        snap.put("entryQueueCount", entryQ);
        snap.put("exitQueueCount", exitQ);
        int entryCount = Math.max(1, Math.min(MAX_LANES, parkingService.getEntryLaneCount()));
        int exitCount = Math.max(1, Math.min(MAX_LANES, parkingService.getExitLaneCount()));
        List<Double> enBar = new ArrayList<>(entryCount);
        List<Double> exBar = new ArrayList<>(exitCount);
        List<Boolean> enFlash = new ArrayList<>(entryCount);
        List<Boolean> exFlash = new ArrayList<>(exitCount);
        for (int i = 0; i < entryCount; i++) {
            enBar.add(entryBarriers[i]);
            enFlash.add(entryScanFlashes[i] > 0);
        }
        for (int i = 0; i < exitCount; i++) {
            exBar.add(exitBarriers[i]);
            exFlash.add(exitScanFlashes[i] > 0);
        }
        List<Boolean> rampPulses = new ArrayList<>(MAX_FLOORS + 1);
        List<Boolean> rampEnter = new ArrayList<>(MAX_FLOORS + 1);
        for (int f = 0; f <= MAX_FLOORS; f++) {
            rampPulses.add(floorRampPulses[f] > 0);
            rampEnter.add(floorRampEntering[f]);
        }

        snap.put("entryBarriers", enBar);
        snap.put("exitBarriers", exBar);
        snap.put("entryScanFlashes", enFlash);
        snap.put("exitScanFlashes", exFlash);
        snap.put("floorRampPulses", rampPulses);
        snap.put("floorRampEntering", rampEnter);

        snap.put("entryGuestBarrier", entryBarriers[0]);
        snap.put("entryResBarrier", entryCount > 1 ? entryBarriers[entryCount - 1] : entryBarriers[0]);
        snap.put("exit1Barrier", exitBarriers[0]);
        snap.put("exit2Barrier", exitCount > 1 ? exitBarriers[exitCount - 1] : exitBarriers[0]);
        snap.put("entryGuestScanFlash", entryScanFlashes[0] > 0);
        snap.put("entryResScanFlash", entryCount > 1 ? entryScanFlashes[entryCount - 1] > 0 : entryScanFlashes[0] > 0);
        boolean anyExitFlash = false;
        for (int i = 0; i < exitCount; i++) if (exitScanFlashes[i] > 0) anyExitFlash = true;
        snap.put("exitScanFlash", anyExitFlash);
        snap.put("exitLockAlarmFlash", exitLockAlarmFlash > 0);
        snap.put("rampFloor2Pulse", floorRampPulses[2] > 0);
        snap.put("rampFloor2Entering", floorRampEntering[2]);
        snap.put("rampFloor3Pulse", floorRampPulses[3] > 0);
        snap.put("rampFloor3Entering", floorRampEntering[3]);
        snap.put("demoFocusFloor", lastDemoFocusFloor);
        snap.put("demoFocusSeq", demoFocusSeq);
        snap.put("lastTelemetry", lastTelemetry);
        snap.put("lastDecision", lastDecision);
        snap.put("guidedRun", getGuidedRunSnapshot());
        snap.put("entities", entityMaps);
        snap.put("logs", new ArrayList<>(liveLogs));
        return snap;
    }

    private void safeLogicTick() {
        Runnable completeCb = null;
        try {
            if (!running) return;
            int stepMinutes = guidedActive ? Math.max(18, Math.min(36, speedFactor * 6)) : speedFactor;
            simClock.advance(stepMinutes);
            LocalDateTime now = simClock.getCurrentTime();
            parkingService.tick(now);

            int entryLanes = Math.max(1, parkingService.getEntryLaneCount());
            int exitLanes = Math.max(1, parkingService.getExitLaneCount());
            int totalSpots = Math.max(20, parkingService.getAllSpots().size());
            int maxEntities = Math.min(28, 10 + (entryLanes + exitLanes) * 2);
            double scaleBoost = Math.min(1.8, Math.sqrt(totalSpots / 60.0));
            double hourFactor = WhatIfRoiSimulator.hourlyDemandFactor(now.getHour());
            double arrivalProb = Math.min(guidedActive ? 0.94 : 0.88,
                    (guidedActive ? 0.58 : 0.36) * hourFactor * scenario.getDemandMultiplier() * scaleBoost);
            int maxQueue = Math.max(5, entryLanes * 3);
            long entryQ = activeEntities.stream()
                    .filter(e -> e.phase == Phase.APPROACHING_ENTRY || e.phase == Phase.AT_ENTRY_SCAN)
                    .count();

            int spawnBudget = (entryLanes >= 4 && arrivalProb > 0.65) ? 2 : 1;
            for (int sp = 0; sp < spawnBudget; sp++) {
                if (activeEntities.size() < maxEntities && random.nextDouble() < arrivalProb) {
                    if (entryQ >= maxQueue) {
                        Vehicle balked = VehicleFactory.randomVehicle(random);
                        parkingService.getStats().recordQueueBalk(balked);
                        lastTelemetry = "Bỏ hàng đợi: " + balked.getLicensePlate() + " rời đi do kẹt barie vào.";
                        pushLog("WARN", lastTelemetry);
                    } else {
                        spawnNextArrival();
                        entryQ++;
                    }
                }
            }

            List<String> due = new ArrayList<>();
            synchronized (this) {
                for (Map.Entry<String, LocalDateTime> entry : scheduledExitsByPlate.entrySet()) {
                    if (!now.isBefore(entry.getValue())) due.add(entry.getKey());
                }
                for (String p : due) scheduledExitsByPlate.remove(p);
            }
            for (String plate : due) {
                ParkingSession sess = parkingService.findSessionForQuery(plate);
                if (sess != null && !isAnimated(plate)) {
                    if (sess.getCustomerType() == CustomerType.TRANSIENT && sess.getPaidAt() == null
                            && random.nextDouble() < parkingService.getHardwareCapabilities().payOnFootAdoptionRate()) {
                        try {
                            parkingService.payOnFoot(plate, PaymentMethod.QR_TRANSFER,
                                    random.nextDouble() < 0.25 ? "MALL2H" : null, now);
                        } catch (RuntimeException ignored) {
                        }
                    }
                    spawnManualExit(sess, false);
                }
            }

            if (guidedActive && guidedStartTime != null) {
                synchronized (this) {
                    if (guidedActive && guidedStartTime != null) {
                        long elapsedMin = Math.max(0L, Duration.between(guidedStartTime, now).toMinutes());
                        long targetMin = guidedTargetHours * 60L;
                        guidedElapsedHours = Math.min(guidedTargetHours, elapsedMin / 60.0);
                        guidedProgressPct = (int) Math.min(100L, (elapsedMin * 100L) / Math.max(1L, targetMin));
                        updateGuidedLiveCounters();
                        if (elapsedMin >= targetMin) {
                            guidedActive = false;
                            running = false;
                            completeCb = onGuidedCompleteCallback;
                            onGuidedCompleteCallback = null;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (completeCb != null) {
            try { completeCb.run(); } catch (Throwable ignored) {}
        }
    }

    private void safeAnimTick() {
        try {
            double closeStep = 0.048 * parkingService.getHardwareCapabilities().barrierSpeedMultiplier();
            for (int i = 0; i < MAX_LANES; i++) {
                entryBarriers[i] = Math.max(0.0, entryBarriers[i] - closeStep);
                exitBarriers[i] = Math.max(0.0, exitBarriers[i] - closeStep);
                if (entryScanFlashes[i] > 0) entryScanFlashes[i]--;
                if (exitScanFlashes[i] > 0) exitScanFlashes[i]--;
            }
            if (exitLockAlarmFlash > 0) exitLockAlarmFlash--;
            for (int f = 0; f <= MAX_FLOORS; f++) {
                if (floorRampPulses[f] > 0) floorRampPulses[f]--;
            }

            double speedMult = Math.min(2.6, 1.0 + speedFactor * 0.25);
            Iterator<MovingEntity> it = activeEntities.iterator();
            while (it.hasNext()) {
                MovingEntity e = it.next();
                if (isBlockedAhead(e)) continue;
                if (!e.stepMovement(speedMult)) continue;
                handleReachedWaypoint(e);
                if (e.phase == Phase.FINISHED) {
                    activeEntities.remove(e);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean isBlockedAhead(MovingEntity e) {
        if (e.phase == Phase.APPROACHING_ENTRY) {
            for (MovingEntity other : activeEntities) {
                if (other == e) continue;
                if (other.entering && other.laneIndex == e.laneIndex
                        && (other.phase == Phase.APPROACHING_ENTRY || other.phase == Phase.AT_ENTRY_SCAN)
                        && other.x > e.x && (other.x - e.x) < QUEUE_HEADWAY_PX) {
                    return true;
                }
            }
        } else if (e.phase == Phase.DRIVING_TO_EXIT && e.x > 755.0) {
            for (MovingEntity other : activeEntities) {
                if (other == e) continue;
                if (!other.entering && other.laneIndex == e.laneIndex
                        && (other.phase == Phase.DRIVING_TO_EXIT || other.phase == Phase.AT_EXIT_SCAN)
                        && other.x > e.x && Math.abs(other.y - e.y) < 22.0 && (other.x - e.x) < QUEUE_HEADWAY_PX) {
                    return true;
                }
            }
        }
        return false;
    }

    private void handleReachedWaypoint(MovingEntity e) {
        LocalDateTime now = simClock.getCurrentTime();
        var caps = parkingService.getHardwareCapabilities();
        int li = Math.max(0, Math.min(MAX_LANES - 1, e.laneIndex));
        switch (e.phase) {
            case APPROACHING_ENTRY -> {
                e.phase = Phase.AT_ENTRY_SCAN;
                e.pauseFramesRemaining = Math.max(5, (int) Math.round(caps.entryGateServiceSeconds() * 2.0) / Math.max(1, speedFactor));
                entryScanFlashes[li] = 16;
                if (e.useResidentLane) {
                    e.actionBubble = "Kiểm tra thẻ";
                } else {
                    e.actionBubble = e.bookingCode != null ? "Đặt trước" : "Quét biển số";
                }
            }
            case AT_ENTRY_SCAN -> {
                ParkingService.CheckInOutcome out;
                try {
                    out = parkingService.checkInDetailed(new ParkingService.CheckInRequest(
                            e.vehicle, now, e.cardId, e.bookingCode, e.preferredSpotId, e.simulateRogue, true));
                } catch (RuntimeException ex) {
                    out = new ParkingService.CheckInOutcome(false, null, null, ex.getMessage(), "ERR");
                }

                if (out.success() && out.assignedSpot() != null) {
                    ParkingSpot spot = out.assignedSpot();
                    ParkingSession sess = out.session();
                    e.targetFloor = spot.getFloor();
                    e.targetSpotId = spot.getSpotId();
                    entryBarriers[li] = 1.0;
                    int fl = Math.max(1, Math.min(MAX_FLOORS, spot.getFloor()));
                    if (fl >= 2) { floorRampPulses[fl] = 20; floorRampEntering[fl] = true; }

                    synchronized (this) {
                        scheduledExitsByPlate.put(sess.getLicensePlate(), now.plusMinutes(30 + random.nextInt(140)));
                    }
                    double[] pos = computeSpotCoordsForSpot(spot.getSpotId());
                    e.phase = Phase.DRIVING_TO_SPOT;
                    e.addWaypoint(238.0, e.y);
                    e.addWaypoint(238.0, pos[1]);
                    e.addWaypoint(pos[0], pos[1]);
                    boolean blockedByLock = "KHÓA SÀN CHẶN".equals(out.gateActionTag());
                    boolean undetectedWrong = "CHƯA CÓ CAMERA Ô".equals(out.gateActionTag());
                    boolean violation = spot.getStatus() == SpotStatus.VIOLATION;
                    boolean evNoCharger = e.vehicle.isElectric() && !spot.hasEvCharger();
                    e.bubbleAlert = violation || evNoCharger;
                    e.actionBubble = blockedByLock ? "Khóa sàn chặn · về " + spot.getSpotId()
                            : (violation ? "Đỗ sai · " + spot.getSpotId()
                            : (spot.hasEvCharger() && e.vehicle.isElectric() ? (spot.isEvFastDcCharger() ? "Sạc 60kW · " : "Sạc 22kW · ") + spot.getSpotId()
                            : (evNoCharger ? "Không sạc · " + spot.getSpotId() : "Đỗ " + spot.getSpotId())));
                    lastTelemetry = blockedByLock
                            ? String.format("Khóa gập mặt đất đã chặn xe %s đỗ sai — chuyển về ô %s.", e.vehicle.getLicensePlate(), spot.getSpotId())
                            : (violation
                                    ? String.format("Camera tại ô %s phát hiện xe %s đỗ sai — đã gắn cảnh báo và phụ thu.", spot.getSpotId(), e.vehicle.getLicensePlate())
                                    : (undetectedWrong
                                            ? String.format("Xe %s vào ô %s (ô chưa lắp camera báo trống nên hệ thống không tự báo đỗ sai).", e.vehicle.getLicensePlate(), spot.getSpotId())
                                            : (evNoCharger
                                                    ? String.format("Đã hết trụ sạc trống — xe điện %s xếp tại ô %s (chỉ đỗ, không sạc).", e.vehicle.getLicensePlate(), spot.getSpotId())
                                                    : (spot.hasEvCharger() && e.vehicle.isElectric()
                                                            ? String.format("Xe điện %s vào ô %s — bắt đầu sạc (%s).", e.vehicle.getLicensePlate(), spot.getSpotId(), spot.isEvFastDcCharger() ? "60kW" : "22kW")
                                                            : String.format("Xe %s vào ô %s (tầng %d).", e.vehicle.getLicensePlate(), spot.getSpotId(), spot.getFloor())))));
                    String tone = (violation || evNoCharger) ? "warn" : ((blockedByLock || undetectedWrong) ? "info" : "ok");
                    lastDecision = createDecision(tone, lastTelemetry, e.vehicle.getLicensePlate(), spot.getSpotId(), spot.getFloor(), List.of(lastTelemetry));
                    pushLog((violation || evNoCharger) ? "WARN" : (blockedByLock || undetectedWrong ? "INFO" : "IN"), lastTelemetry);
                } else {
                    e.phase = Phase.REJECTED_UTURN;
                    e.bubbleAlert = true;
                    e.actionBubble = "Từ chối vào";
                    e.addWaypoint(110.0, e.y + 34.0);
                    e.addWaypoint(-45.0, e.y + 34.0);
                    lastTelemetry = "Từ chối xe " + e.vehicle.getLicensePlate() + " — " + out.message();
                    lastDecision = createDecision("err", lastTelemetry, e.vehicle.getLicensePlate(), "Cổng vào", 1, List.of(lastTelemetry));
                    pushLog("ERR", lastTelemetry);
                }
            }
            case DRIVING_TO_SPOT -> {
                e.phase = Phase.AT_SPOT_ACTION;
                e.pauseFramesRemaining = Math.max(6, 12 / Math.max(1, speedFactor));
                e.actionBubble = "Đã đỗ " + e.targetSpotId;
            }
            case AT_SPOT_ACTION, EXITING_OUT -> e.phase = Phase.FINISHED;
            case DRIVING_TO_EXIT -> {
                e.phase = Phase.AT_EXIT_SCAN;
                e.pauseFramesRemaining = Math.max(5, (int) Math.round(caps.exitGateServiceSeconds() * 1.9) / Math.max(1, speedFactor));
                exitScanFlashes[li] = 16;
                e.actionBubble = e.useResidentLane ? "Kiểm tra khóa" : "Tính phí";
            }
            case AT_EXIT_SCAN -> {
                ParkingSession active = parkingService.findSessionForQuery(e.vehicle.getLicensePlate());
                if (active == null) { e.phase = Phase.FINISHED; return; }
                PaymentMethod pm = (active.getCustomerType() == CustomerType.RESIDENT || active.getCustomerType() == CustomerType.VIP)
                        ? PaymentMethod.MONTHLY_PASS
                        : (active.getPaidAt() != null ? active.getPaymentMethod()
                        : (random.nextDouble() < 0.65 ? PaymentMethod.QR_TRANSFER : PaymentMethod.CASH));
                boolean lost = active.getCustomerType() == CustomerType.TRANSIENT && random.nextDouble() < 0.03;

                ParkingService.CheckOutOutcome out;
                try {
                    out = parkingService.checkOutDetailed(new ParkingService.CheckOutRequest(
                            active.getLicensePlate(), now, null, active.getVoucherCode(),
                            lost, pm, false, parkingService.getCurrentOperatorRole(), null));
                } catch (RuntimeException ex) {
                    e.phase = Phase.FINISHED;
                    return;
                }

                if (out.blockedByVehicleLock()) {
                    exitLockAlarmFlash = 36;
                    e.phase = Phase.REJECTED_UTURN;
                    e.bubbleAlert = true;
                    e.actionBubble = "LOCK CHẶN RA!";
                    double[] backPos = computeSpotCoordsForSpot(active.getSpotId());
                    e.addWaypoint(765.0, e.y);
                    e.addWaypoint(backPos[0], backPos[1]);
                    lastTelemetry = "Khóa chống trộm đang bật — thanh chắn giữ đóng với xe " + active.getLicensePlate() + ".";
                    lastDecision = createDecision("err", lastTelemetry, active.getLicensePlate(), active.getSpotId(), active.getFloorNumber(), List.of(lastTelemetry));
                    pushLog("ERR", lastTelemetry);
                    if (!e.forceLockTest) {
                        synchronized (this) {
                            scheduledExitsByPlate.put(active.getLicensePlate(), now.plusMinutes(25));
                        }
                    }
                } else if (out.success()) {
                    exitBarriers[li] = 1.0;
                    int fl = Math.max(1, Math.min(MAX_FLOORS, e.targetFloor));
                    if (fl >= 2) { floorRampPulses[fl] = 20; floorRampEntering[fl] = false; }
                    long fee = out.receipt() != null ? out.receipt().getTotalPayableVnd()
                            : (out.session().getFee() != null ? out.session().getFee() : 0L);
                    e.phase = Phase.EXITING_OUT;
                    e.actionBubble = String.format("Thu %,d ₫", fee);
                    e.addWaypoint(CANVAS_W + 60.0, e.y);
                    lastTelemetry = String.format("Xe %s rời ô %s — thu %,d ₫.", active.getLicensePlate(), active.getSpotId(), fee);
                    lastDecision = createDecision("ok", lastTelemetry, active.getLicensePlate(), active.getSpotId(), active.getFloorNumber(), List.of(lastTelemetry));
                    pushLog("OUT", lastTelemetry);
                } else {
                    e.phase = Phase.FINISHED;
                }
            }
            case REJECTED_UTURN -> {
                if (!e.entering && !e.forceLockTest) {
                    ParkingSession active = parkingService.findSessionForQuery(e.vehicle.getLicensePlate());
                    if (active != null && active.isVehicleLocked()) {
                        parkingService.toggleVehicleLockByOwnerApp(active.getLicensePlate(), false, now, "Chủ xe mở khóa qua App");
                    }
                }
                e.phase = Phase.FINISHED;
            }
            default -> e.phase = Phase.FINISHED;
        }
    }

    private void spawnNextArrival() {
        int roll = random.nextInt(100);
        if (roll < 22) {
            List<Subscription> cands = parkingService.getAllSubscriptions().stream()
                    .filter(s -> parkingService.findSessionForQuery(s.getLicensePlate()) == null)
                    .filter(s -> !isAnimated(s.getLicensePlate()))
                    .toList();
            if (!cands.isEmpty()) {
                Subscription s = cands.get(random.nextInt(cands.size()));
                spawnManualEntry(VehicleFactory.createVehicle(s.getVehicleType(), s.getLicensePlate()),
                        s.getCustomerType(), s.getCardId(), null, null, true, false);
                return;
            }
        }
        if (roll >= 22 && roll < 26) {
            List<BlacklistEntry> bl = parkingService.getBlacklist();
            if (!bl.isEmpty()) {
                BlacklistEntry entry = bl.get(random.nextInt(bl.size()));
                if (!isAnimated(entry.getLicensePlate())) {
                    spawnManualEntry(VehicleFactory.createVehicle("CAR", entry.getLicensePlate()),
                            CustomerType.TRANSIENT, null, null, null, false, false);
                    return;
                }
            }
        }
        Vehicle v = VehicleFactory.randomVehicle(random);
        if (!isAnimated(v.getLicensePlate())) {
            boolean rogue = !v.isElectric() && random.nextDouble() < 0.11;
            spawnManualEntry(v, CustomerType.TRANSIENT, null, null, null, false, rogue);
        }
    }

    private boolean isAnimated(String plate) {
        String c = Vehicle.canonicalPlate(plate);
        return activeEntities.stream().anyMatch(e -> e.vehicle.getCanonicalPlate().equals(c));
    }

    public static double laneY(int laneIndex, int laneCount) {
        if (laneCount <= 1) return 260.0;
        if (laneCount == 2) return laneIndex == 0 ? 155.0 : 345.0;
        return 96.0 + laneIndex * (368.0 / (laneCount - 1));
    }

    public double[] computeSpotCoordsForSpot(String spotId) {
        if (spotId == null) return new double[]{345.0, 134.0};
        List<ParkingSpot> all = parkingService.getAllSpots();
        int targetFloor = 1;
        for (ParkingSpot s : all) {
            if (spotId.equals(s.getSpotId())) {
                targetFloor = s.getFloor();
                break;
            }
        }
        int fl = targetFloor;
        List<ParkingSpot> floorSpots = all.stream().filter(s -> s.getFloor() == fl).toList();
        int idx = 0;
        for (int i = 0; i < floorSpots.size(); i++) {
            if (spotId.equals(floorSpots.get(i).getSpotId())) {
                idx = i;
                break;
            }
        }
        return computeSpotCenter(idx, Math.max(1, floorSpots.size()));
    }

    public static double[] computeSpotCenter(int index, int countOnFloor) {
        if (countOnFloor <= 25) {
            int row = index / 5;
            int col = index % 5;
            return new double[]{305.0 + col * 88.0 + 40.0, 102.0 + row * 74.0 + 32.0};
        }
        int cols = Math.min(14, (int) Math.ceil(Math.sqrt(countOnFloor * 1.15)));
        int rows = (int) Math.ceil((double) countOnFloor / cols);
        double gapX = cols >= 10 ? 4.0 : 6.0;
        double gapY = rows >= 8 ? 4.0 : 6.0;
        double cellW = (428.0 - (cols - 1) * gapX) / cols;
        double cellH = (392.0 - (rows - 1) * gapY) / rows;
        int row = index / cols;
        int col = index % cols;
        return new double[]{
                302.0 + col * (cellW + gapX) + cellW / 2.0,
                82.0 + row * (cellH + gapY) + cellH / 2.0
        };
    }

    public static double[] computeSpotCoords(String spotId) {
        int index = 0;
        if (spotId != null && spotId.contains("-")) {
            try {
                index = Math.max(0, Integer.parseInt(spotId.substring(spotId.indexOf('-') + 1)) - 1);
            } catch (NumberFormatException ignored) {
            }
        }
        return computeSpotCenter(index, 25);
    }
}
