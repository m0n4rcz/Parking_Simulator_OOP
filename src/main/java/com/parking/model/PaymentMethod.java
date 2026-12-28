package com.parking.model;

/**
 * Phương thức thanh toán thực tế tại bãi đỗ xe (ảnh hưởng phí cổng thanh toán trong OPEX).
 */
public enum PaymentMethod {
    CASH("Cash", 0.0),
    QR_TRANSFER("QR / Transfer", 0.008),
    EPASS_AUTO("ePass Auto", 0.015),
    MONTHLY_PASS("Monthly Pass (0 ₫)", 0.0),
    PREPAID_DEPOSIT("Deposit Offset", 0.008);

    private final String displayName;
    private final double gatewayFeeRate;

    PaymentMethod(String displayName, double gatewayFeeRate) {
        this.displayName = displayName;
        this.gatewayFeeRate = gatewayFeeRate;
    }

    public String getDisplayName() {
        return displayName;
    }

    public double getGatewayFeeRate() {
        return gatewayFeeRate;
    }

    @Override
    public String toString() {
        return displayName;
    }
}
