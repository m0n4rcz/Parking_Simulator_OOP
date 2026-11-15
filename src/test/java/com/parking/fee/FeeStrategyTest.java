package com.parking.fee;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FeeStrategyTest {

    private static final long RATE = 20_000L;
    private final HourlyFee hourly = new HourlyFee(RATE);

    @ParameterizedTest(name = "{0}s parked -> {1}")
    @CsvSource({
            "0,       0",       // no time at all
            "600,     0",       // 10 min: under free window
            "899,     0",       // 14m59s
            "900,     0",       // exactly 15 min: still free
            "901,     20000",   // 15m01s: first started hour
            "960,     20000",   // 16 min
            "3600,    20000",   // 1h -> billable 45m -> 1 hour
            "4500,    20000",   // 1h15m -> billable exactly 60m -> 1 hour
            "4501,    40000",   // 1h15m01s -> billable 60m01s -> 2 hours (ceiling)
            "7200,    40000",   // 2h -> billable 1h45m -> 2 hours
            "19800,   120000",  // 5h30 -> billable 5h15m -> 6 hours
            "86400,   480000"   // 24h -> billable 23h45m -> 24 hours
    })
    void hourlyFeeFollowsFreeWindowAndCeilingRounding(long seconds, long expected) {
        assertEquals(expected, hourly.calculateFee(Duration.ofSeconds(seconds)));
    }

    @Test
    void hourlyFeeRoundsUpSubSecondRemainder() {
        Duration justOver = Duration.ofMinutes(15).plusNanos(1);
        assertEquals(RATE, hourly.calculateFee(justOver));
    }

    @Test
    void hourlyFeeWithCustomFreeWindow() {
        HourlyFee noGrace = new HourlyFee(RATE, Duration.ZERO);
        assertEquals(0L, noGrace.calculateFee(Duration.ZERO));
        assertEquals(RATE, noGrace.calculateFee(Duration.ofSeconds(1)));
        assertEquals(RATE, noGrace.calculateFee(Duration.ofHours(1)));
        assertEquals(2 * RATE, noGrace.calculateFee(Duration.ofHours(1).plusSeconds(1)));
    }

    @Test
    void hourlyFeeRejectsNegativeOrNullDuration() {
        assertThrows(IllegalArgumentException.class, () -> hourly.calculateFee(Duration.ofSeconds(-1)));
        assertThrows(IllegalArgumentException.class, () -> hourly.calculateFee(null));
    }

    @Test
    void hourlyFeeRejectsInvalidConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> new HourlyFee(-1));
        assertThrows(IllegalArgumentException.class, () -> new HourlyFee(RATE, null));
        assertThrows(IllegalArgumentException.class, () -> new HourlyFee(RATE, Duration.ofMinutes(-1)));
    }

    @Test
    void hourlyFeeReportsOverflowInsteadOfWrappingAround() {
        HourlyFee huge = new HourlyFee(Long.MAX_VALUE, Duration.ZERO);
        assertThrows(ArithmeticException.class, () -> huge.calculateFee(Duration.ofHours(2)));
    }

    @ParameterizedTest(name = "{0}s parked -> flat {1}")
    @CsvSource({"0, 50000", "60, 50000", "36000, 50000"})
    void flatFeeIgnoresDuration(long seconds, long expected) {
        assertEquals(expected, new FlatFee(50_000L).calculateFee(Duration.ofSeconds(seconds)));
    }

    @Test
    void flatFeeUsesConfiguredAmount() {
        assertEquals(0L, new FlatFee(0L).calculateFee(Duration.ofHours(3)));
        assertEquals(12_345L, new FlatFee(12_345L).calculateFee(Duration.ofHours(3)));
    }

    @Test
    void flatFeeRejectsInvalidInput() {
        assertThrows(IllegalArgumentException.class, () -> new FlatFee(-1));
        assertThrows(IllegalArgumentException.class, () -> new FlatFee(1).calculateFee(Duration.ofSeconds(-1)));
        assertThrows(IllegalArgumentException.class, () -> new FlatFee(1).calculateFee(null));
    }
}
