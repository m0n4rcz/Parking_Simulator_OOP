package com.parking.model;

/**
 * Vai trò vận hành trong hệ thống (phân quyền & ghi AuditLog).
 */
public enum OperatorRole {
    OPERATOR("Nhân viên trực (Operator)"),
    ADMIN("Quản trị viên (Admin)");

    private final String displayName;

    OperatorRole(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    @Override
    public String toString() {
        return displayName;
    }
}
