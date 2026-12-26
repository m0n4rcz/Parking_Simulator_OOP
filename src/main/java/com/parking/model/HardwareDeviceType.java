package com.parking.model;

/**
 * Danh mục 11 thiết bị phần cứng mô-đun dùng để lắp ghép tùy chỉnh (Modular Garage Configurator).
 * Mỗi thiết bị gắn trực tiếp với CAPEX, OPEX bảo trì, công suất điện và tác động vận hành lên Digital Twin + ROI.
 */
public enum HardwareDeviceType {
    LPR_CAMERA(
            "Camera AI LPR (Biển số)",
            Category.GATE_ACCESS,
            Scope.LANE,
            28_000_000L,
            350_000L,
            25,
            "Nhận diện biển số ~2s, giảm ùn tắc cổng & chống thất thoát"
    ),
    RFID_UHF_READER(
            "Đầu đọc UHF/eTag tầm xa",
            Category.GATE_ACCESS,
            Scope.LANE,
            18_000_000L,
            200_000L,
            15,
            "Cư dân/VIP qua cổng không dừng, bật Anti-Passback 2FA"
    ),
    HIGH_SPEED_BARRIER(
            "Barie tốc độ cao 1.5s",
            Category.GATE_ACCESS,
            Scope.LANE,
            24_000_000L,
            300_000L,
            120,
            "Tăng thông lượng giờ cao điểm, đóng/mở nhanh gấp 1.8x"
    ),
    PAY_ON_FOOT_KIOSK(
            "Kiosk Pay-on-Foot / VietQR",
            Category.GATE_ACCESS,
            Scope.GARAGE,
            55_000_000L,
            600_000L,
            180,
            "Thu tiền trước khi ra xe, giảm nhân sự & thất thoát tiền mặt"
    ),
    RAMP_ZONE_SENSOR(
            "Cảm biến Ram dốc + LED tầng",
            Category.GARAGE_SENSING,
            Scope.FLOOR,
            32_000_000L,
            350_000L,
            60,
            "Đếm xe từng tầng giá rẻ, bật Quota cư dân & tăng vòng quay"
    ),
    PGS_SPOT_CAMERA(
            "Camera PGS từng ô (LED)",
            Category.GARAGE_SENSING,
            Scope.SPOT,
            5_500_000L,
            75_000L,
            12,
            "Báo trống xanh/đỏ từng ô, Find My Car & bắt vi phạm ~99%"
    ),
    SMART_FLOOR_LOCK(
            "Khóa gập mặt đất (VIP/Đặt)",
            Category.GARAGE_SENSING,
            Scope.SPOT,
            6_500_000L,
            90_000L,
            8,
            "Chống cướp chỗ VIP/đặt trước tuyệt đối, bảo vệ doanh thu"
    ),
    ECO_LIGHTING_CONTROLLER(
            "Đèn & Thông gió ECO tự động",
            Category.GARAGE_SENSING,
            Scope.FLOOR,
            26_000_000L,
            250_000L,
            10,
            "Tự động đóng/giảm điện tầng vắng ban đêm (ECO_STANDBY)"
    ),
    EV_CHARGER_MOTO(
            "Điểm sạc xe máy điện (2kW)",
            Category.EV_INFRASTRUCTURE,
            Scope.SPOT,
            3_500_000L,
            50_000L,
            2_000,
            "Ổ sạc xe máy điện 1,5–2kW an toàn, chi phí đầu tư thấp"
    ),
    EV_CHARGER_AC(
            "Trụ sạc ô tô điện (11–22kW)",
            Category.EV_INFRASTRUCTURE,
            Scope.SPOT,
            22_000_000L,
            320_000L,
            22_000,
            "Sạc ổn định cho ô tô điện cư dân/văn phòng, thu điện + phụ phí chiếm trụ"
    ),
    EV_CHARGER_DC_FAST(
            "Trụ sạc nhanh ô tô điện (60kW)",
            Category.EV_INFRASTRUCTURE,
            Scope.SPOT,
            95_000_000L,
            1_100_000L,
            60_000,
            "Sạc siêu nhanh TTTM, quay vòng ô tô điện gấp ~2.5x trụ AC"
    );

    public enum Category {
        GATE_ACCESS("Cổng & Làn"),
        GARAGE_SENSING("Trong hầm"),
        EV_INFRASTRUCTURE("Hạ tầng EV");

        private final String displayName;

        Category(String displayName) {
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

    public enum Scope {
        LANE("Theo làn"),
        FLOOR("Theo tầng"),
        SPOT("Theo ô đỗ"),
        GARAGE("Toàn bãi");

        private final String displayName;

        Scope(String displayName) {
            this.displayName = displayName;
        }

        public String getDisplayName() {
            return displayName;
        }
    }

    private final String displayName;
    private final Category category;
    private final Scope scope;
    private final long defaultCapexVnd;
    private final long defaultMonthlyMaintenanceVnd;
    private final int ratedPowerWatts;
    private final String impactSummary;

    HardwareDeviceType(String displayName,
                       Category category,
                       Scope scope,
                       long defaultCapexVnd,
                       long defaultMonthlyMaintenanceVnd,
                       int ratedPowerWatts,
                       String impactSummary) {
        this.displayName = displayName;
        this.category = category;
        this.scope = scope;
        this.defaultCapexVnd = defaultCapexVnd;
        this.defaultMonthlyMaintenanceVnd = defaultMonthlyMaintenanceVnd;
        this.ratedPowerWatts = ratedPowerWatts;
        this.impactSummary = impactSummary;
    }

    public String getDisplayName() {
        return displayName;
    }

    public Category getCategory() {
        return category;
    }

    public Scope getScope() {
        return scope;
    }

    public long getDefaultCapexVnd() {
        return defaultCapexVnd;
    }

    public long getDefaultMonthlyMaintenanceVnd() {
        return defaultMonthlyMaintenanceVnd;
    }

    public int getRatedPowerWatts() {
        return ratedPowerWatts;
    }

    public String getImpactSummary() {
        return impactSummary;
    }

    @Override
    public String toString() {
        return displayName;
    }
}
