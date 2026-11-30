package com.parking.service;

import com.parking.event.ParkingEventListener;
import com.parking.fee.FeeStrategy;
import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.Stats;
import com.parking.model.Vehicle;
import com.parking.repository.SessionRepository;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Core parking business logic.
 *
 * <p>All state-changing methods are {@code synchronized}, so a spot can never be handed to two
 * vehicles. Persistence happens <em>before</em> in-memory state changes: if the repository
 * throws, spots, stats and listeners are left untouched and the call can simply be retried.
 * Listeners are notified last; a failing listener is logged and never rolls anything back.
 */
public class ParkingService {
    private static final Logger LOG = Logger.getLogger(ParkingService.class.getName());

    private final SessionRepository repo;
    private final FeeStrategy currentFeeStrategy;
    private final Map<String, ParkingSpot> spotsById = new LinkedHashMap<>();
    private final Map<String, ParkingSession> activeBySpotId = new HashMap<>();
    private final CopyOnWriteArrayList<ParkingEventListener> listeners = new CopyOnWriteArrayList<>();
    private Stats stats = new Stats();

    public ParkingService(SessionRepository repo, FeeStrategy defaultFeeStrategy) {
        if (repo == null || defaultFeeStrategy == null) {
            throw new IllegalArgumentException("repo and defaultFeeStrategy are required");
        }
        this.repo = repo;
        this.currentFeeStrategy = defaultFeeStrategy;
        loadSpots();
        restoreActiveSessions();
        syncStats();
    }

    private void loadSpots() {
        for (ParkingSpot spot : repo.loadAllSpots()) {
            if (spotsById.putIfAbsent(spot.getId(), spot) != null) {
                throw new IllegalStateException("Duplicate spot id in repository: " + spot.getId());
            }
        }
    }

    private void restoreActiveSessions() {
        for (ParkingSession session : repo.findAllActiveSessions()) {
            ParkingSpot spot = spotsById.get(session.spotId());
            if (spot == null) {
                throw new IllegalStateException(
                        "Active session " + session.id() + " refers to unknown spot " + session.spotId());
            }
            if (!spot.isAvailable()) {
                throw new IllegalStateException("Spot " + spot.getId() + " has more than one active session");
            }
            spot.occupy(session.vehicle());
            activeBySpotId.put(spot.getId(), session);
        }
    }

    /** Aligns {@link #stats} with the live state (totals and occupancy; revenue is left alone). */
    private void syncStats() {
        stats.setTotalSpots(spotsById.size());
        stats.setOccupiedSpots(activeBySpotId.size());
    }

    // ---------------------------------------------------------------- stats

    public synchronized void setStats(Stats stats) {
        if (stats == null) {
            throw new IllegalArgumentException("stats must not be null");
        }
        this.stats = stats;
        syncStats();
    }

    public synchronized Stats getStats() {
        return this.stats;
    }

    // ------------------------------------------------------------ listeners

    public void addListener(ParkingEventListener listener) {
        if (listener == null) {
            throw new IllegalArgumentException("listener must not be null");
        }
        listeners.addIfAbsent(listener);
    }

    /** Broadcasts to a snapshot of the listeners; one failing listener never affects the rest. */
    private void notifyListeners(Consumer<ParkingEventListener> event) {
        for (ParkingEventListener listener : listeners) {
            try {
                event.accept(listener);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Listener " + listener.getClass().getName() + " failed", e);
            }
        }
    }

    public void tick(LocalDateTime currentTime) {
        if (currentTime == null) {
            throw new IllegalArgumentException("currentTime must not be null");
        }
        notifyListeners(l -> l.onClockTick(currentTime));
    }

    // ------------------------------------------------------------- check-in

    /**
     * Parks a vehicle in the best available spot.
     *
     * @return the new active session, or empty if no suitable spot is free
     * @throws IllegalArgumentException if an argument is null
     * @throws IllegalStateException    if that vehicle is already parked
     */
    public synchronized Optional<ParkingSession> checkIn(Vehicle vehicle, LocalDateTime entryTime) {
        if (vehicle == null || entryTime == null) {
            throw new IllegalArgumentException("vehicle and entryTime must not be null");
        }
        if (isParked(vehicle)) {
            throw new IllegalStateException("Vehicle " + vehicle.licensePlate() + " is already parked");
        }
        Optional<ParkingSpot> found = findBestAvailableSpot(vehicle);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        ParkingSpot spot = found.get();
        ParkingSession session = ParkingSession.start(vehicle, spot.getId(), entryTime);

        repo.save(session);                 // may throw: nothing has changed yet
        spot.occupy(vehicle);
        activeBySpotId.put(spot.getId(), session);
        stats.incrementOccupied();

        notifyListeners(l -> l.onVehicleParked(session));
        return Optional.of(session);
    }

    private boolean isParked(Vehicle vehicle) {
        return activeBySpotId.values().stream()
                .anyMatch(s -> s.vehicle().licensePlate().equals(vehicle.licensePlate()));
    }

    /**
     * Best fit: the smallest free spot that is large enough for the vehicle, lowest id on ties.
     * Does not reserve the spot.
     */
    public synchronized Optional<ParkingSpot> findBestAvailableSpot(Vehicle vehicle) {
        if (vehicle == null) {
            throw new IllegalArgumentException("vehicle must not be null");
        }
        return spotsById.values().stream()
                .filter(ParkingSpot::isAvailable)
                .filter(s -> s.getType().compareTo(vehicle.type().minimumSpotType()) >= 0)
                .min(Comparator.comparing(ParkingSpot::getType).thenComparing(ParkingSpot::getId));
    }

    // ------------------------------------------------------------ check-out

    /**
     * Closes the active session on a spot and charges the fee.
     *
     * @return the closed session (with exit time and fee)
     * @throws IllegalArgumentException if an argument is null/blank or exitTime precedes entry
     * @throws IllegalStateException    if the spot has no active session (incl. already checked out)
     */
    public synchronized ParkingSession checkOut(String spotId, LocalDateTime exitTime) {
        if (spotId == null || spotId.isBlank() || exitTime == null) {
            throw new IllegalArgumentException("spotId and exitTime are required");
        }
        ParkingSession session = activeBySpotId.get(spotId);
        if (session == null) {
            throw new IllegalStateException("No active session on spot " + spotId);
        }
        if (exitTime.isBefore(session.entryTime())) {
            throw new IllegalArgumentException(
                    "exitTime " + exitTime + " is before entryTime " + session.entryTime());
        }

        long fee = currentFeeStrategy.calculateFee(Duration.between(session.entryTime(), exitTime));
        ParkingSession closed = session.close(exitTime, fee);

        repo.update(closed);                // may throw: nothing has changed yet
        spotsById.get(spotId).release();
        activeBySpotId.remove(spotId);
        stats.decrementOccupied();
        stats.addRevenue(fee);

        notifyListeners(l -> l.onVehicleLeft(closed));
        return closed;
    }
}
