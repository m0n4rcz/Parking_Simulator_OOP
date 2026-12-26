package com.parking.service;

import com.parking.model.SpotSize;

import java.time.LocalDateTime;
import java.util.function.DoubleSupplier;

/**
 * Decorator Pattern (GoF): Bọc quanh bất kỳ {@link FeeStrategy} nào để áp dụng
 * hệ số định giá linh hoạt theo tỷ lệ lấp đầy thực tế của bãi đỗ xe.
 */
public class DynamicOccupancyFeeDecorator implements FeeStrategy {

    private final FeeStrategy delegate;
    private final DoubleSupplier occupancyRateSupplier;

    public DynamicOccupancyFeeDecorator(FeeStrategy delegate, DoubleSupplier occupancyRateSupplier) {
        if (delegate == null) throw new IllegalArgumentException("delegate không được null");
        if (occupancyRateSupplier == null) throw new IllegalArgumentException("occupancyRateSupplier không được null");
        this.delegate = delegate;
        this.occupancyRateSupplier = occupancyRateSupplier;
    }

    public FeeStrategy getDelegate() {
        return delegate;
    }

    public double currentMultiplier() {
        double rate = occupancyRateSupplier.getAsDouble();
        if (rate > 0.85) return 1.5;
        if (rate >= 0.70) return 1.2;
        return 1.0;
    }

    @Override
    public long calculateFee(LocalDateTime entryTime, LocalDateTime exitTime, SpotSize vehicleSize) {
        return calculateFeeWithMultiplier(entryTime, exitTime, vehicleSize, currentMultiplier());
    }

    public long calculateFeeWithMultiplier(LocalDateTime entryTime, LocalDateTime exitTime, SpotSize vehicleSize, double lockedMultiplier) {
        long baseFee = delegate.calculateFee(entryTime, exitTime, vehicleSize);
        double mult = lockedMultiplier >= 0.5 ? lockedMultiplier : 1.0;
        if (mult == 1.0 || baseFee <= 0L) {
            return baseFee;
        }
        return Math.round((baseFee * mult) / 1_000.0) * 1_000L;
    }

    public String getStrategyName(double lockedMultiplier) {
        double mult = lockedMultiplier >= 0.5 ? lockedMultiplier : 1.0;
        if (mult > 1.0) {
            return delegate.getStrategyName() + String.format(" (Giá linh hoạt ×%.1f)", mult);
        }
        return delegate.getStrategyName() + " (Giá linh hoạt ×1.0)";
    }

    @Override
    public String getStrategyName() {
        return getStrategyName(currentMultiplier());
    }
}
