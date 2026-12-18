package com.parking.service;

import com.parking.model.ParkingSession;
import com.parking.model.Receipt;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class BillingCalculator {

    public record BillingContext(
            boolean activeSubscription,
            String apartmentCode,
            long evEnergyFee,
            long idleMinutesAfterFullCharge,
            String voucherCode,
            long baseRateForVoucher,
            long penaltyFee,
            boolean lostTicket,
            boolean payOnFootExpired,
            long payOnFootPenalty,
            long depositPaid
    ) {}

    public record LineItem(String label, long amount) {}

    public record BillingResult(long finalAmount, List<LineItem> items, Receipt receipt) {}

    public interface BillingComponent {
        long apply(ParkingSession session, Instant exitTime, BillingContext ctx, long current, List<LineItem> items);
    }

    public static class BaseFeeComponent implements BillingComponent {
        private final FeeStrategy delegate;

        public BaseFeeComponent(FeeStrategy delegate) {
            this.delegate = delegate;
        }

        @Override
        public long apply(ParkingSession session, Instant exitTime, BillingContext ctx, long current, List<LineItem> items) {
            long fee = delegate.calculateFee(session, exitTime);
            items.add(new LineItem("Biểu phí gốc", fee));
            return fee;
        }
    }

    public static abstract class BillingDecorator implements BillingComponent {
        protected final BillingComponent next;

        protected BillingDecorator(BillingComponent next) {
            this.next = next;
        }
    }

    public static class SubscriptionWaiverDecorator extends BillingDecorator {
        public SubscriptionWaiverDecorator(BillingComponent next) { super(next); }

        @Override
        public long apply(ParkingSession session, Instant exitTime, BillingContext ctx, long current, List<LineItem> items) {
            long amount = next.apply(session, exitTime, ctx, current, items);
            if (ctx.activeSubscription()) {
                items.add(new LineItem("Miễn phí vé tháng còn hạn", -amount));
                return 0L;
            }
            return amount;
        }
    }

    public static class EvChargingAndIdleDecorator extends BillingDecorator {
        private static final long IDLE_RATE_PER_MINUTE = 1_000L;
        private static final long GRACE_MINUTES = 15L;

        public EvChargingAndIdleDecorator(BillingComponent next) { super(next); }

        @Override
        public long apply(ParkingSession session, Instant exitTime, BillingContext ctx, long current, List<LineItem> items) {
            long amount = next.apply(session, exitTime, ctx, current, items);
            if (ctx.evEnergyFee() > 0) {
                String label = (ctx.apartmentCode() != null && !ctx.apartmentCode().isBlank())
                        ? "Tiền sạc EV (Căn hộ " + ctx.apartmentCode() + ")"
                        : "Tiền sạc EV";
                items.add(new LineItem(label, ctx.evEnergyFee()));
                amount += ctx.evEnergyFee();
            }
            long billableIdle = Math.max(0L, ctx.idleMinutesAfterFullCharge() - GRACE_MINUTES);
            if (billableIdle > 0) {
                long idleFee = billableIdle * IDLE_RATE_PER_MINUTE;
                items.add(new LineItem("Phí chiếm chỗ sạc sau đầy (Idle)", idleFee));
                amount += idleFee;
            }
            return amount;
        }
    }

    public static class VoucherDecorator extends BillingDecorator {
        public VoucherDecorator(BillingComponent next) { super(next); }

        @Override
        public long apply(ParkingSession session, Instant exitTime, BillingContext ctx, long current, List<LineItem> items) {
            long amount = next.apply(session, exitTime, ctx, current, items);
            if (ctx.voucherCode() == null || ctx.voucherCode().isBlank()) {
                return amount;
            }
            long discount = switch (ctx.voucherCode().trim().toUpperCase()) {
                case "MALL2H" -> Math.min(amount, ctx.baseRateForVoucher());
                case "CINEMA50" -> Math.round(amount * 0.50);
                case "QR15" -> Math.round(amount * 0.15);
                default -> 0L;
            };
            if (discount > 0) {
                items.add(new LineItem("Voucher " + ctx.voucherCode().toUpperCase(), -discount));
                amount = Math.max(0L, amount - discount);
            }
            return amount;
        }
    }

    public static class ViolationAndPayOnFootDecorator extends BillingDecorator {
        public ViolationAndPayOnFootDecorator(BillingComponent next) { super(next); }

        @Override
        public long apply(ParkingSession session, Instant exitTime, BillingContext ctx, long current, List<LineItem> items) {
            long amount = next.apply(session, exitTime, ctx, current, items);
            if (ctx.penaltyFee() > 0) {
                items.add(new LineItem("Phụ thu vi phạm", ctx.penaltyFee()));
                amount += ctx.penaltyFee();
            }
            if (ctx.lostTicket()) {
                items.add(new LineItem("Phụ thu mất vé", 100_000L));
                amount += 100_000L;
            }
            if (ctx.payOnFootExpired() && ctx.payOnFootPenalty() > 0) {
                items.add(new LineItem("Quá hạn Pay-on-Foot", ctx.payOnFootPenalty()));
                amount += ctx.payOnFootPenalty();
            }
            return amount;
        }
    }

    public static class DepositOffsetDecorator extends BillingDecorator {
        public DepositOffsetDecorator(BillingComponent next) { super(next); }

        @Override
        public long apply(ParkingSession session, Instant exitTime, BillingContext ctx, long current, List<LineItem> items) {
            long amount = next.apply(session, exitTime, ctx, current, items);
            if (ctx.depositPaid() > 0) {
                long offset = Math.min(amount, ctx.depositPaid());
                items.add(new LineItem("Cấn trừ cọc đặt chỗ", -offset));
                amount = Math.max(0L, amount - offset);
            }
            return amount;
        }
    }

    private final BillingComponent pipeline;

    public BillingCalculator(FeeStrategy baseStrategy) {
        this.pipeline = new DepositOffsetDecorator(
                new ViolationAndPayOnFootDecorator(
                        new VoucherDecorator(
                                new EvChargingAndIdleDecorator(
                                        new SubscriptionWaiverDecorator(
                                                new BaseFeeComponent(baseStrategy))))));
    }

    public BillingResult calculate(ParkingSession session, Instant exitTime, BillingContext ctx) {
        List<LineItem> items = new ArrayList<>();
        long finalAmount = pipeline.apply(session, exitTime, ctx, 0L, items);
        Receipt receipt = buildReceipt(session, exitTime, items, finalAmount);
        return new BillingResult(finalAmount, items, receipt);
    }

    private Receipt buildReceipt(ParkingSession session, Instant exitTime, List<LineItem> items, long finalAmount) {
        // Điều chỉnh constructor/builder theo Receipt.java thực tế trong zip
        StringBuilder sb = new StringBuilder();
        for (LineItem item : items) {
            sb.append(item.label()).append(": ").append(item.amount()).append('\n');
        }
        return new Receipt(session, exitTime, finalAmount, sb.toString());
    }
}