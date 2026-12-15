package com.parking.model;

/**
 * Giao diện định nghĩa phương tiện chạy điện có khả năng sạc pin tại ô EV_CHARGING.
 */
public interface Chargeable {
    double getBatteryCapacityKwh();

    double getMaxChargingPowerKw();
}
