package com.parking.model;

/**
 * Lớp biểu diễn phương tiện Xe máy.
 * Kế thừa từ {@link Vehicle} và ghi đè {@code requiredSize()} trả về {@link SpotSize#SMALL}.
 */
public class Motorcycle extends Vehicle {

    public Motorcycle(String licensePlate) {
        super(licensePlate);
    }

    @Override
    public SpotSize requiredSize() {
        return SpotSize.SMALL;
    }

    @Override
    public String getVehicleType() {
        return "MOTORCYCLE";
    }
}
