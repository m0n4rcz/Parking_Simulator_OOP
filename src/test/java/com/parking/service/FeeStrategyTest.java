package com.parking.service;

import static org.junit.jupiter.api.Assertions.*;

import com.parking.model.SpotSize;
import java.time.Duration;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FeeStrategyTest {

    private static final LocalDateTime BASE_TIME = LocalDateTime.of(2026, 11, 25, 8, 0, 0);
    private final FeeStrategy hourly = new HourlyFee();
    private final FeeStrategy flat = new FlatFee();

    @ParameterizedTest(name = "Car parked {0}s -> {1} VND")
    @CsvSource({
            "0,       0",       // 0s: free
            "600,     0",       // 10m: under 15m free window
            "899,     0",       // 14m59s: under 15m free window
            "900,     0",       // 15m00s: exactly free window
            "901,     20000",   // 15m01s: 1st started hour
            "960,     20000",   // 16m: 1 hour
            "3600,    20000",   // 1h -> billable 45m -> 1 hour
            "4500,    20000",   // 1h15m -> billable 60m -> 1 hour
            "4501,    40000",   // 1h15m01s -> billable 60m01s -> 2 hours
            "7200,    40000",   // 2h -> billable 1h45m -> 2 hours
            "19800,   120000",  // 5h30 -> billable 5h15m -> 6 hours
            "86400,   480000"   // 24h -> billable 23h45m -> 24 hours
    })
    void hourlyFeeFollowsFreeWindowAndCeilingRoundingForCar(long seconds, long expected) {
        LocalDateTime exit = BASE_TIME.plusSeconds(seconds);
        assertEquals(expected, hourly.calculateFee(BASE_TIME, exit, SpotSize.MEDIUM));
    }

    @Test
    void hourlyFeeAppliesDifferentRatesByVehicleSize() {
        LocalDateTime exitAfter2Hours = BASE_TIME.plusHours(2); // billable 1h45m -> 2 hours
        assertEquals(10_000L, hourly.calculateFee(BASE_TIME, exitAfter2Hours, SpotSize.SMALL));
        assertEquals(40_000L, hourly.calculateFee(BASE_TIME, exitAfter2Hours, SpotSize.MEDIUM));
        assertEquals(80_000L, hourly.calculateFee(BASE_TIME, exitAfter2Hours, SpotSize.LARGE));
    }

    @Test
    void hourlyFeeRoundsUpSubSecondRemainder() {
        LocalDateTime justOverFree = BASE_TIME.plusMinutes(15).plusNanos(1);
        assertEquals(HourlyFee.DEFAULT_MEDIUM_RATE, hourly.calculateFee(BASE_TIME, justOverFree, SpotSize.MEDIUM));
    }

    @Test
    void hourlyFeeWithCustomFreeWindow() {
        HourlyFee noGrace = new HourlyFee(5_000L, 20_000L, 40_000L, Duration.ZERO);
        assertEquals(0L, noGrace.calculateFee(BASE_TIME, BASE_TIME, SpotSize.MEDIUM));
        assertEquals(20_000L, noGrace.calculateFee(BASE_TIME, BASE_TIME.plusSeconds(1), SpotSize.MEDIUM));
        assertEquals(20_000L, noGrace.calculateFee(BASE_TIME, BASE_TIME.plusHours(1), SpotSize.MEDIUM));
        assertEquals(40_000L, noGrace.calculateFee(BASE_TIME, BASE_TIME.plusHours(1).plusSeconds(1), SpotSize.MEDIUM));
    }

    @Test
    void hourlyFeeRejectsInvalidInputsAndConfiguration() {
        assertThrows(IllegalArgumentException.class,
                () -> hourly.calculateFee(BASE_TIME, BASE_TIME.minusSeconds(1), SpotSize.MEDIUM));
        assertThrows(IllegalArgumentException.class,
                () -> hourly.calculateFee(null, BASE_TIME, SpotSize.MEDIUM));
        assertThrows(IllegalArgumentException.class,
                () -> hourly.calculateFee(BASE_TIME, null, SpotSize.MEDIUM));
        assertThrows(IllegalArgumentException.class,
                () -> hourly.calculateFee(BASE_TIME, BASE_TIME.plusHours(1), null));

        assertThrows(IllegalArgumentException.class,
                () -> new HourlyFee(-1, 20_000L, 40_000L, Duration.ofMinutes(15)));
        assertThrows(IllegalArgumentException.class,
                () -> new HourlyFee(5_000L, 20_000L, 40_000L, null));
        assertThrows(IllegalArgumentException.class,
                () -> new HourlyFee(5_000L, 20_000L, 40_000L, Duration.ofMinutes(-1)));
    }

    @Test
    void hourlyFeeReportsOverflowInsteadOfWrappingAround() {
        HourlyFee huge = new HourlyFee(Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, Duration.ZERO);
        assertThrows(ArithmeticException.class,
                () -> huge.calculateFee(BASE_TIME, BASE_TIME.plusHours(2), SpotSize.MEDIUM));
    }

    @ParameterizedTest(name = "{0}s parked -> flat fee by size")
    @CsvSource({"0", "60", "36000"})
    void flatFeeIgnoresDurationAndUsesVehicleSize(long seconds) {
        LocalDateTime exit = BASE_TIME.plusSeconds(seconds);
        assertEquals(5_000L, flat.calculateFee(BASE_TIME, exit, SpotSize.SMALL));
        assertEquals(30_000L, flat.calculateFee(BASE_TIME, exit, SpotSize.MEDIUM));
        assertEquals(60_000L, flat.calculateFee(BASE_TIME, exit, SpotSize.LARGE));
    }

    @Test
    void flatFeeWithCustomAmounts() {
        FlatFee custom = new FlatFee(0L, 12_345L, 50_000L);
        LocalDateTime exit = BASE_TIME.plusHours(3);
        assertEquals(0L, custom.calculateFee(BASE_TIME, exit, SpotSize.SMALL));
        assertEquals(12_345L, custom.calculateFee(BASE_TIME, exit, SpotSize.MEDIUM));
        assertEquals(50_000L, custom.calculateFee(BASE_TIME, exit, SpotSize.LARGE));
    }

    @Test
    void flatFeeRejectsInvalidInputsAndConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> new FlatFee(-1, 30_000L, 60_000L));
        assertThrows(IllegalArgumentException.class,
                () -> flat.calculateFee(BASE_TIME, BASE_TIME.minusSeconds(1), SpotSize.SMALL));
        assertThrows(IllegalArgumentException.class,
                () -> flat.calculateFee(null, BASE_TIME, SpotSize.SMALL));
        assertThrows(IllegalArgumentException.class,
                () -> flat.calculateFee(BASE_TIME, BASE_TIME.plusMinutes(5), null));
    }
}
