package com.parking.service;

import com.parking.model.ParkingSession;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

public class ProgressiveTieredFee implements FeeStrategy {
    private static final ZoneId ZONE = ZoneId.systemDefault();

    private final long freeMinutes;
    private final long baseTwoHourRate;
    private final long thirdHourPlusRatePerHour;
    private final long dailyCap;
    private final long overnightSurchargePerHour;

    public ProgressiveTieredFee(
            long freeMinutes,
            long baseTwoHourRate,
            long thirdHourPlusRatePerHour,
            long dailyCap,
            long overnightSurchargePerHour) {
        this.freeMinutes = freeMinutes;
        this.baseTwoHourRate = baseTwoHourRate;
        this.thirdHourPlusRatePerHour = thirdHourPlusRatePerHour;
        this.dailyCap = dailyCap;
        this.overnightSurchargePerHour = overnightSurchargePerHour;
    }

    public static ProgressiveTieredFee mallDefault() {
        return new ProgressiveTieredFee(15, 30_000L, 20_000L, 120_000L, 15_000L);
    }

    @Override
    public long calculateFee(ParkingSession session, Instant exitTime) {
        Instant entry = session.getEntryTime(); // chỉnh nếu getter tên khác
        if (entry == null || exitTime == null || !exitTime.isAfter(entry)) {
            return 0L;
        }

        long totalMinutes = Duration.between(entry, exitTime).toMinutes();
        if (totalMinutes <= freeMinutes) {
            return 0L;
        }

        long total = 0L;
        Instant cursor = entry;

        // Tách theo từng chu kỳ 24h để áp Daily Cap
        while (cursor.isBefore(exitTime)) {
            Instant cycleEnd = cursor.plus(Duration.ofHours(24));
            if (cycleEnd.isAfter(exitTime)) {
                cycleEnd = exitTime;
            }
            long cycleMinutes = Duration.between(cursor, cycleEnd).toMinutes();
            long cycleFee = computeTieredMinutes(cycleMinutes);
            if (dailyCap > 0 && cycleFee > dailyCap) {
                cycleFee = dailyCap;
            }
            total += cycleFee;
            cursor = cycleEnd;
        }

        // Phụ thu qua đêm (22:00 - 06:00) tính giao cắt theo từng phút
        long overnightMinutes = countOvernightMinutes(entry, exitTime);
        if (overnightMinutes > 0 && overnightSurchargePerHour > 0) {
            long overnightHours = (overnightMinutes + 59) / 60;
            total += overnightHours * overnightSurchargePerHour;
        }

        return total;
    }

    private long computeTieredMinutes(long minutes) {
        if (minutes <= freeMinutes) {
            return 0L;
        }
        long billableMinutes = minutes - freeMinutes;
        long twoHoursMinutes = 120L;

        if (billableMinutes <= twoHoursMinutes) {
            return baseTwoHourRate;
        }
        long extraMinutes = billableMinutes - twoHoursMinutes;
        long extraHours = (extraMinutes + 59) / 60;
        return baseTwoHourRate + extraHours * thirdHourPlusRatePerHour;
    }

    private long countOvernightMinutes(Instant start, Instant end) {
        long minutes = 0L;
        Instant cursor = start.atZone(ZONE).toLocalDate().atStartOfDay(ZONE).toInstant();
        if (cursor.isAfter(start)) {
            cursor = start;
        }

        Instant t = start;
        while (t.isBefore(end)) {
            Instant nextMinute = t.plusSeconds(60);
            if (nextMinute.isAfter(end)) {
                nextMinute = end;
            }
            LocalTime lt = t.atZone(ZONE).toLocalTime();
            boolean isNight = !lt.isBefore(LocalTime.of(22, 0)) || lt.isBefore(LocalTime.of(6, 0));
            if (isNight) {
                minutes += Duration.between(t, nextMinute).toMinutes();
            }
            t = nextMinute;
        }
        // Nếu khoảng thời gian < 1 phút nhưng nằm trong khung đêm thì vẫn tính giao cắt chính xác
        if (minutes == 0 && Duration.between(start, end).toSeconds() > 0) {
            LocalDate d = start.atZone(ZONE).toLocalDate();
            LocalTime lt = start.atZone(ZONE).toLocalTime();
            if (!lt.isBefore(LocalTime.of(22, 0)) || lt.isBefore(LocalTime.of(6, 0))) {
                return 1L;
            }
        }
        return minutes;
    }
}