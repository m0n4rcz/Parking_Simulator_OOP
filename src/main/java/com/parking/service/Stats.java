package com.parking.service;

import com.parking.data.SessionRepository;
import com.parking.event.ParkingListener;
import com.parking.model.CustomerType;
import com.parking.model.Incident;
import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.SpotSize;
import com.parking.model.Vehicle;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Observer thống kê chỉ số thời gian thực + Khôi phục lịch sử từ SQLite khi khởi động lại.
 * Theo dõi đầy đủ KPI vận hành, EV kWh, Chi phí cơ hội (Lost Revenue), Vi phạm và Chuỗi lịch sử biểu đồ.
 */
public class Stats implements ParkingListener {
    public record OccupancyPoint(String label, double occupancyPct) {}

    private int totalSpots;
    private int occupiedSpots;
    private int unavailableSpots; // MAINTENANCE + ECO_SHUTDOWN + RESERVED
    private int activeVehiclesCount;
    private long totalRevenue;
    private long totalEvRevenue;
    private long totalPenaltyRevenue;
    private long totalDiscount;
    private long noShowDepositRevenue;
    private double totalEvKwh;
    private long totalGatewayFees;
    private int servedCount;
    private long totalDurationMinutes;
    private int rejectedCount;
    private int balkedQueueCount;
    private int incidentCount;
    private long estimatedLostRevenue;
    private double occupancyRate;
    private LocalDateTime lastSampledTime;

    private final List<OccupancyPoint> occupancyTrend = new ArrayList<>();
    private final Map<CustomerType, Long> revenueByCustomerType = new EnumMap<>(CustomerType.class);

    public Stats() {
        for (CustomerType ct : CustomerType.values()) {
            revenueByCustomerType.put(ct, 0L);
        }
    }

    /**
     * Khôi phục doanh thu & lượt phục vụ lịch sử từ SQLite khi mở lại ứng dụng (khắc phục lỗi KPI reset về 0).
     */
    public synchronized void restoreHistoricalSummary(SessionRepository.HistoricalStatsSummary summary) {
        if (summary == null) return;
        this.totalRevenue = summary.totalRevenue();
        this.totalEvRevenue = summary.totalEvRevenue();
        this.totalPenaltyRevenue = summary.totalPenaltyRevenue();
        this.totalDiscount = summary.totalDiscount();
        this.noShowDepositRevenue = summary.noShowDepositRevenue();
        this.servedCount = summary.servedCount();
        this.totalDurationMinutes = summary.totalDurationMinutes();
        this.totalEvKwh = summary.totalEvKwh();
        this.totalGatewayFees = summary.totalGatewayFees();
        for (CustomerType ct : CustomerType.values()) {
            revenueByCustomerType.put(ct, 0L);
        }
        if (summary.revenueByCustomerType() != null && !summary.revenueByCustomerType().isEmpty()) {
            revenueByCustomerType.putAll(summary.revenueByCustomerType());
        } else {
            revenueByCustomerType.put(CustomerType.TRANSIENT, summary.totalRevenue());
        }
    }

    public synchronized void setTotalSpots(int totalSpots) {
        this.totalSpots = Math.max(0, totalSpots);
        recalculateOccupancyRate();
    }

    public synchronized void setOccupiedSpots(int occupiedSpots) {
        this.occupiedSpots = Math.max(0, occupiedSpots);
        if (this.activeVehiclesCount < this.occupiedSpots) {
            this.activeVehiclesCount = this.occupiedSpots;
        }
        recalculateOccupancyRate();
    }

    public synchronized void setUnavailableSpots(int unavailableSpots) {
        this.unavailableSpots = Math.max(0, unavailableSpots);
        recalculateOccupancyRate();
    }

    public synchronized void setActiveVehiclesCount(int activeVehiclesCount) {
        this.activeVehiclesCount = Math.max(0, activeVehiclesCount);
    }

    public synchronized void recordNoShowDeposit(long amount) {
        if (amount > 0) {
            this.noShowDepositRevenue += amount;
            this.totalRevenue += amount;
            revenueByCustomerType.merge(CustomerType.PRE_BOOKING, amount, Long::sum);
        }
    }

    public synchronized void recordQueueBalk(Vehicle vehicle) {
        this.balkedQueueCount++;
        this.rejectedCount++;
        this.estimatedLostRevenue += estimateLostFeeFor(vehicle);
    }

    public synchronized void syncCounts(int totalSpots, int occupiedSpots, int activeVehicles) {
        syncCounts(totalSpots, occupiedSpots, this.unavailableSpots, activeVehicles);
    }

    public synchronized void syncCounts(int totalSpots, int occupiedSpots, int unavailableSpots, int activeVehicles) {
        this.totalSpots = Math.max(0, totalSpots);
        this.occupiedSpots = Math.max(0, occupiedSpots);
        this.unavailableSpots = Math.max(0, unavailableSpots);
        this.activeVehiclesCount = Math.max(0, activeVehicles);
        recalculateOccupancyRate();
    }

    @Override
    public synchronized void onVehicleParked(ParkingSpot spot, ParkingSession session) {
        activeVehiclesCount++;
        if (spot == null || spot.getParkedCount() <= 1) {
            occupiedSpots++;
        }
        recalculateOccupancyRate();
    }

    @Override
    public synchronized void onVehicleLeft(ParkingSpot spot, ParkingSession session) {
        if (activeVehiclesCount > 0) {
            activeVehiclesCount--;
        }
        if ((spot == null || !spot.isOccupied()) && occupiedSpots > 0) {
            occupiedSpots--;
        }
        servedCount++;

        if (session != null) {
            long fee = session.getFee() != null ? session.getFee() : 0L;
            totalRevenue += fee;
            totalEvRevenue += (session.getEvFee() + session.getIdleFee());
            totalPenaltyRevenue += session.getPenaltyFee();
            totalDiscount += session.getDiscountFee();
            totalEvKwh += session.getEvKwhDelivered();
            totalGatewayFees += Math.round(fee * session.getPaymentMethod().getGatewayFeeRate());
            revenueByCustomerType.merge(session.getCustomerType(), fee, Long::sum);

            if (session.getExitTime() != null) {
                totalDurationMinutes += session.getDurationMinutes(session.getExitTime());
            }
        }
        recalculateOccupancyRate();
    }

    @Override
    public synchronized void onLotFull(Vehicle rejectedVehicle) {
        rejectedCount++;
        estimatedLostRevenue += estimateLostFeeFor(rejectedVehicle);
    }

    @Override
    public synchronized void onIncidentReported(Incident incident) {
        incidentCount++;
    }

    @Override
    public synchronized void onClockTick(LocalDateTime currentTime) {
        recalculateOccupancyRate();
        if (currentTime != null && (lastSampledTime == null
                || java.time.Duration.between(lastSampledTime, currentTime).toMinutes() >= 15)) {
            lastSampledTime = currentTime;
            String label = String.format("%02d:%02d", currentTime.getHour(), currentTime.getMinute());
            occupancyTrend.add(new OccupancyPoint(label, occupancyRate));
            if (occupancyTrend.size() > 36) {
                occupancyTrend.remove(0);
            }
        }
    }

    private long estimateLostFeeFor(Vehicle vehicle) {
        if (vehicle == null) return 30_000L;
        SpotSize sz = vehicle.requiredSize();
        return switch (sz) {
            case SMALL -> 10_000L;
            case MEDIUM -> 45_000L;
            case LARGE -> 90_000L;
        };
    }

    private void recalculateOccupancyRate() {
        if (totalSpots <= 0) {
            this.occupancyRate = 0.0;
        } else {
            this.occupancyRate = Math.min(100.0, (occupiedSpots * 100.0) / totalSpots);
        }
    }

    public synchronized int getTotalSpots() { return totalSpots; }
    public synchronized int getOccupiedSpots() { return occupiedSpots; }
    public synchronized int getActiveVehiclesCount() { return activeVehiclesCount; }
    public synchronized int getUnavailableSpots() { return unavailableSpots; }
    public synchronized int getAvailableSpots() { return Math.max(0, totalSpots - occupiedSpots - unavailableSpots); }
    public synchronized long getTotalRevenue() { return totalRevenue; }
    public synchronized long getTotalEvRevenue() { return totalEvRevenue; }
    public synchronized long getTotalPenaltyRevenue() { return totalPenaltyRevenue; }
    public synchronized long getTotalDiscount() { return totalDiscount; }
    public synchronized long getNoShowDepositRevenue() { return noShowDepositRevenue; }
    public synchronized double getTotalEvKwh() { return totalEvKwh; }
    public synchronized long getTotalGatewayFees() { return totalGatewayFees; }
    public synchronized int getServedCount() { return servedCount; }
    public synchronized int getRejectedCount() { return rejectedCount; }
    public synchronized int getBalkedQueueCount() { return balkedQueueCount; }
    public synchronized int getIncidentCount() { return incidentCount; }
    public synchronized long getEstimatedLostRevenue() { return estimatedLostRevenue; }

    public synchronized double getAverageDurationMinutes() {
        if (servedCount == 0) return 0.0;
        return (double) totalDurationMinutes / servedCount;
    }

    public synchronized double getOccupancyRate() { return occupancyRate; }

    public synchronized void resetLiveCountersAfterDemoReset() {
        this.rejectedCount = 0;
        this.balkedQueueCount = 0;
        this.incidentCount = 0;
        this.estimatedLostRevenue = 0L;
        this.occupancyTrend.clear();
        this.lastSampledTime = null;
    }

    public synchronized List<OccupancyPoint> getOccupancyTrend() {
        return Collections.unmodifiableList(new ArrayList<>(occupancyTrend));
    }

    public synchronized Map<CustomerType, Long> getRevenueByCustomerType() {
        return new EnumMap<>(revenueByCustomerType);
    }
}
