package com.parking.model;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Hóa đơn / Biên lai thanh toán chi tiết (Builder Pattern).
 * Liệt kê minh bạch từng dòng: phí đỗ xe, phí sạc EV, Idle Fee, phụ thu vi phạm/mất vé, ưu đãi giảm giá.
 */
public class Receipt {
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("HH:mm:ss dd/MM/yyyy");

    private static String formatVndNumber(long amount) {
        return String.format(Locale.US, "%,d", amount);
    }

    public record LineItem(String label, long amountVnd) {}

    private final String ticketCode;
    private final String licensePlate;
    private final String vehicleType;
    private final CustomerType customerType;
    private final String spotId;
    private final LocalDateTime entryTime;
    private final LocalDateTime exitTime;
    private final long durationMinutes;
    private final String strategyName;
    private final PaymentMethod paymentMethod;
    private final List<LineItem> items;
    private final long totalPayableVnd;
    private final long billedToApartmentEvVnd;

    private Receipt(Builder b) {
        this.ticketCode = b.ticketCode;
        this.licensePlate = b.licensePlate;
        this.vehicleType = b.vehicleType;
        this.customerType = b.customerType;
        this.spotId = b.spotId;
        this.entryTime = b.entryTime;
        this.exitTime = b.exitTime;
        this.durationMinutes = b.durationMinutes;
        this.strategyName = b.strategyName;
        this.paymentMethod = b.paymentMethod;
        this.items = Collections.unmodifiableList(new ArrayList<>(b.items));
        this.totalPayableVnd = Math.max(0L, b.totalPayableVnd);
        this.billedToApartmentEvVnd = Math.max(0L, b.billedToApartmentEvVnd);
    }

    public String getTicketCode() { return ticketCode; }
    public String getLicensePlate() { return licensePlate; }
    public String getVehicleType() { return vehicleType; }
    public CustomerType getCustomerType() { return customerType; }
    public String getSpotId() { return spotId; }
    public LocalDateTime getEntryTime() { return entryTime; }
    public LocalDateTime getExitTime() { return exitTime; }
    public long getDurationMinutes() { return durationMinutes; }
    public String getStrategyName() { return strategyName; }
    public PaymentMethod getPaymentMethod() { return paymentMethod; }
    public List<LineItem> getItems() { return items; }
    public long getTotalPayableVnd() { return totalPayableVnd; }
    public long getBilledToApartmentEvVnd() { return billedToApartmentEvVnd; }

    public String toFormattedText() {
        StringBuilder sb = new StringBuilder();
        sb.append("========== BIÊN LAI GỬI XE ==========\n");
        sb.append(String.format("Mã vé:      %s\n", ticketCode));
        sb.append(String.format("Biển số:    %s (%s)\n", licensePlate, vehicleType));
        sb.append(String.format("Nhóm khách: %s\n", customerType.getDisplayName()));
        sb.append(String.format("Vị trí đỗ:  %s\n", spotId));
        sb.append(String.format("Giờ vào:    %s\n", entryTime != null ? entryTime.format(FMT) : "-"));
        sb.append(String.format("Giờ ra:     %s\n", exitTime != null ? exitTime.format(FMT) : "-"));
        sb.append(String.format("Thời lượng: %d phút\n", durationMinutes));
        sb.append(String.format("Biểu phí:   %s\n", strategyName));
        sb.append("-------------------------------------\n");
        for (LineItem item : items) {
            String sign = item.amountVnd() < 0 ? "-" : "";
            sb.append(String.format("%-26s %s%s ₫\n",
                    item.label(), sign, formatVndNumber(Math.abs(item.amountVnd()))));
        }
        sb.append("-------------------------------------\n");
        sb.append(String.format("THỰC THU TẠI CỔNG:         %s ₫\n", formatVndNumber(totalPayableVnd)));
        if (billedToApartmentEvVnd > 0) {
            sb.append(String.format("Ghi sổ điện căn hộ EV:     %s ₫\n", formatVndNumber(billedToApartmentEvVnd)));
        }
        sb.append(String.format("Thanh toán: %s\n", paymentMethod.getDisplayName()));
        sb.append("=====================================");
        return sb.toString();
    }

    public static class Builder {
        private String ticketCode = "";
        private String licensePlate = "";
        private String vehicleType = "";
        private CustomerType customerType = CustomerType.TRANSIENT;
        private String spotId = "";
        private LocalDateTime entryTime;
        private LocalDateTime exitTime;
        private long durationMinutes;
        private String strategyName = "";
        private PaymentMethod paymentMethod = PaymentMethod.CASH;
        private final List<LineItem> items = new ArrayList<>();
        private long totalPayableVnd;
        private long billedToApartmentEvVnd;

        public Builder ticketCode(String v) { this.ticketCode = v; return this; }
        public Builder licensePlate(String v) { this.licensePlate = v; return this; }
        public Builder vehicleType(String v) { this.vehicleType = v; return this; }
        public Builder customerType(CustomerType v) { this.customerType = v; return this; }
        public Builder spotId(String v) { this.spotId = v; return this; }
        public Builder entryTime(LocalDateTime v) { this.entryTime = v; return this; }
        public Builder exitTime(LocalDateTime v) { this.exitTime = v; return this; }
        public Builder durationMinutes(long v) { this.durationMinutes = v; return this; }
        public Builder strategyName(String v) { this.strategyName = v; return this; }
        public Builder paymentMethod(PaymentMethod v) { this.paymentMethod = v; return this; }
        public Builder addItem(String label, long amountVnd) {
            this.items.add(new LineItem(label, amountVnd));
            return this;
        }
        public Builder totalPayableVnd(long v) { this.totalPayableVnd = v; return this; }
        public Builder billedToApartmentEvVnd(long v) { this.billedToApartmentEvVnd = v; return this; }

        public Receipt build() {
            return new Receipt(this);
        }
    }
}
