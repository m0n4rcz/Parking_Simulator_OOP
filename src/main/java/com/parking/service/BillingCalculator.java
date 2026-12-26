package com.parking.service;

import com.parking.model.CustomerType;
import com.parking.model.ParkingSession;
import com.parking.model.PaymentMethod;
import com.parking.model.Receipt;
import com.parking.model.SpotSize;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * Pipeline tính cước mở rộng theo Decorator Pattern:
 * BaseFee -> MonthlyPassDecorator -> EvChargingAndIdleDecorator -> VoucherDecorator
 * -> ViolationAndLostTicketDecorator -> DepositDeductionDecorator -> Receipt Builder.
 */
public class BillingCalculator {
    public static final long EV_IDLE_GRACE_MINUTES = 15L;
    public static final long EV_IDLE_RATE_PER_MINUTE = 1_000L;
    public static final long PAY_ON_FOOT_GRACE_MINUTES = 15L;

    public interface FeeDecorator {
        void apply(BillingContext ctx, MutableBill bill);
    }

    public record BillingContext(
            ParkingSession session,
            SpotSize vehicleSize,
            LocalDateTime exitTime,
            FeeStrategy baseStrategy,
            boolean validMonthlySubscription,
            String voucherCode,
            boolean lostTicket,
            PaymentMethod paymentMethod
    ) {}

    public static class MutableBill {
        public long baseParkingFee;
        public long evChargingFee;
        public long evIdleFee;
        public long penaltyFee;
        public long discountFee;
        public long depositDeducted;
        public long payOnFootDeducted;
        public long billedToApartmentEv;
        public final Receipt.Builder receiptBuilder = new Receipt.Builder();

        /**
         * Tổng doanh thu thực của phiên gửi xe (bao gồm phần cọc/Pay-on-Foot đã thu trước, đã trừ voucher).
         */
        public long computeTotalSessionRevenue() {
            long total = baseParkingFee + evChargingFee + evIdleFee + penaltyFee - discountFee;
            return Math.max(0L, total);
        }

        /**
         * Số tiền còn phải thu thêm TẠI CỔNG RA sau khi cấn trừ cọc đặt chỗ và Pay-on-Foot đã thanh toán trước.
         */
        public long computePayable() {
            long due = computeTotalSessionRevenue() - depositDeducted - payOnFootDeducted;
            return Math.max(0L, due);
        }
    }

    public record BillingResult(
            long baseParkingFee,
            long evFee,
            long idleFee,
            long penaltyFee,
            long discountFee,
            long depositDeducted,
            long payOnFootDeducted,
            long totalPayable,
            long totalSessionRevenue,
            long apartmentEvBill,
            Receipt receipt
    ) {
        public BillingResult(
                long baseParkingFee,
                long evFee,
                long idleFee,
                long penaltyFee,
                long discountFee,
                long depositDeducted,
                long totalPayable,
                long apartmentEvBill,
                Receipt receipt) {
            this(baseParkingFee, evFee, idleFee, penaltyFee, discountFee, depositDeducted,
                    0L, totalPayable, totalPayable + depositDeducted, apartmentEvBill, receipt);
        }
    }

    /**
     * Decorator 1: Miễn phí lượt đỗ cho Cư dân / VIP có hợp đồng vé tháng còn hạn.
     */
    public static class MonthlyPassDecorator implements FeeDecorator {
        private final FeeDecorator next;

        public MonthlyPassDecorator(FeeDecorator next) {
            this.next = next;
        }

        @Override
        public void apply(BillingContext ctx, MutableBill bill) {
            if ((ctx.session().getCustomerType() == CustomerType.RESIDENT
                    || ctx.session().getCustomerType() == CustomerType.VIP)
                    && ctx.validMonthlySubscription()) {
                long waived = bill.baseParkingFee;
                if (waived > 0) {
                    bill.receiptBuilder.addItem("Miễn phí vé tháng", -waived);
                }
                bill.baseParkingFee = 0L;
            }
            if (next != null) next.apply(ctx, bill);
        }
    }

    /**
     * Decorator 2: Tính tiền điện sạc EV (theo khung giờ cao/thấp điểm) + Idle Fee chiếm trụ sau đầy pin 15p.
     */
    public static class EvChargingDecorator implements FeeDecorator {
        private final FeeDecorator next;

        public EvChargingDecorator(FeeDecorator next) {
            this.next = next;
        }

        @Override
        public void apply(BillingContext ctx, MutableBill bill) {
            ParkingSession s = ctx.session();
            boolean paidWithinGrace = isWithinPayOnFootGrace(s, ctx.exitTime());
            LocalDateTime effectiveEnd = paidWithinGrace ? s.getPaidAt() : ctx.exitTime();

            if (s.isEvCardSwiped() && s.getEvKwhDelivered() > 0.01) {
                LocalDateTime chargeEnd = (s.getEvFullSince() != null && !s.getEvFullSince().isAfter(effectiveEnd))
                        ? s.getEvFullSince()
                        : effectiveEnd;
                long pricePerKwh = computeWeightedEvTariff(s.getEntryTime(), chargeEnd);
                long kwhCost = Math.round(s.getEvKwhDelivered() * pricePerKwh);
                String kwhLabel = String.format("Sạc EV (%.1f kWh)", s.getEvKwhDelivered());

                if (ctx.validMonthlySubscription()
                        && (s.getCustomerType() == CustomerType.RESIDENT || s.getCustomerType() == CustomerType.VIP)) {
                    // Cư dân & VIP có căn hộ: ghi sổ điện EV vào hóa đơn cuối tháng của căn hộ
                    bill.billedToApartmentEv = kwhCost;
                    bill.receiptBuilder.addItem(kwhLabel + " [Ghi sổ]", 0L);
                } else {
                    bill.evChargingFee = kwhCost;
                    bill.receiptBuilder.addItem(kwhLabel, kwhCost);
                }
            }

            long idleMins = s.getEvIdleMinutes(effectiveEnd);
            if (idleMins > EV_IDLE_GRACE_MINUTES) {
                long billableIdle = idleMins - EV_IDLE_GRACE_MINUTES;
                long idleFee = billableIdle * EV_IDLE_RATE_PER_MINUTE;
                if (ctx.validMonthlySubscription()
                        && (s.getCustomerType() == CustomerType.RESIDENT || s.getCustomerType() == CustomerType.VIP)) {
                    // Cư dân & VIP có căn hộ: ghi sổ phạt quá giờ sạc vào hóa đơn cuối tháng, không thu tiền tại barie ra
                    bill.billedToApartmentEv += idleFee;
                    bill.receiptBuilder.addItem("Phạt quá giờ sạc (" + billableIdle + "p) [Ghi sổ]", 0L);
                } else {
                    bill.evIdleFee = idleFee;
                    bill.receiptBuilder.addItem("Phạt Idle trụ EV (" + billableIdle + "p)", idleFee);
                }
            }
            if (next != null) next.apply(ctx, bill);
        }

        /**
         * Tính đơn giá điện EV bình quân gia quyền theo từng phút sạc thực tế (chống lợi dụng giờ ra để né giá cao điểm).
         */
        private static long computeWeightedEvTariff(LocalDateTime start, LocalDateTime end) {
            if (start == null || end == null || !end.isAfter(start)) {
                int h = (end != null ? end : LocalDateTime.now()).getHour();
                return rateForHour(h);
            }
            long totalMinutes = Duration.between(start, end).toMinutes();
            if (totalMinutes <= 0) {
                return rateForHour(start.getHour());
            }
            // Lấy mẫu theo bước 15 phút (tối đa 96 bước/ngày) để tính bình quân gia quyền chính xác & nhanh
            long step = Math.max(1L, Math.min(15L, totalMinutes));
            double weightedSum = 0.0;
            long counted = 0L;
            LocalDateTime cursor = start;
            while (cursor.isBefore(end)) {
                LocalDateTime next = cursor.plusMinutes(step);
                if (next.isAfter(end)) next = end;
                long chunk = Math.max(1L, Duration.between(cursor, next).toMinutes());
                weightedSum += chunk * (double) rateForHour(cursor.getHour());
                counted += chunk;
                cursor = next;
            }
            return counted > 0 ? Math.round(weightedSum / counted) : rateForHour(start.getHour());
        }

        private static long rateForHour(int hour) {
            if (hour >= 17 && hour <= 20) return 5_500L;
            if (hour >= 22 || hour < 6) return 3_200L;
            return 4_500L;
        }
    }

    /**
     * Decorator 3: Áp mã giảm giá / Voucher TTTM (MALL2H, CINEMA50, QR15).
     */
    public static class VoucherDiscountDecorator implements FeeDecorator {
        private final FeeDecorator next;

        public VoucherDiscountDecorator(FeeDecorator next) {
            this.next = next;
        }

        @Override
        public void apply(BillingContext ctx, MutableBill bill) {
            String code = ctx.voucherCode() != null ? ctx.voucherCode().trim().toUpperCase() : "";
            if (!code.isEmpty() && bill.baseParkingFee > 0) {
                long discount = switch (code) {
                    case "MALL2H" -> Math.min(bill.baseParkingFee, ctx.vehicleSize() == SpotSize.SMALL ? 10_000L : 40_000L);
                    case "CINEMA50" -> Math.round(bill.baseParkingFee * 0.5);
                    case "QR15" -> Math.min(bill.baseParkingFee, 5_000L);
                    default -> 0L;
                };
                if (discount > 0) {
                    bill.discountFee += discount;
                    bill.receiptBuilder.addItem("Voucher " + code, -discount);
                }
            }
            if (next != null) next.apply(ctx, bill);
        }
    }

    /**
     * Decorator 4: Phụ thu vi phạm đỗ sai (cướp ô EV/VIP/Đặt trước), mất vé, hoặc quá giờ ân hạn Pay-on-Foot.
     */
    public static class PenaltyDecorator implements FeeDecorator {
        private final FeeDecorator next;

        public PenaltyDecorator(FeeDecorator next) {
            this.next = next;
        }

        @Override
        public void apply(BillingContext ctx, MutableBill bill) {
            ParkingSession s = ctx.session();
            if (s.getViolationType() != null && !s.getViolationType().isBlank()
                    && !"WRONG_SPOT".equalsIgnoreCase(s.getViolationType())) {
                long fine = switch (s.getViolationType()) {
                    case "EV_SPOT_VIOLATION" -> 100_000L;
                    case "RESERVED_VIOLATION" -> 150_000L;
                    case "DOUBLE_PARKED" -> 100_000L;
                    default -> 50_000L;
                };
                bill.penaltyFee += fine;
                bill.receiptBuilder.addItem("Phụ thu " + s.getViolationType(), fine);
            }

            if (ctx.lostTicket() || s.isLostTicket()) {
                long lostFine = (ctx.vehicleSize() == SpotSize.SMALL) ? 30_000L : 100_000L;
                bill.penaltyFee += lostFine;
                bill.receiptBuilder.addItem("Phạt mất thẻ/vé", lostFine);
            }

            // Quá giờ ân hạn Pay-on-Foot (>15 phút sau khi thanh toán tại ki-ốt mà chưa ra cổng)
            if (s.getPaidAt() != null && ctx.exitTime().isAfter(s.getPaidAt())) {
                long extraMins = Duration.between(s.getPaidAt(), ctx.exitTime()).toMinutes();
                if (extraMins > PAY_ON_FOOT_GRACE_MINUTES) {
                    long overtimeBlocks = (extraMins - PAY_ON_FOOT_GRACE_MINUTES + 29) / 30;
                    long overtimeFine = overtimeBlocks * 15_000L;
                    bill.penaltyFee += overtimeFine;
                    bill.receiptBuilder.addItem("Quá hạn ra cổng (" + extraMins + "p)", overtimeFine);
                }
            }
            if (next != null) next.apply(ctx, bill);
        }
    }

    /**
     * Decorator 5: Cấn trừ tiền cọc đặt chỗ trước (Pre-Booking) và số tiền đã trả tại ki-ốt Pay-on-Foot.
     */
    public static class DepositDeductionDecorator implements FeeDecorator {
        @Override
        public void apply(BillingContext ctx, MutableBill bill) {
            long sessionTotal = bill.computeTotalSessionRevenue();
            long deposit = ctx.session().getPrepaidDeposit();
            if (deposit > 0) {
                long used = Math.min(deposit, sessionTotal);
                if (used > 0) {
                    bill.depositDeducted = used;
                    bill.receiptBuilder.addItem("Cấn trừ cọc đặt chỗ", -used);
                }
            }
            long pofPaid = ctx.session().getPayOnFootPaidAmount();
            if (ctx.session().getPaidAt() != null && pofPaid > 0) {
                long remainingAfterDeposit = Math.max(0L, sessionTotal - bill.depositDeducted);
                long usedPof = Math.min(pofPaid, remainingAfterDeposit);
                if (usedPof > 0) {
                    bill.payOnFootDeducted = usedPof;
                    bill.receiptBuilder.addItem("Đã trả tại Pay-on-Foot", -usedPof);
                }
            }
        }
    }

    private static boolean isWithinPayOnFootGrace(ParkingSession s, LocalDateTime exitTime) {
        if (s.getPaidAt() == null || exitTime == null || exitTime.isBefore(s.getPaidAt())) {
            return false;
        }
        return Duration.between(s.getPaidAt(), exitTime).toMinutes() <= PAY_ON_FOOT_GRACE_MINUTES;
    }

    private final FeeDecorator pipeline;

    public BillingCalculator() {
        this.pipeline = new MonthlyPassDecorator(
                new EvChargingDecorator(
                        new VoucherDiscountDecorator(
                                new PenaltyDecorator(
                                        new DepositDeductionDecorator()))));
    }

    public BillingResult calculate(BillingContext ctx) {
        ParkingSession s = ctx.session();
        MutableBill bill = new MutableBill();
        // Nếu đã thanh toán trước Pay-on-Foot -> chốt tính phí đỗ tới mốc paidAt (không tính thêm giờ trong 15p ân hạn!)
        LocalDateTime effectiveEnd = (s.getPaidAt() != null && !s.getPaidAt().isBefore(s.getEntryTime())
                && !ctx.exitTime().isBefore(s.getPaidAt()))
                ? s.getPaidAt()
                : ctx.exitTime();
        long baseFee;
        String effectiveStrategyName;
        if (ctx.baseStrategy() instanceof DynamicOccupancyFeeDecorator dyn) {
            double lockedMult = s.getEntrySurgeMultiplier();
            baseFee = dyn.calculateFeeWithMultiplier(s.getEntryTime(), effectiveEnd, ctx.vehicleSize(), lockedMult);
            effectiveStrategyName = dyn.getStrategyName(lockedMult);
        } else {
            baseFee = ctx.baseStrategy().calculateFee(s.getEntryTime(), effectiveEnd, ctx.vehicleSize());
            effectiveStrategyName = ctx.baseStrategy().getStrategyName();
        }
        bill.baseParkingFee = baseFee;
        bill.receiptBuilder
                .ticketCode(s.getTicketCode())
                .licensePlate(s.getLicensePlate())
                .vehicleType(s.getVehicleType())
                .customerType(s.getCustomerType())
                .spotId(s.getSpotId())
                .entryTime(s.getEntryTime())
                .exitTime(ctx.exitTime())
                .durationMinutes(s.getDurationMinutes(ctx.exitTime()))
                .strategyName(effectiveStrategyName)
                .paymentMethod(ctx.paymentMethod())
                .addItem(s.getPaidAt() != null ? "Phí gửi xe (chốt Pay-on-Foot)" : "Phí gửi xe cơ bản", baseFee);

        pipeline.apply(ctx, bill);

        long sessionRevenue = bill.computeTotalSessionRevenue();
        long payableAtGate = bill.computePayable();
        bill.receiptBuilder
                .totalPayableVnd(payableAtGate)
                .billedToApartmentEvVnd(bill.billedToApartmentEv);

        return new BillingResult(
                bill.baseParkingFee,
                bill.evChargingFee,
                bill.evIdleFee,
                bill.penaltyFee,
                bill.discountFee,
                bill.depositDeducted,
                bill.payOnFootDeducted,
                payableAtGate,
                sessionRevenue,
                bill.billedToApartmentEv,
                bill.receiptBuilder.build()
        );
    }
}
