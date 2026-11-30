package com.parking.service;

import com.parking.data.SessionRepository;
import com.parking.event.ParkingListener;
import com.parking.model.Car;
import com.parking.model.Motorcycle;
import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.SpotSize;
import com.parking.model.Truck;
import com.parking.model.Vehicle;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Lớp xử lý nghiệp vụ cốt lõi của bãi đỗ xe thông minh (Service Layer).
 * Quản lý check-in tối ưu ô đỗ (canFit), check-out tính phí đa hình (FeeStrategy),
 * đồng bộ dữ liệu SQLite (SessionRepository) và phát sự kiện Observer (ParkingListener).
 */
public class ParkingService {
    private static final Logger LOG = Logger.getLogger(ParkingService.class.getName());

    private final SessionRepository repo;
    private FeeStrategy currentFeeStrategy;
    private final Map<String, ParkingSpot> spotsById = new LinkedHashMap<>();
    private final Map<String, ParkingSession> activeBySpotId = new HashMap<>();
    private final CopyOnWriteArrayList<ParkingListener> listeners = new CopyOnWriteArrayList<>();
    private final AtomicLong nextSessionId = new AtomicLong(1L);
    private Stats stats = new Stats();

    public ParkingService(SessionRepository repo, FeeStrategy defaultFeeStrategy) {
        if (repo == null || defaultFeeStrategy == null) {
            throw new IllegalArgumentException("repo và defaultFeeStrategy không được null!");
        }
        this.repo = repo;
        this.currentFeeStrategy = defaultFeeStrategy;
        loadSpots();
        restoreActiveSessions();
        initializeSessionIdSequence();
        syncStats();
    }

    private void loadSpots() {
        List<ParkingSpot> spots = repo.loadAllSpots();
        if (spots == null) {
            return;
        }
        for (ParkingSpot spot : spots) {
            if (spotsById.putIfAbsent(spot.getSpotId(), spot) != null) {
                throw new IllegalStateException("Trùng mã ô đỗ trong CSDL: " + spot.getSpotId());
            }
        }
    }

    private void restoreActiveSessions() {
        List<ParkingSession> activeSessions = repo.findAllActiveSessions();
        if (activeSessions == null) {
            return;
        }
        for (ParkingSession session : activeSessions) {
            ParkingSpot spot = spotsById.get(session.getSpotId());
            if (spot == null) {
                throw new IllegalStateException(
                        "Phiên gửi xe " + session.getSessionId()
                                + " tham chiếu tới ô không tồn tại: " + session.getSpotId());
            }
            if (spot.isOccupied()) {
                throw new IllegalStateException("Ô đỗ " + spot.getSpotId() + " có nhiều hơn một phiên đang hoạt động!");
            }
            Vehicle restoredVehicle = restoreVehicle(session);
            spot.occupy(restoredVehicle);
            activeBySpotId.put(spot.getSpotId(), session);
        }
    }

    private void initializeSessionIdSequence() {
        long maxId = activeBySpotId.values().stream()
                .mapToLong(ParkingSession::getSessionId)
                .max()
                .orElse(0L);

        List<ParkingSession> history = repo.findHistorySessions(Integer.MAX_VALUE);
        if (history != null) {
            long maxHistoryId = history.stream()
                    .mapToLong(ParkingSession::getSessionId)
                    .max()
                    .orElse(0L);
            maxId = Math.max(maxId, maxHistoryId);
        }
        nextSessionId.set(maxId + 1L);
    }

    private Vehicle restoreVehicle(ParkingSession session) {
        String type = session.getVehicleType();
        if (type == null) {
            throw new IllegalStateException("Loại phương tiện không được null ở phiên " + session.getSessionId());
        }
        return switch (type.trim().toUpperCase()) {
            case "MOTORCYCLE" -> new Motorcycle(session.getLicensePlate());
            case "CAR" -> new Car(session.getLicensePlate());
            case "TRUCK" -> new Truck(session.getLicensePlate());
            default -> throw new IllegalStateException("Loại phương tiện không hợp lệ: " + type);
        };
    }

    /** Đồng bộ tổng số ô và số ô đang có xe cho {@link #stats} lúc khởi tạo hoặc gán lại Stats. */
    private void syncStats() {
        stats.setTotalSpots(spotsById.size());
        stats.setOccupiedSpots(activeBySpotId.size());
    }

    // ---------------------------------------------------------------- stats & strategy

    public synchronized void setStats(Stats stats) {
        if (stats == null) {
            throw new IllegalArgumentException("stats không được null!");
        }
        this.stats = stats;
        syncStats();
    }

    public synchronized Stats getStats() {
        return this.stats;
    }

    public synchronized void setFeeStrategy(FeeStrategy feeStrategy) {
        if (feeStrategy == null) {
            throw new IllegalArgumentException("feeStrategy không được null!");
        }
        this.currentFeeStrategy = feeStrategy;
    }

    public synchronized FeeStrategy getFeeStrategy() {
        return this.currentFeeStrategy;
    }

    // ------------------------------------------------------------ listeners

    public void addListener(ParkingListener listener) {
        if (listener == null) {
            throw new IllegalArgumentException("listener không được null!");
        }
        listeners.addIfAbsent(listener);
    }

    public void removeListener(ParkingListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    private void notifyListeners(Consumer<ParkingListener> event) {
        for (ParkingListener listener : listeners) {
            try {
                event.accept(listener);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Listener " + listener.getClass().getName() + " gặp lỗi khi xử lý sự kiện", e);
            }
        }
    }

    public void tick(LocalDateTime currentTime) {
        if (currentTime == null) {
            throw new IllegalArgumentException("currentTime không được null!");
        }
        notifyListeners(l -> l.onClockTick(currentTime));
    }

    // ------------------------------------------------------------- check-in

    /**
     * Tiếp nhận xe vào bãi tại ô trống nhỏ nhất phù hợp (canFit).
     *
     * @return true nếu đỗ xe thành công, false nếu bãi không còn ô phù hợp (kèm phát sự kiện onLotFull)
     */
    public synchronized boolean checkIn(Vehicle vehicle, LocalDateTime entryTime) {
        if (vehicle == null || entryTime == null) {
            throw new IllegalArgumentException("vehicle và entryTime không được null!");
        }
        if (isVehicleParked(vehicle.getLicensePlate())) {
            throw new IllegalStateException("Xe biển số " + vehicle.getLicensePlate() + " hiện đang ở trong bãi!");
        }

        Optional<ParkingSpot> found = findBestAvailableSpot(vehicle);
        if (found.isEmpty()) {
            notifyListeners(l -> l.onLotFull(vehicle));
            return false;
        }

        ParkingSpot spot = found.get();
        long sessionId = nextSessionId.getAndIncrement();
        ParkingSession session = new ParkingSession(
                sessionId,
                vehicle.getLicensePlate(),
                vehicle.getVehicleType(),
                spot.getSpotId(),
                entryTime);

        repo.save(session);
        spot.occupy(vehicle);
        activeBySpotId.put(spot.getSpotId(), session);

        notifyListeners(l -> l.onVehicleParked(spot, session));
        return true;
    }

    private boolean isVehicleParked(String licensePlate) {
        return activeBySpotId.values().stream()
                .anyMatch(s -> s.getLicensePlate().equalsIgnoreCase(licensePlate));
    }

    /**
     * Tìm ô trống nhỏ nhất vừa với kích thước xe, ưu tiên tầng thấp và mã ô nhỏ nhất.
     */
    public synchronized Optional<ParkingSpot> findBestAvailableSpot(Vehicle vehicle) {
        if (vehicle == null) {
            throw new IllegalArgumentException("vehicle không được null!");
        }
        return spotsById.values().stream()
                .filter(spot -> spot.canFit(vehicle))
                .min(Comparator.comparingInt((ParkingSpot s) -> s.getSize().getLevel())
                        .thenComparingInt(ParkingSpot::getFloor)
                        .thenComparing(ParkingSpot::getSpotId));
    }

    // ------------------------------------------------------------ check-out

    /**
     * Làm thủ tục cho xe rời bãi tại ô chỉ định, tính cước theo FeeStrategy hiện hành và cập nhật CSDL.
     *
     * @return phiên gửi xe đã hoàn tất (có exitTime và fee)
     */
    public synchronized ParkingSession checkOut(String spotId, LocalDateTime exitTime) {
        if (spotId == null || spotId.isBlank() || exitTime == null) {
            throw new IllegalArgumentException("spotId và exitTime không được để trống!");
        }
        String normalizedSpotId = spotId.trim().toUpperCase();
        ParkingSpot spot = spotsById.get(normalizedSpotId);
        if (spot == null) {
            throw new IllegalArgumentException("Không tìm thấy ô đỗ: " + normalizedSpotId);
        }
        ParkingSession session = activeBySpotId.get(normalizedSpotId);
        if (session == null) {
            throw new IllegalStateException("Ô đỗ " + normalizedSpotId + " hiện không có phiên gửi xe nào!");
        }

        SpotSize vehicleSize = spot.getCurrentVehicle() != null
                ? spot.getCurrentVehicle().requiredSize()
                : restoreVehicle(session).requiredSize();

        long fee = currentFeeStrategy.calculateFee(session.getEntryTime(), exitTime, vehicleSize);

        // Lưu CSDL trước khi thay đổi trạng thái trong RAM để bảo toàn tính nhất quán nếu DB lỗi
        ParkingSession closedSnapshot = new ParkingSession(
                session.getSessionId(),
                session.getLicensePlate(),
                session.getVehicleType(),
                session.getSpotId(),
                session.getEntryTime(),
                exitTime,
                fee);
        repo.update(closedSnapshot);

        session.completeSession(exitTime, fee);
        spot.release();
        activeBySpotId.remove(normalizedSpotId);

        notifyListeners(l -> l.onVehicleLeft(spot, session));
        return session;
    }

    // ------------------------------------------------------------ queries

    public synchronized List<ParkingSpot> getAllSpots() {
        return new ArrayList<>(spotsById.values());
    }

    public synchronized List<ParkingSpot> getOccupiedSpots() {
        List<ParkingSpot> occupied = new ArrayList<>();
        for (ParkingSpot spot : spotsById.values()) {
            if (spot.isOccupied()) {
                occupied.add(spot);
            }
        }
        return occupied;
    }

    public synchronized Optional<ParkingSpot> findSpotById(String spotId) {
        if (spotId == null || spotId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(spotsById.get(spotId.trim().toUpperCase()));
    }

    public synchronized Optional<ParkingSession> getActiveSessionBySpotId(String spotId) {
        if (spotId == null || spotId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(activeBySpotId.get(spotId.trim().toUpperCase()));
    }

    public synchronized List<ParkingSession> getHistorySessions(int limit) {
        if (limit <= 0) {
            return new ArrayList<>();
        }
        List<ParkingSession> history = repo.findHistorySessions(limit);
        return history != null ? history : new ArrayList<>();
    }
}
