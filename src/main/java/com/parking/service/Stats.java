package com.parking.service;

import com.parking.event.ParkingListener;
import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.Vehicle;

import java.time.LocalDateTime;

/**
 * Observer thuần túy lắng nghe các sự kiện từ ParkingService để thống kê chỉ số theo thời gian thực.
 */
public class Stats implements ParkingListener {
    private int totalSpots;
    private int occupiedSpots;
    private long totalRevenue;
    private int servedCount;
    private long totalDurationMinutes;
    private int rejectedCount;
    private double occupancyRate;

    public Stats() {
        this.totalSpots = 0;
        this.occupiedSpots = 0;
        this.totalRevenue = 0L;
        this.servedCount = 0;
        this.totalDurationMinutes = 0L;
        this.rejectedCount = 0;
        this.occupancyRate = 0.0;
    }

    public void setTotalSpots(int totalSpots) {
        this.totalSpots = Math.max(0, totalSpots);
        recalculateOccupancyRate();
    }

    public void setOccupiedSpots(int occupiedSpots) {
        this.occupiedSpots = Math.max(0, occupiedSpots);
        recalculateOccupancyRate();
    }

    @Override
    public void onVehicleParked(ParkingSpot spot, ParkingSession session) {
        occupiedSpots++;
        recalculateOccupancyRate();
    }

    @Override
    public void onVehicleLeft(ParkingSpot spot, ParkingSession session) {
        if (occupiedSpots > 0) {
            occupiedSpots--;
        }
        servedCount++;

        if (session != null) {
            if (session.getFee() != null) {
                totalRevenue += session.getFee();
            }
            if (session.getExitTime() != null) {
                totalDurationMinutes += session.getDurationMinutes(session.getExitTime());
            }
        }
        recalculateOccupancyRate();
    }

    @Override
    public void onLotFull(Vehicle rejectedVehicle) {
        rejectedCount++;
    }

    @Override
    public void onClockTick(LocalDateTime currentTime) {
        recalculateOccupancyRate();
    }

    private void recalculateOccupancyRate() {
        if (totalSpots <= 0) {
            this.occupancyRate = 0.0;
        } else {
            this.occupancyRate = (occupiedSpots * 100.0) / totalSpots;
        }
    }

    public int getTotalSpots() {
        return totalSpots;
    }

    public int getOccupiedSpots() {
        return occupiedSpots;
    }

    public int getAvailableSpots() {
        return Math.max(0, totalSpots - occupiedSpots);
    }

    public long getTotalRevenue() {
        return totalRevenue;
    }

    public int getServedCount() {
        return servedCount;
    }

    public int getRejectedCount() {
        return rejectedCount;
    }

    public double getAverageDurationMinutes() {
        if (servedCount == 0) {
            return 0.0;
        }
        return (double) totalDurationMinutes / servedCount;
    }

    public double getOccupancyRate() {
        return occupancyRate;
    }
}
