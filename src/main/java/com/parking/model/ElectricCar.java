package com.parking.model;

/**
 * Ô tô điện (Electric Car) - kế thừa Car và cài đặt Chargeable.
 * Ưu tiên xếp vào ô EV_CHARGING để sạc pin và tính phí sạc/Idle Fee.
 */
public class ElectricCar extends Car implements Chargeable {
    public static final double DEFAULT_BATTERY_KWH = 60.0;
    public static final double DEFAULT_POWER_KW = 22.0;

    public ElectricCar(String licensePlate) {
        super(licensePlate);
    }

    @Override
    public String getVehicleType() {
        return "ELECTRIC_CAR";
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
