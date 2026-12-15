package com.parking.model;

import java.util.Objects;

/**
 * Lớp trừu tượng đại diện cho một phương tiện giao thông.
 * Minh họa tính Trừu tượng (Abstraction), Đóng gói (Encapsulation) và Đa hình (Polymorphism).
 */
public abstract class Vehicle {
    private final String licensePlate;

    public Vehicle(String licensePlate) {
        if (licensePlate == null || licensePlate.trim().isEmpty()) {
            throw new IllegalArgumentException("Biển số xe không được để trống!");
        }
        String normalized = normalizeDisplayPlate(licensePlate);
        if (canonicalPlate(normalized).length() < 4) {
            throw new IllegalArgumentException("Biển số xe không hợp lệ (quá ngắn): " + licensePlate);
        }
        this.licensePlate = normalized;
    }

    /**
     * Chuẩn hóa biển số hiển thị (in hoa, bỏ khoảng trắng thừa).
     */
    public static String normalizeDisplayPlate(String rawPlate) {
        if (rawPlate == null) {
            return "";
        }
        return rawPlate.trim().toUpperCase().replaceAll("\\s+", "-");
    }

    /**
     * Khóa biển số chuẩn dùng để so khớp chống trùng lặp (bỏ dấu gạch ngang, dấu chấm, khoảng trắng).
     * Ví dụ: "30A-123.45" và "30A 12345" đều cho ra "30A12345".
     */
    public static String canonicalPlate(String rawPlate) {
        if (rawPlate == null) {
            return "";
        }
        return rawPlate.trim().toUpperCase().replaceAll("[^A-Z0-9]", "");
    }

    public String getLicensePlate() {
        return licensePlate;
    }

    public String getCanonicalPlate() {
        return canonicalPlate(licensePlate);
    }

    public abstract SpotSize requiredSize();

    public abstract String getVehicleType();

    /**
     * Cho biết phương tiện có phải xe điện (EV) hay không.
     */
    public boolean isElectric() {
        return this instanceof Chargeable;
    }

    /**
     * Đơn vị không gian chiếm dụng (1 ô MEDIUM = 3 đơn vị, đủ chứa 1 ô tô hoặc 3 xe máy).
     */
    public int getCapacityUnits() {
        return switch (requiredSize()) {
            case SMALL -> 1;
            case MEDIUM -> 3;
            case LARGE -> 5;
        };
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Vehicle vehicle = (Vehicle) o;
        return Objects.equals(getCanonicalPlate(), vehicle.getCanonicalPlate());
    }

    @Override
    public int hashCode() {
        return Objects.hash(getCanonicalPlate());
    }

    @Override
    public String toString() {
        return String.format("[%s] Biển số: %s (Cần ô: %s%s)",
                getVehicleType(), licensePlate, requiredSize(), isElectric() ? ", EV" : "");
    }
}
