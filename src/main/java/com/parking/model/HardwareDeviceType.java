package com.parking.model;

/**
 * Danh mục 11 thiết bị phần cứng mô-đun dùng để lắp ghép tùy chỉnh (Modular Garage Configurator).
 * Mỗi thiết bị gắn trực tiếp với CAPEX, OPEX bảo trì, công suất điện và tác động vận hành lên Digital Twin + ROI.
 */
public enum HardwareDeviceType {
    LPR_CAMERA(
            "Plate Camera (LPR)",
            Category.GATE_ACCESS,
            Scope.LANE,
            28_000_000L,
            350_000L,
            25,
            "Reads plates in ~2s to speed up entry and stop leaks"
    ),
    RFID_UHF_READER(
            "Card / Tag Reader",
            Category.GATE_ACCESS,
            Scope.LANE,
            18_000_000L,
            200_000L,
            15,
            "Fast entry for residents and VIPs with card check"
    ),
    HIGH_SPEED_BARRIER(
            "Fast Barrier (1.5s)",
            Category.GATE_ACCESS,
            Scope.LANE,
            24_000_000L,
            300_000L,
            120,
            "Opens and closes 1.8x faster during rush hour"
    ),
    PAY_ON_FOOT_KIOSK(
            "Payment Kiosk (QR)",
            Category.GATE_ACCESS,
            Scope.GARAGE,
            55_000_000L,
            600_000L,
            180,
            "Optional self-pay station to cut cash handling"
    ),
    RAMP_ZONE_SENSOR(
            "Floor Counter + LED",
            Category.GARAGE_SENSING,
            Scope.FLOOR,
            32_000_000L,
            350_000L,
            60,
            "Counts cars per floor and keeps resident spots open"
    ),
    PGS_SPOT_CAMERA(
            "Bay Camera (Green/Red LED)",
            Category.GARAGE_SENSING,
            Scope.SPOT,
            5_500_000L,
            75_000L,
            12,
            "Shows open/taken bays and catches wrong-spot parking"
    ),
    SMART_FLOOR_LOCK(
            "Floor Lock (VIP / Book)",
            Category.GARAGE_SENSING,
            Scope.SPOT,
            6_500_000L,
            90_000L,
            8,
            "Blocks other cars from taking VIP or booked spots"
    ),
    ECO_LIGHTING_CONTROLLER(
            "Auto Eco Lights",
            Category.GARAGE_SENSING,
            Scope.FLOOR,
            26_000_000L,
            250_000L,
            10,
            "Dims or turns off lights on empty floors at night"
    ),
    EV_CHARGER_MOTO(
            "E-Moto Charger (2kW)",
            Category.EV_INFRASTRUCTURE,
            Scope.SPOT,
            3_500_000L,
            50_000L,
            2_000,
            "Low-cost 2kW plug for electric motorbikes"
    ),
    EV_CHARGER_AC(
            "EV Car Charger (22kW)",
            Category.EV_INFRASTRUCTURE,
            Scope.SPOT,
            22_000_000L,
            320_000L,
            22_000,
            "Standard AC charger for cars"
    ),
    EV_CHARGER_DC_FAST(
            "Fast EV Charger (60kW)",
            Category.EV_INFRASTRUCTURE,
            Scope.SPOT,
            95_000_000L,
            1_100_000L,
            60_000,
            "Fast DC charging, turns over EV bays ~2.5x quicker"
    );

    public enum Category {
        GATE_ACCESS("Gate"),
        GARAGE_SENSING("Inside Garage"),
        EV_INFRASTRUCTURE("EV Charging");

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
        LANE("Per lane"),
        FLOOR("Per floor"),
        SPOT("Per bay"),
        GARAGE("Whole garage");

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
