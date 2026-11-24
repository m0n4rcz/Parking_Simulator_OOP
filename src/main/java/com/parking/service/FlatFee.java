package com.parking.service;

import com.parking.model.SpotSize;
import java.time.LocalDateTime;

/**
 * Chiến lược tính phí đồng giá theo lượt (Flat Fee - Strategy Pattern).
 * Mức phí mặc định không phụ thuộc thời gian đỗ:
 * - Xe máy (SMALL): 5,000 VND/lượt
 * - Ô tô (MEDIUM): 30,000 VND/lượt
 * - Xe tải (LARGE): 60,000 VND/lượt
 */
public class FlatFee implements FeeStrategy {
    public static final long DEFAULT_SMALL_FEE = 5_000L;
    public static final long DEFAULT_MEDIUM_FEE = 30_000L;
    public static final long DEFAULT_LARGE_FEE = 60_000L;

    private final long smallFee;
    private final long mediumFee;
    private final long largeFee;

    public FlatFee() {
        this(DEFAULT_SMALL_FEE, DEFAULT_MEDIUM_FEE, DEFAULT_LARGE_FEE);
    }

    public FlatFee(long smallFee, long mediumFee, long largeFee) {
        if (smallFee < 0 || mediumFee < 0 || largeFee < 0) {
            throw new IllegalArgumentException("Mức phí đồng giá không được âm!");
        }
        this.smallFee = smallFee;
        this.mediumFee = mediumFee;
        this.largeFee = largeFee;
    }

    @Override
    public long calculateFee(LocalDateTime entryTime, LocalDateTime exitTime, SpotSize vehicleSize) {
        if (entryTime == null || exitTime == null) {
            throw new IllegalArgumentException("Thời gian vào và thời gian ra không được null!");
        }
        if (vehicleSize == null) {
            throw new IllegalArgumentException("Kích cỡ phương tiện không được null!");
        }
        if (exitTime.isBefore(entryTime)) {
            throw new IllegalArgumentException(
                    "Thời gian ra (" + exitTime + ") không thể trước thời gian vào (" + entryTime + ")!");
        }

        return switch (vehicleSize) {
            case SMALL -> smallFee;
            case MEDIUM -> mediumFee;
            case LARGE -> largeFee;
        };
    }

    @Override
    public String getStrategyName() {
        return "Đồng giá theo lượt";
    }
}
