package com.parking.service;

import com.parking.model.SpotSize;
import java.time.Duration;
import java.time.LocalDateTime;

/**
 * Chiến lược tính phí gửi xe theo giờ (Hourly Fee - Strategy Pattern).
 * Mặc định miễn phí 15 phút đầu, sau đó làm tròn lên theo từng block giờ:
 * - Xe máy (SMALL): 5,000 VND/giờ
 * - Ô tô (MEDIUM): 20,000 VND/giờ
 * - Xe tải (LARGE): 40,000 VND/giờ
 */
public class HourlyFee implements FeeStrategy {
    public static final Duration DEFAULT_FREE_DURATION = Duration.ofMinutes(15);
    public static final long DEFAULT_SMALL_RATE = 5_000L;
    public static final long DEFAULT_MEDIUM_RATE = 20_000L;
    public static final long DEFAULT_LARGE_RATE = 40_000L;

    private final long smallRatePerHour;
    private final long mediumRatePerHour;
    private final long largeRatePerHour;
    private final Duration freeDuration;

    public HourlyFee() {
        this(DEFAULT_SMALL_RATE, DEFAULT_MEDIUM_RATE, DEFAULT_LARGE_RATE, DEFAULT_FREE_DURATION);
    }

    public HourlyFee(long smallRatePerHour, long mediumRatePerHour, long largeRatePerHour, Duration freeDuration) {
        if (smallRatePerHour < 0 || mediumRatePerHour < 0 || largeRatePerHour < 0) {
            throw new IllegalArgumentException("Đơn giá theo giờ không được âm!");
        }
        if (freeDuration == null || freeDuration.isNegative()) {
            throw new IllegalArgumentException("Thời gian miễn phí không được null hoặc âm!");
        }
        this.smallRatePerHour = smallRatePerHour;
        this.mediumRatePerHour = mediumRatePerHour;
        this.largeRatePerHour = largeRatePerHour;
        this.freeDuration = freeDuration;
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

        Duration parkedDuration = Duration.between(entryTime, exitTime);
        if (parkedDuration.compareTo(freeDuration) <= 0) {
            return 0L;
        }

        Duration billable = parkedDuration.minus(freeDuration);
        long totalSeconds = billable.getSeconds() + (billable.getNano() > 0 ? 1 : 0);
        long billableHours = (totalSeconds + 3599) / 3600;

        long ratePerHour = getRateForSize(vehicleSize);
        return Math.multiplyExact(billableHours, ratePerHour);
    }

    private long getRateForSize(SpotSize vehicleSize) {
        return switch (vehicleSize) {
            case SMALL -> smallRatePerHour;
            case MEDIUM -> mediumRatePerHour;
            case LARGE -> largeRatePerHour;
        };
    }

    @Override
    public String getStrategyName() {
        if (freeDuration.isZero()) {
            return "Tính theo giờ (không miễn phí)";
        }
        long seconds = freeDuration.getSeconds();
        String freeLabel = (seconds % 60 == 0) ? (seconds / 60) + " phút" : seconds + " giây";
        return "Tính theo giờ (miễn phí " + freeLabel + " đầu)";
    }
}
