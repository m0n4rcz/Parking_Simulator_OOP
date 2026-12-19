package com.parking.factory;

import com.parking.model.Car;
import com.parking.model.ElectricCar;
import com.parking.model.ElectricMotorcycle;
import com.parking.model.Motorcycle;
import com.parking.model.SpotSize;
import com.parking.model.Truck;
import com.parking.model.Vehicle;

import java.util.Random;

/**
 * Factory Pattern chịu trách nhiệm khởi tạo các đối tượng {@link Vehicle}
 * bao gồm cả xe xăng và xe điện (EV) kèm biển số chuẩn Việt Nam.
 */
public class VehicleFactory {
    private static final Random RANDOM = new Random();
    private static final String[] PROVINCE_CODES = {"29", "30", "31", "15", "43", "51", "59", "99"};
    private static final String LETTERS = "ABCDEFGHKLMNPSTUVXYZ";

    private VehicleFactory() {
    }

    public static Vehicle createVehicle(String vehicleType, String licensePlate) {
        if (vehicleType == null || vehicleType.isBlank()) {
            throw new IllegalArgumentException("Loại phương tiện không được để trống!");
        }
        return switch (vehicleType.trim().toUpperCase()) {
            case "MOTORCYCLE" -> new Motorcycle(licensePlate);
            case "ELECTRIC_MOTORCYCLE", "EV_MOTORCYCLE" -> new ElectricMotorcycle(licensePlate);
            case "CAR" -> new Car(licensePlate);
            case "ELECTRIC_CAR", "EV_CAR" -> new ElectricCar(licensePlate);
            case "TRUCK" -> new Truck(licensePlate);
            default -> throw new IllegalArgumentException("Loại phương tiện không hợp lệ: " + vehicleType);
        };
    }

    public static Vehicle createVehicle(SpotSize size, String licensePlate) {
        return createVehicle(size, licensePlate, false);
    }

    public static Vehicle createVehicle(SpotSize size, String licensePlate, boolean electric) {
        if (size == null) {
            throw new IllegalArgumentException("Kích thước phương tiện không được null!");
        }
        return switch (size) {
            case SMALL -> electric ? new ElectricMotorcycle(licensePlate) : new Motorcycle(licensePlate);
            case MEDIUM -> electric ? new ElectricCar(licensePlate) : new Car(licensePlate);
            case LARGE -> new Truck(licensePlate);
        };
    }

    /**
     * Sinh ngẫu nhiên một phương tiện theo cơ cấu giao thông đô thị VN hiện đại:
     * 35% Xe máy xăng, 13% Xe máy điện, 28% Ô tô xăng, 16% Ô tô điện, 8% Xe tải.
     */
    public static Vehicle randomVehicle() {
        return randomVehicle(RANDOM);
    }

    public static Vehicle randomVehicle(Random rng) {
        int roll = rng.nextInt(100);
        if (roll < 35) {
            return new Motorcycle(randomLicensePlate(SpotSize.SMALL, false, rng));
        } else if (roll < 48) {
            return new ElectricMotorcycle(randomLicensePlate(SpotSize.SMALL, true, rng));
        } else if (roll < 76) {
            return new Car(randomLicensePlate(SpotSize.MEDIUM, false, rng));
        } else if (roll < 92) {
            return new ElectricCar(randomLicensePlate(SpotSize.MEDIUM, true, rng));
        } else {
            return new Truck(randomLicensePlate(SpotSize.LARGE, false, rng));
        }
    }

    public static String randomLicensePlate(SpotSize size) {
        return randomLicensePlate(size, false, RANDOM);
    }

    public static String randomLicensePlate(SpotSize size, boolean electric) {
        return randomLicensePlate(size, electric, RANDOM);
    }

    public static String randomLicensePlate(SpotSize size, boolean electric, Random rng) {
        String province = PROVINCE_CODES[rng.nextInt(PROVINCE_CODES.length)];
        int firstPart = 100 + rng.nextInt(900);
        int secondPart = rng.nextInt(100);

        if (size == null) {
            size = SpotSize.MEDIUM;
        }

        switch (size) {
            case SMALL:
                if (electric) {
                    char[] evSeries = {'M', 'E', 'X'};
                    char evLetter = evSeries[rng.nextInt(evSeries.length)];
                    int digit = 1 + rng.nextInt(9);
                    return String.format("%s%c%d-%03d.%02d", province, evLetter, digit, firstPart, secondPart);
                }
                char motoLetter = LETTERS.charAt(rng.nextInt(LETTERS.length()));
                int motoDigit = 1 + rng.nextInt(9);
                return String.format("%s%c%d-%03d.%02d", province, motoLetter, motoDigit, firstPart, secondPart);
            case LARGE:
                char[] truckSeries = {'C', 'D', 'H', 'K', 'R'};
                char truckLetter = truckSeries[rng.nextInt(truckSeries.length)];
                return String.format("%s%c-%03d.%02d", province, truckLetter, firstPart, secondPart);
            case MEDIUM:
            default:
                char[] carSeries = electric ? new char[]{'E', 'K', 'G', 'H'} : new char[]{'A', 'F', 'G', 'K', 'L'};
                char carLetter = carSeries[rng.nextInt(carSeries.length)];
                return String.format("%s%c-%03d.%02d", province, carLetter, firstPart, secondPart);
        }
    }
}
