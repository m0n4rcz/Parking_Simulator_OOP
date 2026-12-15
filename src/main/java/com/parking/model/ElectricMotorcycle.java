package com.parking.model;

/**
 * Xe máy điện (Electric Motorcycle) - kế thừa Motorcycle và cài đặt Chargeable.
 */
public class ElectricMotorcycle extends Motorcycle implements Chargeable {
    public static final double DEFAULT_BATTERY_KWH = 3.5;
    public static final double DEFAULT_POWER_KW = 1.5;

    public ElectricMotorcycle(String licensePlate) {
        super(licensePlate);
    }

    @Override
    public String getVehicleType() {
        return "ELECTRIC_MOTORCYCLE";
    }

    @Override
    public double getBatteryCapacityKwh() {
        return DEFAULT_BATTERY_KWH;
    }

    @Override
    public double getMaxChargingPowerKw() {
        return DEFAULT_POWER_KW;
    }
}
