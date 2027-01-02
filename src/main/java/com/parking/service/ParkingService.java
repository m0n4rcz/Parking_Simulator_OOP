package com.parking.service;

import com.parking.data.SessionRepository;
import com.parking.event.ParkingListener;
import com.parking.factory.VehicleFactory;
import com.parking.model.AuditLogEntry;
import com.parking.model.BlacklistEntry;
import com.parking.model.Chargeable;
import com.parking.model.CustomerType;
import com.parking.model.HardwareConfiguration;
import com.parking.model.HardwareDeviceType;
import com.parking.model.Incident;
import com.parking.model.OperatorRole;
import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.PaymentMethod;
import com.parking.model.Receipt;
import com.parking.model.Reservation;
import com.parking.model.SensingTier;
import com.parking.model.SessionState;
import com.parking.model.SpotSize;
import com.parking.model.SpotStatus;
import com.parking.model.SpotZoneType;
import com.parking.model.Subscription;
import com.parking.model.Vehicle;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Service Layer trung tâm điều phối toàn bộ 4 nhóm khách hàng (Vãng lai, Cư dân, Xe điện EV, VIP/Đặt trước),
 * Bảo mật cổng 2FA + Anti-Passback + Vehicle Lock, Sạc EV + Idle Fee, Khóa gập mặt đất,
 * Đối soát vi phạm đỗ sai, Chế độ ECO tầng 3, và AuditLog.
 * Tuyệt đối không import Swing.
 */
public class ParkingService {
    private static final Logger LOG = Logger.getLogger(ParkingService.class.getName());
    public static final int DEFAULT_RESIDENT_QUOTA_HOLD = 4;

    public record CheckInRequest(
            Vehicle vehicle,
            LocalDateTime entryTime,
            String cardId,
            String bookingCode,
            String preferredSpotId,
            boolean simulateRogueDriver,
            boolean swipeEvCard
    ) {
        public static CheckInRequest simple(Vehicle v, LocalDateTime t) {
            return new CheckInRequest(v, t, null, null, null, false, true);
        }
    }

    public record CheckInOutcome(
            boolean success,
            ParkingSpot assignedSpot,
            ParkingSession session,
            String message,
            String gateActionTag
    ) {}

    public record CheckOutRequest(
            String spotOrPlateOrTicket,
            LocalDateTime exitTime,
            String verifyTicketOrCard,
            String voucherCode,
            boolean lostTicket,
            PaymentMethod paymentMethod,
            boolean forceUnlockOverride,
            OperatorRole operatorRole,
            String overrideReason
    ) {
        public static CheckOutRequest simple(String spotId, LocalDateTime exitTime) {
            return new CheckOutRequest(spotId, exitTime, null, null, false, PaymentMethod.CASH, false, OperatorRole.OPERATOR, null);
        }
    }

    public record CheckOutOutcome(
            boolean success,
            boolean blockedByVehicleLock,
            ParkingSession session,
            Receipt receipt,
            String message
    ) {}

    private final SessionRepository repo;
    private FeeStrategy currentFeeStrategy;
    private SpotAllocationStrategy allocationStrategy = new SpotAllocationStrategy.SmartHybridAllocationStrategy();
    private final BillingCalculator billingCalculator = new BillingCalculator();

    private final Map<String, ParkingSpot> spotsById = new LinkedHashMap<>();
    private final Map<String, SpotZoneType> baseZoneBySpotId = new HashMap<>();
    private final Map<String, List<ParkingSession>> activeSessionsBySpotId = new HashMap<>();
    private final Map<String, ParkingSession> activeSessionByCanonicalPlate = new HashMap<>();
    private final Map<Long, Subscription> subscriptionsById = new LinkedHashMap<>();
    private final Map<Long, Reservation> reservationsById = new LinkedHashMap<>();
    private final Map<String, BlacklistEntry> blacklistByCanonicalPlate = new LinkedHashMap<>();
    private final List<Incident> recentIncidents = new ArrayList<>();
    private final List<AuditLogEntry> recentAuditLogs = new ArrayList<>();
    private final Set<Long> overstayAlertedSessions = new HashSet<>();
    private final Set<Long> evIdleAlertedSessions = new HashSet<>();

    private final CopyOnWriteArrayList<ParkingListener> listeners = new CopyOnWriteArrayList<>();
    private final AtomicLong nextSessionId = new AtomicLong(1L);
    private final AtomicLong nextSubId = new AtomicLong(100L);
    private final AtomicLong nextReservationId = new AtomicLong(1L);
    private final AtomicLong nextIncidentId = new AtomicLong(1L);
    private final AtomicLong nextAuditId = new AtomicLong(1L);
    private final Random random = new Random();

    public static final double DEFAULT_EV_SUBSTATION_LIMIT_KW = 120.0;
    public static final double MAX_EV_SUBSTATION_LIMIT_KW = 5000.0;
    private static final DateTimeFormatter POWER_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");

    public record EvPowerPoint(
            String timeLabel,
            double requestedKw,
            double allocatedKw,
            double limitKw,
            boolean throttled
    ) {}

    private Stats stats = new Stats();
    private SensingTier sensingTier = SensingTier.HYBRID_SMART;
    private HardwareConfiguration hardwareConfig = HardwareConfiguration.fromPreset(SensingTier.HYBRID_SMART);
    private OperatorRole currentOperatorRole = OperatorRole.OPERATOR;
    private int residentQuotaHold = DEFAULT_RESIDENT_QUOTA_HOLD;
    private boolean floor3EcoMode = false;
    private int activeFloorCount = 3;
    private int configuredFloorCount = 3;
    private int entryLaneCount = 2;
    private int exitLaneCount = 2;
    private boolean enableResidentGroup = true;
    private boolean enableVipGroup = true;
    private boolean enablePreBookingGroup = true;
    private double evSubstationLimitKw = DEFAULT_EV_SUBSTATION_LIMIT_KW;
    private EvLoadBalancer evLoadBalancer = new EvLoadBalancer.PriorityWeightedLoadBalancer();
    private final Deque<EvPowerPoint> evPowerHistory = new ArrayDeque<>();
    private boolean dynamicPricingEnabled = false;
    private LocalDateTime lastTickTime;
    private double simulatedHoursElapsed = 1.0;

    public ParkingService(SessionRepository repo, FeeStrategy defaultFeeStrategy) {
        if (repo == null || defaultFeeStrategy == null) {
            throw new IllegalArgumentException("repo và defaultFeeStrategy không được null!");
        }
        this.repo = repo;
        this.currentFeeStrategy = defaultFeeStrategy;
        loadSpots();
        loadHardwareConfig();
        loadOperationalData();
        restoreActiveSessions();
        initializeSequences();
        syncStats();
    }

    private void loadHardwareConfig() {
        Map<String, String> savedProps = repo.loadHardwareConfigProperties();
        if (savedProps != null && !savedProps.isEmpty()) {
            this.hardwareConfig = HardwareConfiguration.fromPropertiesMap(savedProps);
            if (this.hardwareConfig.getBasePreset() != null) {
                this.sensingTier = this.hardwareConfig.getBasePreset();
            }
            if (savedProps.containsKey("evSubstationLimitKw")) {
                try {
                    double savedKw = Double.parseDouble(savedProps.get("evSubstationLimitKw"));
                    this.evSubstationLimitKw = Math.max(40.0, Math.min(MAX_EV_SUBSTATION_LIMIT_KW, savedKw));
                } catch (NumberFormatException ignored) {}
            }
            if (savedProps.containsKey("entryLaneCount")) {
                try {
                    this.entryLaneCount = Math.max(1, Math.min(8, Integer.parseInt(savedProps.get("entryLaneCount"))));
                } catch (NumberFormatException ignored) {}
            }
            if (savedProps.containsKey("exitLaneCount")) {
                try {
                    this.exitLaneCount = Math.max(1, Math.min(8, Integer.parseInt(savedProps.get("exitLaneCount"))));
                } catch (NumberFormatException ignored) {}
            }
            for (Map.Entry<String, String> entry : savedProps.entrySet()) {
                if (entry.getKey().startsWith("baseZone.") && entry.getValue() != null) {
                    String sid = entry.getKey().substring("baseZone.".length());
                    if (spotsById.containsKey(sid)) {
                        try {
                            baseZoneBySpotId.put(sid, SpotZoneType.valueOf(entry.getValue()));
                        } catch (IllegalArgumentException ignored) {}
                    }
                }
            }
        } else {
            this.hardwareConfig = HardwareConfiguration.fromPreset(this.sensingTier);
        }
        syncSpotLevelCountsIntoConfig();
    }

    private void persistHardwareConfig() {
        Map<String, String> props = new LinkedHashMap<>(this.hardwareConfig.toPropertiesMap());
        props.put("evSubstationLimitKw", String.valueOf(Math.round(this.evSubstationLimitKw)));
        props.put("entryLaneCount", String.valueOf(this.entryLaneCount));
        props.put("exitLaneCount", String.valueOf(this.exitLaneCount));
        for (Map.Entry<String, SpotZoneType> bz : baseZoneBySpotId.entrySet()) {
            SpotZoneType z = bz.getValue();
            if (z == SpotZoneType.VIP_DEDICATED || z == SpotZoneType.RESERVED_BAY || z == SpotZoneType.RESIDENT_ONLY) {
                props.put("baseZone." + bz.getKey(), z.name());
            }
        }
        repo.saveHardwareConfigProperties(props);
    }

    private void syncSpotLevelCountsIntoConfig() {
        if (spotsById.isEmpty()) return;
        int pgs = 0;
        int lock = 0;
        int evMoto = 0;
        int evAc = 0;
        int evDc = 0;
        for (ParkingSpot spot : spotsById.values()) {
            if (spot.hasPgsCamera()) pgs++;
            if (spot.hasFloorLock()) lock++;
            if (spot.hasEvCharger()) {
                if (spot.isEvFastDcCharger()) evDc++;
                else if (spot.getSize() == SpotSize.SMALL) evMoto++;
                else evAc++;
            }
        }
        hardwareConfig.setQuantity(HardwareDeviceType.PGS_SPOT_CAMERA, pgs);
        hardwareConfig.setQuantity(HardwareDeviceType.SMART_FLOOR_LOCK, lock);
        hardwareConfig.setQuantity(HardwareDeviceType.EV_CHARGER_MOTO, evMoto);
        hardwareConfig.setQuantity(HardwareDeviceType.EV_CHARGER_AC, evAc);
        hardwareConfig.setQuantity(HardwareDeviceType.EV_CHARGER_DC_FAST, evDc);
    }

    private void loadSpots() {
        List<ParkingSpot> spots = repo.loadAllSpots();
        if (spots == null) return;
        baseZoneBySpotId.clear();
        int maxFloor = 1;
        for (ParkingSpot spot : spots) {
            if (spotsById.putIfAbsent(spot.getSpotId(), spot) != null) {
                throw new IllegalStateException("Trùng mã ô đỗ trong CSDL: " + spot.getSpotId());
            }
            baseZoneBySpotId.put(spot.getSpotId(), spot.getZoneType());
            if (spot.getFloor() > maxFloor) {
                maxFloor = spot.getFloor();
            }
        }
        if (!spotsById.isEmpty()) {
            this.configuredFloorCount = Math.max(1, maxFloor);
            this.activeFloorCount = this.configuredFloorCount;
            final int topFloor = this.configuredFloorCount;
            this.floor3EcoMode = topFloor >= 2 && spotsById.values().stream()
                    .anyMatch(s -> s.getFloor() == topFloor && s.getStatus() == SpotStatus.ECO_SHUTDOWN);
        }
    }

    private void loadOperationalData() {
        for (Subscription sub : repo.loadAllSubscriptions()) {
            subscriptionsById.put(sub.getSubId(), sub);
            if (sub.getAssignedSpotId() != null) {
                ParkingSpot s = spotsById.get(sub.getAssignedSpotId());
                if (s != null) {
                    s.setDedicatedPlate(sub.getLicensePlate());
                }
            }
        }
        for (Reservation r : repo.loadAllReservations()) {
            reservationsById.put(r.getReservationId(), r);
            if (r.isActive()) {
                ParkingSpot s = spotsById.get(r.getSpotId());
                if (s != null && s.getStatus() == SpotStatus.AVAILABLE && !s.isOccupied()) {
                    s.reserveFor(r.getLicensePlate());
                }
            }
        }
        for (BlacklistEntry bl : repo.loadBlacklist()) {
            blacklistByCanonicalPlate.put(bl.getCanonicalPlate(), bl);
        }
        recentIncidents.addAll(repo.loadRecentIncidents(100));
        recentAuditLogs.addAll(repo.loadRecentAuditLogs(100));
    }

    private void restoreActiveSessions() {
        List<ParkingSession> activeSessions = repo.findAllActiveSessions();
        if (activeSessions == null) return;
        for (ParkingSession session : activeSessions) {
            ParkingSpot spot = spotsById.get(session.getSpotId());
            if (spot == null) {
                throw new IllegalStateException("Phiên gửi xe " + session.getSessionId()
                        + " tham chiếu tới ô không tồn tại: " + session.getSpotId());
            }
            Vehicle restoredVehicle = restoreVehicle(session);
            // Đảm bảo không bị crash khi khôi phục phiên active nếu trạng thái ô lưu cũ bị lệch (MAINTENANCE/ECO_SHUTDOWN/RESERVED khác biển)
            if (spot.getStatus() == SpotStatus.MAINTENANCE) {
                spot.setMaintenance(false);
            } else if (spot.getStatus() == SpotStatus.ECO_SHUTDOWN) {
                spot.setEcoShutdown(false);
            } else if (spot.getStatus() == SpotStatus.RESERVED
                    && spot.getReservedForPlate() != null
                    && !Vehicle.canonicalPlate(spot.getReservedForPlate()).equals(restoredVehicle.getCanonicalPlate())) {
                spot.clearReservation();
            }
            boolean allowMulti = spot.supportsMultiSlotMotorcycles() && restoredVehicle.requiredSize() == SpotSize.SMALL;
            boolean realViolation = session.getViolationType() != null
                    && !session.getViolationType().isBlank()
                    && !"WRONG_SPOT".equalsIgnoreCase(session.getViolationType());
            if (realViolation && !spot.isOccupied()) {
                spot.occupyWithViolation(restoredVehicle, session.getViolationType());
            } else {
                spot.occupy(restoredVehicle, allowMulti);
            }
            if (session.isEvCardSwiped() && spot.hasEvCharger()) {
                spot.setEvChargerActive(true);
            }
            repo.updateSpotState(spot);
            activeSessionsBySpotId.computeIfAbsent(spot.getSpotId(), k -> new ArrayList<>()).add(session);
            activeSessionByCanonicalPlate.put(Vehicle.canonicalPlate(session.getLicensePlate()), session);
        }
        // Đối soát lại trạng thái spots trong DB (xóa trạng thái RESERVED kẹt cũ nếu không còn reservation active)
        for (ParkingSpot spot : spotsById.values()) {
            if (!spot.isOccupied() && spot.getStatus() == SpotStatus.RESERVED && spot.getReservedForPlate() == null) {
                spot.clearReservation();
                repo.updateSpotState(spot);
            }
        }
    }

    private void initializeSequences() {
        long maxSess = repo.findMaxSessionId();
        for (ParkingSession s : activeSessionByCanonicalPlate.values()) {
            maxSess = Math.max(maxSess, s.getSessionId());
        }
        nextSessionId.set(maxSess + 1L);

        long maxSub = subscriptionsById.keySet().stream().mapToLong(Long::longValue).max().orElse(0L);
        nextSubId.set(Math.max(100L, maxSub + 1L));

        long maxRes = reservationsById.keySet().stream().mapToLong(Long::longValue).max().orElse(0L);
        nextReservationId.set(maxRes + 1L);

        long maxInc = recentIncidents.stream().mapToLong(Incident::getIncidentId).max().orElse(0L);
        nextIncidentId.set(maxInc + 1L);

        long maxAudit = recentAuditLogs.stream().mapToLong(AuditLogEntry::getLogId).max().orElse(0L);
        nextAuditId.set(maxAudit + 1L);
    }

    private Vehicle restoreVehicle(ParkingSession session) {
        try {
            return VehicleFactory.createVehicle(session.getVehicleType(), session.getLicensePlate());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Loại phương tiện không hợp lệ: " + session.getVehicleType(), e);
        }
    }

    private void syncStats() {
        int occupiedBays = 0;
        int unavailableBays = 0;
        for (ParkingSpot s : spotsById.values()) {
            if (s.isOccupied()) {
                occupiedBays++;
            } else if (s.getStatus() == SpotStatus.MAINTENANCE
                    || s.getStatus() == SpotStatus.ECO_SHUTDOWN
                    || s.getStatus() == SpotStatus.RESERVED) {
                unavailableBays++;
            }
        }
        stats.syncCounts(spotsById.size(), occupiedBays, unavailableBays, activeSessionByCanonicalPlate.size());
    }

    // --------------------------------------------------------- Configuration & Accessors

    public synchronized void setStats(Stats stats) {
        if (stats == null) throw new IllegalArgumentException("stats không được null!");
        this.stats = stats;
        SessionRepository.HistoricalStatsSummary summary = repo.getHistoricalStatsSummary();
        this.stats.restoreHistoricalSummary(summary);
        if (summary != null && summary.historicalSpanHours() > this.simulatedHoursElapsed) {
            this.simulatedHoursElapsed = summary.historicalSpanHours();
        }
        syncStats();
    }

    public synchronized Stats getStats() { return this.stats; }

    public synchronized void setFeeStrategy(FeeStrategy feeStrategy) {
        if (feeStrategy == null) throw new IllegalArgumentException("feeStrategy không được null!");
        FeeStrategy base = (feeStrategy instanceof DynamicOccupancyFeeDecorator dec)
                ? dec.getDelegate()
                : feeStrategy;
        this.currentFeeStrategy = dynamicPricingEnabled
                ? new DynamicOccupancyFeeDecorator(base, this::currentOccupancyFraction)
                : base;
    }

    public synchronized FeeStrategy getBaseFeeStrategy() {
        return (this.currentFeeStrategy instanceof DynamicOccupancyFeeDecorator dec)
                ? dec.getDelegate()
                : this.currentFeeStrategy;
    }

    public synchronized FeeStrategy getFeeStrategy() { return this.currentFeeStrategy; }

    public synchronized void setDynamicPricingEnabled(boolean enabled) {
        this.dynamicPricingEnabled = enabled;
        FeeStrategy base = getBaseFeeStrategy();
        this.currentFeeStrategy = enabled
                ? new DynamicOccupancyFeeDecorator(base, this::currentOccupancyFraction)
                : base;
    }

    public synchronized boolean isDynamicPricingEnabled() { return this.dynamicPricingEnabled; }

    public synchronized double getCurrentSurgeMultiplier() {
        if (this.currentFeeStrategy instanceof DynamicOccupancyFeeDecorator dec) {
            return dec.currentMultiplier();
        }
        return 1.0;
    }

    private double currentOccupancyFraction() {
        if (spotsById.isEmpty()) return 0.0;
        long used = spotsById.values().stream().filter(ParkingSpot::isOccupied).count();
        return (double) used / spotsById.size();
    }

    public synchronized void setEvSubstationLimitKw(double limitKw) {
        this.evSubstationLimitKw = Math.max(40.0, Math.min(MAX_EV_SUBSTATION_LIMIT_KW, limitKw));
        persistHardwareConfig();
        recordEvPowerSample(lastTickTime != null ? lastTickTime : LocalDateTime.now());
    }

    public synchronized double getEvSubstationLimitKw() { return this.evSubstationLimitKw; }

    public synchronized void setEvLoadBalancer(EvLoadBalancer balancer) {
        if (balancer == null) throw new IllegalArgumentException("balancer không được null!");
        this.evLoadBalancer = balancer;
        recordEvPowerSample(lastTickTime != null ? lastTickTime : LocalDateTime.now());
    }

    public synchronized EvLoadBalancer getEvLoadBalancer() { return this.evLoadBalancer; }

    public synchronized void recordEvPowerSample(LocalDateTime ts) {
        EvLoadBalancer.PowerAllocationSnapshot snap = computeEvPowerAllocation();
        String label = (ts != null ? ts : LocalDateTime.now()).format(POWER_TIME_FMT);
        evPowerHistory.addLast(new EvPowerPoint(
                label,
                snap.totalRequestedKw(),
                snap.totalAllocatedKw(),
                snap.maxSubstationKw(),
                snap.throttled()
        ));
        while (evPowerHistory.size() > 24) {
            evPowerHistory.pollFirst();
        }
    }

    public synchronized List<EvPowerPoint> getEvPowerHistory() {
        return new ArrayList<>(evPowerHistory);
    }

    public synchronized int getActiveFloorCount() { return this.activeFloorCount; }
    public synchronized int getConfiguredFloorCount() { return this.configuredFloorCount; }
    public synchronized int getEntryLaneCount() { return this.entryLaneCount; }
    public synchronized int getExitLaneCount() { return this.exitLaneCount; }
    public synchronized boolean isEnableResidentGroup() { return this.enableResidentGroup; }
    public synchronized boolean isEnableVipGroup() { return this.enableVipGroup; }
    public synchronized boolean isEnablePreBookingGroup() { return this.enablePreBookingGroup; }

    /**
     * Cấu hình mô hình bãi xe trực tiếp: số tầng mở (1..configuredFloorCount) và các nhóm khách áp dụng.
     * Chỉ chuyển trạng thái trên các ô đang trống để không làm ảnh hưởng phiên đang gửi.
     */
    public synchronized void configureGarageProfile(int floors,
                                                      boolean enableResident,
                                                      boolean enableVip,
                                                      boolean enablePreBooking,
                                                      LocalDateTime now) {
        this.activeFloorCount = Math.max(1, Math.min(configuredFloorCount, floors));
        this.enableResidentGroup = enableResident;
        this.enableVipGroup = enableVip;
        this.enablePreBookingGroup = enablePreBooking;
        this.residentQuotaHold = enableResident ? DEFAULT_RESIDENT_QUOTA_HOLD : 0;

        int ecoFloor = Math.max(2, this.activeFloorCount);
        for (ParkingSpot spot : spotsById.values()) {
            String id = spot.getSpotId();
            SpotZoneType baseZone = baseZoneBySpotId.getOrDefault(id, spot.getZoneType());
            // 1. Điều chỉnh số tầng mở
            if (!spot.isOccupied()) {
                if (spot.getFloor() > this.activeFloorCount) {
                    spot.setEcoShutdown(true);
                } else if (spot.getStatus() == SpotStatus.ECO_SHUTDOWN && !(floor3EcoMode && spot.getFloor() == ecoFloor)) {
                    spot.setEcoShutdown(false);
                }
            }
            // 2. Mở/đóng khu VIP theo vùng gốc (không hardcode mã ô)
            if (baseZone == SpotZoneType.VIP_DEDICATED && !spot.isOccupied() && !spot.hasEvCharger()) {
                if (enableVip) {
                    spot.setZoneType(SpotZoneType.VIP_DEDICATED);
                    spot.setHasFloorLock(hardwareConfig.getQuantity(HardwareDeviceType.SMART_FLOOR_LOCK) >= 5);
                } else {
                    spot.setZoneType(enableResident ? SpotZoneType.MIXED_QUOTA : SpotZoneType.STANDARD);
                    spot.setHasFloorLock(false);
                }
            }
            // 3. Mở/đóng khu Đặt trước theo vùng gốc
            if (baseZone == SpotZoneType.RESERVED_BAY && !spot.isOccupied() && !spot.hasEvCharger()) {
                if (enablePreBooking) {
                    spot.setZoneType(SpotZoneType.RESERVED_BAY);
                    spot.setHasFloorLock(hardwareConfig.getQuantity(HardwareDeviceType.SMART_FLOOR_LOCK) >= 9);
                } else {
                    spot.setZoneType(SpotZoneType.STANDARD);
                    spot.setHasFloorLock(false);
                }
            }
            // 4. Mở/đóng khu riêng cư dân theo vùng gốc
            if (baseZone == SpotZoneType.RESIDENT_ONLY && !spot.isOccupied() && !spot.hasEvCharger()) {
                spot.setZoneType(enableResident ? SpotZoneType.RESIDENT_ONLY : SpotZoneType.STANDARD);
            }
            repo.updateSpotState(spot);
            notifyListeners(l -> l.onSpotStateChanged(spot));
        }

        syncSpotLevelCountsIntoConfig();
        persistHardwareConfig();

        LocalDateTime ts = now != null ? now : LocalDateTime.now();
        recordAudit(ts, currentOperatorRole, "CONFIGURE_GARAGE_PROFILE", "TOÀN BÃI",
                String.format("Cập nhật mô hình bãi: %d tầng · Cư dân=%s · VIP=%s · Đặt trước=%s.",
                        this.activeFloorCount,
                        enableResident ? "Bật" : "Tắt",
                        enableVip ? "Bật" : "Tắt",
                        enablePreBooking ? "Bật" : "Tắt"));
        syncStats();
    }

    public synchronized EvLoadBalancer.PowerAllocationSnapshot computeEvPowerAllocation() {
        List<EvLoadBalancer.ChargingDemand> demands = new ArrayList<>();
        for (ParkingSession session : activeSessionByCanonicalPlate.values()) {
            if (session.isEvCardSwiped()
                    && session.getState() == SessionState.CHARGING_EV
                    && session.getEvCurrentBatteryPct() < 100.0) {
                ParkingSpot spot = spotsById.get(session.getSpotId());
                if (spot != null && spot.hasEvCharger()) {
                    double maxKw = "ELECTRIC_MOTORCYCLE".equalsIgnoreCase(session.getVehicleType())
                            ? 1.5
                            : (spot.isEvFastDcCharger() ? 60.0 : 22.0);
                    demands.add(new EvLoadBalancer.ChargingDemand(
                            spot.getSpotId(),
                            session.getLicensePlate(),
                            session.getCustomerType(),
                            session.getEvCurrentBatteryPct(),
                            maxKw
                    ));
                }
            }
        }
        return evLoadBalancer.allocate(demands, evSubstationLimitKw);
    }

    public synchronized void setAllocationStrategy(SpotAllocationStrategy strategy) {
        if (strategy == null) throw new IllegalArgumentException("allocationStrategy không được null!");
        this.allocationStrategy = strategy;
    }

    public synchronized SpotAllocationStrategy getAllocationStrategy() { return this.allocationStrategy; }

    public synchronized SensingTier getSensingTier() { return sensingTier; }
    public synchronized void setSensingTier(SensingTier sensingTier) {
        if (sensingTier != null) {
            this.sensingTier = sensingTier;
            HardwareConfiguration next = HardwareConfiguration.fromPresetScaled(
                    sensingTier,
                    Math.max(10, spotsById.size()),
                    Math.max(1, configuredFloorCount),
                    Math.max(1, entryLaneCount),
                    Math.max(1, exitLaneCount));
            next.setProjectName(this.hardwareConfig.getProjectName());
            next.copyPricingFrom(this.hardwareConfig);
            this.hardwareConfig = next;
            persistHardwareConfig();
            HardwareConfiguration snapshot = this.hardwareConfig.copy();
            notifyListeners(l -> l.onHardwareConfigChanged(snapshot));
        }
    }

    public synchronized HardwareConfiguration getHardwareConfig() {
        return hardwareConfig.copy();
    }

    public synchronized HardwareConfiguration.DerivedCapabilities getHardwareCapabilities() {
        int totalSpots = Math.max(1, spotsById.size());
        return hardwareConfig.computeCapabilities(totalSpots,
                Math.max(1, configuredFloorCount),
                Math.max(1, entryLaneCount),
                Math.max(1, exitLaneCount));
    }

    /**
     * Thay đổi quy mô vật lý thực của bãi đỗ xe (số ô, số tầng, số làn vào/ra) và đồng bộ xuống DB.
     * Trả về true nếu bố cục hình học (số ô, số tầng hoặc số làn) thực sự thay đổi.
     */
    public synchronized boolean resizeGarageLayout(int targetTotalSpots,
                                                   int targetFloors,
                                                   int targetEntryLanes,
                                                   int targetExitLanes,
                                                   HardwareConfiguration newConfig,
                                                   LocalDateTime now) {
        int spots = Math.max(20, Math.min(1000, targetTotalSpots));
        int floors = Math.max(1, Math.min(6, targetFloors));
        int entries = Math.max(1, Math.min(8, targetEntryLanes));
        int exits = Math.max(1, Math.min(8, targetExitLanes));

        boolean spotsOrFloorsChanged = (spots != spotsById.size()) || (floors != configuredFloorCount);
        boolean lanesChanged = (entries != entryLaneCount) || (exits != exitLaneCount);

        this.entryLaneCount = entries;
        this.exitLaneCount = exits;

        if (spotsOrFloorsChanged) {
            List<ParkingSpot> generated = generateDynamicSpots(spots, floors);
            activeSessionsBySpotId.clear();
            activeSessionByCanonicalPlate.clear();
            overstayAlertedSessions.clear();
            evIdleAlertedSessions.clear();
            reservationsById.values().removeIf(Reservation::isActive);

            repo.replaceGarageSpots(generated);
            spotsById.clear();
            baseZoneBySpotId.clear();
            for (ParkingSpot s : generated) {
                spotsById.put(s.getSpotId(), s);
                baseZoneBySpotId.put(s.getSpotId(), s.getZoneType());
            }
            this.configuredFloorCount = floors;
            this.activeFloorCount = floors;
            this.floor3EcoMode = false;

            // Gắn lại biển số VIP vào các ô VIP_DEDICATED mới (kể cả khi đổi số tầng hoặc định dạng mã ô)
            List<ParkingSpot> newVipSpots = generated.stream()
                    .filter(s -> s.getZoneType() == SpotZoneType.VIP_DEDICATED)
                    .toList();
            int nextVipSpotIdx = 0;
            for (Subscription sub : subscriptionsById.values()) {
                if (sub.getCustomerType() == CustomerType.VIP) {
                    ParkingSpot existingTarget = sub.getAssignedSpotId() != null ? spotsById.get(sub.getAssignedSpotId()) : null;
                    if (existingTarget != null && existingTarget.getZoneType() == SpotZoneType.VIP_DEDICATED) {
                        existingTarget.setDedicatedPlate(sub.getLicensePlate());
                    } else if (nextVipSpotIdx < newVipSpots.size()) {
                        ParkingSpot reassigned = newVipSpots.get(nextVipSpotIdx++);
                        reassigned.setDedicatedPlate(sub.getLicensePlate());
                    }
                }
            }
        }

        HardwareConfiguration cfgToApply = newConfig != null ? newConfig : this.hardwareConfig;
        applyHardwareConfigurationToGarage(cfgToApply, true, now);
        // Nếu người dùng truyền vào cấu hình tùy chỉnh, giữ lại số lượng cảm biến/camera tối đa theo quy mô mới
        for (ParkingSpot s : spotsById.values()) {
            repo.updateSpotState(s);
        }
        syncStats();

        if (spotsOrFloorsChanged || lanesChanged) {
            LocalDateTime ts = now != null ? now : LocalDateTime.now();
            recordAudit(ts, currentOperatorRole, "RESIZE_GARAGE_LAYOUT",
                    String.format("%d ô · %d tầng", spots, floors),
                    String.format("Đổi quy mô bãi xe: %d ô · %d tầng · %d làn vào / %d làn ra.",
                            spots, floors, entries, exits));
        }
        return spotsOrFloorsChanged || lanesChanged;
    }

    private List<ParkingSpot> generateDynamicSpots(int totalSpots, int floors) {
        List<ParkingSpot> list = new ArrayList<>(totalSpots);
        int[] perFloor = new int[floors];
        if (totalSpots == 60 && floors == 3) {
            perFloor[0] = 20;
            perFloor[1] = 25;
            perFloor[2] = 15;
        } else {
            int base = totalSpots / floors;
            int rem = totalSpots % floors;
            for (int f = 0; f < floors; f++) perFloor[f] = base;
            // Phân bổ phần dư ưu tiên từ tầng 2 (nếu >= 2 tầng)
            int startIdx = floors >= 2 ? 1 : 0;
            for (int r = 0; r < rem; r++) {
                perFloor[(startIdx + r) % floors]++;
            }
        }

        String[] defaultVipPlates = {"30A-888.88", "30E-999.99", "29A-666.66", "30G-777.77", "51G-555.55"};
        int vipIdx = 0;

        for (int fIdx = 0; fIdx < floors; fIdx++) {
            int floor = fIdx + 1;
            int count = perFloor[fIdx];
            String idFmt = count >= 100 ? "F%d-%03d" : "F%d-%02d";

            if (floors == 1) {
                int smallStd = Math.max(1, (int) Math.round(count * 0.28));
                int smallEv = Math.max(1, (int) Math.round(count * 0.08));
                int medRes = enablePreBookingGroup ? Math.max(1, (int) Math.round(count * 0.10)) : 0;
                int medVip = enableVipGroup ? Math.max(1, (int) Math.round(count * 0.08)) : 0;
                int medEv = Math.max(1, (int) Math.round(count * 0.12));
                int largeStd = Math.max(1, (int) Math.round(count * 0.12));

                for (int i = 1; i <= count; i++) {
                    String id = String.format(idFmt, floor, i);
                    if (i <= smallStd) {
                        list.add(new ParkingSpot(id, floor, SpotSize.SMALL, SpotZoneType.STANDARD, false, false, null));
                    } else if (i <= smallStd + smallEv) {
                        list.add(new ParkingSpot(id, floor, SpotSize.SMALL, SpotZoneType.EV_CHARGING, false, true, null));
                    } else if (i <= smallStd + smallEv + medRes) {
                        list.add(new ParkingSpot(id, floor, SpotSize.MEDIUM, SpotZoneType.RESERVED_BAY, true, false, null));
                    } else if (i <= smallStd + smallEv + medRes + medVip) {
                        String vp = vipIdx < defaultVipPlates.length ? defaultVipPlates[vipIdx++] : null;
                        list.add(new ParkingSpot(id, floor, SpotSize.MEDIUM, SpotZoneType.VIP_DEDICATED, true, false, vp));
                    } else if (i <= smallStd + smallEv + medRes + medVip + medEv) {
                        list.add(new ParkingSpot(id, floor, SpotSize.MEDIUM, SpotZoneType.EV_CHARGING, false, true, null));
                    } else if (i > count - largeStd) {
                        list.add(new ParkingSpot(id, floor, SpotSize.LARGE, SpotZoneType.STANDARD, false, false, null));
                    } else {
                        SpotZoneType z = enableResidentGroup ? SpotZoneType.MIXED_QUOTA : SpotZoneType.STANDARD;
                        list.add(new ParkingSpot(id, floor, SpotSize.MEDIUM, z, false, false, null));
                    }
                }
            } else if (floor == 1) {
                boolean classicLayout = (totalSpots == 60 && floors == 3);
                if (classicLayout) {
                    int smallStd = Math.max(1, (int) Math.round(count * 0.55));
                    int smallEv = Math.max(1, (int) Math.round(count * 0.15));
                    int medRes = enablePreBookingGroup ? Math.max(1, (int) Math.round(count * 0.15)) : 0;
                    for (int i = 1; i <= count; i++) {
                        String id = String.format(idFmt, floor, i);
                        if (i <= smallStd) {
                            list.add(new ParkingSpot(id, floor, SpotSize.SMALL, SpotZoneType.STANDARD, false, false, null));
                        } else if (i <= smallStd + smallEv) {
                            list.add(new ParkingSpot(id, floor, SpotSize.SMALL, SpotZoneType.EV_CHARGING, false, true, null));
                        } else if (i <= smallStd + smallEv + medRes) {
                            list.add(new ParkingSpot(id, floor, SpotSize.MEDIUM, SpotZoneType.RESERVED_BAY, true, false, null));
                        } else {
                            list.add(new ParkingSpot(id, floor, SpotSize.MEDIUM, SpotZoneType.STANDARD, false, false, null));
                        }
                    }
                } else {
                    // Quy mô động ưu tiên thực tế Việt Nam: xe máy chiếm phần lớn tầng 1 (chỉ dành số ít ô LARGE cho xe lớn)
                    int largeStd = count <= 4 ? 1 : Math.min(3, Math.max(2, (int) Math.round(totalSpots * 0.05)));
                    int remaining = Math.max(0, count - largeStd);
                    int smallStd = Math.max(1, (int) Math.round(remaining * 0.65));
                    int smallEv = remaining > smallStd ? Math.max(1, (int) Math.round(remaining * 0.20)) : 0;
                    int medRes = (enablePreBookingGroup && remaining > smallStd + smallEv)
                            ? Math.max(1, remaining - smallStd - smallEv) : 0;
                    for (int i = 1; i <= count; i++) {
                        String id = String.format(idFmt, floor, i);
                        if (i > count - largeStd) {
                            list.add(new ParkingSpot(id, floor, SpotSize.LARGE, SpotZoneType.STANDARD, false, false, null));
                        } else if (i <= smallStd) {
                            list.add(new ParkingSpot(id, floor, SpotSize.SMALL, SpotZoneType.STANDARD, false, false, null));
                        } else if (i <= smallStd + smallEv) {
                            list.add(new ParkingSpot(id, floor, SpotSize.SMALL, SpotZoneType.EV_CHARGING, false, true, null));
                        } else if (i <= smallStd + smallEv + medRes) {
                            list.add(new ParkingSpot(id, floor, SpotSize.MEDIUM, SpotZoneType.RESERVED_BAY, true, false, null));
                        } else {
                            list.add(new ParkingSpot(id, floor, SpotSize.MEDIUM, SpotZoneType.STANDARD, false, false, null));
                        }
                    }
                }
            } else if (floor == 3) {
                boolean classicLayout = (totalSpots == 60 && floors == 3);
                if (classicLayout) {
                    int largeStd = Math.max(1, (int) Math.round(count * 0.60));
                    for (int i = 1; i <= count; i++) {
                        String id = String.format(idFmt, floor, i);
                        if (i <= largeStd) {
                            list.add(new ParkingSpot(id, floor, SpotSize.LARGE, SpotZoneType.STANDARD, false, false, null));
                        } else {
                            SpotZoneType z = enableResidentGroup ? SpotZoneType.RESIDENT_ONLY : SpotZoneType.STANDARD;
                            list.add(new ParkingSpot(id, floor, SpotSize.MEDIUM, z, false, false, null));
                        }
                    }
                } else {
                    int resCount = enableResidentGroup ? Math.max(1, (int) Math.round(count * 0.40)) : 0;
                    for (int i = 1; i <= count; i++) {
                        String id = String.format(idFmt, floor, i);
                        SpotZoneType z = (i > count - resCount)
                                ? SpotZoneType.RESIDENT_ONLY
                                : (enableResidentGroup ? SpotZoneType.MIXED_QUOTA : SpotZoneType.STANDARD);
                        list.add(new ParkingSpot(id, floor, SpotSize.MEDIUM, z, false, false, null));
                    }
                }
            } else {
                // Tầng 2 (và tầng 4..6): tầng 4+ bổ sung khu xe máy để sát tỉ lệ xe máy Việt Nam
                boolean extraMotoFloor = (floors >= 4 && floor == 4);
                if (extraMotoFloor) {
                    int smallStd = Math.max(1, (int) Math.round(count * 0.65));
                    int smallEv = Math.max(1, (int) Math.round(count * 0.15));
                    for (int i = 1; i <= count; i++) {
                        String id = String.format(idFmt, floor, i);
                        if (i <= smallStd) {
                            list.add(new ParkingSpot(id, floor, SpotSize.SMALL, SpotZoneType.STANDARD, false, false, null));
                        } else if (i <= smallStd + smallEv) {
                            list.add(new ParkingSpot(id, floor, SpotSize.SMALL, SpotZoneType.EV_CHARGING, false, true, null));
                        } else {
                            SpotZoneType z = enableResidentGroup ? SpotZoneType.MIXED_QUOTA : SpotZoneType.STANDARD;
                            list.add(new ParkingSpot(id, floor, SpotSize.MEDIUM, z, false, false, null));
                        }
                    }
                } else {
                    int evCount = Math.max(1, (int) Math.round(count * 0.20));
                    int vipCount = (floor == 2 && enableVipGroup) ? Math.max(1, Math.min(5, (int) Math.round(count * 0.15))) : 0;
                    int mainCount = Math.max(0, count - evCount - vipCount);
                    for (int i = 1; i <= count; i++) {
                        String id = String.format(idFmt, floor, i);
                        if (i <= mainCount) {
                            SpotZoneType z = enableResidentGroup ? SpotZoneType.MIXED_QUOTA : SpotZoneType.STANDARD;
                            list.add(new ParkingSpot(id, floor, SpotSize.MEDIUM, z, false, false, null));
                        } else if (i <= mainCount + vipCount) {
                            String vp = vipIdx < defaultVipPlates.length ? defaultVipPlates[vipIdx++] : null;
                            list.add(new ParkingSpot(id, floor, SpotSize.MEDIUM, SpotZoneType.VIP_DEDICATED, true, false, vp));
                        } else {
                            list.add(new ParkingSpot(id, floor, SpotSize.MEDIUM, SpotZoneType.EV_CHARGING, false, true, null));
                        }
                    }
                }
            }
        }

        // Gắn camera báo trống mặc định cho các khu trọng điểm
        for (ParkingSpot s : list) {
            boolean defaultCam = s.hasEvCharger()
                    || s.getZoneType() == SpotZoneType.EV_CHARGING
                    || s.getZoneType() == SpotZoneType.VIP_DEDICATED
                    || s.getZoneType() == SpotZoneType.RESERVED_BAY;
            s.setHasPgsCamera(defaultCam);
        }
        return list;
    }

    /**
     * Cập nhật cấu hình thiết bị toàn bãi (BOM) và tùy chọn đồng bộ trực tiếp thiết bị cấp ô lên sơ đồ 60 ô.
     */
    public synchronized void applyHardwareConfigurationToGarage(HardwareConfiguration newConfig,
                                                                boolean syncPhysicalSpots,
                                                                LocalDateTime now) {
        if (newConfig == null) throw new IllegalArgumentException("newConfig không được null!");
        this.hardwareConfig = newConfig.copy();
        if (newConfig.getBasePreset() != null) {
            this.sensingTier = newConfig.getBasePreset();
        }
        if (syncPhysicalSpots) {
            syncConfiguredSpotDevicesToGarage();
            syncSpotLevelCountsIntoConfig();
        }
        persistHardwareConfig();
        LocalDateTime ts = now != null ? now : LocalDateTime.now();
        long capex = this.hardwareConfig.computeTotalCapex();
        recordAudit(ts, currentOperatorRole, "APPLY_HARDWARE_CONFIG", this.hardwareConfig.getConfigName(),
                String.format("CAPEX %,d ₫ | LPR=%d, RFID=%d, Barie=%d, PoF=%d, PGS=%d, Lock=%d, AC=%d, DC=%d",
                        capex,
                        this.hardwareConfig.getQuantity(HardwareDeviceType.LPR_CAMERA),
                        this.hardwareConfig.getQuantity(HardwareDeviceType.RFID_UHF_READER),
                        this.hardwareConfig.getQuantity(HardwareDeviceType.HIGH_SPEED_BARRIER),
                        this.hardwareConfig.getQuantity(HardwareDeviceType.PAY_ON_FOOT_KIOSK),
                        this.hardwareConfig.getQuantity(HardwareDeviceType.PGS_SPOT_CAMERA),
                        this.hardwareConfig.getQuantity(HardwareDeviceType.SMART_FLOOR_LOCK),
                        this.hardwareConfig.getQuantity(HardwareDeviceType.EV_CHARGER_AC),
                        this.hardwareConfig.getQuantity(HardwareDeviceType.EV_CHARGER_DC_FAST)));
        HardwareConfiguration snapshot = this.hardwareConfig.copy();
        notifyListeners(l -> l.onHardwareConfigChanged(snapshot));
        for (ParkingSpot spot : spotsById.values()) {
            notifyListeners(l -> l.onSpotStateChanged(spot));
        }
    }

    private static boolean isDefaultEvBay(String spotId) {
        if (spotId == null) return false;
        return switch (spotId) {
            case "F1-13", "F1-14", "F1-15", "F1-16",
                 "F2-21", "F2-22", "F2-23", "F2-24", "F2-25" -> true;
            default -> false;
        };
    }

    private void syncConfiguredSpotDevicesToGarage() {
        int targetPgs = Math.min(spotsById.size(), hardwareConfig.getQuantity(HardwareDeviceType.PGS_SPOT_CAMERA));
        int targetLock = hardwareConfig.getQuantity(HardwareDeviceType.SMART_FLOOR_LOCK);
        int targetDc = hardwareConfig.getQuantity(HardwareDeviceType.EV_CHARGER_DC_FAST);
        int targetAc = hardwareConfig.getQuantity(HardwareDeviceType.EV_CHARGER_AC);
        int targetMotoEv = hardwareConfig.getQuantity(HardwareDeviceType.EV_CHARGER_MOTO);

        List<ParkingSpot> allSpots = new ArrayList<>(spotsById.values());
        allSpots.sort(Comparator.comparingInt(ParkingSpot::getFloor).thenComparing(ParkingSpot::getSpotId));

        // 1. Khóa gập mặt đất (ưu tiên VIP -> RESERVED -> ô trống MEDIUM/LARGE không sạc EV)
        Set<String> lockIds = new HashSet<>();
        List<ParkingSpot> lockOrder = new ArrayList<>(allSpots);
        lockOrder.sort(Comparator
                .comparingInt((ParkingSpot s) -> s.getZoneType() == SpotZoneType.VIP_DEDICATED ? 0
                        : (s.getZoneType() == SpotZoneType.RESERVED_BAY ? 1
                        : (s.getSize() != SpotSize.SMALL ? 2 : 3)))
                .thenComparingInt(ParkingSpot::getFloor)
                .thenComparing(ParkingSpot::getSpotId));
        for (ParkingSpot s : lockOrder) {
            if (lockIds.size() >= targetLock) break;
            if (s.getParkedCount() > 1) continue;
            if (s.hasEvCharger() && s.getZoneType() == SpotZoneType.EV_CHARGING) continue;
            lockIds.add(s.getSpotId());
        }
        for (ParkingSpot s : allSpots) {
            if (s.getParkedCount() > 1 && !s.hasFloorLock()) continue;
            s.setHasFloorLock(lockIds.contains(s.getSpotId()));
        }

        // 2. Trụ sạc EV (DC 60kW & AC 22kW chỉ lắp ô ô tô MEDIUM/LARGE; điểm sạc 2kW chỉ lắp ô xe máy SMALL)
        Set<String> activeChargingSpotIds = new HashSet<>();
        for (ParkingSession sess : activeSessionByCanonicalPlate.values()) {
            if (sess.isEvCardSwiped()) {
                activeChargingSpotIds.add(sess.getSpotId());
            }
        }
        Set<String> dcIds = new HashSet<>();
        Set<String> acIds = new HashSet<>();
        Set<String> motoEvIds = new HashSet<>();

        List<ParkingSpot> dcCandidates = new ArrayList<>(allSpots);
        dcCandidates.sort(Comparator
                .comparingInt((ParkingSpot s) -> s.isEvFastDcCharger() ? 0
                        : (s.getZoneType() == SpotZoneType.EV_CHARGING ? 1
                        : (s.getZoneType() == SpotZoneType.STANDARD || s.getZoneType() == SpotZoneType.MIXED_QUOTA ? 2 : 3)))
                .thenComparingInt(ParkingSpot::getFloor)
                .thenComparing(ParkingSpot::getSpotId));
        for (ParkingSpot s : dcCandidates) {
            if (dcIds.size() >= targetDc) break;
            if (s.getSize() == SpotSize.SMALL) continue;
            if (s.getParkedCount() > 1) continue;
            if (s.getZoneType() == SpotZoneType.VIP_DEDICATED || s.getZoneType() == SpotZoneType.RESERVED_BAY) continue;
            dcIds.add(s.getSpotId());
        }

        List<ParkingSpot> acCandidates = new ArrayList<>(allSpots);
        acCandidates.sort(Comparator
                .comparingInt((ParkingSpot s) -> activeChargingSpotIds.contains(s.getSpotId()) ? 0
                        : (s.getZoneType() == SpotZoneType.EV_CHARGING ? 1
                        : (s.hasEvCharger() ? 2
                        : (isDefaultEvBay(s.getSpotId()) ? 3
                        : (s.getZoneType() == SpotZoneType.STANDARD || s.getZoneType() == SpotZoneType.MIXED_QUOTA ? 4 : 5)))))
                .thenComparingInt(ParkingSpot::getFloor)
                .thenComparing(ParkingSpot::getSpotId));
        for (ParkingSpot s : acCandidates) {
            if (acIds.size() >= targetAc) break;
            if (s.getSize() == SpotSize.SMALL) continue;
            if (dcIds.contains(s.getSpotId())) continue;
            if (s.getParkedCount() > 1) continue;
            if (s.getZoneType() == SpotZoneType.VIP_DEDICATED || s.getZoneType() == SpotZoneType.RESERVED_BAY) continue;
            acIds.add(s.getSpotId());
        }

        List<ParkingSpot> motoCandidates = new ArrayList<>(allSpots);
        motoCandidates.sort(Comparator
                .comparingInt((ParkingSpot s) -> activeChargingSpotIds.contains(s.getSpotId()) ? 0
                        : (s.getZoneType() == SpotZoneType.EV_CHARGING ? 1
                        : (s.hasEvCharger() ? 2
                        : (isDefaultEvBay(s.getSpotId()) ? 3 : 4))))
                .thenComparingInt(ParkingSpot::getFloor)
                .thenComparing(ParkingSpot::getSpotId));
        for (ParkingSpot s : motoCandidates) {
            if (motoEvIds.size() >= targetMotoEv) break;
            if (s.getSize() != SpotSize.SMALL) continue;
            if (s.getParkedCount() > 1) continue;
            if (s.getZoneType() == SpotZoneType.VIP_DEDICATED || s.getZoneType() == SpotZoneType.RESERVED_BAY) continue;
            motoEvIds.add(s.getSpotId());
        }

        // Đảm bảo không gỡ trụ sạc của ô đang có xe cắm sạc thật
        for (String busyId : activeChargingSpotIds) {
            ParkingSpot bs = spotsById.get(busyId);
            if (bs == null) continue;
            if (bs.getSize() == SpotSize.SMALL) {
                motoEvIds.add(busyId);
            } else if (!dcIds.contains(busyId) && !acIds.contains(busyId)) {
                acIds.add(busyId);
            }
        }

        for (ParkingSpot s : allSpots) {
            boolean wantDc = dcIds.contains(s.getSpotId());
            boolean wantAc = acIds.contains(s.getSpotId()) || motoEvIds.contains(s.getSpotId());
            boolean wantEv = wantDc || wantAc;
            s.setHasEvCharger(wantEv);
            s.setEvFastDcCharger(wantDc);
            if (wantEv && (s.getZoneType() == SpotZoneType.STANDARD || s.getZoneType() == SpotZoneType.MIXED_QUOTA)) {
                s.setZoneType(SpotZoneType.EV_CHARGING);
            } else if (!wantEv && s.getZoneType() == SpotZoneType.EV_CHARGING) {
                s.setZoneType(s.getFloor() == 2 ? SpotZoneType.MIXED_QUOTA : SpotZoneType.STANDARD);
            }
        }

        // 3. Camera báo trống từng ô (ưu tiên khu sạc EV -> VIP -> Đặt trước -> tầng 2 -> tầng 1 -> tầng 3)
        List<ParkingSpot> pgsOrder = new ArrayList<>(allSpots);
        pgsOrder.sort(Comparator
                .comparingInt((ParkingSpot s) -> (s.hasEvCharger() || s.getZoneType() == SpotZoneType.EV_CHARGING) ? 0
                        : (s.getZoneType() == SpotZoneType.VIP_DEDICATED ? 1
                        : (s.getZoneType() == SpotZoneType.RESERVED_BAY ? 2
                        : (s.getFloor() == 2 ? 3 : (s.getFloor() == 1 ? 4 : 5)))))
                .thenComparing(ParkingSpot::getSpotId));
        Set<String> pgsIds = new HashSet<>();
        for (ParkingSpot s : pgsOrder) {
            if (pgsIds.size() >= targetPgs) break;
            pgsIds.add(s.getSpotId());
        }
        for (ParkingSpot s : allSpots) {
            s.setHasPgsCamera(pgsIds.contains(s.getSpotId()));
            repo.updateSpotState(s);
        }
    }

    /**
     * Lắp hoặc gỡ thiết bị trực tiếp trên một ô đỗ (lưu SQLite & đồng bộ BOM toàn bãi).
     */
    public synchronized ParkingSpot configureSpotHardware(String spotId,
                                                          boolean hasEvCharger,
                                                          boolean fastDc,
                                                          boolean hasFloorLock,
                                                          boolean hasPgsCamera,
                                                          LocalDateTime now) {
        if (spotId == null || spotId.isBlank()) {
            throw new IllegalArgumentException("Mã ô đỗ không hợp lệ!");
        }
        ParkingSpot spot = spotsById.get(spotId.trim().toUpperCase());
        if (spot == null) {
            throw new IllegalArgumentException("Không tìm thấy ô đỗ " + spotId);
        }
        if (fastDc && !hasEvCharger) {
            fastDc = false;
        }
        if (fastDc && spot.getSize() == SpotSize.SMALL) {
            throw new IllegalArgumentException("Trụ sạc nhanh DC 60kW chỉ lắp cho ô Ô tô/Xe lớn (MEDIUM/LARGE)!");
        }
        List<ParkingSession> sessions = activeSessionsBySpotId.getOrDefault(spot.getSpotId(), List.of());
        boolean anyCharging = sessions.stream().anyMatch(ParkingSession::isEvCardSwiped);
        if (!hasEvCharger && anyCharging) {
            throw new IllegalStateException("Ô " + spot.getSpotId() + " đang có xe cắm sạc EV, không thể gỡ trụ sạc!");
        }
        if (spot.getParkedCount() > 1 && (hasFloorLock || hasEvCharger)) {
            throw new IllegalStateException("Ô " + spot.getSpotId() + " đang đỗ multi-slot (>1 xe máy), không thể lắp khóa gập/trụ sạc!");
        }

        spot.setHasEvCharger(hasEvCharger);
        spot.setEvFastDcCharger(fastDc);
        spot.setHasFloorLock(hasFloorLock);
        spot.setHasPgsCamera(hasPgsCamera);

        if (hasEvCharger && (spot.getZoneType() == SpotZoneType.STANDARD || spot.getZoneType() == SpotZoneType.MIXED_QUOTA)) {
            spot.setZoneType(SpotZoneType.EV_CHARGING);
        } else if (!hasEvCharger && spot.getZoneType() == SpotZoneType.EV_CHARGING) {
            spot.setZoneType(spot.getFloor() == 2 ? SpotZoneType.MIXED_QUOTA : SpotZoneType.STANDARD);
        }

        repo.updateSpotState(spot);
        syncSpotLevelCountsIntoConfig();
        hardwareConfig.setBasePreset(null);
        hardwareConfig.setConfigName("Tự thiết kế (Custom)");
        persistHardwareConfig();

        LocalDateTime ts = now != null ? now : LocalDateTime.now();
        recordAudit(ts, currentOperatorRole, "CONFIGURE_SPOT_HARDWARE", spot.getSpotId(),
                String.format("EV=%s, FloorLock=%s, PGS=%s",
                        hasEvCharger ? (fastDc ? "DC_60kW" : "AC_22kW") : "OFF",
                        hasFloorLock ? "ON" : "OFF",
                        hasPgsCamera ? "ON" : "OFF"));

        HardwareConfiguration snapshot = hardwareConfig.copy();
        notifyListeners(l -> l.onSpotStateChanged(spot));
        notifyListeners(l -> l.onHardwareConfigChanged(snapshot));
        return spot;
    }

    public synchronized OperatorRole getCurrentOperatorRole() { return currentOperatorRole; }
    public synchronized void setCurrentOperatorRole(OperatorRole role) {
        if (role != null) this.currentOperatorRole = role;
    }

    public synchronized int getResidentQuotaHold() { return residentQuotaHold; }
    public synchronized void setResidentQuotaHold(int hold) { this.residentQuotaHold = Math.max(0, Math.min(15, hold)); }

    public synchronized boolean isFloor3EcoMode() { return floor3EcoMode; }

    public synchronized double getSimulatedHoursElapsed() { return simulatedHoursElapsed; }

    public synchronized int getActiveFloorsCount() {
        if (spotsById.isEmpty()) return Math.max(1, activeFloorCount);
        Set<Integer> openFloors = new HashSet<>();
        for (ParkingSpot spot : spotsById.values()) {
            if (spot.getStatus() != SpotStatus.ECO_SHUTDOWN) {
                openFloors.add(spot.getFloor());
            }
        }
        return Math.max(1, openFloors.size());
    }

    public void addListener(ParkingListener listener) {
        if (listener == null) throw new IllegalArgumentException("listener không được null!");
        listeners.addIfAbsent(listener);
    }

    public void removeListener(ParkingListener listener) {
        if (listener != null) listeners.remove(listener);
    }

    private void notifyListeners(Consumer<ParkingListener> event) {
        for (ParkingListener listener : listeners) {
            try {
                event.accept(listener);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Listener gặp lỗi khi xử lý sự kiện", e);
            }
        }
    }

    // --------------------------------------------------------- SimClock Tick (EV Charging, No-show Expiry, Overstay)

    public synchronized void tick(LocalDateTime currentTime) {
        if (currentTime == null) throw new IllegalArgumentException("currentTime không được null!");

        double deltaMinutes = 0.0;
        if (lastTickTime != null && currentTime.isAfter(lastTickTime)) {
            deltaMinutes = Duration.between(lastTickTime, currentTime).toSeconds() / 60.0;
            simulatedHoursElapsed += (deltaMinutes / 60.0);
        }
        if (lastTickTime == null || !currentTime.isBefore(lastTickTime)) {
            lastTickTime = currentTime;
        }

        // 1. Tự động kiểm tra đặt chỗ trước quá hạn (No-show Auto-Expire)
        for (Reservation r : reservationsById.values()) {
            if (r.isExpiredAt(currentTime)) {
                r.setStatus(Reservation.Status.EXPIRED_NO_SHOW);
                repo.updateReservation(r);
                ParkingSpot spot = spotsById.get(r.getSpotId());
                if (spot != null && spot.getStatus() == SpotStatus.RESERVED) {
                    spot.clearReservation();
                    repo.updateSpotState(spot);
                    syncStats();
                    notifyListeners(l -> l.onSpotStateChanged(spot));
                }
                stats.recordNoShowDeposit(r.getDepositFee());
                reportIncident(currentTime, "RESERVATION_NO_SHOW", Incident.Severity.INFO,
                        r.getSpotId(), r.getLicensePlate(),
                        String.format("Đơn %s quá hạn giữ chỗ -> Tự hủy, thu cọc %,d ₫ và nhả ô %s.",
                                r.getBookingCode(), r.getDepositFee(), r.getSpotId()));
                notifyListeners(l -> l.onReservationUpdated(r));
            }
        }

        // 2. Cập nhật tiến trình sạc xe điện EV & mốc đầy pin (tính Idle Fee)
        if (deltaMinutes > 0.0) {
            recordEvPowerSample(currentTime);
            EvLoadBalancer.PowerAllocationSnapshot powerSnap = computeEvPowerAllocation();
            for (ParkingSession session : activeSessionByCanonicalPlate.values()) {
                if (session.isEvCardSwiped() && session.getState() == SessionState.CHARGING_EV) {
                    ParkingSpot spot = spotsById.get(session.getSpotId());
                    if (spot != null && spot.hasEvCharger()) {
                        double maxKw = "ELECTRIC_MOTORCYCLE".equalsIgnoreCase(session.getVehicleType())
                                ? 1.5
                                : (spot.isEvFastDcCharger() ? 60.0 : 22.0);
                        double effectiveKw = powerSnap.allocatedKwBySpot().getOrDefault(spot.getSpotId(), maxKw);
                        double batteryCap = "ELECTRIC_MOTORCYCLE".equalsIgnoreCase(session.getVehicleType()) ? 3.5 : 60.0;
                        if (session.getEvCurrentBatteryPct() < 100.0) {
                            double addedKwh = effectiveKw * (deltaMinutes / 60.0);
                            double remainingKwh = batteryCap * (100.0 - session.getEvCurrentBatteryPct()) / 100.0;
                            double actualAdded = Math.min(addedKwh, remainingKwh);
                            session.setEvKwhDelivered(session.getEvKwhDelivered() + actualAdded);
                            double newPct = Math.min(100.0, session.getEvCurrentBatteryPct() + (actualAdded / batteryCap) * 100.0);
                            session.setEvCurrentBatteryPct(newPct);
                            if (newPct >= 99.9 && session.getEvFullSince() == null) {
                                session.setEvCurrentBatteryPct(100.0);
                                session.setEvFullSince(currentTime);
                            }
                            repo.updateActiveSession(session);
                        } else if (session.getEvFullSince() != null
                                && session.getEvIdleMinutes(currentTime) >= BillingCalculator.EV_IDLE_GRACE_MINUTES + 1
                                && evIdleAlertedSessions.add(session.getSessionId())) {
                            reportIncident(currentTime, "EV_IDLE_ALERT", Incident.Severity.WARNING,
                                    session.getSpotId(), session.getLicensePlate(),
                                    "Xe điện " + session.getLicensePlate() + " tại " + session.getSpotId()
                                            + " đã đầy pin 100% quá 15p -> Bắt đầu tính Idle Fee 1,000₫/phút!");
                        }
                    }
                }

                // 3. Cảnh báo xe đỗ quá hạn (> 24h)
                if (session.isOverstay(currentTime) && overstayAlertedSessions.add(session.getSessionId())) {
                    reportIncident(currentTime, "OVERSTAY_ALERT", Incident.Severity.WARNING,
                            session.getSpotId(), session.getLicensePlate(),
                            "Xe " + session.getLicensePlate() + " đỗ quá 24 giờ tại " + session.getSpotId() + " — cần kiểm tra.");
                }
            }
        }

        notifyListeners(l -> l.onClockTick(currentTime));
    }

    // --------------------------------------------------------- Check-In (All 4 Flows + Security + Violations)

    /**
     * API Check-in tương thích ngược với code & unit test gốc.
     */
    public synchronized boolean checkIn(Vehicle vehicle, LocalDateTime entryTime) {
        if (vehicle == null || entryTime == null) {
            throw new IllegalArgumentException("vehicle và entryTime không được null!");
        }
        String canonical = vehicle.getCanonicalPlate();
        if (activeSessionByCanonicalPlate.containsKey(canonical)) {
            throw new IllegalStateException("Xe biển số " + vehicle.getLicensePlate() + " hiện đang ở trong bãi!");
        }
        // Tự động khớp thẻ nếu là cư dân/VIP đã đăng ký trong hệ thống
        Optional<Subscription> sub = findSubscriptionByPlate(vehicle.getLicensePlate());
        String autoCard = sub.map(Subscription::getCardId).orElse(null);
        Optional<Reservation> res = findActiveReservationByPlate(vehicle.getLicensePlate());
        String autoBooking = res.map(Reservation::getBookingCode).orElse(null);

        CheckInOutcome outcome = checkInDetailed(new CheckInRequest(
                vehicle, entryTime, autoCard, autoBooking, null, false, true));
        return outcome.success();
    }

    /**
     * Luồng Check-in đầy đủ cho 4 nhóm khách hàng, bảo mật 2FA, Anti-Passback, Blacklist, Quota,
     * Khóa gập VIP/Reserved, Trụ sạc EV và mô phỏng tài xế đỗ sai (Rogue Driver).
     */
    public synchronized CheckInOutcome checkInDetailed(CheckInRequest req) {
        if (req == null || req.vehicle() == null || req.entryTime() == null) {
            throw new IllegalArgumentException("vehicle và entryTime không được null!");
        }
        Vehicle vehicle = req.vehicle();
        LocalDateTime entryTime = req.entryTime();
        String canonical = vehicle.getCanonicalPlate();

        // 1. Kiểm tra trùng xe đang ở trong bãi
        if (activeSessionByCanonicalPlate.containsKey(canonical)) {
            throw new IllegalStateException("Xe biển số " + vehicle.getLicensePlate() + " hiện đang ở trong bãi!");
        }

        // 2. Kiểm tra danh sách đen (Blacklist)
        BlacklistEntry blacklisted = blacklistByCanonicalPlate.get(canonical);
        if (blacklisted != null) {
            reportIncident(entryTime, "BLACKLIST_DENIED", Incident.Severity.CRITICAL,
                    "GATE-IN", vehicle.getLicensePlate(),
                    "Chặn xe Blacklist " + vehicle.getLicensePlate() + " — Lý do: " + blacklisted.getReason());
            notifyListeners(l -> l.onGateEvent("ENTRY", "BLACKLIST_DENIED", vehicle.getLicensePlate(), false, blacklisted.getReason()));
            return new CheckInOutcome(false, null, null,
                    "CHẶN CỔNG (Blacklist): " + blacklisted.getReason(), "BLACKLIST");
        }

        // 3. Xác định nhóm khách hàng & kiểm tra 2FA / Anti-Passback
        CustomerType customerType = CustomerType.TRANSIENT;
        String usedCardId = req.cardId();
        String vipDedicatedSpotId = null;
        String reservedSpotId = null;
        Reservation matchedReservation = null;
        Subscription matchedSub = null;
        String gateTag = "LPR + VÉ TẠM";
        long prepaidDeposit = 0L;

        // 3a. Kiểm tra Đặt chỗ trước (Pre-Booking) — BẮT BUỘC khớp đúng biển số của đơn đặt chỗ (chống chiếm đoạt Booking Code!)
        if (req.bookingCode() != null && !req.bookingCode().isBlank()) {
            Reservation byCode = findActiveReservationByCode(req.bookingCode());
            if (byCode != null && !byCode.getCanonicalPlate().equals(canonical)) {
                reportIncident(entryTime, "BOOKING_PLATE_MISMATCH", Incident.Severity.CRITICAL,
                        "GATE-IN", vehicle.getLicensePlate(),
                        "Nghi vấn chiếm đoạt mã đặt chỗ " + byCode.getBookingCode() + ": Xe "
                                + vehicle.getLicensePlate() + " không khớp biển đăng ký " + byCode.getLicensePlate() + "!");
                notifyListeners(l -> l.onGateEvent("ENTRY", "BOOKING_MISMATCH", vehicle.getLicensePlate(), false, "Sai biển số mã đặt chỗ!"));
                return new CheckInOutcome(false, null, null,
                        "SAI BIỂN SỐ ĐẶT CHỖ: Mã " + byCode.getBookingCode() + " chỉ áp dụng cho xe " + byCode.getLicensePlate(),
                        "BOOKING_MISMATCH");
            }
            if (byCode != null && !byCode.isExpiredAt(entryTime)) {
                matchedReservation = byCode;
            }
        }
        if (matchedReservation == null) {
            Reservation byPlate = findActiveReservationByPlate(vehicle.getLicensePlate()).orElse(null);
            if (byPlate != null && !byPlate.isExpiredAt(entryTime)) {
                matchedReservation = byPlate;
            }
        }

        if (matchedReservation != null && matchedReservation.isActive() && !matchedReservation.isExpiredAt(entryTime)) {
            customerType = CustomerType.PRE_BOOKING;
            reservedSpotId = matchedReservation.getSpotId();
            prepaidDeposit = matchedReservation.getDepositFee();
            usedCardId = matchedReservation.getBookingCode();
            gateTag = "MÃ ĐẶT CHỖ " + matchedReservation.getBookingCode() + " · HẠ KHÓA GẬP";
        } else {
            // 3b. Kiểm tra Cư dân / VIP (2FA BẮT BUỘC: Biển số LPR + Thẻ cư dân/eTag khớp 2 chiều!)
            Optional<Subscription> subOpt = findSubscriptionByPlate(vehicle.getLicensePlate());
            if (subOpt.isPresent()) {
                Subscription sub = subOpt.get();
                if (req.cardId() == null || req.cardId().isBlank()) {
                    // Cư dân/VIP quên thẻ -> ghi nhận cảnh báo và phát vé tạm (vãng lai), không chặn cứng cổng vào
                    reportIncident(entryTime, "LPR_CARD_MISSING", Incident.Severity.WARNING,
                            "GATE-IN", vehicle.getLicensePlate(),
                            "Xe căn hộ " + sub.getApartmentCode() + " quên thẻ " + sub.getCardId()
                                    + " -> Cấp vé tạm và tính phí khách vãng lai.");
                    customerType = CustomerType.TRANSIENT;
                    gateTag = "QUÊN THẺ -> VÉ TẠM";
                } else if (!sub.matchesCard(req.cardId())) {
                    reportIncident(entryTime, "LPR_CARD_MISMATCH", Incident.Severity.CRITICAL,
                            "GATE-IN", vehicle.getLicensePlate(),
                            "Xác thực 2FA thất bại: Biển số " + vehicle.getLicensePlate()
                                    + " không khớp thẻ " + req.cardId() + " (đăng ký: " + sub.getCardId() + ")!");
                    notifyListeners(l -> l.onGateEvent("ENTRY-RES", "2FA_FAIL", vehicle.getLicensePlate(), false, "Sai thẻ cư dân!"));
                    return new CheckInOutcome(false, null, null,
                            "2FA THẤT BẠI: Thẻ " + req.cardId() + " không khớp biển số " + vehicle.getLicensePlate(), "2FA_FAIL");
                } else if (!sub.isValidAt(entryTime)) {
                    reportIncident(entryTime, "SUBSCRIPTION_EXPIRED", Incident.Severity.WARNING,
                            "GATE-IN", vehicle.getLicensePlate(),
                            "Vé tháng căn hộ " + sub.getApartmentCode() + " đã hết hạn -> Chuyển sang tính phí khách vãng lai.");
                    customerType = CustomerType.TRANSIENT;
                    gateTag = "VÉ THÁNG HẾT HẠN -> VÃNG LAI";
                } else if (isAntiPassbackViolated(sub)) {
                    reportIncident(entryTime, "ANTI_PASSBACK", Incident.Severity.WARNING,
                            "GATE-IN", vehicle.getLicensePlate(),
                            "Chống dùng trùng thẻ: Thẻ " + sub.getCardId() + " đang có xe ở trong bãi -> Chuyển sang tính phí vãng lai.");
                    customerType = CustomerType.TRANSIENT;
                    gateTag = "TRÙNG THẺ -> VÃNG LAI";
                } else {
                    matchedSub = sub;
                    customerType = sub.getCustomerType();
                    usedCardId = sub.getCardId();
                    vipDedicatedSpotId = sub.getAssignedSpotId();
                    gateTag = (customerType == CustomerType.VIP)
                            ? "2FA VIP " + sub.getCardId() + " · HẠ KHÓA GẬP"
                            : "2FA CƯ DÂN " + sub.getApartmentCode() + " (" + sub.getCardId() + ")";
                }
            } else if (req.cardId() != null && !req.cardId().isBlank()) {
                // Chặn xe lạ dùng trộm thẻ 2FA đã đăng ký của Cư dân/VIP (chống giả mạo & DoS Anti-Passback!)
                Optional<Subscription> cardOwner = findSubscriptionByCardId(req.cardId());
                if (cardOwner.isPresent()) {
                    Subscription ownerSub = cardOwner.get();
                    reportIncident(entryTime, "LPR_CARD_MISMATCH", Incident.Severity.CRITICAL,
                            "GATE-IN", vehicle.getLicensePlate(),
                            "Chặn dùng trộm thẻ 2FA " + ownerSub.getCardId() + " (đăng ký cho xe "
                                    + ownerSub.getLicensePlate() + ") trên xe lạ " + vehicle.getLicensePlate() + "!");
                    notifyListeners(l -> l.onGateEvent("ENTRY-RES", "2FA_FAIL", vehicle.getLicensePlate(), false, "Thẻ thuộc xe khác!"));
                    return new CheckInOutcome(false, null, null,
                            "2FA THẤT BẠI: Thẻ " + ownerSub.getCardId() + " đã đăng ký cho xe " + ownerSub.getLicensePlate(),
                            "2FA_FAIL");
                }
            }
        }

        // 4. Chọn ô đỗ (ưu tiên ô chỉ định thủ công có kiểm tra phân khu, hoặc chiến lược SpotAllocationStrategy)
        if (req.preferredSpotId() != null && !req.preferredSpotId().isBlank()) {
            ParkingSpot manual = spotsById.get(req.preferredSpotId().trim().toUpperCase());
            boolean allowMulti = allocationStrategy.supportsMultiSlotMotorcycles();
            if (manual == null || !manual.canFit(vehicle, allowMulti)
                    || !isSpotAllowedForDirectAssignment(manual, vehicle, customerType, vipDedicatedSpotId, reservedSpotId)) {
                return new CheckInOutcome(false, null, null,
                        "Ô chỉ định " + req.preferredSpotId().trim().toUpperCase()
                                + " không phù hợp cỡ xe, phân khu (VIP/EV/Đặt trước/Cư dân) hoặc đang chạm Quota!",
                        "ZONE_RESTRICTED");
            }
        }
        ParkingSpot suggestedSpot = selectSpot(vehicle, customerType, vipDedicatedSpotId, reservedSpotId, req.preferredSpotId());
        if (suggestedSpot == null) {
            notifyListeners(l -> l.onLotFull(vehicle));
            notifyListeners(l -> l.onGateEvent("ENTRY", "LOT_FULL", vehicle.getLicensePlate(), false, "Hết ô / Chạm Quota cư dân"));
            return new CheckInOutcome(false, null, null,
                    "Không còn ô phù hợp (hoặc đã chạm ngưỡng Quota bảo vệ Cư dân).", "FULL");
        }

        ParkingSpot actualSpot = suggestedSpot;
        String violationType = null;
        RogueOutcome rogueOutcome = null;

        // 5. Mô phỏng hành vi tài xế đỗ sai (chỉ xảy ra với khách vãng lai khi bật simulateRogueDriver)
        if (req.simulateRogueDriver() && customerType == CustomerType.TRANSIENT) {
            rogueOutcome = tryApplyRogueBehavior(vehicle, suggestedSpot, entryTime);
            if (rogueOutcome != null) {
                if ("BLOCKED_BY_FLOOR_LOCK".equals(rogueOutcome.violationType())) {
                    actualSpot = suggestedSpot;
                    violationType = null;
                    gateTag = "KHÓA SÀN CHẶN";
                } else if ("EV_SPOT_VIOLATION".equals(rogueOutcome.violationType())
                        || "RESERVED_VIOLATION".equals(rogueOutcome.violationType())) {
                    actualSpot = rogueOutcome.actualSpot();
                    if (rogueOutcome.detectedByCamera()) {
                        violationType = rogueOutcome.violationType();
                        gateTag = "PHÁT HIỆN ĐỖ SAI";
                    } else {
                        violationType = null;
                        gateTag = "CHƯA CÓ CAMERA Ô";
                    }
                } else {
                    actualSpot = rogueOutcome.actualSpot();
                    violationType = rogueOutcome.detectedByCamera() ? rogueOutcome.violationType() : null;
                }
            }
        }

        // 6. Ghi nhận phiên gửi xe vào SQLite trước rồi mới cập nhật RAM
        long sessionId = nextSessionId.getAndIncrement();
        ParkingSession session = new ParkingSession(
                sessionId,
                vehicle.getLicensePlate(),
                vehicle.getVehicleType(),
                actualSpot.getSpotId(),
                entryTime);
        session.setSuggestedSpotId(suggestedSpot.getSpotId());
        session.setCustomerType(customerType);
        session.setCardId(usedCardId);
        session.setElectric(vehicle.isElectric());
        session.setFloorNumber(actualSpot.getFloor());
        session.setPrepaidDeposit(prepaidDeposit);
        session.setViolationType(violationType);
        session.setEntrySurgeMultiplier(getCurrentSurgeMultiplier());

        // Kế thừa khóa chống trộm từ hợp đồng ngay cả khi xe vào cổng bằng vé tạm/không mang thẻ
        Subscription subForLock = (matchedSub != null)
                ? matchedSub
                : findSubscriptionByPlate(vehicle.getLicensePlate()).orElse(null);
        if (subForLock != null && subForLock.isVehicleLocked()) {
            session.setVehicleLocked(true);
        }

        if (customerType == CustomerType.RESIDENT && matchedSub != null) {
            session.setTicketCode("RES-" + matchedSub.getApartmentCode() + "-" + sessionId);
            session.setPaymentMethod(PaymentMethod.MONTHLY_PASS);
            if (actualSpot.getZoneType() == SpotZoneType.MIXED_QUOTA
                    || actualSpot.getZoneType() == SpotZoneType.RESIDENT_ONLY) {
                session.setFloorOnlyResident(true); // Tầng cư dân chỉ dùng cảm biến ram dốc
            }
        } else if (customerType == CustomerType.VIP && matchedSub != null) {
            session.setTicketCode("VIP-" + matchedSub.getApartmentCode() + "-" + sessionId);
            session.setPaymentMethod(PaymentMethod.MONTHLY_PASS);
        } else if (customerType == CustomerType.PRE_BOOKING && matchedReservation != null) {
            session.setTicketCode(matchedReservation.getBookingCode());
            session.setPaymentMethod(PaymentMethod.PREPAID_DEPOSIT);
        }

        // Trụ sạc EV: nếu xe điện vào ô có trụ sạc và quẹt thẻ trụ sạc -> bật sạc ngay!
        boolean evOverflowNoCharger = false;
        if (vehicle.isElectric() && actualSpot.hasEvCharger() && req.swipeEvCard()) {
            session.setEvCardSwiped(true);
            double startPct = 25.0 + random.nextInt(40);
            session.setEvStartBatteryPct(startPct);
            session.setEvCurrentBatteryPct(startPct);
            session.setState(SessionState.CHARGING_EV);
        } else {
            session.setState(SessionState.PARKED);
            if (vehicle.isElectric() && !actualSpot.hasEvCharger()) {
                evOverflowNoCharger = true;
                gateTag = "HẾT TRỤ EV -> ĐỖ THƯỜNG";
            }
        }

        int slotIndex = findNextFreeSlotIndex(actualSpot.getSpotId());
        session.setSlotIndex(slotIndex);
        repo.save(session, slotIndex);

        // Nếu là hành vi Rogue cướp ô / đỗ sai -> chỉ ghi Incident & điều chuyển đơn đặt chỗ nạn nhân SAU KHI repo.save() thành công!
        if (rogueOutcome != null) {
            commitRogueSideEffects(rogueOutcome, vehicle, suggestedSpot, entryTime);
        }

        // Cập nhật RAM sau khi DB lưu thành công
        boolean allowMulti = allocationStrategy.supportsMultiSlotMotorcycles()
                && actualSpot.supportsMultiSlotMotorcycles()
                && vehicle.requiredSize() == SpotSize.SMALL;
        boolean realViolation = violationType != null && !"WRONG_SPOT".equalsIgnoreCase(violationType);
        boolean undetectedRogue = rogueOutcome != null
                && !rogueOutcome.detectedByCamera()
                && ("RESERVED_VIOLATION".equals(rogueOutcome.violationType())
                        || "EV_SPOT_VIOLATION".equals(rogueOutcome.violationType()));
        if (realViolation && !actualSpot.isOccupied()) {
            actualSpot.occupyWithViolation(vehicle, violationType);
        } else {
            if (undetectedRogue && actualSpot.getStatus() == SpotStatus.RESERVED) {
                actualSpot.clearReservation();
            }
            actualSpot.occupy(vehicle, allowMulti);
        }
        if (session.isEvCardSwiped() && actualSpot.hasEvCharger()) {
            actualSpot.setEvChargerActive(true);
        }
        repo.updateSpotState(actualSpot);

        if (matchedReservation != null) {
            matchedReservation.setStatus(Reservation.Status.FULFILLED);
            repo.updateReservation(matchedReservation);
            Reservation finalRes = matchedReservation;
            notifyListeners(l -> l.onReservationUpdated(finalRes));
        }

        activeSessionsBySpotId.computeIfAbsent(actualSpot.getSpotId(), k -> new ArrayList<>()).add(session);
        activeSessionByCanonicalPlate.put(canonical, session);
        stats.setUnavailableSpots(countUnavailableSpots());

        String lane = (customerType == CustomerType.RESIDENT || customerType == CustomerType.VIP) ? "ENTRY-RES" : "ENTRY-GUEST";
        String finalGateTag = gateTag;
        ParkingSpot finalSpot = actualSpot;
        notifyListeners(l -> l.onGateEvent(lane, finalGateTag, vehicle.getLicensePlate(), true, "Ô " + finalSpot.getSpotId()));

        if (actualSpot.getFloor() >= 2) {
            int fOcc = countOccupiedOnFloor(actualSpot.getFloor());
            int fTot = countTotalOnFloor(actualSpot.getFloor());
            notifyListeners(l -> l.onRampSensorTriggered(finalSpot.getFloor(), true, fOcc, fTot));
        }

        notifyListeners(l -> l.onVehicleParked(finalSpot, session));
        String okMsg = evOverflowNoCharger
                ? "Check-in tại " + actualSpot.getSpotId() + " (Hết trụ sạc EV trống — xếp đỗ thường, KHÔNG sạc)"
                : "Check-in thành công (" + customerType.getDisplayName() + ") -> Ô " + actualSpot.getSpotId();
        return new CheckInOutcome(true, actualSpot, session, okMsg, gateTag);
    }

    private record RogueOutcome(ParkingSpot actualSpot,
                                String violationType,
                                boolean detectedByCamera,
                                ParkingSpot blockedByFloorLockSpot,
                                Reservation victimReservation,
                                ParkingSpot backupSpot) {}

    private RogueOutcome tryApplyRogueBehavior(Vehicle vehicle, ParkingSpot suggestedSpot, LocalDateTime now) {
        int roll = random.nextInt(100);
        // Ưu tiên số 1 cho xe xăng: đỗ sai vào ô trạm sạc EV đang trống (để minh họa rõ tác dụng camera/khóa sàn)
        if (!vehicle.isElectric()) {
            Optional<ParkingSpot> evSpot = spotsById.values().stream()
                    .filter(s -> (s.hasEvCharger() || s.getZoneType() == SpotZoneType.EV_CHARGING)
                            && s.getSize() == vehicle.requiredSize())
                    .filter(s -> s.getStatus() == SpotStatus.AVAILABLE && !s.isOccupied())
                    .sorted(Comparator.comparing(ParkingSpot::getSpotId))
                    .findFirst();
            if (evSpot.isPresent()) {
                ParkingSpot target = evSpot.get();
                if (target.hasFloorLock() && target.isFloorLockRaised()) {
                    return new RogueOutcome(suggestedSpot, "BLOCKED_BY_FLOOR_LOCK", false, target, null, null);
                }
                return new RogueOutcome(target, "EV_SPOT_VIOLATION", target.hasPgsCamera(), null, null, null);
            }
        }
        // Tiếp theo (khi ô EV đã kín): Xe lạ cướp ô đặt trước / RESERVED_BAY / VIP_DEDICATED trống
        if (vehicle.requiredSize() == SpotSize.MEDIUM && roll < 90) {
            Optional<Reservation> activeRes = reservationsById.values().stream()
                    .filter(Reservation::isActive)
                    .findFirst();
            if (activeRes.isPresent()) {
                Reservation victim = activeRes.get();
                ParkingSpot stolen = spotsById.get(victim.getSpotId());
                if (stolen != null && !stolen.isOccupied()) {
                    if (stolen.hasFloorLock() && stolen.isFloorLockRaised()) {
                        return new RogueOutcome(suggestedSpot, "BLOCKED_BY_FLOOR_LOCK", false, stolen, null, null);
                    }
                    ParkingSpot backup = spotsById.values().stream()
                            .filter(s -> !s.getSpotId().equals(stolen.getSpotId()))
                            .filter(s -> s.getSize() == SpotSize.MEDIUM && s.getStatus() == SpotStatus.AVAILABLE && !s.isOccupied())
                            .filter(s -> s.getZoneType() == SpotZoneType.RESERVED_BAY || s.getZoneType() == SpotZoneType.MIXED_QUOTA)
                            .findFirst().orElse(null);
                    return new RogueOutcome(stolen, "RESERVED_VIOLATION", stolen.hasPgsCamera(), null, victim, backup);
                }
            }
            Optional<ParkingSpot> freeReservedBay = spotsById.values().stream()
                    .filter(s -> (s.getZoneType() == SpotZoneType.RESERVED_BAY || s.getZoneType() == SpotZoneType.VIP_DEDICATED)
                            && s.getSize() == SpotSize.MEDIUM)
                    .filter(s -> s.getStatus() == SpotStatus.AVAILABLE && !s.isOccupied())
                    .sorted(Comparator
                            .comparingInt((ParkingSpot s) -> s.getZoneType() == SpotZoneType.RESERVED_BAY ? 0 : 1)
                            .thenComparing(ParkingSpot::getSpotId))
                    .findFirst();
            if (freeReservedBay.isPresent()) {
                ParkingSpot target = freeReservedBay.get();
                if (target.hasFloorLock() && target.isFloorLockRaised()) {
                    return new RogueOutcome(suggestedSpot, "BLOCKED_BY_FLOOR_LOCK", false, target, null, null);
                }
                return new RogueOutcome(target, "RESERVED_VIOLATION", target.hasPgsCamera(), null, null, null);
            }
        }
        // Còn lại: Đỗ nhầm sang 1 ô thường khác
        Optional<ParkingSpot> altSpot = spotsById.values().stream()
                .filter(s -> !s.getSpotId().equals(suggestedSpot.getSpotId()))
                .filter(s -> s.getSize() == suggestedSpot.getSize()
                        && s.getZoneType() == suggestedSpot.getZoneType()
                        && s.getStatus() == SpotStatus.AVAILABLE && !s.isOccupied())
                .findFirst();
        if (altSpot.isPresent()) {
            ParkingSpot target = altSpot.get();
            return new RogueOutcome(target, "WRONG_SPOT", target.hasPgsCamera(), null, null, null);
        }
        return null;
    }

    private void commitRogueSideEffects(RogueOutcome rogue, Vehicle vehicle, ParkingSpot suggestedSpot, LocalDateTime now) {
        if ("BLOCKED_BY_FLOOR_LOCK".equals(rogue.violationType())) {
            ParkingSpot blocked = rogue.blockedByFloorLockSpot();
            String blockedId = blocked != null ? blocked.getSpotId() : suggestedSpot.getSpotId();
            reportIncident(now, "BLOCKED_BY_FLOOR_LOCK", Incident.Severity.INFO,
                    blockedId, vehicle.getLicensePlate(),
                    "Khóa gập mặt đất tại ô " + blockedId + " đã chặn xe " + vehicle.getLicensePlate()
                            + " đỗ sai — xe chuyển về ô hợp lệ " + suggestedSpot.getSpotId() + ".");
            return;
        }
        if (!rogue.detectedByCamera()) {
            // Dù không có camera ô, nếu xe đỗ sai chiếm ô đang đặt chỗ -> hủy đơn cũ để tránh trùng đơn trên cùng ô
            if ("RESERVED_VIOLATION".equals(rogue.violationType()) && rogue.victimReservation() != null) {
                Reservation victim = rogue.victimReservation();
                victim.setStatus(Reservation.Status.CANCELLED);
                repo.updateReservation(victim);
            }
            return;
        }
        ParkingSpot spot = rogue.actualSpot();
        if ("EV_SPOT_VIOLATION".equals(rogue.violationType())) {
            reportIncident(now, "EV_SPOT_VIOLATION", Incident.Severity.WARNING,
                    spot.getSpotId(), vehicle.getLicensePlate(),
                    "Camera tại ô " + spot.getSpotId() + " phát hiện xe xăng " + vehicle.getLicensePlate()
                            + " đỗ sai vào ô sạc điện (gợi ý " + suggestedSpot.getSpotId() + ") — phụ thu +100.000 ₫.");
        } else if ("RESERVED_VIOLATION".equals(rogue.violationType())) {
            Reservation victim = rogue.victimReservation();
            if (victim != null) {
                String reallocNote;
                if (rogue.backupSpot() != null && !rogue.backupSpot().isOccupied()) {
                    ParkingSpot newHome = rogue.backupSpot();
                    spot.clearReservation();
                    newHome.reserveFor(victim.getLicensePlate());
                    victim.setSpotId(newHome.getSpotId());
                    repo.updateSpotState(newHome);
                    repo.updateReservation(victim);
                    notifyListeners(l -> l.onSpotStateChanged(newHome));
                    reallocNote = "Đã tự đổi chỗ đặt trước " + victim.getBookingCode() + " sang ô " + newHome.getSpotId();
                } else {
                    spot.clearReservation();
                    victim.setStatus(Reservation.Status.CANCELLED);
                    repo.updateReservation(victim);
                    reallocNote = "Không còn ô dự phòng — đã hủy đơn " + victim.getBookingCode() + " để tránh trùng đặt chỗ";
                }
                reportIncident(now, "RESERVED_VIOLATION", Incident.Severity.CRITICAL,
                        spot.getSpotId(), vehicle.getLicensePlate(),
                        "Camera tại ô " + spot.getSpotId() + " phát hiện xe " + vehicle.getLicensePlate()
                                + " chiếm ô đặt trước. " + reallocNote + " · Phụ thu +150.000 ₫.");
            } else {
                reportIncident(now, "RESERVED_VIOLATION", Incident.Severity.WARNING,
                        spot.getSpotId(), vehicle.getLicensePlate(),
                        "Camera tại ô " + spot.getSpotId() + " phát hiện xe vãng lai " + vehicle.getLicensePlate()
                                + " đỗ sai vào khu ưu tiên/đặt trước · Phụ thu +150.000 ₫.");
            }
        } else if ("WRONG_SPOT".equals(rogue.violationType())) {
            reportIncident(now, "WRONG_SPOT", Incident.Severity.INFO,
                    spot.getSpotId(), vehicle.getLicensePlate(),
                    "Camera tại ô " + spot.getSpotId() + " phát hiện " + vehicle.getLicensePlate()
                            + " đỗ khác ô gợi ý (" + suggestedSpot.getSpotId() + ") — hệ thống tự đồng bộ vị trí.");
        }
    }

    /**
     * Nhân viên kiểm tra thủ công và ghi nhận xe đang đỗ sai khu vực (khi ô không có camera tự động).
     */
    public synchronized String flagManualViolation(String spotId, String plate, LocalDateTime now) {
        if (spotId == null || spotId.isBlank()) {
            throw new IllegalArgumentException("Mã ô đỗ không hợp lệ.");
        }
        ParkingSpot spot = spotsById.get(spotId.trim().toUpperCase());
        if (spot == null) {
            throw new IllegalArgumentException("Không tìm thấy ô đỗ " + spotId + ".");
        }
        List<ParkingSession> sessions = activeSessionsBySpotId.getOrDefault(spot.getSpotId(), List.of());
        if (sessions.isEmpty()) {
            throw new IllegalArgumentException("Ô " + spot.getSpotId() + " hiện không có xe đang đỗ.");
        }
        ParkingSession target = null;
        if (plate != null && !plate.isBlank()) {
            String canon = Vehicle.canonicalPlate(plate);
            for (ParkingSession s : sessions) {
                if (Vehicle.canonicalPlate(s.getLicensePlate()).equals(canon)) {
                    target = s;
                    break;
                }
            }
        }
        if (target == null) target = sessions.get(0);

        String vType = null;
        long surcharge = 0L;
        if (!target.isElectric() && (spot.hasEvCharger() || spot.getZoneType() == SpotZoneType.EV_CHARGING)) {
            vType = "EV_SPOT_VIOLATION";
            surcharge = 100_000L;
        } else if (target.getCustomerType() == CustomerType.TRANSIENT
                && (spot.getZoneType() == SpotZoneType.RESERVED_BAY || spot.getZoneType() == SpotZoneType.VIP_DEDICATED)) {
            vType = "RESERVED_VIOLATION";
            surcharge = 150_000L;
        }
        if (vType == null) {
            throw new IllegalArgumentException("Xe tại ô này đang đỗ đúng quy định.");
        }
        if (spot.getStatus() == SpotStatus.VIOLATION && vType.equals(target.getViolationType())) {
            return vType;
        }

        LocalDateTime ts = now != null ? now : LocalDateTime.now();
        target.setViolationType(vType);
        repo.updateActiveSession(target);
        spot.markViolation(vType);
        repo.updateSpotState(spot);

        String zoneMsg = "EV_SPOT_VIOLATION".equals(vType) ? "ô sạc xe điện" : "khu VIP/đặt trước";
        reportIncident(ts, vType, Incident.Severity.WARNING, spot.getSpotId(), target.getLicensePlate(),
                String.format("Nhân viên kiểm tra thủ công: xe %s đỗ sai tại %s %s — phụ thu +%,d ₫.",
                        target.getLicensePlate(), zoneMsg, spot.getSpotId(), surcharge));
        recordAudit(ts, currentOperatorRole, "MANUAL_FLAG_VIOLATION", spot.getSpotId(),
                String.format("Ghi nhận xe %s đỗ sai tại %s (phụ thu +%,d ₫).",
                        target.getLicensePlate(), zoneMsg, surcharge));
        notifyListeners(l -> l.onSpotStateChanged(spot));
        return vType;
    }

    private boolean isSpotAllowedForDirectAssignment(ParkingSpot spot,
                                                     Vehicle vehicle,
                                                     CustomerType customerType,
                                                     String vipDedicatedSpotId,
                                                     String reservedSpotId) {
        if (spot == null || vehicle == null) return false;
        SpotZoneType zone = spot.getZoneType();
        if (zone == SpotZoneType.VIP_DEDICATED) {
            boolean matchesVipSpot = vipDedicatedSpotId != null && spot.getSpotId().equalsIgnoreCase(vipDedicatedSpotId);
            boolean matchesDedicatedPlate = spot.getDedicatedPlate() != null
                    && Vehicle.canonicalPlate(spot.getDedicatedPlate()).equals(vehicle.getCanonicalPlate());
            return customerType == CustomerType.VIP && (matchesVipSpot || matchesDedicatedPlate);
        }
        if (zone == SpotZoneType.RESERVED_BAY) {
            if (spot.getStatus() == SpotStatus.RESERVED) {
                return customerType == CustomerType.PRE_BOOKING
                        && reservedSpotId != null && spot.getSpotId().equalsIgnoreCase(reservedSpotId);
            }
            return customerType == CustomerType.PRE_BOOKING;
        }
        if (zone == SpotZoneType.RESIDENT_ONLY) {
            return customerType == CustomerType.RESIDENT || customerType == CustomerType.VIP;
        }
        if (zone == SpotZoneType.EV_CHARGING) {
            return vehicle.isElectric();
        }
        if (zone == SpotZoneType.MIXED_QUOTA
                && (customerType == CustomerType.TRANSIENT || customerType == CustomerType.PRE_BOOKING)) {
            if (spot.isOccupied() && spot.canAcceptAdditionalMotorcycle() && vehicle.requiredSize() == SpotSize.SMALL) {
                return true;
            }
            return countAvailableMixedFloor2() > effectiveResidentQuotaHold();
        }
        return true;
    }

    private int effectiveResidentQuotaHold() {
        int totalMixed = 0;
        for (ParkingSpot s : spotsById.values()) {
            if (s.getZoneType() == SpotZoneType.MIXED_QUOTA) totalMixed++;
        }
        if (totalMixed <= 1) return 0;
        return Math.min(residentQuotaHold, totalMixed - 1);
    }

    private ParkingSpot selectSpot(Vehicle vehicle,
                                   CustomerType customerType,
                                   String vipDedicatedSpotId,
                                   String reservedSpotId,
                                   String preferredSpotId) {
        if (preferredSpotId != null && !preferredSpotId.isBlank()) {
            ParkingSpot manual = spotsById.get(preferredSpotId.trim().toUpperCase());
            if (manual != null) {
                boolean allowMulti = allocationStrategy.supportsMultiSlotMotorcycles();
                if (manual.canFit(vehicle, allowMulti)
                        && isSpotAllowedForDirectAssignment(manual, vehicle, customerType, vipDedicatedSpotId, reservedSpotId)) {
                    return manual;
                }
            }
            return null;
        }
        int mixedFree = countAvailableMixedFloor2();
        SpotAllocationStrategy.AllocationContext ctx = new SpotAllocationStrategy.AllocationContext(
                vipDedicatedSpotId, reservedSpotId, effectiveResidentQuotaHold(), mixedFree);
        return allocationStrategy.allocate(vehicle, customerType, new ArrayList<>(spotsById.values()), ctx).orElse(null);
    }

    public synchronized Optional<ParkingSpot> findBestAvailableSpot(Vehicle vehicle) {
        if (vehicle == null) throw new IllegalArgumentException("vehicle không được null!");
        int mixedFree = countAvailableMixedFloor2();
        SpotAllocationStrategy.AllocationContext ctx = new SpotAllocationStrategy.AllocationContext(
                null, null, effectiveResidentQuotaHold(), mixedFree);
        return allocationStrategy.allocate(vehicle, CustomerType.TRANSIENT, new ArrayList<>(spotsById.values()), ctx);
    }

    private int findNextFreeSlotIndex(String spotId) {
        List<ParkingSession> existing = activeSessionsBySpotId.get(spotId);
        if (existing == null || existing.isEmpty()) return 0;
        Set<Integer> used = new HashSet<>();
        for (ParkingSession s : existing) {
            used.add(s.getSlotIndex());
        }
        int idx = 0;
        while (used.contains(idx)) {
            idx++;
        }
        return idx;
    }

    private int countUnavailableSpots() {
        int count = 0;
        for (ParkingSpot s : spotsById.values()) {
            if (!s.isOccupied() && (s.getStatus() == SpotStatus.MAINTENANCE
                    || s.getStatus() == SpotStatus.ECO_SHUTDOWN
                    || s.getStatus() == SpotStatus.RESERVED)) {
                count++;
            }
        }
        return count;
    }

    private boolean isAntiPassbackViolated(Subscription sub) {
        if (sub.getCustomerType() == CustomerType.VIP) return false;
        // Chỉ chặn dùng trùng cùng 1 mã thẻ đang ở trong bãi; xe thứ 2 của hộ gia đình có thẻ tháng riêng vẫn được vào bình thường
        for (ParkingSession active : activeSessionByCanonicalPlate.values()) {
            if (sub.getCardId().equalsIgnoreCase(active.getCardId())) {
                return true;
            }
        }
        return false;
    }

    // --------------------------------------------------------- Check-Out (Vehicle Lock + Anti-Fraud + Receipt)

    /**
     * API Check-out tương thích ngược với code & unit test gốc.
     */
    public synchronized ParkingSession checkOut(String spotId, LocalDateTime exitTime) {
        if (spotId == null || spotId.isBlank() || exitTime == null) {
            throw new IllegalArgumentException("spotId và exitTime không được để trống!");
        }
        String normalized = spotId.trim().toUpperCase();
        // Nếu không tìm thấy spot theo ID hoặc biển số
        ParkingSpot spot = spotsById.get(normalized);
        ParkingSession target = findSessionForQuery(normalized);
        if (spot == null && target == null) {
            throw new IllegalArgumentException("Không tìm thấy ô đỗ: " + normalized);
        }
        if (target == null) {
            throw new IllegalStateException("Ô đỗ " + normalized + " hiện không có phiên gửi xe nào!");
        }
        CheckOutOutcome out = checkOutDetailed(CheckOutRequest.simple(target.getLicensePlate(), exitTime));
        if (out.blockedByVehicleLock()) {
            throw new SecurityException(out.message());
        }
        if (!out.success()) {
            throw new IllegalStateException(out.message());
        }
        return out.session();
    }

    /**
     * Luồng Check-out thương mại đầy đủ: kiểm tra Vehicle Lock, đối chiếu vé/thẻ, tính cước Decorator,
     * xuất Receipt chi tiết, cập nhật hóa đơn EV căn hộ và nhả ô/ram dốc.
     */
    public synchronized CheckOutOutcome checkOutDetailed(CheckOutRequest req) {
        if (req == null || req.spotOrPlateOrTicket() == null || req.spotOrPlateOrTicket().isBlank() || req.exitTime() == null) {
            throw new IllegalArgumentException("Thông tin trả xe và thời gian ra không được để trống!");
        }

        ParkingSession session = findSessionForQuery(req.spotOrPlateOrTicket().trim());
        if (session == null) {
            return new CheckOutOutcome(false, false, null, null,
                    "Không tìm thấy xe đang đỗ khớp với \"" + req.spotOrPlateOrTicket() + "\".");
        }
        ParkingSpot spot = spotsById.get(session.getSpotId());
        if (spot == null) {
            return new CheckOutOutcome(false, false, null, null, "Ô đỗ không tồn tại: " + session.getSpotId());
        }
        if (req.exitTime().isBefore(session.getEntryTime())) {
            throw new IllegalArgumentException("Thời gian ra (" + req.exitTime()
                    + ") không thể trước thời gian vào (" + session.getEntryTime() + ")!");
        }

        // 1. KIỂM TRA BẢO MẬT VEHICLE LOCK (Chống trộm cổng ra!)
        boolean didForceUnlock = false;
        if (session.isVehicleLocked()) {
            if (!req.forceUnlockOverride()) {
                String msg = "CẢNH BÁO AN NINH (VEHICLE LOCK): Xe " + session.getLicensePlate()
                        + " đang BẬT KHÓA CHỐNG TRỘM! Barie cổng ra đã KHÓA CỨNG.";
                reportIncident(req.exitTime(), "THEFT_ATTEMPT_LOCKED", Incident.Severity.CRITICAL,
                        spot.getSpotId(), session.getLicensePlate(), msg);
                notifyListeners(l -> l.onGateEvent("EXIT", "BLOCKED_LOCK", session.getLicensePlate(), false, "VEHICLE LOCK ON!"));
                return new CheckOutOutcome(false, true, session, null, msg);
            }
            if (req.operatorRole() != OperatorRole.ADMIN) {
                return new CheckOutOutcome(false, true, session, null,
                        "Chỉ tài khoản ADMIN mới được mở cưỡng bức Vehicle Lock!");
            }
            didForceUnlock = true;
        }

        // 2. KIỂM TRA ĐỐI CHIẾU THẺ / MÃ VÉ (Chống tráo thẻ xe máy/ô tô!)
        if (!req.lostTicket() && req.verifyTicketOrCard() != null && !req.verifyTicketOrCard().isBlank()) {
            String provided = req.verifyTicketOrCard().trim();
            boolean matchTicket = provided.equalsIgnoreCase(session.getTicketCode());
            boolean matchCard = session.getCardId() != null && provided.equalsIgnoreCase(session.getCardId());
            if (!matchTicket && !matchCard) {
                String msg = "CẢNH BÁO TRÁO THẺ: Mã " + provided + " không khớp phiên xe "
                        + session.getLicensePlate() + " (" + session.getTicketCode() + ")!";
                reportIncident(req.exitTime(), "LPR_MISMATCH", Incident.Severity.CRITICAL,
                        spot.getSpotId(), session.getLicensePlate(), msg);
                notifyListeners(l -> l.onGateEvent("EXIT", "FRAUD_CARD", session.getLicensePlate(), false, "Tráo thẻ!"));
                return new CheckOutOutcome(false, false, session, null, msg);
            }
        }

        // (Incident & Audit cho LOST_TICKET chỉ ghi sau khi repo.update() thành công để bảo toàn DB-before-RAM)

        // 3. TÍNH CƯỚC QUA DECORATOR PIPELINE
        Vehicle vehicleObj = spot.getParkedVehicles().stream()
                .filter(v -> v.getCanonicalPlate().equals(Vehicle.canonicalPlate(session.getLicensePlate())))
                .findFirst()
                .orElseGet(() -> restoreVehicle(session));

        Optional<Subscription> subOpt = findSubscriptionByPlate(session.getLicensePlate());
        boolean isMonthlySession = session.getCustomerType() == CustomerType.RESIDENT
                || session.getCustomerType() == CustomerType.VIP;
        boolean validSub = isMonthlySession && subOpt.isPresent()
                && (subOpt.get().isValidAt(session.getEntryTime()) || subOpt.get().isValidAt(req.exitTime()));
        PaymentMethod payMethod = req.paymentMethod() != null ? req.paymentMethod()
                : (validSub ? PaymentMethod.MONTHLY_PASS
                : (session.getPaidAt() != null ? session.getPaymentMethod() : PaymentMethod.CASH));

        String voucher = (req.voucherCode() != null && !req.voucherCode().isBlank())
                ? req.voucherCode() : session.getVoucherCode();

        BillingCalculator.BillingResult bill = billingCalculator.calculate(new BillingCalculator.BillingContext(
                session,
                vehicleObj.requiredSize(),
                req.exitTime(),
                currentFeeStrategy,
                validSub,
                voucher,
                req.lostTicket(),
                payMethod
        ));

        // 4. Lưu CSDL trước khi thay đổi trạng thái RAM
        ParkingSession closedSnapshot = copyForCompletion(session, req.exitTime(), bill, payMethod, voucher, req.lostTicket());
        repo.update(closedSnapshot);

        // Cập nhật hóa đơn điện EV cuối tháng cho căn hộ nếu là cư dân
        if (bill.apartmentEvBill() > 0 && subOpt.isPresent()) {
            Subscription sub = subOpt.get();
            sub.addMonthlyEvBillVnd(bill.apartmentEvBill());
            repo.updateSubscription(sub);
        }

        // Cập nhật RAM & ghi AuditLog sau khi DB thành công
        if (didForceUnlock) {
            session.setVehicleLocked(false);
            subOpt.ifPresent(sub -> {
                if (sub.isVehicleLocked()) {
                    sub.setVehicleLocked(false);
                    repo.updateSubscription(sub);
                }
            });
            recordAudit(req.exitTime(), OperatorRole.ADMIN, "FORCE_UNLOCK_EXIT",
                    session.getLicensePlate(),
                    (req.overrideReason() != null && !req.overrideReason().isBlank())
                            ? req.overrideReason() : "Admin xác minh chính chủ mở barie");
        }
        if (req.lostTicket()) {
            session.setLostTicket(true);
            reportIncident(req.exitTime(), "LOST_TICKET", Incident.Severity.WARNING,
                    spot.getSpotId(), session.getLicensePlate(),
                    "Xử lý mất thẻ/vé cho xe " + session.getLicensePlate() + " -> Thu phụ thu mất vé.");
            recordAudit(req.exitTime(), req.operatorRole() != null ? req.operatorRole() : currentOperatorRole,
                    "LOST_TICKET_CHECKOUT", session.getLicensePlate(), "Xác minh giấy tờ & thu phạt mất vé");
        }
        applyCompletionFields(session, req.exitTime(), bill, payMethod, voucher);
        spot.releaseVehicle(session.getLicensePlate());
        List<ParkingSession> spotSessions = activeSessionsBySpotId.get(spot.getSpotId());
        if (spotSessions != null) {
            spotSessions.removeIf(s -> s.getSessionId() == session.getSessionId());
            if (spotSessions.isEmpty()) {
                activeSessionsBySpotId.remove(spot.getSpotId());
            }
        }
        activeSessionByCanonicalPlate.remove(Vehicle.canonicalPlate(session.getLicensePlate()));
        overstayAlertedSessions.remove(session.getSessionId());
        evIdleAlertedSessions.remove(session.getSessionId());

        // Nếu tầng trên cùng đang bật ECO (hoặc tầng đã đóng) và ô vừa trống -> chuyển ô về ECO_SHUTDOWN
        int ecoFloor = Math.max(2, activeFloorCount);
        if (!spot.isOccupied() && ((floor3EcoMode && spot.getFloor() == ecoFloor) || spot.getFloor() > activeFloorCount)) {
            spot.setEcoShutdown(true);
        }
        repo.updateSpotState(spot);
        stats.setUnavailableSpots(countUnavailableSpots());

        if (spot.getFloor() >= 2) {
            int fOcc = countOccupiedOnFloor(spot.getFloor());
            int fTot = countTotalOnFloor(spot.getFloor());
            notifyListeners(l -> l.onRampSensorTriggered(spot.getFloor(), false, fOcc, fTot));
        }

        notifyListeners(l -> l.onGateEvent("EXIT", "EXIT_OK", session.getLicensePlate(), true,
                "Thu tại cổng " + String.format("%,d ₫", bill.totalPayable())));
        notifyListeners(l -> l.onVehicleLeft(spot, session));

        return new CheckOutOutcome(true, false, session, bill.receipt(),
                String.format("Trả xe %s (%s) thành công — Thu tại cổng: %,d ₫ (Tổng phiên: %,d ₫)",
                        session.getLicensePlate(), spot.getSpotId(), bill.totalPayable(), bill.totalSessionRevenue()));
    }

    private ParkingSession copyForCompletion(ParkingSession src, LocalDateTime exitTime,
                                             BillingCalculator.BillingResult bill,
                                             PaymentMethod payMethod, String voucher, boolean lostTicket) {
        ParkingSession copy = new ParkingSession(
                src.getSessionId(), src.getLicensePlate(), src.getVehicleType(),
                src.getSpotId(), src.getEntryTime(), exitTime, bill.totalSessionRevenue());
        copy.setSlotIndex(src.getSlotIndex());
        copy.setTicketCode(src.getTicketCode());
        copy.setCustomerType(src.getCustomerType());
        copy.setCardId(src.getCardId());
        copy.setElectric(src.isElectric());
        copy.setViolationType(src.getViolationType());
        copy.setLostTicket(lostTicket || src.isLostTicket());
        copy.setVoucherCode(voucher);
        copy.setEvCardSwiped(src.isEvCardSwiped());
        copy.setEvCurrentBatteryPct(src.getEvCurrentBatteryPct());
        copy.setEvKwhDelivered(src.getEvKwhDelivered());
        copy.setEvFullSince(src.getEvFullSince());
        copy.setPaidAt(src.getPaidAt());
        copy.setPayOnFootPaidAmount(src.getPayOnFootPaidAmount());
        copy.setParkingFee(bill.baseParkingFee());
        copy.setEvFee(bill.evFee());
        copy.setIdleFee(bill.idleFee());
        copy.setPenaltyFee(bill.penaltyFee());
        copy.setDiscountFee(bill.discountFee());
        copy.setFeeStrategyName(bill.receipt().getStrategyName());
        copy.setPaymentMethod(payMethod);
        copy.setFeeBreakdown(bill.receipt().toFormattedText());
        return copy;
    }

    private void applyCompletionFields(ParkingSession session, LocalDateTime exitTime,
                                       BillingCalculator.BillingResult bill,
                                       PaymentMethod payMethod, String voucher) {
        session.setVoucherCode(voucher);
        session.setParkingFee(bill.baseParkingFee());
        session.setEvFee(bill.evFee());
        session.setIdleFee(bill.idleFee());
        session.setPenaltyFee(bill.penaltyFee());
        session.setDiscountFee(bill.discountFee());
        session.setFeeStrategyName(bill.receipt().getStrategyName());
        session.setPaymentMethod(payMethod);
        session.setFeeBreakdown(bill.receipt().toFormattedText());
        session.completeSession(exitTime, bill.totalSessionRevenue());
    }

    // --------------------------------------------------------- Mid-Session Real-World Operations

    /**
     * Bật/Tắt Vehicle Lock (Khóa xe chống trộm tại cổng ra — 0đ phần cứng).
     * Bảo mật RBAC: Mọi nhân viên có thể BẬT khóa bảo vệ, nhưng TẮT khóa từ trạm vận hành bắt buộc quyền ADMIN!
     */
    public synchronized void toggleVehicleLock(String plateOrSpot, boolean locked, LocalDateTime now, String reason) {
        if (!locked && currentOperatorRole != OperatorRole.ADMIN) {
            throw new SecurityException("Chỉ tài khoản ADMIN mới được tắt Vehicle Lock từ bảng điều khiển vận hành!");
        }
        applyVehicleLockInternal(plateOrSpot, locked, now, currentOperatorRole,
                locked ? "VEHICLE_LOCK_ON" : "VEHICLE_LOCK_OFF",
                reason != null ? reason : (locked ? "Bật khóa chống trộm cổng ra" : "Admin xác minh mở khóa xe"),
                true);
    }

    /**
     * Chính chủ xe tự bật/tắt Vehicle Lock qua Ứng dụng di động (mô phỏng kênh App cư dân đã xác thực OTP).
     */
    public synchronized void toggleVehicleLockByOwnerApp(String plateOrSpot, boolean locked, LocalDateTime now, String reason) {
        applyVehicleLockInternal(plateOrSpot, locked, now, OperatorRole.OPERATOR,
                locked ? "OWNER_APP_LOCK_ON" : "OWNER_APP_LOCK_OFF",
                reason != null ? reason : (locked ? "Chủ xe bật Vehicle Lock trên App" : "Chính chủ mở Vehicle Lock trên App"),
                true);
    }

    /**
     * Chỉ bật khóa tạm trên phiên hiện tại cho nút Demo chống trộm (không khóa vĩnh viễn hợp đồng trong SQLite).
     */
    public synchronized void lockSessionTemporarilyForDemo(String plateOrSpot, LocalDateTime now, String reason) {
        applyVehicleLockInternal(plateOrSpot, true, now, currentOperatorRole,
                "DEMO_VEHICLE_LOCK_ON",
                reason != null ? reason : "Demo bật Vehicle Lock chống trộm (chỉ phiên hiện tại)",
                false);
    }

    private void applyVehicleLockInternal(String plateOrSpot, boolean locked, LocalDateTime now,
                                          OperatorRole auditRole, String action, String reason,
                                          boolean syncToSubscription) {
        ParkingSession session = findSessionForQuery(plateOrSpot);
        if (session != null) {
            session.setVehicleLocked(locked);
            repo.updateActiveSession(session);
            if (syncToSubscription) {
                findSubscriptionByPlate(session.getLicensePlate()).ifPresent(sub -> {
                    sub.setVehicleLocked(locked);
                    repo.updateSubscription(sub);
                });
            }
            recordAudit(now, auditRole, action, session.getLicensePlate(), reason);
            ParkingSpot spot = spotsById.get(session.getSpotId());
            if (spot != null) notifyListeners(l -> l.onSpotStateChanged(spot));
        }
    }

    /**
     * Quẹt thẻ RFID tại trụ sạc EV để kích hoạt phiên sạc điện.
     */
    public synchronized boolean swipeEvChargingCard(String spotId, LocalDateTime now) {
        if (spotId == null || spotId.isBlank()) {
            return false;
        }
        ParkingSpot spot = spotsById.get(spotId.trim().toUpperCase());
        ParkingSession session = getActiveSessionBySpotId(spotId).orElse(null);
        if (spot == null || session == null || !spot.hasEvCharger() || !session.isElectric()) {
            return false;
        }
        if (session.getPaidAt() != null || session.getState() == SessionState.PAID_EXITING) {
            throw new IllegalStateException("Phiên đã chốt thanh toán Pay-on-Foot, không thể kích hoạt sạc thêm!");
        }
        if (session.getEvCurrentBatteryPct() >= 100.0) {
            return false;
        }
        boolean oldSwiped = session.isEvCardSwiped();
        SessionState oldState = session.getState();
        session.setEvCardSwiped(true);
        session.setState(SessionState.CHARGING_EV);
        try {
            repo.updateActiveSession(session);
        } catch (RuntimeException ex) {
            session.setEvCardSwiped(oldSwiped);
            session.setState(oldState);
            throw ex;
        }
        spot.setEvChargerActive(true);
        recordEvPowerSample(now);
        notifyListeners(l -> l.onSpotStateChanged(spot));
        return true;
    }

    /**
     * Thanh toán trước tại Ki-ốt / App (Pay-on-Foot): chốt số tiền tại thời điểm paidAt
     * và cấp 15 phút ân hạn ra cổng mà không bị nhảy thêm block giờ mới.
     */
    public synchronized long payOnFoot(String plateOrSpot, PaymentMethod method, String voucherCode, LocalDateTime now) {
        if (plateOrSpot == null || plateOrSpot.isBlank() || now == null) {
            throw new IllegalArgumentException("Thông tin xe và thời gian thanh toán không được để trống!");
        }
        ParkingSession session = findSessionForQuery(plateOrSpot);
        if (session == null) {
            throw new IllegalStateException("Không tìm thấy xe đang đỗ!");
        }
        if (session.getPaidAt() != null) {
            throw new IllegalStateException("Xe " + session.getLicensePlate()
                    + " đã thanh toán trước Pay-on-Foot rồi (" + session.getPayOnFootPaidAmount() + " ₫)!");
        }
        if (now.isBefore(session.getEntryTime())) {
            throw new IllegalArgumentException("Thời gian thanh toán Pay-on-Foot không thể trước giờ vào!");
        }
        PaymentMethod pm = method != null ? method : PaymentMethod.QR_TRANSFER;
        String voucher = (voucherCode != null && !voucherCode.isBlank()) ? voucherCode.trim().toUpperCase() : session.getVoucherCode();
        BillingCalculator.BillingResult frozenBill = previewBill(session, now, voucher, session.isLostTicket(), pm);

        session.setPaidAt(now);
        session.setPayOnFootPaidAmount(frozenBill.totalPayable());
        session.setPaymentMethod(pm);
        if (voucher != null && !voucher.isBlank()) {
            session.setVoucherCode(voucher);
        }
        session.setState(SessionState.PAID_EXITING);
        repo.updateActiveSession(session);
        ParkingSpot spot = spotsById.get(session.getSpotId());
        if (spot != null) {
            if (spot.hasEvCharger() && spot.isEvChargerActive()) {
                spot.setEvChargerActive(false);
                repo.updateSpotState(spot);
            }
            notifyListeners(l -> l.onSpotStateChanged(spot));
        }
        return frozenBill.totalPayable();
    }

    /**
     * Điều chuyển xe sang ô đỗ khác (Relocate) bảo toàn giờ vào, mã phiên, slot_index và tính nhất quán DB -> RAM.
     */
    public synchronized void relocateVehicle(String fromSpotId, String licensePlate, String toSpotId, LocalDateTime now, String reason) {
        if (fromSpotId == null || fromSpotId.isBlank() || toSpotId == null || toSpotId.isBlank()
                || licensePlate == null || licensePlate.isBlank()) {
            throw new IllegalArgumentException("Mã ô nguồn, ô đích và biển số xe không được để trống!");
        }
        ParkingSpot from = spotsById.get(fromSpotId.trim().toUpperCase());
        ParkingSpot to = spotsById.get(toSpotId.trim().toUpperCase());
        if (from == null || to == null) {
            throw new IllegalArgumentException("Mã ô nguồn hoặc đích không hợp lệ!");
        }
        if (from.getSpotId().equals(to.getSpotId())) {
            throw new IllegalArgumentException("Ô đích phải khác ô hiện tại!");
        }
        ParkingSession session = activeSessionByCanonicalPlate.get(Vehicle.canonicalPlate(licensePlate));
        if (session == null || !session.getSpotId().equals(from.getSpotId())) {
            throw new IllegalStateException("Không tìm thấy xe " + licensePlate + " tại ô " + fromSpotId);
        }
        Vehicle v = from.getParkedVehicles().stream()
                .filter(item -> item.getCanonicalPlate().equals(Vehicle.canonicalPlate(licensePlate)))
                .findFirst().orElseThrow();
        boolean allowMulti = allocationStrategy.supportsMultiSlotMotorcycles();
        if (!to.canFit(v, allowMulti)) {
            throw new IllegalStateException("Ô đích " + to.getSpotId() + " không phù hợp hoặc đã có xe!");
        }
        String vipSpotId = findSubscriptionByPlate(session.getLicensePlate())
                .map(Subscription::getAssignedSpotId).orElse(null);
        String resSpotId = session.getCustomerType() == CustomerType.PRE_BOOKING ? to.getSpotId() : null;
        if (!isSpotAllowedForDirectAssignment(to, v, session.getCustomerType(), vipSpotId, resSpotId)) {
            throw new IllegalStateException("Ô đích " + to.getSpotId() + " (" + to.getZoneType().getDisplayName()
                    + ") không cho phép chuyển xe nhóm " + session.getCustomerType().getDisplayName() + " vào!");
        }

        // Lưu DB trước với spotId + slotIndex mới (nếu DB lỗi thì RAM hoàn toàn không thay đổi!)
        // Bảo toàn violationType cũ (không để nhân viên dời xe xóa mất phụ thu vi phạm!)
        String oldSpotId = session.getSpotId();
        int oldSlotIndex = session.getSlotIndex();
        SessionState oldState = session.getState();
        boolean oldEvSwiped = session.isEvCardSwiped();
        LocalDateTime oldEvFullSince = session.getEvFullSince();
        int newSlotIndex = findNextFreeSlotIndex(to.getSpotId());

        session.setSpotId(to.getSpotId());
        session.setSlotIndex(newSlotIndex);
        if (!to.hasEvCharger()) {
            if (session.getState() == SessionState.CHARGING_EV) {
                session.setState(session.getPaidAt() != null ? SessionState.PAID_EXITING : SessionState.PARKED);
            }
            session.setEvCardSwiped(false);
            session.setEvFullSince(null); // Không tính phạt chiếm trụ sau khi đã dời xe sang ô thường
        }
        try {
            repo.updateActiveSession(session);
        } catch (RuntimeException ex) {
            session.setSpotId(oldSpotId);
            session.setSlotIndex(oldSlotIndex);
            session.setState(oldState);
            session.setEvCardSwiped(oldEvSwiped);
            session.setEvFullSince(oldEvFullSince);
            throw ex;
        }

        from.releaseVehicle(licensePlate);
        int ecoFloor = Math.max(2, activeFloorCount);
        if (!from.isOccupied() && ((floor3EcoMode && from.getFloor() == ecoFloor) || from.getFloor() > activeFloorCount)) {
            from.setEcoShutdown(true);
        }
        to.occupy(v, allowMulti);
        if (session.isEvCardSwiped() && to.hasEvCharger()) {
            to.setEvChargerActive(true);
        }
        repo.updateSpotState(from);
        repo.updateSpotState(to);

        List<ParkingSession> oldList = activeSessionsBySpotId.get(from.getSpotId());
        if (oldList != null) {
            oldList.removeIf(s -> s.getSessionId() == session.getSessionId());
            if (oldList.isEmpty()) activeSessionsBySpotId.remove(from.getSpotId());
        }
        activeSessionsBySpotId.computeIfAbsent(to.getSpotId(), k -> new ArrayList<>()).add(session);
        syncStats();

        recordAudit(now, currentOperatorRole, "RELOCATE_VEHICLE",
                licensePlate + " (" + from.getSpotId() + " -> " + to.getSpotId() + ")",
                reason != null ? reason : "Điều phối vận hành");
        notifyListeners(l -> l.onSpotStateChanged(from));
        notifyListeners(l -> l.onSpotStateChanged(to));
    }

    /**
     * Bật/Tắt bảo trì 1 ô đỗ.
     */
    public synchronized void toggleSpotMaintenance(String spotId, boolean maintenance, LocalDateTime now, String reason) {
        if (spotId == null || spotId.isBlank()) throw new IllegalArgumentException("Mã ô đỗ không được để trống!");
        ParkingSpot spot = spotsById.get(spotId.trim().toUpperCase());
        if (spot == null) throw new IllegalArgumentException("Không tìm thấy ô: " + spotId);
        if (maintenance && spot.getStatus() == SpotStatus.RESERVED) {
            throw new IllegalStateException("Ô " + spot.getSpotId()
                    + " đang có đơn đặt chỗ hiệu lực (" + spot.getReservedForPlate() + "), không thể khóa bảo trì!");
        }
        spot.setMaintenance(maintenance);
        repo.updateSpotState(spot);
        syncStats();
        recordAudit(now, currentOperatorRole, maintenance ? "SPOT_MAINTENANCE_ON" : "SPOT_MAINTENANCE_OFF",
                spot.getSpotId(), reason != null ? reason : "Bảo trì kỹ thuật");
        notifyListeners(l -> l.onSpotStateChanged(spot));
    }

    /**
     * Bật/Tắt chế độ tiết kiệm điện cho tầng trên cùng (đóng các ô trống để giảm điện chiếu sáng & thông gió).
     */
    public synchronized void toggleFloor3EcoMode(boolean enableEco, LocalDateTime now) {
        if (enableEco && configuredFloorCount < 2) {
            throw new IllegalArgumentException("Bãi xe 1 tầng không thể bật chế độ tắt đèn theo tầng.");
        }
        if (!enableEco && activeFloorCount < 2) {
            this.floor3EcoMode = false;
            return;
        }
        int ecoFloor = Math.max(2, activeFloorCount);
        this.floor3EcoMode = enableEco;
        for (ParkingSpot spot : spotsById.values()) {
            if (spot.getFloor() == ecoFloor) {
                spot.setEcoShutdown(enableEco);
                repo.updateSpotState(spot);
                notifyListeners(l -> l.onSpotStateChanged(spot));
            }
        }
        syncStats();
        recordAudit(now, currentOperatorRole, enableEco ? "FLOOR_ECO_ON" : "FLOOR_ECO_OFF",
                "Tầng " + ecoFloor, enableEco
                        ? "Tạm đóng tầng " + ecoFloor + " để giảm chi phí điện chiếu sáng & thông gió"
                        : "Mở lại tầng " + ecoFloor + " đón xe");
    }

    // --------------------------------------------------------- Reservations, Subscriptions, Blacklist, Incidents

    /**
     * Tạo đơn Đặt chỗ trước (Pre-Booking) trên khu RESERVED_BAY (F1-17..F1-20) kèm khóa gập & cọc 20,000đ.
     */
    public synchronized Reservation createReservation(String licensePlate, String vehicleType, boolean electric,
                                                      LocalDateTime now, int holdMinutes) {
        if (licensePlate == null || licensePlate.isBlank() || Vehicle.canonicalPlate(licensePlate).length() < 4) {
            throw new IllegalArgumentException("Biển số đặt chỗ không hợp lệ!");
        }
        if (now == null) {
            throw new IllegalArgumentException("Thời gian đặt chỗ không được null!");
        }
        String normPlate = Vehicle.normalizeDisplayPlate(licensePlate);
        String canonical = Vehicle.canonicalPlate(normPlate);
        if (blacklistByCanonicalPlate.containsKey(canonical)) {
            throw new IllegalStateException("Biển số " + normPlate + " đang nằm trong Blacklist, không thể đặt chỗ!");
        }
        Vehicle probe = VehicleFactory.createVehicle(vehicleType != null ? vehicleType : "CAR", normPlate);
        if (probe.requiredSize() == SpotSize.LARGE) {
            throw new IllegalArgumentException("Khu Đặt chỗ trước (F1-17..F1-20) là ô cỡ MEDIUM, không nhận xe cỡ LARGE (" + probe.getVehicleType() + ")!");
        }
        if (activeSessionByCanonicalPlate.containsKey(canonical)) {
            throw new IllegalStateException("Xe " + normPlate + " hiện đang ở trong bãi!");
        }
        if (findActiveReservationByPlate(normPlate).isPresent()) {
            throw new IllegalStateException("Xe " + normPlate + " đã có đơn đặt chỗ đang giữ chỗ!");
        }
        ParkingSpot target = spotsById.values().stream()
                .filter(s -> s.getZoneType() == SpotZoneType.RESERVED_BAY
                        && s.getStatus() == SpotStatus.AVAILABLE && !s.isOccupied())
                .min(Comparator.comparing(ParkingSpot::getSpotId))
                .orElseThrow(() -> new IllegalStateException("Hiện đã hết ô Đặt chỗ trước (F1-17..F1-20)!"));

        long id = nextReservationId.getAndIncrement();
        String code = String.format("BK-%04d", id);
        Reservation res = new Reservation(
                id, code, normPlate, vehicleType, electric, target.getSpotId(),
                now, now.plusMinutes(Math.max(10, holdMinutes)), 20_000L, Reservation.Status.ACTIVE);
        repo.saveReservation(res);
        target.reserveFor(normPlate);
        repo.updateSpotState(target);
        reservationsById.put(id, res);
        syncStats();
        notifyListeners(l -> l.onSpotStateChanged(target));
        notifyListeners(l -> l.onReservationUpdated(res));
        return res;
    }

    public synchronized Subscription addSubscription(String apartment, String holderName, String cardId,
                                                     String plate, String vehicleType, boolean electric,
                                                     CustomerType type, int vehicleRank, long monthlyFee,
                                                     LocalDateTime validUntil, String assignedSpotId, LocalDateTime now) {
        if (cardId == null || cardId.isBlank()) {
            throw new IllegalArgumentException("Mã thẻ 2FA / eTag không được để trống!");
        }
        if (plate == null || plate.isBlank() || Vehicle.canonicalPlate(plate).length() < 4) {
            throw new IllegalArgumentException("Biển số xe đăng ký không hợp lệ!");
        }
        if (validUntil == null) {
            throw new IllegalArgumentException("Ngày hết hạn hợp đồng không được null!");
        }
        boolean dupCard = subscriptionsById.values().stream()
                .anyMatch(s -> s.getCardId().equalsIgnoreCase(cardId.trim()));
        if (dupCard) {
            throw new IllegalArgumentException("Mã thẻ 2FA \"" + cardId.trim().toUpperCase() + "\" đã tồn tại!");
        }
        String canonicalPlate = Vehicle.canonicalPlate(plate);
        boolean dupPlate = subscriptionsById.values().stream()
                .anyMatch(s -> s.getCanonicalPlate().equals(canonicalPlate));
        if (dupPlate) {
            throw new IllegalArgumentException("Biển số \"" + Vehicle.normalizeDisplayPlate(plate) + "\" đã có hợp đồng vé tháng!");
        }
        if (assignedSpotId != null && !assignedSpotId.isBlank()) {
            String normSpot = assignedSpotId.trim().toUpperCase();
            if (!spotsById.containsKey(normSpot)) {
                throw new IllegalArgumentException("Ô VIP chỉ định không tồn tại: " + normSpot);
            }
            boolean spotTaken = subscriptionsById.values().stream()
                    .anyMatch(s -> normSpot.equalsIgnoreCase(s.getAssignedSpotId()));
            if (spotTaken) {
                throw new IllegalArgumentException("Ô VIP " + normSpot + " đã được gán cho một hợp đồng VIP khác!");
            }
        }
        long id = nextSubId.getAndIncrement();
        Subscription sub = new Subscription(id, apartment, holderName, cardId, plate, vehicleType, electric,
                type, vehicleRank, monthlyFee, validUntil, assignedSpotId, false, true, 0L);
        repo.saveSubscription(sub);
        subscriptionsById.put(id, sub);
        if (assignedSpotId != null && spotsById.containsKey(assignedSpotId.toUpperCase())) {
            ParkingSpot s = spotsById.get(assignedSpotId.toUpperCase());
            s.setDedicatedPlate(sub.getLicensePlate());
            repo.updateSpotState(s);
            notifyListeners(l -> l.onSpotStateChanged(s));
        }
        recordAudit(now, currentOperatorRole, "ADD_SUBSCRIPTION",
                sub.getLicensePlate() + " (" + sub.getCardId() + ")", "Đăng ký " + type.getDisplayName() + " căn hộ " + apartment);
        return sub;
    }

    public synchronized void renewSubscription(long subId, int extraDays, LocalDateTime now) {
        if (now == null) throw new IllegalArgumentException("Thời gian gia hạn không được null!");
        Subscription sub = subscriptionsById.get(subId);
        if (sub == null) throw new IllegalArgumentException("Không tìm thấy hợp đồng #" + subId);
        LocalDateTime base = sub.getValidUntil().isAfter(now) ? sub.getValidUntil() : now;
        sub.setValidUntil(base.plusDays(Math.max(1, extraDays)));
        sub.setActive(true);
        repo.updateSubscription(sub);
        recordAudit(now, currentOperatorRole, "RENEW_SUBSCRIPTION", sub.getLicensePlate(), "Gia hạn +" + extraDays + " ngày");
    }

    public synchronized void toggleSubscriptionVehicleLock(long subId, boolean locked, LocalDateTime now) {
        if (!locked && currentOperatorRole != OperatorRole.ADMIN) {
            throw new SecurityException("Chỉ tài khoản ADMIN mới được mở Vehicle Lock trên hồ sơ cư dân!");
        }
        Subscription sub = subscriptionsById.get(subId);
        if (sub == null) return;
        sub.setVehicleLocked(locked);
        repo.updateSubscription(sub);
        ParkingSession active = activeSessionByCanonicalPlate.get(sub.getCanonicalPlate());
        if (active != null) {
            active.setVehicleLocked(locked);
            repo.updateActiveSession(active);
            ParkingSpot spot = spotsById.get(active.getSpotId());
            if (spot != null) notifyListeners(l -> l.onSpotStateChanged(spot));
        }
        recordAudit(now, currentOperatorRole, locked ? "VEHICLE_LOCK_ON" : "VEHICLE_LOCK_OFF",
                sub.getLicensePlate(), "Cập nhật khóa chống trộm trên hồ sơ " + sub.getApartmentCode());
    }

    public synchronized void addToBlacklist(String plate, String reason, LocalDateTime now) {
        BlacklistEntry entry = new BlacklistEntry(plate, reason, now);
        repo.addToBlacklist(entry);
        blacklistByCanonicalPlate.put(entry.getCanonicalPlate(), entry);
        recordAudit(now, currentOperatorRole, "BLACKLIST_ADD", entry.getLicensePlate(), entry.getReason());
    }

    public synchronized void removeFromBlacklist(String plate, LocalDateTime now) {
        String canonical = Vehicle.canonicalPlate(plate);
        BlacklistEntry removed = blacklistByCanonicalPlate.remove(canonical);
        if (removed != null) {
            repo.removeFromBlacklist(removed.getLicensePlate());
            recordAudit(now, currentOperatorRole, "BLACKLIST_REMOVE", removed.getLicensePlate(), "Gỡ khỏi danh sách đen");
        }
    }

    public synchronized void resolveIncident(long incidentId, String note, LocalDateTime now) {
        for (Incident inc : recentIncidents) {
            if (inc.getIncidentId() == incidentId) {
                inc.resolve(note != null && !note.isBlank() ? note : "Đã xác minh & xử lý");
                repo.updateIncident(inc);
                recordAudit(now, currentOperatorRole, "RESOLVE_INCIDENT", "#" + incidentId + " " + inc.getType(), inc.getResolutionNote());
                return;
            }
        }
    }

    public synchronized Incident reportIncident(LocalDateTime time, String type, Incident.Severity severity,
                                                String spotId, String plate, String description) {
        long id = nextIncidentId.getAndIncrement();
        Incident inc = new Incident(id, time, type, severity, spotId, plate, description, false, null);
        repo.saveIncident(inc);
        recentIncidents.add(0, inc);
        if (recentIncidents.size() > 150) {
            recentIncidents.remove(recentIncidents.size() - 1);
        }
        notifyListeners(l -> l.onIncidentReported(inc));
        return inc;
    }

    public synchronized void recordAudit(LocalDateTime time, OperatorRole role, String action, String target, String reason) {
        long id = nextAuditId.getAndIncrement();
        AuditLogEntry entry = new AuditLogEntry(id, time != null ? time : LocalDateTime.now(), role, action, target, reason);
        repo.saveAuditLog(entry);
        recentAuditLogs.add(0, entry);
        if (recentAuditLogs.size() > 200) {
            recentAuditLogs.remove(recentAuditLogs.size() - 1);
        }
    }

    /**
     * Ước tính cước hiện tại (dùng cho Dialog chi tiết ô trước khi Check-out).
     */
    public synchronized BillingCalculator.BillingResult previewBill(ParkingSession session, LocalDateTime now,
                                                                    String voucherCode, boolean lostTicket, PaymentMethod pm) {
        Vehicle v = restoreVehicle(session);
        Optional<Subscription> sub = findSubscriptionByPlate(session.getLicensePlate());
        boolean isMonthlySession = session.getCustomerType() == CustomerType.RESIDENT
                || session.getCustomerType() == CustomerType.VIP;
        boolean validSub = isMonthlySession && sub.isPresent()
                && (sub.get().isValidAt(session.getEntryTime()) || sub.get().isValidAt(now));
        return billingCalculator.calculate(new BillingCalculator.BillingContext(
                session, v.requiredSize(), now, currentFeeStrategy, validSub, voucherCode, lostTicket,
                pm != null ? pm : (validSub ? PaymentMethod.MONTHLY_PASS
                        : (session.getPaidAt() != null ? session.getPaymentMethod() : PaymentMethod.CASH))));
    }

    // --------------------------------------------------------- Queries

    public synchronized ParkingSession findSessionForQuery(String query) {
        if (query == null || query.isBlank()) return null;
        String trimmed = query.trim().toUpperCase();
        // 1. Theo biển số chuẩn
        ParkingSession byPlate = activeSessionByCanonicalPlate.get(Vehicle.canonicalPlate(trimmed));
        if (byPlate != null) return byPlate;
        // 2. Theo mã ô
        List<ParkingSession> bySpot = activeSessionsBySpotId.get(trimmed);
        if (bySpot != null && !bySpot.isEmpty()) return bySpot.get(0);
        // 3. Theo mã vé / mã thẻ
        for (ParkingSession s : activeSessionByCanonicalPlate.values()) {
            if (trimmed.equalsIgnoreCase(s.getTicketCode())
                    || (s.getCardId() != null && trimmed.equalsIgnoreCase(s.getCardId()))) {
                return s;
            }
        }
        return null;
    }

    public synchronized Optional<Subscription> findSubscriptionByPlate(String plate) {
        String c = Vehicle.canonicalPlate(plate);
        return subscriptionsById.values().stream()
                .filter(s -> s.getCanonicalPlate().equals(c))
                .findFirst();
    }

    public synchronized Optional<Subscription> findSubscriptionByCardId(String cardId) {
        if (cardId == null || cardId.isBlank()) return Optional.empty();
        String norm = cardId.trim();
        return subscriptionsById.values().stream()
                .filter(s -> s.getCardId().equalsIgnoreCase(norm))
                .findFirst();
    }

    public synchronized Optional<Reservation> findActiveReservationByPlate(String plate) {
        String c = Vehicle.canonicalPlate(plate);
        return reservationsById.values().stream()
                .filter(r -> r.isActive() && r.getCanonicalPlate().equals(c))
                .findFirst();
    }

    private Reservation findActiveReservationByCode(String bookingCode) {
        if (bookingCode == null || bookingCode.isBlank()) return null;
        String code = bookingCode.trim();
        for (Reservation r : reservationsById.values()) {
            if (r.isActive() && r.getBookingCode().equalsIgnoreCase(code)) {
                return r;
            }
        }
        return null;
    }

    public synchronized int countAvailableMixedFloor2() {
        return (int) spotsById.values().stream()
                .filter(s -> s.getZoneType() == SpotZoneType.MIXED_QUOTA
                        && s.getStatus() == SpotStatus.AVAILABLE && !s.isOccupied())
                .count();
    }

    public synchronized int countOccupiedOnFloor(int floor) {
        return (int) spotsById.values().stream()
                .filter(s -> s.getFloor() == floor && s.isOccupied())
                .count();
    }

    public synchronized int countTotalOnFloor(int floor) {
        return (int) spotsById.values().stream()
                .filter(s -> s.getFloor() == floor)
                .count();
    }

    public synchronized List<ParkingSpot> getAllSpots() { return new ArrayList<>(spotsById.values()); }

    public synchronized List<ParkingSpot> getOccupiedSpots() {
        List<ParkingSpot> occupied = new ArrayList<>();
        for (ParkingSpot spot : spotsById.values()) {
            if (spot.isOccupied()) occupied.add(spot);
        }
        return occupied;
    }

    public synchronized Optional<ParkingSpot> findSpotById(String spotId) {
        if (spotId == null || spotId.isBlank()) return Optional.empty();
        return Optional.ofNullable(spotsById.get(spotId.trim().toUpperCase()));
    }

    public synchronized Optional<ParkingSession> getActiveSessionBySpotId(String spotId) {
        if (spotId == null || spotId.isBlank()) return Optional.empty();
        List<ParkingSession> list = activeSessionsBySpotId.get(spotId.trim().toUpperCase());
        return (list == null || list.isEmpty()) ? Optional.empty() : Optional.of(list.get(0));
    }

    public synchronized List<ParkingSession> getActiveSessionsBySpotId(String spotId) {
        if (spotId == null || spotId.isBlank()) return List.of();
        List<ParkingSession> list = activeSessionsBySpotId.get(spotId.trim().toUpperCase());
        return list == null ? List.of() : new ArrayList<>(list);
    }

    public synchronized List<ParkingSession> getAllActiveSessions() {
        return new ArrayList<>(activeSessionByCanonicalPlate.values());
    }

    public synchronized List<ParkingSession> getHistorySessions(int limit) {
        if (limit <= 0) return new ArrayList<>();
        List<ParkingSession> history = repo.findHistorySessions(limit);
        return history != null ? history : new ArrayList<>();
    }

    public synchronized List<Subscription> getAllSubscriptions() {
        return new ArrayList<>(subscriptionsById.values());
    }

    public synchronized List<Reservation> getAllReservations() {
        return new ArrayList<>(reservationsById.values());
    }

    public synchronized List<BlacklistEntry> getBlacklist() {
        return new ArrayList<>(blacklistByCanonicalPlate.values());
    }

    public synchronized List<Incident> getRecentIncidents() {
        return new ArrayList<>(recentIncidents);
    }

    public synchronized List<AuditLogEntry> getRecentAuditLogs() {
        return new ArrayList<>(recentAuditLogs);
    }

    /**
     * Lắp nhanh 1 trụ sạc EV (DC 60kW hoặc AC 22kW) vào 1 ô ô tô trống chưa có trụ sạc (ưu tiên Tầng 2 MIX).
     */
    public synchronized ParkingSpot quickInstallEvChargerOnAvailableBay(boolean fastDc, LocalDateTime now) {
        ParkingSpot target = spotsById.values().stream()
                .filter(s -> !s.hasEvCharger() && !s.isOccupied())
                .filter(s -> s.getStatus() == SpotStatus.AVAILABLE)
                .filter(s -> s.getSize() != SpotSize.SMALL)
                .filter(s -> s.getZoneType() == SpotZoneType.MIXED_QUOTA || s.getZoneType() == SpotZoneType.STANDARD)
                .min(Comparator
                        .comparingInt((ParkingSpot s) -> s.getFloor() == 2 ? 0 : (s.getFloor() == 1 ? 1 : 2))
                        .thenComparing(ParkingSpot::getSpotId))
                .orElseThrow(() -> new IllegalStateException("Không còn ô ô tô trống phù hợp để lắp thêm trụ sạc EV!"));
        return configureSpotHardware(target.getSpotId(), true, fastDc, target.hasFloorLock(), target.hasPgsCamera(), now);
    }

    /**
     * Đưa toàn bộ bãi xe về trạng thái thuyết trình mẫu (Demo Preset) sạch đẹp:
     * có sẵn lịch sử doanh thu dương, 2/5 trụ EV đang sạc (còn trống 3 trụ F2-23..25),
     * 1 xe VIP đang đỗ (còn trống 4 ô VIP), và 1 đơn đặt chỗ trước hiệu lực.
     */
    public synchronized void resetSimulationToZero(LocalDateTime now) {
        LocalDateTime ts = now != null ? now : LocalDateTime.now();
        repo.resetForCleanDemo(ts);

        spotsById.clear();
        activeSessionsBySpotId.clear();
        activeSessionByCanonicalPlate.clear();
        subscriptionsById.clear();
        reservationsById.clear();
        blacklistByCanonicalPlate.clear();
        recentIncidents.clear();
        recentAuditLogs.clear();
        overstayAlertedSessions.clear();
        evIdleAlertedSessions.clear();
        floor3EcoMode = false;
        configuredFloorCount = 3;
        activeFloorCount = 3;
        entryLaneCount = 2;
        exitLaneCount = 2;
        enableResidentGroup = true;
        enableVipGroup = true;
        enablePreBookingGroup = true;
        residentQuotaHold = DEFAULT_RESIDENT_QUOTA_HOLD;
        evSubstationLimitKw = DEFAULT_EV_SUBSTATION_LIMIT_KW;
        evLoadBalancer = new EvLoadBalancer.PriorityWeightedLoadBalancer();
        evPowerHistory.clear();
        setDynamicPricingEnabled(false);
        sensingTier = SensingTier.HYBRID_SMART;
        hardwareConfig = HardwareConfiguration.fromPreset(SensingTier.HYBRID_SMART);
        simulatedHoursElapsed = 0.0;
        lastTickTime = ts;

        loadSpots();
        loadOperationalData();
        syncSpotLevelCountsIntoConfig();
        persistHardwareConfig();
        nextSessionId.set(1L);
        nextReservationId.set(1L);
        nextIncidentId.set(1L);
        nextAuditId.set(1L);
        stats.restoreHistoricalSummary(repo.getHistoricalStatsSummary());
        stats.resetLiveCountersAfterDemoReset();
        evPowerHistory.clear();
        syncStats();

        recordAudit(ts, currentOperatorRole, "RESET_GARAGE_STATE", "GARAGE",
                "Reset simulation data to 0 (kept VIP & Resident passes).");
        HardwareConfiguration snapshot = hardwareConfig.copy();
        notifyListeners(l -> l.onHardwareConfigChanged(snapshot));
        for (ParkingSpot spot : spotsById.values()) {
            notifyListeners(l -> l.onSpotStateChanged(spot));
        }
    }

    public synchronized void resetToCleanDemoState(LocalDateTime now) {
        LocalDateTime ts = now != null ? now : LocalDateTime.now();
        repo.resetForCleanDemo(ts);

        spotsById.clear();
        activeSessionsBySpotId.clear();
        activeSessionByCanonicalPlate.clear();
        subscriptionsById.clear();
        reservationsById.clear();
        blacklistByCanonicalPlate.clear();
        recentIncidents.clear();
        recentAuditLogs.clear();
        overstayAlertedSessions.clear();
        evIdleAlertedSessions.clear();
        floor3EcoMode = false;
        configuredFloorCount = 3;
        activeFloorCount = 3;
        entryLaneCount = 2;
        exitLaneCount = 2;
        enableResidentGroup = true;
        enableVipGroup = true;
        enablePreBookingGroup = true;
        residentQuotaHold = DEFAULT_RESIDENT_QUOTA_HOLD;
        evSubstationLimitKw = DEFAULT_EV_SUBSTATION_LIMIT_KW;
        evLoadBalancer = new EvLoadBalancer.PriorityWeightedLoadBalancer();
        evPowerHistory.clear();
        setDynamicPricingEnabled(false);
        sensingTier = SensingTier.HYBRID_SMART;
        hardwareConfig = HardwareConfiguration.fromPreset(SensingTier.HYBRID_SMART);
        simulatedHoursElapsed = 6.0;
        lastTickTime = ts;

        loadSpots();
        loadOperationalData();
        syncSpotLevelCountsIntoConfig();
        persistHardwareConfig();
        nextSessionId.set(1L);
        nextReservationId.set(1L);
        nextIncidentId.set(1L);
        nextAuditId.set(1L);
        syncStats();

        // 1. Seed 5 completed historical sessions
        String[][] histSeeds = {
                {"MOTORCYCLE", "29B1-412.88", "F1-01", "210", "65"},
                {"CAR", "30G-512.34", "F2-01", "240", "90"},
                {"ELECTRIC_CAR", "30E-618.92", "F2-21", "190", "70"},
                {"CAR", "29A-771.20", "F2-02", "180", "55"},
                {"TRUCK", "29D-308.15", "F3-01", "220", "110"}
        };
        for (String[] hs : histSeeds) {
            Vehicle hv = VehicleFactory.createVehicle(hs[0], hs[1]);
            LocalDateTime entry = ts.minusMinutes(Long.parseLong(hs[3]));
            LocalDateTime exit = entry.plusMinutes(Long.parseLong(hs[4]));
            CheckInOutcome cin = checkInDetailed(new CheckInRequest(hv, entry, null, null, hs[2], false, true));
            if (cin.success() && cin.session() != null && hv.isElectric()) {
                cin.session().setEvKwhDelivered(12.5);
                cin.session().setEvCurrentBatteryPct(82.0);
                repo.updateActiveSession(cin.session());
            }
            if (cin.success()) {
                checkOutDetailed(new CheckOutRequest(hs[1], exit, null, null, false,
                        PaymentMethod.QR_TRANSFER, false, OperatorRole.OPERATOR, null));
            }
        }

        // 2. Seed 8 parked cars (leave F2-23..25 free)
        checkInDetailed(new CheckInRequest(VehicleFactory.createVehicle("MOTORCYCLE", "29B1-603.22"), ts.minusMinutes(45), "RES-C0603", null, "F1-01", false, true));
        checkInDetailed(new CheckInRequest(VehicleFactory.createVehicle("ELECTRIC_MOTORCYCLE", "29M1-901.18"), ts.minusMinutes(38), "RES-C0901", null, "F1-13", false, true));
        checkInDetailed(new CheckInRequest(VehicleFactory.createVehicle("CAR", "30A-120.51"), ts.minusMinutes(65), "RES-A1205-1", null, "F2-01", false, true));
        checkInDetailed(new CheckInRequest(VehicleFactory.createVehicle("CAR", "30F-804.22"), ts.minusMinutes(50), null, null, "F2-02", false, true));
        checkInDetailed(new CheckInRequest(VehicleFactory.createVehicle("CAR", "30A-888.88"), ts.minusMinutes(95), "VIP-001", null, "F2-16", false, true));
        checkInDetailed(new CheckInRequest(VehicleFactory.createVehicle("ELECTRIC_CAR", "30E-150.88"), ts.minusMinutes(40), "RES-A1508", null, "F2-21", false, true));
        checkInDetailed(new CheckInRequest(VehicleFactory.createVehicle("ELECTRIC_CAR", "30K-110.44"), ts.minusMinutes(25), "RES-B1104", null, "F2-22", false, true));
        checkInDetailed(new CheckInRequest(VehicleFactory.createVehicle("TRUCK", "29D-882.10"), ts.minusMinutes(55), null, null, "F3-01", false, true));

        // 3. Seed 1 active reservation
        createReservation("30H-229.45", "CAR", false, ts, 35);

        stats.restoreHistoricalSummary(repo.getHistoricalStatsSummary());
        stats.resetLiveCountersAfterDemoReset();
        simulatedHoursElapsed = 6.0;
        lastTickTime = ts;
        syncStats();

        evPowerHistory.clear();
        EvLoadBalancer.PowerAllocationSnapshot nowSnap = computeEvPowerAllocation();
        double[] histFactors = {0.52, 0.78, 1.05, 0.92, 0.85, 1.0};
        for (int i = 0; i < histFactors.length; i++) {
            double req = Math.round(Math.max(22.0, nowSnap.totalRequestedKw()) * histFactors[i] * 10.0) / 10.0;
            double lim = nowSnap.maxSubstationKw();
            double alloc = Math.min(lim, req);
            evPowerHistory.addLast(new EvPowerPoint(
                    ts.minusMinutes((histFactors.length - 1 - i) * 15L).format(POWER_TIME_FMT),
                    req, alloc, lim, req > lim + 0.1
            ));
        }

        recordAudit(ts, currentOperatorRole, "RESET_GARAGE_STATE", "GARAGE",
                "Reset garage to demo state (8 parked cars, 3/5 EV chargers open, 1 reservation).");
        HardwareConfiguration snapshot = hardwareConfig.copy();
        notifyListeners(l -> l.onHardwareConfigChanged(snapshot));
        for (ParkingSpot spot : spotsById.values()) {
            notifyListeners(l -> l.onSpotStateChanged(spot));
        }
    }
}
