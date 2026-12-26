package com.parking.service;

import com.parking.model.CustomerType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Strategy Pattern #3: Chiến lược cân bằng tải công suất cho trạm sạc xe điện
 * khi tổng nhu cầu sạc vượt ngưỡng chịu tải của trạm biến áp (kW).
 */
public interface EvLoadBalancer {

    record ChargingDemand(
            String spotId,
            String plate,
            CustomerType customerType,
            double batteryPct,
            double maxChargerKw
    ) {}

    record PowerAllocationSnapshot(
            double maxSubstationKw,
            double totalRequestedKw,
            double totalAllocatedKw,
            boolean throttled,
            String strategyKey,
            String strategyName,
            Map<String, Double> allocatedKwBySpot,
            Map<String, Double> requestedKwBySpot
    ) {
        public static PowerAllocationSnapshot empty(double maxSubstationKw, String key, String name) {
            return new PowerAllocationSnapshot(
                    maxSubstationKw, 0.0, 0.0, false, key, name, Map.of(), Map.of());
        }
    }

    PowerAllocationSnapshot allocate(List<ChargingDemand> demands, double maxSubstationKw);

    String getKey();

    String getDisplayName();

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    // --------------------------------------------------- Strategy 1: Priority Weighted Water-Filling

    /**
     * Phân bổ có trọng số theo mức pin còn thiếu và nhóm khách hàng (water-filling lặp để không vượt trần trụ).
     */
    class PriorityWeightedLoadBalancer implements EvLoadBalancer {
        @Override
        public PowerAllocationSnapshot allocate(List<ChargingDemand> demands, double maxSubstationKw) {
            if (demands == null || demands.isEmpty()) {
                return PowerAllocationSnapshot.empty(round1(maxSubstationKw), getKey(), getDisplayName());
            }

            double budget = Math.max(10.0, maxSubstationKw);
            Map<String, Double> requested = new LinkedHashMap<>();
            double totalReq = 0.0;
            for (ChargingDemand d : demands) {
                double kw = Math.max(0.0, d.maxChargerKw());
                requested.put(d.spotId(), round1(kw));
                totalReq += kw;
            }

            Map<String, Double> allocated = new LinkedHashMap<>();
            if (totalReq <= budget + 1e-6) {
                for (ChargingDemand d : demands) {
                    allocated.put(d.spotId(), round1(Math.max(0.0, d.maxChargerKw())));
                }
                return new PowerAllocationSnapshot(
                        round1(budget), round1(totalReq), round1(totalReq),
                        false, getKey(), getDisplayName(), allocated, requested);
            }

            // Tính trọng số ưu tiên: pin thấp, khách VIP/cư dân được ưu tiên; pin >= 85% giảm ưu tiên
            double[] weights = new double[demands.size()];
            double[] alloc = new double[demands.size()];
            boolean[] capped = new boolean[demands.size()];
            for (int i = 0; i < demands.size(); i++) {
                ChargingDemand d = demands.get(i);
                double soc = Math.max(0.0, Math.min(100.0, d.batteryPct()));
                double socFactor = 1.0 + (100.0 - soc) / 100.0;
                double tierFactor = switch (d.customerType() != null ? d.customerType() : CustomerType.TRANSIENT) {
                    case VIP -> 1.35;
                    case RESIDENT -> 1.15;
                    default -> 1.0;
                };
                double taperFactor = soc >= 85.0 ? 0.65 : 1.0;
                weights[i] = Math.max(0.1, socFactor * tierFactor * taperFactor);
            }

            double remainingBudget = budget;
            for (int iter = 0; iter < demands.size(); iter++) {
                double weightSum = 0.0;
                for (int i = 0; i < demands.size(); i++) {
                    if (!capped[i]) weightSum += weights[i];
                }
                if (weightSum <= 0.0 || remainingBudget <= 1e-6) break;

                boolean anyNewlyCapped = false;
                for (int i = 0; i < demands.size(); i++) {
                    if (capped[i]) continue;
                    double share = remainingBudget * (weights[i] / weightSum);
                    double cap = Math.max(0.0, demands.get(i).maxChargerKw());
                    if (share >= cap - 1e-6) {
                        alloc[i] = cap;
                        remainingBudget -= cap;
                        capped[i] = true;
                        anyNewlyCapped = true;
                    }
                }
                if (!anyNewlyCapped) {
                    for (int i = 0; i < demands.size(); i++) {
                        if (!capped[i]) {
                            alloc[i] = remainingBudget * (weights[i] / weightSum);
                        }
                    }
                    remainingBudget = 0.0;
                    break;
                }
            }

            double totalAlloc = 0.0;
            for (int i = 0; i < demands.size(); i++) {
                double val = round1(Math.min(demands.get(i).maxChargerKw(), Math.max(0.0, alloc[i])));
                allocated.put(demands.get(i).spotId(), val);
                totalAlloc += val;
            }
            return new PowerAllocationSnapshot(
                    round1(budget), round1(totalReq), round1(Math.min(budget, totalAlloc)),
                    true, getKey(), getDisplayName(), allocated, requested);
        }

        @Override
        public String getKey() {
            return "PRIORITY";
        }

        @Override
        public String getDisplayName() {
            return "Ưu tiên pin thấp & VIP";
        }
    }

    // --------------------------------------------------- Strategy 2: Equal Proportional Share

    /**
     * Chia tỷ lệ đều cho mọi trụ đang sạc khi tổng nhu cầu vượt ngưỡng trạm điện.
     */
    class EqualShareLoadBalancer implements EvLoadBalancer {
        @Override
        public PowerAllocationSnapshot allocate(List<ChargingDemand> demands, double maxSubstationKw) {
            if (demands == null || demands.isEmpty()) {
                return PowerAllocationSnapshot.empty(round1(maxSubstationKw), getKey(), getDisplayName());
            }

            double budget = Math.max(10.0, maxSubstationKw);
            Map<String, Double> requested = new LinkedHashMap<>();
            double totalReq = 0.0;
            for (ChargingDemand d : demands) {
                double kw = Math.max(0.0, d.maxChargerKw());
                requested.put(d.spotId(), round1(kw));
                totalReq += kw;
            }

            boolean throttled = totalReq > budget + 1e-6;
            double ratio = throttled ? (budget / totalReq) : 1.0;

            Map<String, Double> allocated = new LinkedHashMap<>();
            double totalAlloc = 0.0;
            for (ChargingDemand d : demands) {
                double val = round1(Math.min(d.maxChargerKw(), d.maxChargerKw() * ratio));
                allocated.put(d.spotId(), val);
                totalAlloc += val;
            }
            return new PowerAllocationSnapshot(
                    round1(budget), round1(totalReq), round1(Math.min(budget, totalAlloc)),
                    throttled, getKey(), getDisplayName(), allocated, requested);
        }

        @Override
        public String getKey() {
            return "EQUAL";
        }

        @Override
        public String getDisplayName() {
            return "Chia đều công suất";
        }
    }

    // --------------------------------------------------- Strategy 3: Unlimited (Baseline)

    /**
     * Không điều tiết tải — luôn cấp công suất tối đa của từng trụ (dùng làm mốc đối chiếu).
     */
    class UnlimitedLoadBalancer implements EvLoadBalancer {
        @Override
        public PowerAllocationSnapshot allocate(List<ChargingDemand> demands, double maxSubstationKw) {
            if (demands == null || demands.isEmpty()) {
                return PowerAllocationSnapshot.empty(round1(maxSubstationKw), getKey(), getDisplayName());
            }
            Map<String, Double> requested = new LinkedHashMap<>();
            Map<String, Double> allocated = new LinkedHashMap<>();
            double total = 0.0;
            for (ChargingDemand d : demands) {
                double kw = round1(Math.max(0.0, d.maxChargerKw()));
                requested.put(d.spotId(), kw);
                allocated.put(d.spotId(), kw);
                total += kw;
            }
            return new PowerAllocationSnapshot(
                    round1(maxSubstationKw), round1(total), round1(total),
                    false, getKey(), getDisplayName(), allocated, requested);
        }

        @Override
        public String getKey() {
            return "UNLIMITED";
        }

        @Override
        public String getDisplayName() {
            return "Không giới hạn";
        }
    }
}
