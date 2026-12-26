package com.parking.event;

import com.parking.model.HardwareConfiguration;
import com.parking.model.Incident;
import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.Reservation;
import com.parking.model.Vehicle;

import java.time.LocalDateTime;

/**
 * Observer Interface để lắng nghe các sự kiện phát ra từ bãi xe (Observer Pattern).
 * Mở rộng thêm sự kiện Sự cố (Incident), Trạng thái ô, Cổng barie, Ram dốc tầng và Đặt chỗ trước.
 */
public interface ParkingListener {
    void onVehicleParked(ParkingSpot spot, ParkingSession session);

    void onVehicleLeft(ParkingSpot spot, ParkingSession session);

    void onLotFull(Vehicle rejectedVehicle);

    void onClockTick(LocalDateTime currentTime);

    default void onIncidentReported(Incident incident) {
    }

    default void onSpotStateChanged(ParkingSpot spot) {
    }

    default void onGateEvent(String lane, String action, String licensePlate, boolean allowed, String detail) {
    }

    default void onRampSensorTriggered(int floor, boolean entering, int floorOccupied, int floorTotal) {
    }

    default void onReservationUpdated(Reservation reservation) {
    }

    default void onHardwareConfigChanged(HardwareConfiguration config) {
    }
}
