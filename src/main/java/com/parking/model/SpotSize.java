package com.parking.model;

/**
 * Kích thước ô đỗ và phân cấp phương tiện.
 * Thứ tự phân cấp: SMALL (1) &lt; MEDIUM (2) &lt; LARGE (3).
 */
public enum SpotSize {
    SMALL(1, "Small (Moto)"),
    MEDIUM(2, "Medium (Car)"),
    LARGE(3, "Large (Truck/Van)");

    private final int level;
    private final String displayName;

    SpotSize(int level, String displayName) {
        this.level = level;
        this.displayName = displayName;
    }

    public int getLevel() {
        return level;
    }

    public String getDisplayName() {
        return displayName;
    }

    /**
     * Kiểm tra xem kích thước ô đỗ hiện tại có đủ lớn để chứa kích thước yêu cầu hay không.
     * Quy tắc: Ô đỗ có kích thước >= kích thước phương tiện yêu cầu.
     * 
     * @param required Kích thước tối thiểu phương tiện yêu cầu
     * @return true nếu vừa, ngược lại false
     */
    public boolean canFit(SpotSize required) {
        if (required == null) {
            return false;
        }
        return this.ordinal() >= required.ordinal();
    }
}
