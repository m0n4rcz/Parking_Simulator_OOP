package com.parking.model;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Cấu hình lắp ghép phần cứng động (Modular Bill of Materials) cho một dự án bãi đỗ xe.
 * Cho phép tùy chỉnh số lượng thiết bị, đơn giá CAPEX/bảo trì, tạo từ 4 gói mẫu (Preset)
 * và suy diễn năng lực vận hành thực tế cho cả Digital Twin 2D lẫn động cơ What-If ROI.
 */
public class HardwareConfiguration {
    public static final String DEFAULT_PROJECT_NAME = "Tòa nhà Phức hợp 3 Tầng — 60 Ô";

    private String projectName;
    private String configName;
    private SensingTier basePreset;
    private final EnumMap<HardwareDeviceType, Integer> quantities = new EnumMap<>(HardwareDeviceType.class);
    private final EnumMap<HardwareDeviceType, Long> customUnitCapex = new EnumMap<>(HardwareDeviceType.class);
    private final EnumMap<HardwareDeviceType, Long> customMonthlyMaint = new EnumMap<>(HardwareDeviceType.class);

    public record DerivedCapabilities(
            long totalCapexVnd,
            long monthlyMaintenanceVnd,
            int requiredManualStaffPerShift,
            double entryGateServiceSeconds,
            double exitGateServiceSeconds,
            double barrierSpeedMultiplier,
            double payOnFootAdoptionRate,
            double violationDetectionRate,
            double revenueLeakageRate,
            double turnoverBoostFactor,
            int evMotoChargers,
            int evAcChargers,
            int evDcChargers,
            double totalEvChargingKwCapacity,
            int ecoFloorCount,
            int floorLockCount,
            double pgsCoverageRatio
    ) {}

    public HardwareConfiguration(String projectName, String configName, SensingTier basePreset) {
        this.projectName = (projectName == null || projectName.isBlank()) ? DEFAULT_PROJECT_NAME : projectName.trim();
        this.configName = (configName == null || configName.isBlank()) ? "Tự thiết kế (Custom)" : configName.trim();
        this.basePreset = basePreset;
        for (HardwareDeviceType type : HardwareDeviceType.values()) {
            quantities.put(type, 0);
        }
    }

    public static HardwareConfiguration fromPreset(SensingTier tier) {
        SensingTier effective = tier != null ? tier : SensingTier.HYBRID_SMART;
        HardwareConfiguration cfg = new HardwareConfiguration(DEFAULT_PROJECT_NAME, effective.getDisplayName(), effective);
        switch (effective) {
            case GATE_ONLY -> {
                cfg.setQuantity(HardwareDeviceType.LPR_CAMERA, 2);
                cfg.setQuantity(HardwareDeviceType.RFID_UHF_READER, 1);
                cfg.setQuantity(HardwareDeviceType.EV_CHARGER_MOTO, 1);
                cfg.setQuantity(HardwareDeviceType.EV_CHARGER_AC, 1);
            }
            case ZONE_COUNTER -> {
                cfg.setQuantity(HardwareDeviceType.LPR_CAMERA, 2);
                cfg.setQuantity(HardwareDeviceType.RFID_UHF_READER, 2);
                cfg.setQuantity(HardwareDeviceType.HIGH_SPEED_BARRIER, 2);
                cfg.setQuantity(HardwareDeviceType.PAY_ON_FOOT_KIOSK, 1);
                cfg.setQuantity(HardwareDeviceType.RAMP_ZONE_SENSOR, 3);
                cfg.setQuantity(HardwareDeviceType.SMART_FLOOR_LOCK, 4);
                cfg.setQuantity(HardwareDeviceType.ECO_LIGHTING_CONTROLLER, 1);
                cfg.setQuantity(HardwareDeviceType.EV_CHARGER_MOTO, 2);
                cfg.setQuantity(HardwareDeviceType.EV_CHARGER_AC, 3);
            }
            case HYBRID_SMART -> {
                cfg.setQuantity(HardwareDeviceType.LPR_CAMERA, 4);
                cfg.setQuantity(HardwareDeviceType.RFID_UHF_READER, 2);
                cfg.setQuantity(HardwareDeviceType.HIGH_SPEED_BARRIER, 4);
                cfg.setQuantity(HardwareDeviceType.PAY_ON_FOOT_KIOSK, 2);
                cfg.setQuantity(HardwareDeviceType.RAMP_ZONE_SENSOR, 3);
                cfg.setQuantity(HardwareDeviceType.PGS_SPOT_CAMERA, 20);
                cfg.setQuantity(HardwareDeviceType.SMART_FLOOR_LOCK, 9);
                cfg.setQuantity(HardwareDeviceType.ECO_LIGHTING_CONTROLLER, 1);
                cfg.setQuantity(HardwareDeviceType.EV_CHARGER_MOTO, 4);
                cfg.setQuantity(HardwareDeviceType.EV_CHARGER_AC, 5);
            }
            case FULL_PGS -> {
                cfg.setQuantity(HardwareDeviceType.LPR_CAMERA, 4);
                cfg.setQuantity(HardwareDeviceType.RFID_UHF_READER, 4);
                cfg.setQuantity(HardwareDeviceType.HIGH_SPEED_BARRIER, 4);
                cfg.setQuantity(HardwareDeviceType.PAY_ON_FOOT_KIOSK, 2);
                cfg.setQuantity(HardwareDeviceType.RAMP_ZONE_SENSOR, 3);
                cfg.setQuantity(HardwareDeviceType.PGS_SPOT_CAMERA, 60);
                cfg.setQuantity(HardwareDeviceType.SMART_FLOOR_LOCK, 12);
                cfg.setQuantity(HardwareDeviceType.ECO_LIGHTING_CONTROLLER, 3);
                cfg.setQuantity(HardwareDeviceType.EV_CHARGER_MOTO, 4);
                cfg.setQuantity(HardwareDeviceType.EV_CHARGER_AC, 6);
                cfg.setQuantity(HardwareDeviceType.EV_CHARGER_DC_FAST, 4);
            }
        }
        return cfg;
    }

    public static HardwareConfiguration fromPresetScaled(SensingTier tier,
                                                         int totalSpots,
                                                         int floors,
                                                         int entryLanes,
                                                         int exitLanes) {
        SensingTier effective = tier != null ? tier : SensingTier.HYBRID_SMART;
        int spots = Math.max(10, totalSpots);
        int fl = Math.max(1, floors);
        int lanes = Math.max(2, entryLanes + exitLanes);
        double spotScale = spots / 60.0;

        HardwareConfiguration cfg = new HardwareConfiguration(
                String.format("Dự án %d Tầng — %d Ô", fl, spots),
                effective.getDisplayName(),
                effective
        );

        switch (effective) {
            case GATE_ONLY -> {
                cfg.setQuantity(HardwareDeviceType.LPR_CAMERA, Math.max(1, entryLanes));
                cfg.setQuantity(HardwareDeviceType.RFID_UHF_READER, Math.max(1, entryLanes / 2));
                cfg.setQuantity(HardwareDeviceType.EV_CHARGER_MOTO, Math.max(1, (int) Math.round(1 * spotScale)));
                cfg.setQuantity(HardwareDeviceType.EV_CHARGER_AC, Math.max(1, (int) Math.round(1 * spotScale)));
            }
            case ZONE_COUNTER -> {
                cfg.setQuantity(HardwareDeviceType.LPR_CAMERA, Math.max(2, (int) Math.ceil(lanes * 0.6)));
                cfg.setQuantity(HardwareDeviceType.RFID_UHF_READER, Math.max(1, entryLanes));
                cfg.setQuantity(HardwareDeviceType.HIGH_SPEED_BARRIER, Math.max(2, lanes / 2));
                cfg.setQuantity(HardwareDeviceType.PAY_ON_FOOT_KIOSK, Math.max(1, (int) Math.ceil(spots / 90.0)));
                cfg.setQuantity(HardwareDeviceType.RAMP_ZONE_SENSOR, fl);
                cfg.setQuantity(HardwareDeviceType.SMART_FLOOR_LOCK, Math.max(2, (int) Math.round(4 * spotScale)));
                cfg.setQuantity(HardwareDeviceType.ECO_LIGHTING_CONTROLLER, fl >= 2 ? 1 : 0);
                cfg.setQuantity(HardwareDeviceType.EV_CHARGER_MOTO, Math.max(1, (int) Math.round(2 * spotScale)));
                cfg.setQuantity(HardwareDeviceType.EV_CHARGER_AC, Math.max(1, (int) Math.round(3 * spotScale)));
            }
            case HYBRID_SMART -> {
                cfg.setQuantity(HardwareDeviceType.LPR_CAMERA, lanes);
                cfg.setQuantity(HardwareDeviceType.RFID_UHF_READER, Math.max(1, entryLanes));
                cfg.setQuantity(HardwareDeviceType.HIGH_SPEED_BARRIER, lanes);
                cfg.setQuantity(HardwareDeviceType.PAY_ON_FOOT_KIOSK, Math.max(1, (int) Math.ceil(spots / 50.0)));
                cfg.setQuantity(HardwareDeviceType.RAMP_ZONE_SENSOR, fl);
                cfg.setQuantity(HardwareDeviceType.PGS_SPOT_CAMERA, Math.max(5, (int) Math.round(spots / 3.0)));
                cfg.setQuantity(HardwareDeviceType.SMART_FLOOR_LOCK, Math.max(4, (int) Math.round(9 * spotScale)));
                cfg.setQuantity(HardwareDeviceType.ECO_LIGHTING_CONTROLLER, Math.max(1, fl / 2));
                cfg.setQuantity(HardwareDeviceType.EV_CHARGER_MOTO, Math.max(2, (int) Math.round(4 * spotScale)));
                cfg.setQuantity(HardwareDeviceType.EV_CHARGER_AC, Math.max(2, (int) Math.round(5 * spotScale)));
            }
            case FULL_PGS -> {
                cfg.setQuantity(HardwareDeviceType.LPR_CAMERA, lanes);
                cfg.setQuantity(HardwareDeviceType.RFID_UHF_READER, lanes);
                cfg.setQuantity(HardwareDeviceType.HIGH_SPEED_BARRIER, lanes);
                cfg.setQuantity(HardwareDeviceType.PAY_ON_FOOT_KIOSK, Math.max(2, (int) Math.ceil(spots / 45.0)));
                cfg.setQuantity(HardwareDeviceType.RAMP_ZONE_SENSOR, fl);
                cfg.setQuantity(HardwareDeviceType.PGS_SPOT_CAMERA, spots);
                cfg.setQuantity(HardwareDeviceType.SMART_FLOOR_LOCK, Math.max(6, (int) Math.round(12 * spotScale)));
                cfg.setQuantity(HardwareDeviceType.ECO_LIGHTING_CONTROLLER, fl);
                cfg.setQuantity(HardwareDeviceType.EV_CHARGER_MOTO, Math.max(2, (int) Math.round(4 * spotScale)));
                cfg.setQuantity(HardwareDeviceType.EV_CHARGER_AC, Math.max(3, (int) Math.round(6 * spotScale)));
                cfg.setQuantity(HardwareDeviceType.EV_CHARGER_DC_FAST, Math.max(2, (int) Math.round(4 * spotScale)));
            }
        }
        return cfg;
    }

    public HardwareConfiguration copy() {
        HardwareConfiguration clone = new HardwareConfiguration(this.projectName, this.configName, this.basePreset);
        clone.quantities.putAll(this.quantities);
        clone.customUnitCapex.putAll(this.customUnitCapex);
        clone.customMonthlyMaint.putAll(this.customMonthlyMaint);
        return clone;
    }

    public HardwareConfiguration withAddedDevice(HardwareDeviceType type, int deltaQty) {
        HardwareConfiguration clone = copy();
        int nextQty = Math.max(0, clone.getQuantity(type) + deltaQty);
        clone.setQuantity(type, nextQty);
        clone.setBasePreset(null);
        clone.setConfigName(this.configName + " + " + deltaQty + " " + type.getDisplayName());
        return clone;
    }

    public void copyPricingFrom(HardwareConfiguration other) {
        if (other == null) return;
        this.customUnitCapex.clear();
        this.customUnitCapex.putAll(other.customUnitCapex);
        this.customMonthlyMaint.clear();
        this.customMonthlyMaint.putAll(other.customMonthlyMaint);
    }

    public void resetDefaultPricing() {
        customUnitCapex.clear();
        customMonthlyMaint.clear();
    }

    public String getProjectName() {
        return projectName;
    }

    public void setProjectName(String projectName) {
        if (projectName != null && !projectName.isBlank()) {
            this.projectName = projectName.trim();
        }
    }

    public String getConfigName() {
        return configName;
    }

    public void setConfigName(String configName) {
        if (configName != null && !configName.isBlank()) {
            this.configName = configName.trim();
        }
    }

    public SensingTier getBasePreset() {
        return basePreset;
    }

    public void setBasePreset(SensingTier basePreset) {
        this.basePreset = basePreset;
    }

    public int getQuantity(HardwareDeviceType type) {
        return quantities.getOrDefault(type, 0);
    }

    public void setQuantity(HardwareDeviceType type, int qty) {
        if (type == null) return;
        quantities.put(type, Math.max(0, qty));
    }

    public Map<HardwareDeviceType, Integer> getQuantitiesView() {
        return Collections.unmodifiableMap(new EnumMap<>(quantities));
    }

    public long getUnitCapex(HardwareDeviceType type) {
        return customUnitCapex.getOrDefault(type, type.getDefaultCapexVnd());
    }

    public void setCustomUnitCapex(HardwareDeviceType type, long capexVnd) {
        if (type == null) return;
        if (capexVnd < 0L) throw new IllegalArgumentException("Đơn giá CAPEX không được âm!");
        if (capexVnd == type.getDefaultCapexVnd()) {
            customUnitCapex.remove(type);
        } else {
            customUnitCapex.put(type, capexVnd);
        }
    }

    public long getUnitMonthlyMaint(HardwareDeviceType type) {
        return customMonthlyMaint.getOrDefault(type, type.getDefaultMonthlyMaintenanceVnd());
    }

    public void setCustomMonthlyMaint(HardwareDeviceType type, long maintVnd) {
        if (type == null) return;
        if (maintVnd < 0L) throw new IllegalArgumentException("Chi phí bảo trì không được âm!");
        if (maintVnd == type.getDefaultMonthlyMaintenanceVnd()) {
            customMonthlyMaint.remove(type);
        } else {
            customMonthlyMaint.put(type, maintVnd);
        }
    }

    public long getLineCapex(HardwareDeviceType type) {
        return getQuantity(type) * getUnitCapex(type);
    }

    public long getLineMonthlyMaint(HardwareDeviceType type) {
        return getQuantity(type) * getUnitMonthlyMaint(type);
    }

    public long computeTotalCapex() {
        long total = 0L;
        for (HardwareDeviceType type : HardwareDeviceType.values()) {
            total += getLineCapex(type);
        }
        return total;
    }

    public long computeTotalMonthlyMaintenance() {
        long total = 0L;
        for (HardwareDeviceType type : HardwareDeviceType.values()) {
            total += getLineMonthlyMaint(type);
        }
        return total;
    }

    public DerivedCapabilities computeCapabilities(int totalSpots, int floorCount, int entryLanes, int exitLanes) {
        int spots = Math.max(1, totalSpots);
        int floors = Math.max(1, floorCount);
        int eLanes = Math.max(1, entryLanes);
        int xLanes = Math.max(1, exitLanes);
        int totalLanes = eLanes + xLanes;

        int lpr = getQuantity(HardwareDeviceType.LPR_CAMERA);
        int rfid = getQuantity(HardwareDeviceType.RFID_UHF_READER);
        int fastBarrier = getQuantity(HardwareDeviceType.HIGH_SPEED_BARRIER);
        int pof = getQuantity(HardwareDeviceType.PAY_ON_FOOT_KIOSK);
        int ramp = getQuantity(HardwareDeviceType.RAMP_ZONE_SENSOR);
        int pgs = getQuantity(HardwareDeviceType.PGS_SPOT_CAMERA);
        int floorLock = getQuantity(HardwareDeviceType.SMART_FLOOR_LOCK);
        int eco = getQuantity(HardwareDeviceType.ECO_LIGHTING_CONTROLLER);
        int evMoto = getQuantity(HardwareDeviceType.EV_CHARGER_MOTO);
        int evAc = getQuantity(HardwareDeviceType.EV_CHARGER_AC);
        int evDc = getQuantity(HardwareDeviceType.EV_CHARGER_DC_FAST);

        double lprCov = clamp01((double) lpr / totalLanes);
        double rfidCov = clamp01((double) rfid / eLanes);
        double barrierCov = clamp01((double) fastBarrier / totalLanes);
        double pofCov = clamp01((double) pof / Math.max(1.0, spots / 45.0));
        double rampCov = clamp01((double) ramp / floors);
        double pgsCov = clamp01((double) pgs / spots);
        double lockCov = clamp01((double) floorLock / Math.max(1.0, spots * 0.15));

        long totalCapex = computeTotalCapex();
        long monthlyMaint = computeTotalMonthlyMaintenance();

        int gateDevices = lpr + rfid + fastBarrier + pof;
        int baseStaff;
        double entrySec;
        double exitSec;
        double barrierSpeedMult;
        double pofAdoption;
        double violationDetect;
        double leakage;
        double turnoverBoost;

        if (gateDevices == 0) {
            // Bãi xe hoàn toàn thủ công (không thiết bị cổng): không được hưởng năng lực tự động
            baseStaff = Math.max(2, totalLanes);
            entrySec = 24.0;
            exitSec = 28.0;
            barrierSpeedMult = 0.65;
            pofAdoption = 0.0;
            violationDetect = 0.15 + 0.30 * pgsCov + 0.10 * rampCov + 0.05 * lockCov;
            violationDetect = clamp(violationDetect, 0.15, 0.60);
            leakage = 0.18;
            turnoverBoost = 0.72 + 0.08 * rampCov + 0.06 * pgsCov;
            turnoverBoost = clamp(turnoverBoost, 0.72, 0.86);
        } else {
            // Nhân sự trực cổng tối thiểu theo ca
            boolean autoGateReady = lprCov >= 0.75 || (lprCov >= 0.4 && pof >= 1 && rfidCov >= 0.5);
            baseStaff = autoGateReady ? 1 : 2;
            if (!autoGateReady && totalLanes > 4) {
                baseStaff += (totalLanes - 1) / 4;
            } else if (autoGateReady && totalLanes > 8) {
                baseStaff += (totalLanes - 1) / 8;
            }

            // Thời gian xử lý xe tại cổng (giây/xe)
            entrySec = 14.0 - 6.2 * lprCov - 2.6 * rfidCov - 2.0 * barrierCov;
            entrySec = clamp(entrySec, 2.8, 15.0);

            exitSec = 16.0 - 5.8 * lprCov - 4.4 * pofCov - 2.3 * barrierCov;
            exitSec = clamp(exitSec, 3.2, 16.5);

            barrierSpeedMult = 1.0 + 0.85 * barrierCov;

            // Tỷ lệ khách chủ động trả tiền Pay-on-Foot
            pofAdoption = pof <= 0 ? 0.15 : clamp(0.32 + 0.30 * pofCov + 0.08 * Math.min(2, pof), 0.30, 0.75);

            // Tỷ lệ phát hiện vi phạm đỗ sai / cướp chỗ / ICEing
            violationDetect = 0.30 + 0.38 * pgsCov + 0.18 * rampCov + 0.08 * lprCov + 0.05 * lockCov;
            violationDetect = clamp(violationDetect, 0.30, 0.99);

            // Tỷ lệ thất thoát tiền mặt / gian lận vé
            leakage = 0.065 - 0.028 * lprCov - 0.018 * pofCov - 0.010 * rfidCov - 0.005 * pgsCov;
            leakage = clamp(leakage, 0.004, 0.075);

            // Hệ số tăng vòng quay bãi xe nhờ dẫn đường & qua cổng nhanh
            turnoverBoost = 0.88 + 0.14 * rampCov + 0.12 * pgsCov + 0.06 * barrierCov + 0.02 * lprCov;
            turnoverBoost = clamp(turnoverBoost, 0.88, 1.24);
        }

        // Bãi quy mô lớn (>120 ô) cần bổ sung nhân sự tuần tra theo ca
        if (spots > 120) {
            baseStaff += (spots - 1) / 200;
        }

        double totalEvKw = evMoto * 2.0 + evAc * 22.0 + evDc * 60.0;

        return new DerivedCapabilities(
                totalCapex,
                monthlyMaint,
                baseStaff,
                entrySec,
                exitSec,
                barrierSpeedMult,
                pofAdoption,
                violationDetect,
                leakage,
                turnoverBoost,
                evMoto,
                evAc,
                evDc,
                totalEvKw,
                Math.min(floors, eco),
                floorLock,
                pgsCov
        );
    }

    public Map<String, String> toPropertiesMap() {
        Map<String, String> props = new LinkedHashMap<>();
        props.put("projectName", projectName);
        props.put("configName", configName);
        props.put("basePreset", basePreset != null ? basePreset.name() : "CUSTOM");
        for (HardwareDeviceType type : HardwareDeviceType.values()) {
            props.put("qty." + type.name(), String.valueOf(getQuantity(type)));
            if (customUnitCapex.containsKey(type)) {
                props.put("capex." + type.name(), String.valueOf(customUnitCapex.get(type)));
            }
            if (customMonthlyMaint.containsKey(type)) {
                props.put("maint." + type.name(), String.valueOf(customMonthlyMaint.get(type)));
            }
        }
        return props;
    }

    public static HardwareConfiguration fromPropertiesMap(Map<String, String> props) {
        if (props == null || props.isEmpty()) {
            return fromPreset(SensingTier.HYBRID_SMART);
        }
        String presetRaw = props.getOrDefault("basePreset", "HYBRID_SMART");
        SensingTier preset = null;
        if (!"CUSTOM".equalsIgnoreCase(presetRaw)) {
            try {
                preset = SensingTier.valueOf(presetRaw);
            } catch (IllegalArgumentException ignored) {
                preset = null;
            }
        }
        HardwareConfiguration cfg = new HardwareConfiguration(
                props.getOrDefault("projectName", DEFAULT_PROJECT_NAME),
                props.getOrDefault("configName", preset != null ? preset.getDisplayName() : "Tự thiết kế (Custom)"),
                preset
        );
        for (HardwareDeviceType type : HardwareDeviceType.values()) {
            String qtyRaw = props.get("qty." + type.name());
            if (qtyRaw != null) {
                cfg.setQuantity(type, parseIntSafe(qtyRaw, 0));
            }
            String capexRaw = props.get("capex." + type.name());
            if (capexRaw != null) {
                cfg.setCustomUnitCapex(type, parseLongSafe(capexRaw, type.getDefaultCapexVnd()));
            }
            String maintRaw = props.get("maint." + type.name());
            if (maintRaw != null) {
                cfg.setCustomMonthlyMaint(type, parseLongSafe(maintRaw, type.getDefaultMonthlyMaintenanceVnd()));
            }
        }
        return cfg;
    }

    private static int parseIntSafe(String raw, int fallback) {
        try {
            return Math.max(0, Integer.parseInt(raw.trim()));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static long parseLongSafe(String raw, long fallback) {
        try {
            return Math.max(0L, Long.parseLong(raw.trim()));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static double clamp01(double v) {
        return clamp(v, 0.0, 1.0);
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }
}
