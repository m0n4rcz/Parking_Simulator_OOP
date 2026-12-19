package com.parking.service;

import com.parking.model.SpotSize;
import java.time.Duration;
import java.time.LocalDateTime;

/**
 * Chiến lược tính phí lũy tiến chuẩn TTTM / Sân bay (Strategy Pattern):
 * - Miễn phí 15 phút đầu
 * - 2 giờ đầu giá cơ bản, từ giờ thứ 3 giá lũy tiến mềm hơn
 * - Có Trần phí ngày (Daily Cap) cho mỗi chu kỳ 24h (tránh tính phí 24h quá cao vô lý)
 * - Có Phụ thu qua đêm nếu xe gửi xuyên khung 22:00 - 06:00
 */
public class ProgressiveTieredFee implements FeeStrategy {
    public static final Duration DEFAULT_FREE = Duration.ofMinutes(15);

    private final long smallBlock1 = 5_000L;
    private final long smallExtraHour = 3_000L;
    private final long smallDailyCap = 30_000L;
    private final long smallNightSurcharge = 10_000L;

    private final long mediumBlock1 = 20_000L;
    private final long mediumExtraHour = 15_000L;
    private final long mediumDailyCap = 150_000L;
    private final long mediumNightSurcharge = 30_000L;

    private final long largeBlock1 = 40_000L;
    private final long largeExtraHour = 30_000L;
    private final long largeDailyCap = 280_000L;
    private final long largeNightSurcharge = 50_000L;

    @Override
    public long calculateFee(LocalDateTime entryTime, LocalDateTime exitTime, SpotSize vehicleSize) {
        if (entryTime == null || exitTime == null || vehicleSize == null) {
            throw new IllegalArgumentException("Tham số tính phí không được null!");
        }
        if (exitTime.isBefore(entryTime)) {
            throw new IllegalArgumentException("Thời gian ra không thể trước thời gian vào!");
        }

        Duration parked = Duration.between(entryTime, exitTime);
        if (parked.compareTo(DEFAULT_FREE) <= 0) {
            return 0L;
        }

        Duration billable = parked.minus(DEFAULT_FREE);
        long totalSeconds = billable.getSeconds() + (billable.getNano() > 0 ? 1 : 0);
        long totalHours = (totalSeconds + 3599) / 3600;

        long block1;
        long extraHour;
        long dailyCap;
        long nightSurcharge;
        switch (vehicleSize) {
            case SMALL -> {
                block1 = smallBlock1;
                extraHour = smallExtraHour;
                dailyCap = smallDailyCap;
                nightSurcharge = smallNightSurcharge;
            }
            case LARGE -> {
                block1 = largeBlock1;
                extraHour = largeExtraHour;
                dailyCap = largeDailyCap;
                nightSurcharge = largeNightSurcharge;
            }
            case MEDIUM -> {
                block1 = mediumBlock1;
                extraHour = mediumExtraHour;
                dailyCap = mediumDailyCap;
                nightSurcharge = mediumNightSurcharge;
            }
            default -> throw new IllegalArgumentException("SpotSize không hợp lệ");
        }

        long fullDays = totalHours / 24;
        long remHours = totalHours % 24;

        long remFee = 0L;
        if (remHours > 0) {
            long rawRem = (remHours <= 2) ? block1 : Math.addExact(block1, Math.multiplyExact(remHours - 2, extraHour));
            remFee = Math.min(rawRem, dailyCap);
        }

        long baseTotal = Math.addExact(Math.multiplyExact(fullDays, dailyCap), remFee);
        long nights = countOvernightStays(entryTime, exitTime);
        return Math.addExact(baseTotal, Math.multiplyExact(nights, nightSurcharge));
    }

    /**
     * Đếm chính xác từng đêm riêng biệt xe ở xuyên qua khung 22:00 - 06:00 theo độ phức tạp O(1).
     * Mỗi đêm lịch có thời gian giao cắt >= 60 phút được tính là 1 phụ thu qua đêm (không bị treo CPU với khoảng ngày lớn).
     */
    public long countOvernightStays(LocalDateTime entry, LocalDateTime exit) {
        if (entry == null || exit == null || !exit.isAfter(entry)) {
            return 0L;
        }
        java.time.LocalDate startDay = entry.toLocalDate().minusDays(1);
        java.time.LocalDate endDay = exit.toLocalDate();
        long spanDays = java.time.temporal.ChronoUnit.DAYS.between(startDay, endDay) + 1;

        if (spanDays <= 4) {
            long distinctNights = 0L;
            for (java.time.LocalDate day = startDay; !day.isAfter(endDay); day = day.plusDays(1)) {
                if (hasQualifyingNightOverlap(entry, exit, day)) {
                    distinctNights++;
                }
            }
            return distinctNights;
        }

        // Chỉ kiểm tra 4 ngày biên; toàn bộ (spanDays - 4) đêm ở giữa chắc chắn giao cắt đủ 480 phút!
        long distinctNights = spanDays - 4;
        java.time.LocalDate[] boundaries = {
                startDay,
                startDay.plusDays(1),
                endDay.minusDays(1),
                endDay
        };
        for (java.time.LocalDate day : boundaries) {
            if (hasQualifyingNightOverlap(entry, exit, day)) {
                distinctNights++;
            }
        }
        return distinctNights;
    }

    private static boolean hasQualifyingNightOverlap(LocalDateTime entry, LocalDateTime exit, java.time.LocalDate day) {
        LocalDateTime nightStart = day.atTime(22, 0);
        LocalDateTime nightEnd = day.plusDays(1).atTime(6, 0);
        LocalDateTime overlapStart = entry.isAfter(nightStart) ? entry : nightStart;
        LocalDateTime overlapEnd = exit.isBefore(nightEnd) ? exit : nightEnd;
        return overlapEnd.isAfter(overlapStart)
                && Duration.between(overlapStart, overlapEnd).toMinutes() >= 60;
    }

    @Override
    public String getStrategyName() {
        return "Lũy tiến TTTM (Trần ngày + Phụ thu đêm)";
    }
}
