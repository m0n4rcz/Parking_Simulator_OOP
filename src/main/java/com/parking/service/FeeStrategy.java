package com.parking.service;

import com.parking.model.SpotSize;
import java.time.LocalDateTime;

/**
 * Interface định nghĩa chiến lược tính phí gửi xe (Strategy Pattern - Slide 07).
 * Được bàn giao cho THÀNH VIÊN 2 hiện thực (HourlyFee, FlatFee).
 */
public interface FeeStrategy {
    /**
     * Tính toán số tiền cước gửi xe (VND).
     *
     * @param entryTime Thời điểm xe vào bãi
     * @param exitTime Thời điểm xe ra khỏi bãi
     * @param vehicleSize Kích cỡ/loại xe
     * @return Số tiền phí cước (VND >= 0)
     */
    long calculateFee(LocalDateTime entryTime, LocalDateTime exitTime, SpotSize vehicleSize);

    /**
     * Tên mô tả chiến lược (hiển thị trên UI).
     */
    String getStrategyName();

    abstract class AbstractFee implements FeeStrategy {
        @Override
        public final long calculateFee(LocalDateTime entryTime, LocalDateTime exitTime, SpotSize vehicleSize) {
            if (entryTime == null || exitTime == null) {
                throw new IllegalArgumentException("entryTime and exitTime must not be null");
            }
            if (exitTime.isBefore(entryTime)) {
                throw new IllegalArgumentException(
                        "exitTime " + exitTime + " is before entryTime " + entryTime);
            }
            return feeFor(Duration.between(entryTime, exitTime));
        }

        /** @param parkedDuration thời gian đỗ, luôn >= 0 */
        protected abstract long feeFor(Duration parkedDuration);
    }

    class HourlyFee extends AbstractFee {
        public static final Duration DEFAULT_FREE_DURATION = Duration.ofMinutes(15);

        private final long ratePerHour;
        private final Duration freeDuration;

        public HourlyFee(long ratePerHour) {
            this(ratePerHour, DEFAULT_FREE_DURATION);
        }

        public HourlyFee(long ratePerHour, Duration freeDuration) {
            if (ratePerHour < 0) {
                throw new IllegalArgumentException("ratePerHour must be >= 0");
            }
            if (freeDuration == null || freeDuration.isNegative()) {
                throw new IllegalArgumentException("freeDuration must not be null or negative");
            }
            this.ratePerHour = ratePerHour;
            this.freeDuration = freeDuration;
        }

        @Override
        protected long feeFor(Duration parkedDuration) {
            if (parkedDuration.compareTo(freeDuration) <= 0) {
                return 0L;
            }
            Duration billable = parkedDuration.minus(freeDuration);
            long seconds = billable.getSeconds() + (billable.getNano() > 0 ? 1 : 0);
            long hours = (seconds + 3599) / 3600;
            return Math.multiplyExact(hours, ratePerHour);
        }

        @Override
        public String getStrategyName() {
            if (freeDuration.isZero()) {
                return "Tính theo giờ (không miễn phí)";
            }
            long seconds = freeDuration.getSeconds();
            String free = (seconds % 60 == 0) ? (seconds / 60) + " phút" : seconds + " giây";
            return "Tính theo giờ (miễn phí " + free + " đầu)";
        }
    }

    /** Một mức phí cố định cho mọi lượt gửi, bất kể thời gian đỗ. */
    class FlatFee extends AbstractFee {
        private final long amount;

        public FlatFee(long amount) {
            if (amount < 0) {
                throw new IllegalArgumentException("amount must be >= 0");
            }
            this.amount = amount;
        }

        @Override
        protected long feeFor(Duration parkedDuration) {
            return amount;
        }

        @Override
        public String getStrategyName() {
            return "Đồng giá (" + amount + " VND)";
        }
    }
}
