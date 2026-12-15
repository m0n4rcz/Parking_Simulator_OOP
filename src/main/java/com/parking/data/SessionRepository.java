package com.parking.data;

import com.parking.model.AuditLogEntry;
import com.parking.model.BlacklistEntry;
import com.parking.model.CustomerType;
import com.parking.model.Incident;
import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.Reservation;
import com.parking.model.Subscription;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Interface cho tầng lưu trữ dữ liệu (Repository Pattern).
 * Mở rộng hỗ trợ 7 bảng: spots, sessions, subscriptions, reservations, blacklist, incidents, audit_logs.
 */
public interface SessionRepository {

    record HistoricalStatsSummary(
            long totalRevenue,
            long totalEvRevenue,
            long totalPenaltyRevenue,
            long totalDiscount,
            int servedCount,
            long totalDurationMinutes,
            double totalEvKwh,
            long totalGatewayFees,
            Map<CustomerType, Long> revenueByCustomerType) {
        public static HistoricalStatsSummary empty() {
            return new HistoricalStatsSummary(0L, 0L, 0L, 0L, 0, 0L, 0.0, 0L, new EnumMap<>(CustomerType.class));
        }
    }

    void initDatabase();

    void seedDefaultSpotsIfEmpty();

    List<ParkingSpot> loadAllSpots();

    void save(ParkingSession session);

    default void save(ParkingSession session, int slotIndex) {
        save(session);
    }

    void update(ParkingSession session);

    default void updateActiveSession(ParkingSession session) {
        // Mặc định no-op cho InMemory repo đơn giản trong test cũ
    }

    default void updateSpotState(ParkingSpot spot) {
        // Mặc định no-op cho InMemory repo đơn giản
    }

    Optional<ParkingSession> findActiveSessionBySpotId(String spotId);

    default List<ParkingSession> findActiveSessionsBySpotId(String spotId) {
        return findActiveSessionBySpotId(spotId).map(List::of).orElseGet(List::of);
    }

    Optional<ParkingSession> findActiveSessionByLicensePlate(String licensePlate);

    List<ParkingSession> findAllActiveSessions();

    List<ParkingSession> findHistorySessions(int limit);

    default long findMaxSessionId() {
        long maxActive = findAllActiveSessions().stream().mapToLong(ParkingSession::getSessionId).max().orElse(0L);
        long maxHist = findHistorySessions(500).stream().mapToLong(ParkingSession::getSessionId).max().orElse(0L);
        return Math.max(maxActive, maxHist);
    }

    default Optional<LocalDateTime> findMaxActiveEntryTime() {
        return findAllActiveSessions().stream()
                .map(ParkingSession::getEntryTime)
                .max(LocalDateTime::compareTo);
    }

    default HistoricalStatsSummary getHistoricalStatsSummary() {
        return HistoricalStatsSummary.empty();
    }

    // --------------------------------------------------- Operational Tables (Subscriptions, Reservations, etc.)

    default void seedDefaultOperationalDataIfEmpty(LocalDateTime now) {
    }

    default List<Subscription> loadAllSubscriptions() {
        return new ArrayList<>();
    }

    default void saveSubscription(Subscription sub) {
    }

    default void updateSubscription(Subscription sub) {
    }

    default void deleteSubscription(long subId) {
    }

    default List<Reservation> loadAllReservations() {
        return new ArrayList<>();
    }

    default void saveReservation(Reservation reservation) {
    }

    default void updateReservation(Reservation reservation) {
    }

    default List<BlacklistEntry> loadBlacklist() {
        return new ArrayList<>();
    }

    default void addToBlacklist(BlacklistEntry entry) {
    }

    default void removeFromBlacklist(String licensePlate) {
    }

    default List<Incident> loadRecentIncidents(int limit) {
        return new ArrayList<>();
    }

    default void saveIncident(Incident incident) {
    }

    default void updateIncident(Incident incident) {
    }

    default List<AuditLogEntry> loadRecentAuditLogs(int limit) {
        return new ArrayList<>();
    }

    default void saveAuditLog(AuditLogEntry entry) {
    }
}
