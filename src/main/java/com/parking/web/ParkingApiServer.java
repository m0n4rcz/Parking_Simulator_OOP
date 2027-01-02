package com.parking.web;

import com.parking.economics.AllocationBenchmarkRunner;
import com.parking.economics.FinancialAnalyzer;
import com.parking.economics.ProposalReportExporter;
import com.parking.economics.WhatIfRoiSimulator;
import com.parking.factory.VehicleFactory;
import com.parking.model.AuditLogEntry;
import com.parking.model.BlacklistEntry;
import com.parking.model.CustomerType;
import com.parking.model.HardwareConfiguration;
import com.parking.model.HardwareDeviceType;
import com.parking.model.Incident;
import com.parking.model.OperatorRole;
import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.PaymentMethod;
import com.parking.model.Receipt;
import com.parking.model.Reservation;
import com.parking.model.SensingTier;
import com.parking.model.SpotSize;
import com.parking.model.Subscription;
import com.parking.model.Vehicle;
import com.parking.service.BillingCalculator;
import com.parking.service.EvLoadBalancer;
import com.parking.service.FlatFee;
import com.parking.service.HourlyFee;
import com.parking.service.ParkingService;
import com.parking.service.ProgressiveTieredFee;
import com.parking.service.SimClock;
import com.parking.service.SpotAllocationStrategy;
import com.parking.service.Stats;
import com.parking.vision.JavaPlateRecognizer;
import com.parking.vision.PlateOcrEngine;
import com.parking.vision.SamplePlateGenerator;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * REST API & Static Web Server dùng com.sun.net.httpserver.HttpServer (không thêm dependency ngoài).
 * Kết nối trực tiếp lõi Java ParkingService, Economics, What-If ROI & Proposal Exporter với giao diện Web.
 */
public class ParkingApiServer {
    private static final DateTimeFormatter ISO_SHORT = DateTimeFormatter.ofPattern("HH:mm dd/MM");

    private final ParkingService parkingService;
    private final SimClock simClock;
    private final WebSimulationEngine simEngine;
    private final FinancialAnalyzer financialAnalyzer = new FinancialAnalyzer();
    private final WhatIfRoiSimulator roiSimulator = new WhatIfRoiSimulator();
    private final PlateOcrEngine plateRecognizer = new JavaPlateRecognizer();
    private final HttpServer server;

    private final ProgressiveTieredFee progressiveFee = new ProgressiveTieredFee();
    private final HourlyFee hourlyFee = new HourlyFee();
    private final FlatFee flatFee = new FlatFee();

    private final SpotAllocationStrategy hybridAlloc = new SpotAllocationStrategy.SmartHybridAllocationStrategy();
    private final SpotAllocationStrategy strictAlloc = new SpotAllocationStrategy.StrictSizeAllocationStrategy();
    private final SpotAllocationStrategy bestFitAlloc = new SpotAllocationStrategy.BestFitOverflowAllocationStrategy();

    private final AtomicInteger simRunSeq = new AtomicInteger(0);
    private final CopyOnWriteArrayList<Map<String, Object>> simulationRuns = new CopyOnWriteArrayList<>();
    private final Object guidedCompleteLock = new Object();
    private volatile HardwareConfiguration pendingVisualConfig;
    private volatile WhatIfRoiSimulator.SimulationParameters pendingVisualParams;
    private volatile String pendingVisualFingerprint;

    public ParkingApiServer(ParkingService parkingService,
                            SimClock simClock,
                            WebSimulationEngine simEngine,
                            int port) throws IOException {
        this.parkingService = Objects.requireNonNull(parkingService, "parkingService không được null");
        this.simClock = Objects.requireNonNull(simClock, "simClock không được null");
        this.simEngine = Objects.requireNonNull(simEngine, "simEngine không được null");

        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        this.server.setExecutor(Executors.newFixedThreadPool(8, r -> {
            Thread t = new Thread(r, "parking-http-worker");
            t.setDaemon(true);
            return t;
        }));

        registerRoutes();
        // Chạy 1 lần mô phỏng nền khởi tạo để có mốc Lần #1 khi mở ứng dụng
        recordSimulationRun(parkingService.getHardwareConfig(), parseSimParams(null), "FAST", null);
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(0);
    }

    public int getBoundPort() {
        return server.getAddress().getPort();
    }

    private void registerRoutes() {
        server.createContext("/api/state", this::handleGetState);
        server.createContext("/api/sim/control", this::handleSimControl);
        server.createContext("/api/sim/reset-demo", this::handleResetDemo);
        server.createContext("/api/sim/run-experiment", this::handleRunExperiment);
        server.createContext("/api/sim/finish-guided", this::handleFinishGuided);
        server.createContext("/api/sim/dismiss-guided", this::handleDismissGuided);
        server.createContext("/api/sim/runs", this::handleGetSimRuns);
        server.createContext("/api/checkin", this::handleCheckIn);
        server.createContext("/api/checkout", this::handleCheckOut);
        server.createContext("/api/gate/decision", this::handleGateDecision);
        server.createContext("/api/spot/hardware", this::handleSpotHardware);
        server.createContext("/api/spot/action", this::handleSpotAction);
        server.createContext("/api/policy", this::handlePolicy);
        server.createContext("/api/hardware/apply", this::handleHardwareApply);
        server.createContext("/api/hardware/preset", this::handleHardwarePreset);
        server.createContext("/api/hardware/plans", this::handleHardwarePlans);
        server.createContext("/api/hardware/quick-add-ev", this::handleQuickAddEv);
        server.createContext("/api/roi/compare", this::handleRoiCompare);
        server.createContext("/api/roi/marginal", this::handleRoiMarginal);
        server.createContext("/api/benchmark/allocation", this::handleAllocationBenchmark);
        server.createContext("/api/vision/recognize", this::handleVisionRecognize);
        server.createContext("/api/vision/sample", this::handleVisionSample);
        server.createContext("/api/proposal/html", this::handleProposalHtml);
        server.createContext("/api/proposal/csv", this::handleProposalCsv);
        server.createContext("/api/random-plate", this::handleRandomPlate);
        server.createContext("/", this::handleStatic);
    }

    private void handleGetState(HttpExchange ex) throws IOException {
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, Map.of("error", "GET only"));
            return;
        }
        try {
            sendJson(ex, 200, buildStateSnapshot());
        } catch (RuntimeException e) {
            sendJson(ex, 500, Map.of("error", safeMsg(e)));
        }
    }

    private void handleRandomPlate(HttpExchange ex) throws IOException {
        try {
            String query = ex.getRequestURI().getQuery();
            SpotSize size = SpotSize.MEDIUM;
            boolean ev = false;
            if (query != null) {
                for (String pair : query.split("&")) {
                    String[] kv = pair.split("=", 2);
                    if (kv.length == 2) {
                        if ("size".equals(kv[0])) size = parseSpotSize(kv[1]);
                        if ("ev".equals(kv[0])) ev = "true".equalsIgnoreCase(kv[1]);
                    }
                }
            }
            sendJson(ex, 200, Map.of("plate", VehicleFactory.randomLicensePlate(size, ev)));
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        }
    }

    private void handleSimControl(HttpExchange ex) throws IOException {
        if (!requirePost(ex)) return;
        try {
            Map<String, Object> body = readJson(ex);
            String action = SimpleJson.strNonBlank(body, "action", "");
            String msg = "OK";
            switch (action.toLowerCase()) {
                case "start" -> { simEngine.start(); msg = "Simulation started"; }
                case "pause" -> { simEngine.pause(); msg = "Simulation paused"; }
                case "speed" -> {
                    int speed = SimpleJson.intVal(body, "speed", 1);
                    simEngine.setSpeed(speed);
                    msg = "Speed set to " + simEngine.getSpeed() + "x";
                }
                case "scenario" -> {
                    String scName = SimpleJson.strNonBlank(body, "scenario", "OFFICE_WEEKDAY");
                    simEngine.setScenario(WhatIfRoiSimulator.TrafficScenario.valueOf(scName));
                    msg = "Traffic set to " + simEngine.getScenario().getDisplayName();
                }
                case "demo" -> {
                    String demoType = SimpleJson.strNonBlank(body, "demoType", "ev");
                    msg = simEngine.triggerDemo(demoType);
                }
                case "manual_gate" -> {
                    boolean enabled = SimpleJson.bool(body, "enabled", true);
                    simEngine.setManualGateMode(enabled);
                    if (enabled) {
                        simEngine.setSpeed(1);
                        simEngine.start();
                        msg = "Manual gate on (1x). Barrier opens only when approved.";
                    } else {
                        msg = "Auto gate mode on.";
                    }
                }
                default -> throw new IllegalArgumentException("Invalid action: " + action);
            }
            sendJson(ex, 200, Map.of("ok", true, "message", msg, "sim", simEngine.getTelemetrySnapshot()));
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        }
    }

    private boolean requireAdmin(HttpExchange ex) throws IOException {
        if (parkingService.getCurrentOperatorRole() != OperatorRole.ADMIN) {
            sendJson(ex, 403, Map.of("error", "Admin only."));
            return false;
        }
        return true;
    }

    private void handleRunExperiment(HttpExchange ex) throws IOException {
        if (!requirePost(ex) || !requireAdmin(ex)) return;
        try {
            Map<String, Object> body = readJson(ex);
            String mode = SimpleJson.strNonBlank(body, "mode", "FAST").toUpperCase();
            boolean applyToGarage = SimpleJson.bool(body, "applyToGarage", false);
            HardwareConfiguration cfg = parseHardwareConfig(SimpleJson.mapVal(body, "config"), parkingService.getHardwareConfig());
            WhatIfRoiSimulator.SimulationParameters params = parseSimParams(SimpleJson.mapVal(body, "params"));

            if ("VISUAL".equals(mode)) {
                simEngine.setScenario(params.scenario());
                parkingService.setEvSubstationLimitKw(params.evSubstationLimitKw());
                boolean layoutChanged = parkingService.resizeGarageLayout(
                        params.totalSpots(), params.floorCount(),
                        params.entryLanes(), params.exitLanes(),
                        cfg, simClock.getCurrentTime());
                if (layoutChanged) {
                    synchronized (guidedCompleteLock) {
                        this.pendingVisualConfig = null;
                        this.pendingVisualParams = null;
                        this.pendingVisualFingerprint = null;
                    }
                    simEngine.cancelGuidedRun();
                    simEngine.resetEntitiesForLayoutChange();
                }
                HardwareConfiguration applied = parkingService.getHardwareConfig();
                String fp = computeConfigFingerprint(applied, params);
                synchronized (guidedCompleteLock) {
                    this.pendingVisualConfig = applied.copy();
                    this.pendingVisualParams = params;
                    this.pendingVisualFingerprint = fp;
                }
                simEngine.startGuidedDayRun(applied.getConfigName(), 12, this::completePendingVisualRun);
                sendJson(ex, 200, Map.of(
                        "ok", true,
                        "mode", "VISUAL",
                        "fingerprint", fp,
                        "garageScale", garageScaleMap(),
                        "hardwareConfig", hardwareConfigToMap(applied),
                        "message", String.format("Simulating 1 day (%d bays · %d floors · %d/%d lanes)...",
                                params.totalSpots(), params.floorCount(), params.entryLanes(), params.exitLanes())
                ));
                return;
            }

            if (applyToGarage) {
                parkingService.setEvSubstationLimitKw(params.evSubstationLimitKw());
                boolean layoutChanged = parkingService.resizeGarageLayout(
                        params.totalSpots(), params.floorCount(),
                        params.entryLanes(), params.exitLanes(),
                        cfg, simClock.getCurrentTime());
                if (layoutChanged) {
                    synchronized (guidedCompleteLock) {
                        this.pendingVisualConfig = null;
                        this.pendingVisualParams = null;
                        this.pendingVisualFingerprint = null;
                    }
                    simEngine.cancelGuidedRun();
                    simEngine.resetEntitiesForLayoutChange();
                }
            }
            Map<String, Object> run = recordSimulationRun(cfg, params, "FAST", null);
            sendJson(ex, 200, Map.of(
                    "ok", true,
                    "mode", "FAST",
                    "run", run,
                    "history", simulationRunsSummary(),
                    "message", "Finished Run #" + run.get("runId") + ". Costs updated."
            ));
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        }
    }

    private void handleFinishGuided(HttpExchange ex) throws IOException {
        if (!requirePost(ex)) return;
        try {
            Map<String, Object> run = completePendingVisualRun();
            if (run == null) {
                run = simulationRuns.isEmpty() ? null : simulationRuns.get(0);
            }
            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("ok", true);
            if (run != null) resp.put("run", run);
            resp.put("history", simulationRunsSummary());
            sendJson(ex, 200, resp);
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        }
    }

    private void handleDismissGuided(HttpExchange ex) throws IOException {
        if (!requirePost(ex)) return;
        simEngine.dismissGuidedBanner();
        sendJson(ex, 200, Map.of("ok", true));
    }

    private void handleGetSimRuns(HttpExchange ex) throws IOException {
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, Map.of("error", "GET only"));
            return;
        }
        sendJson(ex, 200, Map.of("ok", true, "runs", new ArrayList<>(simulationRuns)));
    }

    private Map<String, Object> completePendingVisualRun() {
        HardwareConfiguration cfg;
        WhatIfRoiSimulator.SimulationParameters params;
        synchronized (guidedCompleteLock) {
            if (pendingVisualConfig == null || pendingVisualParams == null) {
                return null;
            }
            cfg = pendingVisualConfig;
            params = pendingVisualParams;
            pendingVisualConfig = null;
            pendingVisualParams = null;
            pendingVisualFingerprint = null;
        }
        Map<String, Object> liveStats = simEngine.getGuidedRunSnapshot();
        Map<String, Object> run = recordSimulationRun(cfg, params, "VISUAL", liveStats);
        int runId = (Integer) run.get("runId");
        simEngine.finishGuidedDayRunNow(runId);
        return run;
    }

    private Map<String, Object> recordSimulationRun(HardwareConfiguration cfg,
                                                    WhatIfRoiSimulator.SimulationParameters params,
                                                    String mode,
                                                    Map<String, Object> visualLiveStats) {
        WhatIfRoiSimulator.DetailedSimulationReport rep = roiSimulator.runDetailedSimulation(cfg, params);
        List<WhatIfRoiSimulator.ConfigRoiResult> comparisons = roiSimulator.compareCustomAgainstPresets(cfg, params);
        int runId = simRunSeq.incrementAndGet();
        String fp = computeConfigFingerprint(cfg, params);

        int camQty = cfg.getQuantity(HardwareDeviceType.PGS_SPOT_CAMERA);
        int lockQty = cfg.getQuantity(HardwareDeviceType.SMART_FLOOR_LOCK);
        int evQty = cfg.getQuantity(HardwareDeviceType.EV_CHARGER_MOTO)
                + cfg.getQuantity(HardwareDeviceType.EV_CHARGER_AC)
                + cfg.getQuantity(HardwareDeviceType.EV_CHARGER_DC_FAST);
        String cfgSummary = String.format("%d bays · %d floors · %d/%d lanes · %d kW · %d cameras · %d locks · %d chargers",
                params.totalSpots(), params.floorCount(), params.entryLanes(), params.exitLanes(),
                Math.round(params.evSubstationLimitKw()), camQty, lockQty, evQty);

        Map<String, Object> paramsMap = new LinkedHashMap<>();
        paramsMap.put("scenario", params.scenario().name());
        paramsMap.put("totalSpots", params.totalSpots());
        paramsMap.put("floorCount", params.floorCount());
        paramsMap.put("entryLanes", params.entryLanes());
        paramsMap.put("exitLanes", params.exitLanes());
        paramsMap.put("evSharePct", params.evSharePct());
        paramsMap.put("residentQuotaPct", params.residentQuotaPct());
        paramsMap.put("evSubstationLimitKw", Math.round(params.evSubstationLimitKw()));

        List<Map<String, Object>> hourlyList = new ArrayList<>(rep.hourlyProfile().size());
        for (WhatIfRoiSimulator.HourlySimPoint pt : rep.hourlyProfile()) {
            Map<String, Object> hm = new LinkedHashMap<>();
            hm.put("hour", pt.hour());
            hm.put("arrivals", pt.arrivals());
            hm.put("served", pt.served());
            hm.put("balked", pt.balked());
            hm.put("occupancyPct", pt.occupancyPct());
            hm.put("waitSec", pt.waitSec());
            hourlyList.add(hm);
        }

        Map<String, Object> operational = new LinkedHashMap<>();
        operational.put("simulatedDays", rep.simulatedDays());
        operational.put("arrivalsPerDay", rep.totalArrivalsPerDay());
        operational.put("servedPerDay", rep.servedPerDay());
        operational.put("rejectedPerDay", rep.rejectedPerDay());
        operational.put("balkedPerDay", rep.balkedAtGatePerDay());
        operational.put("avgWaitSec", rep.avgEntryWaitSeconds());
        operational.put("evSessionsPerDay", rep.evSessionsPerDay());
        operational.put("evKwhPerDay", rep.evKwhPerDay());
        operational.put("violationsCaughtPerDay", rep.violationsCaughtPerDay());
        operational.put("violationsMissedPerDay", rep.violationsMissedPerDay());
        operational.put("avgOccPct", rep.avgOccupancyPct());
        operational.put("peakOccPct", rep.peakOccupancyPct());
        operational.put("hourlyProfile", hourlyList);
        if (visualLiveStats != null) {
            operational.put("visualLiveServed", visualLiveStats.getOrDefault("liveServed", 0));
            operational.put("visualLiveBalked", visualLiveStats.getOrDefault("liveBalked", 0));
            operational.put("visualLiveEvKwh", visualLiveStats.getOrDefault("liveEvKwh", 0.0));
            operational.put("visualLiveRevenue", visualLiveStats.getOrDefault("liveRevenue", 0L));
        }

        Map<String, Object> financial = new LinkedHashMap<>();
        financial.put("transientRev", rep.monthlyTransientRevVnd());
        financial.put("subRev", rep.monthlySubRevVnd());
        financial.put("evRev", rep.monthlyEvRevVnd());
        financial.put("violationRev", rep.monthlyViolationRevVnd());
        financial.put("monthlyGross", rep.monthlyGrossRevenueVnd());
        financial.put("staffCost", rep.monthlyStaffCostVnd());
        financial.put("floorElecCost", rep.monthlyFloorElecCostVnd());
        financial.put("evCogs", rep.monthlyEvCogsVnd());
        financial.put("maintCost", rep.monthlyMaintCostVnd());
        financial.put("gatewayCost", rep.monthlyGatewayCostVnd());
        financial.put("monthlyOpex", rep.monthlyOpexVnd());
        financial.put("monthlyLeakage", rep.monthlyLeakageVnd());
        financial.put("monthlyNet", rep.monthlyNetProfitVnd());
        financial.put("annualRoiPct", rep.annualRoiPct());
        financial.put("paybackMonths", rep.paybackMonths());
        financial.put("cashflow36m", rep.cumulativeCashflow36m());

        List<Map<String, Object>> compRows = new ArrayList<>();
        for (WhatIfRoiSimulator.ConfigRoiResult r : comparisons) {
            compRows.add(roiResultToMap(r));
        }

        Map<String, Object> run = new LinkedHashMap<>();
        run.put("runId", runId);
        run.put("time", simClock.format("HH:mm dd/MM"));
        run.put("mode", mode);
        run.put("modeLabel", "VISUAL".equals(mode) ? "Live demo + 12-day est." : "Fast 12-day est.");
        run.put("fingerprint", fp);
        run.put("configName", cfg.getConfigName());
        run.put("configSummary", cfgSummary);
        run.put("params", paramsMap);
        run.put("capex", rep.capexVnd());
        run.put("monthlyMaint", rep.monthlyMaintVnd());
        run.put("operational", operational);
        run.put("financial", financial);
        run.put("comparisons", compRows);

        synchronized (simulationRuns) {
            simulationRuns.add(0, run);
            while (simulationRuns.size() > 12) {
                simulationRuns.remove(simulationRuns.size() - 1);
            }
        }

        if (runId > 1) {
            simEngine.pushLog("INFO", String.format(
                    "Finished Run #%d (%s): %d/day, %d left, %,.1f M/mo profit.",
                    runId, "VISUAL".equals(mode) ? "live + 12-day" : "fast 12-day",
                    rep.servedPerDay(), rep.balkedAtGatePerDay(), rep.monthlyNetProfitVnd() / 1e6));
        }
        return run;
    }

    private List<Map<String, Object>> simulationRunsSummary() {
        List<Map<String, Object>> list = new ArrayList<>(simulationRuns.size());
        for (Map<String, Object> r : simulationRuns) {
            @SuppressWarnings("unchecked")
            Map<String, Object> op = (Map<String, Object>) r.get("operational");
            @SuppressWarnings("unchecked")
            Map<String, Object> fin = (Map<String, Object>) r.get("financial");
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("runId", r.get("runId"));
            s.put("time", r.get("time"));
            s.put("mode", r.get("mode"));
            s.put("modeLabel", r.get("modeLabel"));
            s.put("fingerprint", r.get("fingerprint"));
            s.put("configName", r.get("configName"));
            s.put("configSummary", r.get("configSummary"));
            s.put("capex", r.get("capex"));
            s.put("servedPerDay", op.get("servedPerDay"));
            s.put("balkedPerDay", op.get("balkedPerDay"));
            s.put("evKwhPerDay", op.get("evKwhPerDay"));
            s.put("monthlyOpex", fin.get("monthlyOpex"));
            s.put("monthlyNet", fin.get("monthlyNet"));
            s.put("paybackMonths", fin.get("paybackMonths"));
            list.add(s);
        }
        return list;
    }

    private static String computeConfigFingerprint(HardwareConfiguration cfg, WhatIfRoiSimulator.SimulationParameters p) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (HardwareDeviceType t : HardwareDeviceType.values()) {
            if (!first) sb.append(',');
            first = false;
            sb.append(t.name()).append(':')
              .append(cfg.getQuantity(t)).append(':')
              .append(cfg.getUnitCapex(t)).append(':')
              .append(cfg.getUnitMonthlyMaint(t));
        }
        sb.append("|s=").append(p.totalSpots())
          .append(",f=").append(p.floorCount())
          .append(",en=").append(p.entryLanes())
          .append(",ex=").append(p.exitLanes())
          .append(",ev=").append(p.evSharePct())
          .append(",q=").append(p.residentQuotaPct())
          .append(",sc=").append(p.scenario().name())
          .append(",kw=").append(Math.round(p.evSubstationLimitKw()));
        return sb.toString();
    }

    private void handleResetDemo(HttpExchange ex) throws IOException {
        if (!requirePost(ex) || !requireAdmin(ex)) return;
        try {
            LocalDateTime now = LocalDateTime.now();
            synchronized (guidedCompleteLock) {
                this.pendingVisualConfig = null;
                this.pendingVisualParams = null;
                this.pendingVisualFingerprint = null;
            }
            synchronized (simulationRuns) {
                simulationRuns.clear();
            }
            simEngine.clearForDemoReset();
            simClock.setCurrentTime(now);
            parkingService.resetSimulationToZero(now);
            sendJson(ex, 200, Map.of(
                    "ok", true,
                    "message", "Simulation reset to 0 (VIP & Residents kept).",
                    "state", buildStateSnapshot()
            ));
        } catch (RuntimeException e) {
            sendJson(ex, 500, Map.of("error", safeMsg(e)));
        }
    }

    private void handleQuickAddEv(HttpExchange ex) throws IOException {
        if (!requirePost(ex) || !requireAdmin(ex)) return;
        try {
            Map<String, Object> body = readJson(ex);
            boolean fastDc = SimpleJson.bool(body, "fastDc", true);
            ParkingSpot spot = parkingService.quickInstallEvChargerOnAvailableBay(fastDc, simClock.getCurrentTime());
            String label = fastDc ? "60kW fast charger" : "22kW charger";
            String msg = "Added " + label + " at " + spot.getSpotId() + " (Floor " + spot.getFloor() + ").";
            simEngine.setCustomDecision("ok", msg, "—", spot.getSpotId(), spot.getFloor(), List.of(msg));
            simEngine.pushLog("IN", msg);
            sendJson(ex, 200, Map.of(
                    "ok", true,
                    "message", msg,
                    "spotId", spot.getSpotId(),
                    "floor", spot.getFloor()
            ));
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        }
    }

    private void handleCheckIn(HttpExchange ex) throws IOException {
        if (!requirePost(ex)) return;
        try {
            Map<String, Object> body = readJson(ex);
            String rawPlate = SimpleJson.strNonBlank(body, "plate", "");
            if (rawPlate.isEmpty()) throw new IllegalArgumentException("Please enter a license plate.");
            SpotSize size = parseSpotSize(SimpleJson.strNonBlank(body, "size", "MEDIUM"));
            boolean ev = SimpleJson.bool(body, "electric", false);
            String code = SimpleJson.strNonBlank(body, "cardOrBooking", "");
            String preferredSpotId = SimpleJson.strNonBlank(body, "preferredSpotId", null);
            boolean animate = SimpleJson.bool(body, "animate", true);

            Vehicle vehicle = VehicleFactory.createVehicle(size, rawPlate, ev);
            String booking = code.toUpperCase().startsWith("BK-") ? code : null;
            String card = (booking == null && !code.isEmpty()) ? code : null;

            if (animate && preferredSpotId == null) {
                var matchedSub = parkingService.findSubscriptionByPlate(rawPlate).orElse(null);
                boolean isVip = code.toUpperCase().startsWith("VIP-")
                        || (matchedSub != null && matchedSub.getCustomerType() == CustomerType.VIP);
                boolean isRes = isVip || matchedSub != null || code.toUpperCase().startsWith("RES-");
                CustomerType ct = booking != null ? CustomerType.PRE_BOOKING
                        : (isVip ? CustomerType.VIP : (isRes ? CustomerType.RESIDENT : CustomerType.TRANSIENT));
                boolean spawned = simEngine.spawnManualEntry(vehicle, ct, card, booking, null, isRes, false);
                sendJson(ex, 200, Map.of(
                        "ok", spawned,
                        "message", spawned ? "Xe " + vehicle.getLicensePlate() + " heading to entry gate."
                                : "Vehicle is already moving on the map."
                ));
                return;
            }

            ParkingService.CheckInOutcome out = parkingService.checkInDetailed(new ParkingService.CheckInRequest(
                    vehicle, simClock.getCurrentTime(), card, booking, preferredSpotId, false, true));
            simEngine.pushLog(out.success() ? "IN" : "ERR", out.message());
            sendJson(ex, out.success() ? 200 : 400, Map.of(
                    "ok", out.success(),
                    "message", out.message(),
                    "spotId", out.assignedSpot() != null ? out.assignedSpot().getSpotId() : "",
                    "gateActionTag", out.gateActionTag()
            ));
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        }
    }

    private void handleGateDecision(HttpExchange ex) throws IOException {
        if (!requirePost(ex)) return;
        try {
            Map<String, Object> body = readJson(ex);
            long entityId = SimpleJson.longVal(body, "entityId", 0L);
            boolean approve = SimpleJson.bool(body, "approve", true);
            Map<String, Object> result = simEngine.decidePendingGate(entityId, approve);
            sendJson(ex, Boolean.TRUE.equals(result.get("ok")) ? 200 : 400, result);
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        }
    }

    private void handleCheckOut(HttpExchange ex) throws IOException {
        if (!requirePost(ex)) return;
        try {
            Map<String, Object> body = readJson(ex);
            String query = SimpleJson.strNonBlank(body, "query", "");
            if (query.isEmpty()) throw new IllegalArgumentException("Enter plate, bay ID, or ticket ID.");
            ParkingSession session = parkingService.findSessionForQuery(query);
            if (session == null) throw new IllegalArgumentException("No parked car matching \"" + query + "\".");

            boolean animate = SimpleJson.bool(body, "animate", false);
            if (animate) {
                boolean spawned = simEngine.spawnManualExit(session, false);
                sendJson(ex, 200, Map.of(
                        "ok", spawned,
                        "message", spawned ? "Xe " + session.getLicensePlate() + " heading to exit gate."
                                : "Vehicle is already moving on the map."
                ));
                return;
            }

            PaymentMethod pm = parsePaymentMethod(SimpleJson.strNonBlank(body, "paymentMethod",
                    (session.getCustomerType() == CustomerType.RESIDENT || session.getCustomerType() == CustomerType.VIP)
                            ? "MONTHLY_PASS" : "QR_TRANSFER"));
            String voucher = SimpleJson.strNonBlank(body, "voucherCode", session.getVoucherCode());
            boolean lostTicket = SimpleJson.bool(body, "lostTicket", false);
            boolean forceUnlock = SimpleJson.bool(body, "forceUnlock", false);
            String reason = SimpleJson.strNonBlank(body, "reason", null);

            ParkingService.CheckOutOutcome out = parkingService.checkOutDetailed(new ParkingService.CheckOutRequest(
                    session.getLicensePlate(), simClock.getCurrentTime(), null, voucher,
                    lostTicket, pm, forceUnlock, parkingService.getCurrentOperatorRole(), reason));
            simEngine.pushLog(out.success() ? "OUT" : "ERR", out.message());

            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("ok", out.success());
            resp.put("blockedByVehicleLock", out.blockedByVehicleLock());
            resp.put("message", out.message());
            if (out.receipt() != null) {
                resp.put("receipt", receiptToMap(out.receipt()));
            }
            sendJson(ex, out.success() ? 200 : 400, resp);
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        }
    }

    private void handleSpotHardware(HttpExchange ex) throws IOException {
        if (!requirePost(ex) || !requireAdmin(ex)) return;
        try {
            Map<String, Object> body = readJson(ex);
            String spotId = SimpleJson.strNonBlank(body, "spotId", "");
            boolean ev = SimpleJson.bool(body, "evCharger", false);
            boolean dc = SimpleJson.bool(body, "fastDc", false);
            boolean lock = SimpleJson.bool(body, "floorLock", false);
            boolean pgs = SimpleJson.bool(body, "pgsCamera", false);

            ParkingSpot spot = parkingService.configureSpotHardware(spotId, ev, dc, lock, pgs, simClock.getCurrentTime());
            simEngine.pushLog("INFO", "Updated bay " + spot.getSpotId()
                    + " (Sạc: " + (spot.hasEvCharger() ? (spot.isEvFastDcCharger() ? "DC 60kW" : "AC 22kW") : "không")
                    + ", Khóa: " + (spot.hasFloorLock() ? "bật" : "tắt")
                    + ", Camera ô: " + (spot.hasPgsCamera() ? "bật" : "tắt") + ").");
            sendJson(ex, 200, Map.of(
                    "ok", true,
                    "message", "Saved devices at " + spot.getSpotId() + ".",
                    "spot", spotToMap(spot)
            ));
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        }
    }

    private void handleSpotAction(HttpExchange ex) throws IOException {
        if (!requirePost(ex)) return;
        try {
            Map<String, Object> body = readJson(ex);
            String action = SimpleJson.strNonBlank(body, "action", "");
            String spotId = SimpleJson.strNonBlank(body, "spotId", "");
            String plate = SimpleJson.strNonBlank(body, "plate", "");
            LocalDateTime now = simClock.getCurrentTime();
            String msg;
            switch (action.toLowerCase()) {
                case "maintenance" -> {
                    boolean enabled = SimpleJson.bool(body, "enabled", true);
                    parkingService.toggleSpotMaintenance(spotId, enabled, now,
                            SimpleJson.strNonBlank(body, "reason", enabled ? "Maintenance on" : "Maintenance done"));
                    msg = enabled ? "Set maintenance at " + spotId : "Reopened " + spotId;
                }
                case "ev_toggle" -> {
                    boolean active = parkingService.swipeEvChargingCard(spotId, now);
                    msg = active ? "Charging started at " + spotId : "Charging stopped at " + spotId;
                }
                case "pay_on_foot" -> throw new IllegalStateException("Pay-on-foot is disabled. Please pay at exit gate.");
                case "vehicle_lock" -> {
                    boolean locked = SimpleJson.bool(body, "enabled", true);
                    String target = plate.isEmpty() ? spotId : plate;
                    parkingService.toggleVehicleLock(target, locked, now,
                            SimpleJson.strNonBlank(body, "reason", locked ? "Lock on" : "Lock off"));
                    msg = locked ? "Locked " + target : "Unlocked " + target;
                }
                case "sub_lock" -> {
                    long subId = SimpleJson.longVal(body, "subId", 0L);
                    boolean locked = SimpleJson.bool(body, "enabled", true);
                    parkingService.toggleSubscriptionVehicleLock(subId, locked, now);
                    msg = locked ? "Locked pass #" + subId : "Unlocked pass #" + subId;
                }
                case "resolve_incident" -> {
                    long incId = SimpleJson.longVal(body, "incidentId", 0L);
                    parkingService.resolveIncident(incId, SimpleJson.strNonBlank(body, "reason", "Resolved"), now);
                    msg = "Closed alert #" + incId;
                }
                case "add_blacklist" -> {
                    if (parkingService.getCurrentOperatorRole() != OperatorRole.ADMIN) {
                        throw new SecurityException("Only Admin can edit blacklist.");
                    }
                    parkingService.addToBlacklist(plate, SimpleJson.strNonBlank(body, "reason", "Rule violation"), now);
                    msg = "Blocked " + plate + ".";
                }
                case "remove_blacklist" -> {
                    if (parkingService.getCurrentOperatorRole() != OperatorRole.ADMIN) {
                        throw new SecurityException("Only Admin can edit blacklist.");
                    }
                    parkingService.removeFromBlacklist(plate, now);
                    msg = "Unblocked " + plate + ".";
                }
                case "flag_violation" -> {
                    parkingService.flagManualViolation(spotId, plate, now);
                    msg = "Flagged " + (plate.isEmpty() ? spotId : plate) + " at " + spotId + " with fine.";
                }
                default -> throw new IllegalArgumentException("Invalid action: " + action);
            }
            simEngine.pushLog("INFO", msg);
            sendJson(ex, 200, Map.of("ok", true, "message", msg));
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        }
    }

    private void handlePolicy(HttpExchange ex) throws IOException {
        if (!requirePost(ex)) return;
        try {
            Map<String, Object> body = readJson(ex);
            String fee = SimpleJson.str(body, "feeStrategy", null);
            if (fee != null) {
                switch (fee.toUpperCase()) {
                    case "PROGRESSIVE" -> parkingService.setFeeStrategy(progressiveFee);
                    case "HOURLY" -> parkingService.setFeeStrategy(hourlyFee);
                    case "FLAT" -> parkingService.setFeeStrategy(flatFee);
                }
            }
            String alloc = SimpleJson.str(body, "allocationStrategy", null);
            if (alloc != null) {
                switch (alloc.toUpperCase()) {
                    case "HYBRID" -> parkingService.setAllocationStrategy(hybridAlloc);
                    case "STRICT" -> parkingService.setAllocationStrategy(strictAlloc);
                    case "BEST_FIT" -> parkingService.setAllocationStrategy(bestFitAlloc);
                }
            }
            if (body.containsKey("floor3EcoMode")) {
                parkingService.toggleFloor3EcoMode(SimpleJson.bool(body, "floor3EcoMode", false), simClock.getCurrentTime());
            }
            String role = SimpleJson.str(body, "operatorRole", null);
            if (role != null) {
                parkingService.setCurrentOperatorRole(OperatorRole.valueOf(role.toUpperCase()));
            }
            if (body.containsKey("residentQuotaHold")) {
                parkingService.setResidentQuotaHold(SimpleJson.intVal(body, "residentQuotaHold", 4));
            }
            if (body.containsKey("dynamicPricingEnabled")) {
                parkingService.setDynamicPricingEnabled(SimpleJson.bool(body, "dynamicPricingEnabled", false));
            }
            if (body.containsKey("evLimitKw")) {
                parkingService.setEvSubstationLimitKw(SimpleJson.doubleVal(body, "evLimitKw", ParkingService.DEFAULT_EV_SUBSTATION_LIMIT_KW));
            }
            String evBal = SimpleJson.str(body, "evLoadStrategy", null);
            if (evBal != null) {
                switch (evBal.toUpperCase()) {
                    case "PRIORITY" -> parkingService.setEvLoadBalancer(new EvLoadBalancer.PriorityWeightedLoadBalancer());
                    case "EQUAL" -> parkingService.setEvLoadBalancer(new EvLoadBalancer.EqualShareLoadBalancer());
                    case "UNLIMITED" -> parkingService.setEvLoadBalancer(new EvLoadBalancer.UnlimitedLoadBalancer());
                }
            }
            if (body.containsKey("activeFloorCount") || body.containsKey("enableResident")
                    || body.containsKey("enableVip") || body.containsKey("enablePreBooking")) {
                int fl = SimpleJson.intVal(body, "activeFloorCount", parkingService.getActiveFloorCount());
                boolean enRes = SimpleJson.bool(body, "enableResident", parkingService.isEnableResidentGroup());
                boolean enVip = SimpleJson.bool(body, "enableVip", parkingService.isEnableVipGroup());
                boolean enBook = SimpleJson.bool(body, "enablePreBooking", parkingService.isEnablePreBookingGroup());
                parkingService.configureGarageProfile(fl, enRes, enVip, enBook, simClock.getCurrentTime());
            }
            sendJson(ex, 200, Map.of("ok", true, "message", "Settings saved."));
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        }
    }

    private void handleHardwareApply(HttpExchange ex) throws IOException {
        if (!requirePost(ex) || !requireAdmin(ex)) return;
        try {
            Map<String, Object> body = readJson(ex);
            HardwareConfiguration cfg = parseHardwareConfig(body, parkingService.getHardwareConfig());
            boolean syncSpots = SimpleJson.bool(body, "syncPhysicalSpots", true);
            Map<String, Object> paramsMap = SimpleJson.mapVal(body, "params");
            boolean hasScale = paramsMap != null
                    || body.containsKey("totalSpots") || body.containsKey("floorCount")
                    || body.containsKey("entryLanes") || body.containsKey("exitLanes");
            String msg;
            if (syncSpots && hasScale) {
                Map<String, Object> src = paramsMap != null ? paramsMap : body;
                WhatIfRoiSimulator.SimulationParameters p = parseSimParams(src);
                parkingService.setEvSubstationLimitKw(p.evSubstationLimitKw());
                boolean layoutChanged = parkingService.resizeGarageLayout(
                        p.totalSpots(), p.floorCount(), p.entryLanes(), p.exitLanes(),
                        cfg, simClock.getCurrentTime());
                if (layoutChanged) {
                    synchronized (guidedCompleteLock) {
                        this.pendingVisualConfig = null;
                        this.pendingVisualParams = null;
                        this.pendingVisualFingerprint = null;
                    }
                    simEngine.cancelGuidedRun();
                    simEngine.resetEntitiesForLayoutChange();
                }
                msg = String.format("Applied to map (%d bays · %d floors · %d/%d lanes).",
                        parkingService.getAllSpots().size(),
                        parkingService.getConfiguredFloorCount(),
                        parkingService.getEntryLaneCount(),
                        parkingService.getExitLaneCount());
            } else {
                parkingService.applyHardwareConfigurationToGarage(cfg, syncSpots, simClock.getCurrentTime());
                msg = "Applied devices to map.";
            }
            simEngine.pushLog("INFO", "Applied plan \"" + cfg.getConfigName() + "\" (chi phí đầu tư "
                    + String.format("%,d ₫", parkingService.getHardwareConfig().computeTotalCapex()) + ").");
            sendJson(ex, 200, Map.of(
                    "ok", true,
                    "message", msg,
                    "garageScale", garageScaleMap(),
                    "hardwareConfig", hardwareConfigToMap(parkingService.getHardwareConfig()),
                    "capabilities", capabilitiesToMap(parkingService.getHardwareCapabilities())
            ));
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        }
    }

    private void handleHardwarePreset(HttpExchange ex) throws IOException {
        if (!requirePost(ex) || !requireAdmin(ex)) return;
        try {
            Map<String, Object> body = readJson(ex);
            SensingTier tier = SensingTier.valueOf(SimpleJson.strNonBlank(body, "tier", "HYBRID_SMART"));
            int spots = SimpleJson.intVal(body, "totalSpots", 60);
            int floors = SimpleJson.intVal(body, "floorCount", 3);
            int entryLanes = SimpleJson.intVal(body, "entryLanes", 2);
            int exitLanes = SimpleJson.intVal(body, "exitLanes", 2);
            boolean syncSpots = SimpleJson.bool(body, "syncPhysicalSpots", false);

            HardwareConfiguration cfg = (spots == 60 && floors == 3 && entryLanes == 2 && exitLanes == 2)
                    ? HardwareConfiguration.fromPreset(tier)
                    : HardwareConfiguration.fromPresetScaled(tier, spots, floors, entryLanes, exitLanes);
            HardwareConfiguration existing = parkingService.getHardwareConfig();
            cfg.setProjectName(SimpleJson.strNonBlank(body, "projectName", existing.getProjectName()));
            cfg.copyPricingFrom(existing);
            String msg = "";
            if (syncSpots) {
                boolean layoutChanged = parkingService.resizeGarageLayout(
                        spots, floors, entryLanes, exitLanes, cfg, simClock.getCurrentTime());
                if (layoutChanged) {
                    synchronized (guidedCompleteLock) {
                        this.pendingVisualConfig = null;
                        this.pendingVisualParams = null;
                        this.pendingVisualFingerprint = null;
                    }
                    simEngine.cancelGuidedRun();
                    simEngine.resetEntitiesForLayoutChange();
                }
                HardwareConfiguration applied = parkingService.getHardwareConfig();
                int camQty = applied.getQuantity(HardwareDeviceType.PGS_SPOT_CAMERA);
                int lockQty = applied.getQuantity(HardwareDeviceType.SMART_FLOOR_LOCK);
                int evQty = applied.getQuantity(HardwareDeviceType.EV_CHARGER_MOTO)
                        + applied.getQuantity(HardwareDeviceType.EV_CHARGER_AC)
                        + applied.getQuantity(HardwareDeviceType.EV_CHARGER_DC_FAST);
                String planLabel = tier.getDisplayName();
                msg = String.format("Applied %s (%d cameras · %d locks · %d chargers).",
                        planLabel, camQty, lockQty, evQty);
                simEngine.pushLog("INFO", msg);
                cfg = applied;
            }
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("ok", true);
            if (!msg.isEmpty()) res.put("message", msg);
            res.put("hardwareConfig", hardwareConfigToMap(cfg));
            res.put("capabilities", capabilitiesToMap(cfg.computeCapabilities(spots, floors, entryLanes, exitLanes)));
            sendJson(ex, 200, res);
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        }
    }

    private void handleHardwarePlans(HttpExchange ex) throws IOException {
        if (!requirePost(ex)) return;
        try {
            Map<String, Object> body = readJson(ex);
            WhatIfRoiSimulator.SimulationParameters params = parseSimParams(SimpleJson.mapVal(body, "params"));
            HardwareConfiguration current = parkingService.getHardwareConfig();
            List<WhatIfRoiSimulator.ConfigRoiResult> results = roiSimulator.compareCustomAgainstPresets(current, params);
            SensingTier activeTier = current.getBasePreset();
            SensingTier[] tiers = SensingTier.values();
            List<Map<String, Object>> plans = new ArrayList<>();
            for (int i = 0; i < tiers.length && i < results.size(); i++) {
                SensingTier tier = tiers[i];
                HardwareConfiguration cfg = (params.totalSpots() == 60 && params.floorCount() == 3
                        && params.entryLanes() == 2 && params.exitLanes() == 2)
                        ? HardwareConfiguration.fromPreset(tier)
                        : HardwareConfiguration.fromPresetScaled(tier, params.totalSpots(), params.floorCount(),
                        params.entryLanes(), params.exitLanes());
                cfg.copyPricingFrom(current);
                WhatIfRoiSimulator.ConfigRoiResult r = results.get(i);
                Map<String, Integer> qtys = new LinkedHashMap<>();
                for (HardwareDeviceType t : HardwareDeviceType.values()) {
                    qtys.put(t.name(), cfg.getQuantity(t));
                }
                String label = tier.getDisplayName();
                Map<String, Object> pm = new LinkedHashMap<>();
                pm.put("tier", tier.name());
                pm.put("name", label);
                pm.put("recommended", r.recommended());
                pm.put("active", activeTier == tier);
                pm.put("capex", r.capexVnd());
                pm.put("monthlyGross", r.monthlyGrossRevenueVnd());
                pm.put("monthlyOpex", r.monthlyOpexVnd());
                pm.put("monthlyNet", r.monthlyNetProfitVnd());
                pm.put("paybackMonths", Math.round(r.paybackMonths() * 10.0) / 10.0);
                pm.put("avgWaitSec", Math.round(r.avgEntryWaitSeconds() * 10.0) / 10.0);
                pm.put("totalSpots", params.totalSpots());
                pm.put("floorCount", params.floorCount());
                pm.put("quantities", qtys);
                plans.add(pm);
            }
            sendJson(ex, 200, Map.of("ok", true, "plans", plans));
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        }
    }

    private void handleAllocationBenchmark(HttpExchange ex) throws IOException {
        if (!requirePost(ex)) return;
        try {
            Map<String, Object> body = readJson(ex);
            int vehicleCount = SimpleJson.intVal(body, "vehicleCount", 300);
            int floorCount = SimpleJson.intVal(body, "floorCount", 3);
            int evSharePct = SimpleJson.intVal(body, "evSharePct", 28);
            int residentHold = SimpleJson.intVal(body, "residentHold", 4);
            boolean enableResident = SimpleJson.bool(body, "enableResident", true);
            boolean enableVip = SimpleJson.bool(body, "enableVip", false);
            boolean enablePreBooking = SimpleJson.bool(body, "enablePreBooking", false);
            long seed = SimpleJson.longVal(body, "seed", 2026L);
            AllocationBenchmarkRunner.BenchmarkReport report = AllocationBenchmarkRunner.run(
                    new AllocationBenchmarkRunner.BenchmarkConfig(
                            vehicleCount, floorCount, evSharePct, residentHold,
                            enableResident, enableVip, enablePreBooking, seed));
            List<Map<String, Object>> rows = new ArrayList<>();
            for (AllocationBenchmarkRunner.BenchmarkResult r : report.results()) {
                Map<String, Object> rm = new LinkedHashMap<>();
                rm.put("strategyKey", r.strategyKey());
                rm.put("strategyName", r.strategyName());
                rm.put("servedCount", r.servedCount());
                rm.put("rejectedCount", r.rejectedCount());
                rm.put("serviceRatePct", r.serviceRatePct());
                rm.put("avgOccupancyPct", r.avgOccupancyPct());
                rm.put("peakOccupancyPct", r.peakOccupancyPct());
                rm.put("evChargedCount", r.evChargedCount());
                rm.put("motoSharedSavedCarBays", r.motoSharedSavedCarBays());
                rm.put("estimatedRevenueVnd", r.estimatedRevenueVnd());
                rows.add(rm);
            }
            Map<String, Object> rep = new LinkedHashMap<>();
            rep.put("vehicleCount", report.vehicleCount());
            rep.put("floorCount", report.floorCount());
            rep.put("totalSpots", report.totalSpots());
            rep.put("seed", report.seed());
            rep.put("evSharePct", report.evSharePct());
            rep.put("residentHold", report.residentHold());
            rep.put("enableResident", report.enableResident());
            rep.put("enableVip", report.enableVip());
            rep.put("enablePreBooking", report.enablePreBooking());
            rep.put("summaryText", report.summaryText());
            rep.put("results", rows);
            sendJson(ex, 200, Map.of("ok", true, "report", rep));
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        }
    }

    private void handleVisionRecognize(HttpExchange ex) throws IOException {
        if (!requirePost(ex)) return;
        try {
            Map<String, Object> body = readJson(ex);
            String rawB64 = SimpleJson.strNonBlank(body, "imageBase64", "");
            if (rawB64.isEmpty()) throw new IllegalArgumentException("No image data provided.");
            int comma = rawB64.indexOf(',');
            String pureB64 = comma >= 0 ? rawB64.substring(comma + 1) : rawB64;
            byte[] imgBytes = Base64.getDecoder().decode(pureB64.replaceAll("\\s+", ""));
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(imgBytes));
            if (img == null) throw new IllegalArgumentException("Unsupported image format.");
            if (img.getWidth() > 8000 || img.getHeight() > 8000
                    || (long) img.getWidth() * img.getHeight() > 25_000_000L) {
                throw new IllegalArgumentException("Image too large (max 8000px / 25MP).");
            }

            PlateOcrEngine.RecognitionResult res = plateRecognizer.recognize(img);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("recognized", res.recognized());
            out.put("plate", res.plate());
            out.put("confidencePct", res.confidencePct());
            out.put("plateStyle", res.plateStyle());
            out.put("plateColor", res.plateColor());
            out.put("croppedPlateDataUrl", res.croppedPlateDataUrl());
            out.put("elapsedMs", res.elapsedMs());
            out.put("note", res.note());
            sendJson(ex, 200, out);
        } catch (IOException | RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        }
    }

    private void handleVisionSample(HttpExchange ex) throws IOException {
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, Map.of("error", "GET only"));
            return;
        }
        Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
        String kind = q.getOrDefault("kind", "car");
        SamplePlateGenerator.SamplePlate sample = SamplePlateGenerator.generate(kind);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("kind", sample.kind());
        out.put("vehicleSize", sample.vehicleSize());
        out.put("electric", sample.electric());
        out.put("imageDataUrl", sample.toPngDataUrl());
        sendJson(ex, 200, out);
    }

    private void handleRoiCompare(HttpExchange ex) throws IOException {
        if (!requirePost(ex)) return;
        try {
            Map<String, Object> body = readJson(ex);
            WhatIfRoiSimulator.SimulationParameters params = parseSimParams(SimpleJson.mapVal(body, "params"));
            HardwareConfiguration cfg = parseHardwareConfig(SimpleJson.mapVal(body, "config"), parkingService.getHardwareConfig());
            List<WhatIfRoiSimulator.ConfigRoiResult> results = roiSimulator.compareCustomAgainstPresets(cfg, params);
            List<Map<String, Object>> rows = new ArrayList<>();
            for (WhatIfRoiSimulator.ConfigRoiResult r : results) rows.add(roiResultToMap(r));
            sendJson(ex, 200, Map.of("ok", true, "results", rows,
                    "capabilities", capabilitiesToMap(cfg.computeCapabilities(
                            params.totalSpots(), params.floorCount(), params.entryLanes(), params.exitLanes()))));
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        }
    }

    private void handleRoiMarginal(HttpExchange ex) throws IOException {
        if (!requirePost(ex)) return;
        try {
            Map<String, Object> body = readJson(ex);
            WhatIfRoiSimulator.SimulationParameters params = parseSimParams(SimpleJson.mapVal(body, "params"));
            HardwareConfiguration cfg = parseHardwareConfig(SimpleJson.mapVal(body, "config"), parkingService.getHardwareConfig());
            HardwareDeviceType type = HardwareDeviceType.valueOf(
                    SimpleJson.strNonBlank(body, "deviceType", HardwareDeviceType.EV_CHARGER_DC_FAST.name()));
            int deltaQty = Math.max(1, SimpleJson.intVal(body, "deltaQty", 1));

            WhatIfRoiSimulator.MarginalDeviceImpact impact = roiSimulator.evaluateMarginalDeviceImpact(cfg, params, type, deltaQty);
            List<Map<String, Object>> topRecs = new ArrayList<>();
            HardwareDeviceType[] candidates = {
                    HardwareDeviceType.LPR_CAMERA, HardwareDeviceType.HIGH_SPEED_BARRIER,
                    HardwareDeviceType.PAY_ON_FOOT_KIOSK, HardwareDeviceType.EV_CHARGER_AC,
                    HardwareDeviceType.EV_CHARGER_DC_FAST, HardwareDeviceType.ECO_LIGHTING_CONTROLLER
            };
            List<WhatIfRoiSimulator.MarginalDeviceImpact> list = new ArrayList<>();
            for (HardwareDeviceType c : candidates) {
                int step = (c == HardwareDeviceType.LPR_CAMERA || c == HardwareDeviceType.HIGH_SPEED_BARRIER) ? 2 : 1;
                list.add(roiSimulator.evaluateMarginalDeviceImpact(cfg, params, c, step));
            }
            list.sort(Comparator.comparingLong(WhatIfRoiSimulator.MarginalDeviceImpact::deltaMonthlyNetProfitVnd).reversed());
            for (WhatIfRoiSimulator.MarginalDeviceImpact m : list) topRecs.add(marginalToMap(m));

            sendJson(ex, 200, Map.of("ok", true, "impact", marginalToMap(impact), "recommendations", topRecs));
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        }
    }

    private void handleProposalHtml(HttpExchange ex) throws IOException {
        if (!requirePost(ex)) return;
        Path temp = Files.createTempFile("parking_proposal_", ".html");
        try {
            Map<String, Object> body = readJson(ex);
            WhatIfRoiSimulator.SimulationParameters params = parseSimParams(SimpleJson.mapVal(body, "params"));
            HardwareConfiguration cfg = parseHardwareConfig(SimpleJson.mapVal(body, "config"), parkingService.getHardwareConfig());
            List<WhatIfRoiSimulator.ConfigRoiResult> comparisons = roiSimulator.compareCustomAgainstPresets(cfg, params);
            List<WhatIfRoiSimulator.MarginalDeviceImpact> marginals = new ArrayList<>();
            for (HardwareDeviceType c : new HardwareDeviceType[]{
                    HardwareDeviceType.LPR_CAMERA, HardwareDeviceType.HIGH_SPEED_BARRIER,
                    HardwareDeviceType.PAY_ON_FOOT_KIOSK, HardwareDeviceType.EV_CHARGER_AC,
                    HardwareDeviceType.EV_CHARGER_DC_FAST, HardwareDeviceType.ECO_LIGHTING_CONTROLLER
            }) {
                int step = (c == HardwareDeviceType.LPR_CAMERA || c == HardwareDeviceType.HIGH_SPEED_BARRIER) ? 2 : 1;
                marginals.add(roiSimulator.evaluateMarginalDeviceImpact(cfg, params, c, step));
            }
            marginals.sort(Comparator.comparingLong(WhatIfRoiSimulator.MarginalDeviceImpact::deltaMonthlyNetProfitVnd).reversed());
            ProposalReportExporter.exportProposalHtml(temp.toFile(), cfg, params, comparisons, marginals);
            byte[] bytes = Files.readAllBytes(temp);
            ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            ex.getResponseHeaders().set("Content-Disposition", "inline; filename=\"Smart_Parking_Proposal.html\"");
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private void handleProposalCsv(HttpExchange ex) throws IOException {
        if (!requirePost(ex)) return;
        Path temp = Files.createTempFile("parking_bom_", ".csv");
        try {
            Map<String, Object> body = readJson(ex);
            WhatIfRoiSimulator.SimulationParameters params = parseSimParams(SimpleJson.mapVal(body, "params"));
            HardwareConfiguration cfg = parseHardwareConfig(SimpleJson.mapVal(body, "config"), parkingService.getHardwareConfig());
            List<WhatIfRoiSimulator.ConfigRoiResult> comparisons = roiSimulator.compareCustomAgainstPresets(cfg, params);
            ProposalReportExporter.exportBomAndRoiCsv(temp.toFile(), cfg, comparisons);
            byte[] bytes = Files.readAllBytes(temp);
            ex.getResponseHeaders().set("Content-Type", "text/csv; charset=utf-8");
            ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"Bao_cao_bai_do_xe.csv\"");
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
        } catch (RuntimeException e) {
            sendJson(ex, 400, Map.of("error", safeMsg(e)));
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private void handleStatic(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        if (path == null || path.equals("/") || path.isEmpty()) path = "/index.html";
        if (path.contains("..")) {
            sendText(ex, 403, "Forbidden", "text/plain; charset=utf-8");
            return;
        }
        String rel = path.startsWith("/") ? path.substring(1) : path;
        byte[] data = loadStaticAsset(rel);
        if (data == null) {
            sendText(ex, 404, "Not found: " + path, "text/plain; charset=utf-8");
            return;
        }
        ex.getResponseHeaders().set("Content-Type", contentTypeFor(rel));
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(200, data.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(data); }
    }

    private byte[] loadStaticAsset(String rel) throws IOException {
        Path fsPath = Path.of("src/main/resources/web", rel);
        if (Files.isRegularFile(fsPath)) {
            return Files.readAllBytes(fsPath);
        }
        try (InputStream is = getClass().getResourceAsStream("/web/" + rel)) {
            if (is != null) return is.readAllBytes();
        }
        return null;
    }

    // --------------------------------------------------- Snapshot Builders

    private Map<String, Object> garageScaleMap() {
        Map<String, Object> gs = new LinkedHashMap<>();
        gs.put("totalSpots", parkingService.getAllSpots().size());
        gs.put("floorCount", parkingService.getConfiguredFloorCount());
        gs.put("entryLanes", parkingService.getEntryLaneCount());
        gs.put("exitLanes", parkingService.getExitLaneCount());
        gs.put("evSubstationLimitKw", Math.round(parkingService.getEvSubstationLimitKw()));
        return gs;
    }

    private Map<String, Object> buildStateSnapshot() {
        LocalDateTime now = simClock.getCurrentTime();
        Stats st = parkingService.getStats();
        HardwareConfiguration hw = parkingService.getHardwareConfig();
        HardwareConfiguration.DerivedCapabilities caps = parkingService.getHardwareCapabilities();
        FinancialAnalyzer.PnLSnapshot pnl = financialAnalyzer.computeSnapshot(
                st, parkingService.getAllSubscriptions(), hw,
                parkingService.getSimulatedHoursElapsed(),
                parkingService.getActiveFloorsCount(),
                parkingService.getConfiguredFloorCount(),
                parkingService.getEntryLaneCount(),
                parkingService.getExitLaneCount(),
                parkingService.isFloor3EcoMode(),
                now
        );

        Map<String, Object> state = new LinkedHashMap<>();
        state.put("clock", simClock.format());
        state.put("clockShort", simClock.format("HH:mm:ss"));
        state.put("simulatedHours", Math.round(parkingService.getSimulatedHoursElapsed() * 10.0) / 10.0);
        state.put("garageScale", garageScaleMap());
        state.put("sim", simEngine.getTelemetrySnapshot());

        EvLoadBalancer.PowerAllocationSnapshot evPower = parkingService.computeEvPowerAllocation();

        Map<String, Object> policy = new LinkedHashMap<>();
        policy.put("feeStrategy", feeStrategyKey());
        policy.put("feeStrategyName", parkingService.getFeeStrategy().getStrategyName());
        policy.put("allocationStrategy", allocStrategyKey());
        policy.put("allocationStrategyName", parkingService.getAllocationStrategy().getStrategyName());
        policy.put("floor3EcoMode", parkingService.isFloor3EcoMode());
        policy.put("operatorRole", parkingService.getCurrentOperatorRole().name());
        policy.put("residentQuotaHold", parkingService.getResidentQuotaHold());
        policy.put("dynamicPricingEnabled", parkingService.isDynamicPricingEnabled());
        policy.put("surgeMultiplier", parkingService.getCurrentSurgeMultiplier());
        policy.put("evLoadStrategy", evPower.strategyKey());
        policy.put("evLimitKw", evPower.maxSubstationKw());
        policy.put("activeFloorCount", parkingService.getActiveFloorCount());
        policy.put("configuredFloorCount", parkingService.getConfiguredFloorCount());
        policy.put("ecoFloorNumber", Math.max(2, parkingService.getActiveFloorCount()));
        policy.put("enableResident", parkingService.isEnableResidentGroup());
        policy.put("enableVip", parkingService.isEnableVipGroup());
        policy.put("enablePreBooking", parkingService.isEnablePreBookingGroup());
        state.put("policy", policy);

        Map<String, Object> evPowerMap = new LinkedHashMap<>();
        evPowerMap.put("maxSubstationKw", evPower.maxSubstationKw());
        evPowerMap.put("totalRequestedKw", evPower.totalRequestedKw());
        evPowerMap.put("totalAllocatedKw", evPower.totalAllocatedKw());
        evPowerMap.put("throttled", evPower.throttled());
        evPowerMap.put("strategyKey", evPower.strategyKey());
        evPowerMap.put("strategyName", evPower.strategyName());
        state.put("evPower", evPowerMap);

        List<Map<String, Object>> evHist = new ArrayList<>();
        for (ParkingService.EvPowerPoint pt : parkingService.getEvPowerHistory()) {
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("time", pt.timeLabel());
            pm.put("requestedKw", pt.requestedKw());
            pm.put("allocatedKw", pt.allocatedKw());
            pm.put("limitKw", pt.limitKw());
            pm.put("throttled", pt.throttled());
            evHist.add(pm);
        }
        state.put("evPowerHistory", evHist);

        Map<String, Object> statsMap = new LinkedHashMap<>();
        statsMap.put("totalSpots", st.getTotalSpots());
        statsMap.put("availableSpots", st.getAvailableSpots());
        statsMap.put("occupiedSpots", st.getOccupiedSpots());
        statsMap.put("activeVehicles", st.getActiveVehiclesCount());
        statsMap.put("occupancyRate", Math.round(st.getOccupancyRate() * 10.0) / 10.0);
        statsMap.put("totalRevenue", st.getTotalRevenue());
        statsMap.put("servedCount", st.getServedCount());
        statsMap.put("rejectedCount", st.getRejectedCount());
        statsMap.put("estimatedLostRevenue", st.getEstimatedLostRevenue());
        statsMap.put("totalEvKwh", Math.round(st.getTotalEvKwh() * 10.0) / 10.0);

        long unbilledAccrued = 0L;
        for (ParkingSession activeSess : parkingService.getAllActiveSessions()) {
            BillingCalculator.BillingResult prev = parkingService.previewBill(activeSess, now, activeSess.getVoucherCode(), false, PaymentMethod.QR_TRANSFER);
            unbilledAccrued += prev.totalPayable();
        }
        statsMap.put("unbilledAccruedRevenue", unbilledAccrued);

        Map<String, Object> zoneSummary = buildZoneSummary();
        state.put("zoneSummary", zoneSummary);

        Map<CustomerType, Long> revByType = st.getRevenueByCustomerType();
        double monthFrac = Math.max(1.0, parkingService.getSimulatedHoursElapsed()) / (24.0 * 30.0);
        long resSub = parkingService.getAllSubscriptions().stream()
                .filter(s -> s.isValidAt(now) && s.getCustomerType() == CustomerType.RESIDENT)
                .mapToLong(Subscription::getMonthlyFee).sum();
        long vipSub = parkingService.getAllSubscriptions().stream()
                .filter(s -> s.isValidAt(now) && s.getCustomerType() == CustomerType.VIP)
                .mapToLong(Subscription::getMonthlyFee).sum();
        Map<String, Long> revMap = new LinkedHashMap<>();
        revMap.put("TRANSIENT", revByType.getOrDefault(CustomerType.TRANSIENT, 0L));
        revMap.put("RESIDENT", revByType.getOrDefault(CustomerType.RESIDENT, 0L) + Math.round(resSub * monthFrac));
        revMap.put("VIP", revByType.getOrDefault(CustomerType.VIP, 0L) + Math.round(vipSub * monthFrac));
        revMap.put("PRE_BOOKING", revByType.getOrDefault(CustomerType.PRE_BOOKING, 0L));
        statsMap.put("revenueByCustomerType", revMap);
        state.put("stats", statsMap);

        Map<String, Object> pnlMap = new LinkedHashMap<>();
        pnlMap.put("grossRevenue", pnl.totalGrossRevenue());
        pnlMap.put("transientRevenue", pnl.grossTransientRevenue());
        pnlMap.put("subscriptionRevenue", pnl.proratedSubscriptionRevenue());
        pnlMap.put("evRevenue", pnl.evAndIdleRevenue());
        pnlMap.put("penaltyRevenue", pnl.penaltyAndDepositRevenue());
        pnlMap.put("staffingCost", pnl.staffingCost());
        pnlMap.put("floorElectricityCost", pnl.floorElectricityCost());
        pnlMap.put("evElectricityCogs", pnl.evElectricityCogs());
        pnlMap.put("hardwareOpexCost", pnl.hardwareOpexCost());
        pnlMap.put("gatewayCost", pnl.paymentGatewayCost());
        pnlMap.put("totalOpex", pnl.totalOpex());
        pnlMap.put("netProfit", pnl.netProfit());
        pnlMap.put("marginPct", Math.round(pnl.profitMarginPct() * 10.0) / 10.0);
        pnlMap.put("revPasDaily", pnl.revPasDailyVnd());
        pnlMap.put("ecoSaved", pnl.ecoElectricitySavedVnd());
        pnlMap.put("lostRevenue", pnl.lostRevenueFromRejections());
        pnlMap.put("leakage", pnl.estimatedLeakageVnd());
        state.put("pnl", pnlMap);

        state.put("hardwareConfig", hardwareConfigToMap(hw));
        state.put("capabilities", capabilitiesToMap(caps));
        state.put("deviceCatalog", buildDeviceCatalog());
        state.put("latestSimulationRun", simulationRuns.isEmpty() ? null : simulationRuns.get(0));
        state.put("simulationRuns", simulationRunsSummary());

        List<Map<String, Object>> spots = new ArrayList<>();
        for (ParkingSpot s : parkingService.getAllSpots()) {
            Map<String, Object> sm = spotToMap(s);
            Double allocKw = evPower.allocatedKwBySpot().get(s.getSpotId());
            Double reqKw = evPower.requestedKwBySpot().get(s.getSpotId());
            sm.put("allocatedKw", allocKw != null ? allocKw : 0.0);
            sm.put("requestedKw", reqKw != null ? reqKw : 0.0);
            spots.add(sm);
        }
        state.put("spots", spots);

        List<Map<String, Object>> subs = new ArrayList<>();
        for (Subscription sub : parkingService.getAllSubscriptions()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("subId", sub.getSubId());
            m.put("apartment", sub.getApartmentCode());
            m.put("holderName", sub.getHolderName());
            m.put("cardId", sub.getCardId());
            m.put("plate", sub.getLicensePlate());
            m.put("vehicleType", sub.getVehicleType());
            m.put("electric", sub.isElectric());
            m.put("customerType", sub.getCustomerType().name());
            m.put("monthlyFee", sub.getMonthlyFee());
            m.put("validUntil", sub.getValidUntil().format(ISO_SHORT));
            m.put("valid", sub.isValidAt(now));
            m.put("assignedSpotId", sub.getAssignedSpotId());
            m.put("vehicleLocked", sub.isVehicleLocked());
            subs.add(m);
        }
        state.put("subscriptions", subs);

        List<Map<String, Object>> resList = new ArrayList<>();
        for (Reservation r : parkingService.getAllReservations()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("bookingCode", r.getBookingCode());
            m.put("plate", r.getLicensePlate());
            m.put("spotId", r.getSpotId());
            m.put("expiresAt", r.getExpiresAt().format(ISO_SHORT));
            m.put("depositFee", r.getDepositFee());
            m.put("status", r.getStatus().name());
            resList.add(m);
        }
        state.put("reservations", resList);

        List<Map<String, Object>> blList = new ArrayList<>();
        for (BlacklistEntry bl : parkingService.getBlacklist()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("plate", bl.getLicensePlate());
            m.put("reason", bl.getReason());
            m.put("createdAt", bl.getCreatedAt().format(ISO_SHORT));
            blList.add(m);
        }
        state.put("blacklist", blList);

        List<Map<String, Object>> incList = new ArrayList<>();
        for (Incident inc : parkingService.getRecentIncidents()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("incidentId", inc.getIncidentId());
            m.put("time", inc.getTimestamp().format(ISO_SHORT));
            m.put("type", inc.getType());
            m.put("severity", inc.getSeverity().name());
            m.put("spotId", inc.getSpotId());
            m.put("plate", inc.getLicensePlate());
            m.put("description", inc.getDescription());
            m.put("resolved", inc.isResolved());
            incList.add(m);
        }
        state.put("incidents", incList);

        List<Map<String, Object>> auditList = new ArrayList<>();
        for (AuditLogEntry a : parkingService.getRecentAuditLogs()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("logId", a.getLogId());
            m.put("time", a.getTimestamp().format(ISO_SHORT));
            m.put("role", a.getRole().name());
            m.put("action", a.getAction());
            m.put("target", a.getTarget());
            m.put("reason", a.getReason());
            auditList.add(m);
        }
        state.put("auditLogs", auditList);

        List<Map<String, Object>> histList = new ArrayList<>();
        for (ParkingSession h : parkingService.getHistorySessions(60)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("sessionId", h.getSessionId());
            m.put("ticketCode", h.getTicketCode());
            m.put("plate", h.getLicensePlate());
            m.put("customerType", h.getCustomerType().getDisplayName());
            m.put("spotId", h.getSpotId());
            m.put("durationMinutes", h.getExitTime() != null ? h.getDurationMinutes(h.getExitTime()) : 0);
            m.put("fee", h.getFee() != null ? h.getFee() : 0L);
            m.put("exitTime", h.getExitTime() != null ? h.getExitTime().format(ISO_SHORT) : "");
            histList.add(m);
        }
        state.put("history", histList);
        return state;
    }

    private Map<String, Object> buildZoneSummary() {
        List<ParkingSpot> all = parkingService.getAllSpots();
        int evCarUsed = 0, evCarTotal = 0;
        int evMotoUsed = 0, evMotoTotal = 0;
        int mixUsed = 0, mixTotal = 0;
        int vipUsed = 0, vipTotal = 0;
        int resUsed = 0, resTotal = 0;
        int stdUsed = 0, stdTotal = 0;
        int residentOnlyUsed = 0, residentOnlyTotal = 0;
        int evOverflowCount = 0;

        for (ParkingSpot s : all) {
            boolean occ = s.isOccupied();
            if (s.hasEvCharger()) {
                if (s.getSize() == SpotSize.SMALL) { evMotoTotal++; if (occ) evMotoUsed++; }
                else { evCarTotal++; if (occ) evCarUsed++; }
            }
            if (occ && !s.hasEvCharger()) {
                boolean anyEv = parkingService.getActiveSessionsBySpotId(s.getSpotId()).stream().anyMatch(ParkingSession::isElectric);
                if (anyEv) evOverflowCount++;
            }
            switch (s.getZoneType()) {
                case MIXED_QUOTA -> { mixTotal++; if (occ) mixUsed++; }
                case VIP_DEDICATED -> { vipTotal++; if (occ) vipUsed++; }
                case RESERVED_BAY -> { resTotal++; if (occ || s.getStatus().name().equals("RESERVED")) resUsed++; }
                case RESIDENT_ONLY -> { residentOnlyTotal++; if (occ) residentOnlyUsed++; }
                case STANDARD -> { stdTotal++; if (occ) stdUsed++; }
                default -> {}
            }
        }
        Map<String, Object> z = new LinkedHashMap<>();
        z.put("evCarUsed", evCarUsed);
        z.put("evCarTotal", evCarTotal);
        z.put("evMotoUsed", evMotoUsed);
        z.put("evMotoTotal", evMotoTotal);
        z.put("evOverflowCount", evOverflowCount);
        z.put("mixUsed", mixUsed);
        z.put("mixTotal", mixTotal);
        z.put("mixFree", Math.max(0, mixTotal - mixUsed));
        z.put("mixQuotaHold", parkingService.getResidentQuotaHold());
        z.put("vipUsed", vipUsed);
        z.put("vipTotal", vipTotal);
        z.put("reservedUsed", resUsed);
        z.put("reservedTotal", resTotal);
        z.put("residentOnlyUsed", residentOnlyUsed);
        z.put("residentOnlyTotal", residentOnlyTotal);
        z.put("standardUsed", stdUsed);
        z.put("standardTotal", stdTotal);
        return z;
    }

    private Map<String, Object> spotToMap(ParkingSpot s) {
        LocalDateTime now = simClock.getCurrentTime();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("spotId", s.getSpotId());
        m.put("floor", s.getFloor());
        m.put("size", s.getSize().name());
        m.put("sizeLabel", s.getSize().getDisplayName());
        m.put("zoneType", s.getZoneType().name());
        m.put("zoneLabel", s.getZoneType().getDisplayName());
        m.put("status", s.getStatus().name());
        m.put("statusLabel", s.getStatus().getDisplayName());
        m.put("hasFloorLock", s.hasFloorLock());
        m.put("floorLockRaised", s.isFloorLockRaised());
        m.put("hasEvCharger", s.hasEvCharger());
        m.put("evFastDc", s.isEvFastDcCharger());
        m.put("evActive", s.isEvChargerActive());
        m.put("hasPgsCamera", s.hasPgsCamera());
        m.put("dedicatedPlate", s.getDedicatedPlate());
        m.put("reservedForPlate", s.getReservedForPlate());
        m.put("violationNote", s.getViolationNote());
        m.put("parkedCount", s.getParkedCount());
        List<ParkingSession> sessions = parkingService.getActiveSessionsBySpotId(s.getSpotId());
        List<Map<String, Object>> sessMaps = new ArrayList<>();
        for (ParkingSession sess : sessions) {
            BillingCalculator.BillingResult preview = parkingService.previewBill(sess, now, sess.getVoucherCode(), false, PaymentMethod.QR_TRANSFER);
            Map<String, Object> sm = new LinkedHashMap<>();
            sm.put("sessionId", sess.getSessionId());
            sm.put("ticketCode", sess.getTicketCode());
            sm.put("plate", sess.getLicensePlate());
            sm.put("vehicleType", sess.getVehicleType());
            sm.put("customerType", sess.getCustomerType().name());
            sm.put("customerLabel", sess.getCustomerType().getDisplayName());
            sm.put("cardId", sess.getCardId());
            sm.put("electric", sess.isElectric());
            sm.put("evSwiped", sess.isEvCardSwiped());
            sm.put("evPct", Math.round(sess.getEvCurrentBatteryPct()));
            sm.put("evKwh", Math.round(sess.getEvKwhDelivered() * 100.0) / 100.0);
            sm.put("vehicleLocked", sess.isVehicleLocked());
            sm.put("paidAt", sess.getPaidAt() != null ? sess.getPaidAt().format(ISO_SHORT) : null);
            sm.put("entryTime", sess.getEntryTime().format(ISO_SHORT));
            sm.put("durationMinutes", sess.getDurationMinutes(now));
            sm.put("violationType", sess.getViolationType());
            sm.put("estimatedPayable", preview.totalPayable());
            sessMaps.add(sm);
        }
        m.put("sessions", sessMaps);
        return m;
    }

    private List<Map<String, Object>> buildDeviceCatalog() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (HardwareDeviceType t : HardwareDeviceType.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", t.name());
            m.put("name", t.getDisplayName());
            m.put("category", t.getCategory().name());
            m.put("categoryLabel", t.getCategory().getDisplayName());
            m.put("scopeLabel", t.getScope().getDisplayName());
            m.put("defaultCapex", t.getDefaultCapexVnd());
            m.put("defaultMaint", t.getDefaultMonthlyMaintenanceVnd());
            m.put("powerWatts", t.getRatedPowerWatts());
            m.put("impact", t.getImpactSummary());
            list.add(m);
        }
        return list;
    }

    private Map<String, Object> hardwareConfigToMap(HardwareConfiguration cfg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("projectName", cfg.getProjectName());
        m.put("configName", cfg.getConfigName());
        m.put("basePreset", cfg.getBasePreset() != null ? cfg.getBasePreset().name() : null);
        m.put("totalCapex", cfg.computeTotalCapex());
        m.put("totalMonthlyMaint", cfg.computeTotalMonthlyMaintenance());
        Map<String, Integer> qtys = new LinkedHashMap<>();
        Map<String, Long> capex = new LinkedHashMap<>();
        Map<String, Long> maint = new LinkedHashMap<>();
        for (HardwareDeviceType t : HardwareDeviceType.values()) {
            qtys.put(t.name(), cfg.getQuantity(t));
            capex.put(t.name(), cfg.getUnitCapex(t));
            maint.put(t.name(), cfg.getUnitMonthlyMaint(t));
        }
        m.put("quantities", qtys);
        m.put("unitCapex", capex);
        m.put("unitMonthlyMaint", maint);
        return m;
    }

    private Map<String, Object> capabilitiesToMap(HardwareConfiguration.DerivedCapabilities c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("totalCapex", c.totalCapexVnd());
        m.put("monthlyMaintenance", c.monthlyMaintenanceVnd());
        m.put("staffPerShift", c.requiredManualStaffPerShift());
        m.put("entryGateSeconds", Math.round(c.entryGateServiceSeconds() * 10.0) / 10.0);
        m.put("exitGateSeconds", Math.round(c.exitGateServiceSeconds() * 10.0) / 10.0);
        m.put("barrierSpeedMultiplier", Math.round(c.barrierSpeedMultiplier() * 100.0) / 100.0);
        m.put("payOnFootAdoptionPct", Math.round(c.payOnFootAdoptionRate() * 1000.0) / 10.0);
        m.put("violationDetectionPct", Math.round(c.violationDetectionRate() * 1000.0) / 10.0);
        m.put("revenueLeakagePct", Math.round(c.revenueLeakageRate() * 1000.0) / 10.0);
        m.put("turnoverBoost", Math.round(c.turnoverBoostFactor() * 100.0) / 100.0);
        m.put("evMotoChargers", c.evMotoChargers());
        m.put("evAcChargers", c.evAcChargers());
        m.put("evDcChargers", c.evDcChargers());
        m.put("totalEvKw", c.totalEvChargingKwCapacity());
        return m;
    }

    private Map<String, Object> roiResultToMap(WhatIfRoiSimulator.ConfigRoiResult r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("configName", r.configName());
        m.put("isCustom", r.isCustom());
        m.put("capex", r.capexVnd());
        m.put("monthlyGross", r.monthlyGrossRevenueVnd());
        m.put("monthlyOpex", r.monthlyOpexVnd());
        m.put("monthlyLeakage", r.monthlyLeakageVnd());
        m.put("monthlyNet", r.monthlyNetProfitVnd());
        m.put("netMin", r.netProfitMinVnd());
        m.put("netMax", r.netProfitMaxVnd());
        m.put("annualRoiPct", Math.round(r.annualRoiPct() * 10.0) / 10.0);
        m.put("paybackMonths", r.paybackMonths() >= 999 ? 999.0 : Math.round(r.paybackMonths() * 10.0) / 10.0);
        m.put("avgEntryWaitSeconds", Math.round(r.avgEntryWaitSeconds() * 10.0) / 10.0);
        m.put("servedPerDay", r.servedPerDay());
        m.put("rejectedPerDay", r.rejectedPerDay());
        m.put("balkedPerDay", r.balkedAtGatePerDay());
        m.put("violationsCaughtPerDay", r.violationsCaughtPerDay());
        m.put("evSessionsPerDay", r.evSessionsPerDay());
        m.put("cashflow36m", r.cumulativeCashflow36m());
        m.put("recommended", r.recommended());
        return m;
    }

    private Map<String, Object> marginalToMap(WhatIfRoiSimulator.MarginalDeviceImpact m) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("deviceType", m.deviceType().name());
        map.put("deviceName", m.deviceType().getDisplayName());
        map.put("deltaQty", m.deltaQty());
        map.put("addedCapex", m.addedCapexVnd());
        map.put("deltaMonthlyGross", m.deltaMonthlyGrossVnd());
        map.put("deltaMonthlyOpex", m.deltaMonthlyOpexVnd());
        map.put("deltaLeakageSaved", m.deltaMonthlyLeakageSavedVnd());
        map.put("deltaMonthlyNet", m.deltaMonthlyNetProfitVnd());
        map.put("paybackMonths", m.marginalPaybackMonths() >= 999 ? 999.0 : Math.round(m.marginalPaybackMonths() * 10.0) / 10.0);
        map.put("deltaBalking", m.deltaBalkingPerDay());
        map.put("deltaWaitSeconds", Math.round(m.deltaWaitSeconds() * 10.0) / 10.0);
        map.put("verdict", m.verdict());
        return map;
    }

    private Map<String, Object> receiptToMap(Receipt r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ticketCode", r.getTicketCode());
        m.put("plate", r.getLicensePlate());
        m.put("spotId", r.getSpotId());
        m.put("totalPayable", r.getTotalPayableVnd());
        m.put("formattedText", r.toFormattedText());
        return m;
    }

    // --------------------------------------------------- Parsers & Helpers

    private HardwareConfiguration parseHardwareConfig(Map<String, Object> map, HardwareConfiguration fallback) {
        if (map == null || map.isEmpty()) return fallback.copy();
        String presetRaw = SimpleJson.str(map, "basePreset", null);
        SensingTier preset = null;
        if (presetRaw != null && !presetRaw.isBlank() && !"CUSTOM".equalsIgnoreCase(presetRaw)) {
            try { preset = SensingTier.valueOf(presetRaw); } catch (IllegalArgumentException ignored) {}
        }
        HardwareConfiguration cfg = new HardwareConfiguration(
                SimpleJson.strNonBlank(map, "projectName", fallback.getProjectName()),
                SimpleJson.strNonBlank(map, "configName", preset != null ? preset.getDisplayName() : "Custom"),
                preset
        );
        Map<String, Object> qtys = SimpleJson.mapVal(map, "quantities");
        Map<String, Object> capex = SimpleJson.mapVal(map, "unitCapex");
        if (capex == null) capex = SimpleJson.mapVal(map, "customUnitCapex");
        Map<String, Object> maint = SimpleJson.mapVal(map, "unitMonthlyMaint");
        if (maint == null) maint = SimpleJson.mapVal(map, "customMonthlyMaint");

        for (HardwareDeviceType t : HardwareDeviceType.values()) {
            int qty = qtys != null ? SimpleJson.intVal(qtys, t.name(), fallback.getQuantity(t)) : fallback.getQuantity(t);
            cfg.setQuantity(t, Math.max(0, qty));
            if (capex != null && capex.containsKey(t.name())) {
                cfg.setCustomUnitCapex(t, Math.max(0L, SimpleJson.longVal(capex, t.name(), t.getDefaultCapexVnd())));
            }
            if (maint != null && maint.containsKey(t.name())) {
                cfg.setCustomMonthlyMaint(t, Math.max(0L, SimpleJson.longVal(maint, t.name(), t.getDefaultMonthlyMaintenanceVnd())));
            }
        }
        return cfg;
    }

    private WhatIfRoiSimulator.SimulationParameters parseSimParams(Map<String, Object> map) {
        WhatIfRoiSimulator.TrafficScenario sc = WhatIfRoiSimulator.TrafficScenario.OFFICE_WEEKDAY;
        if (map != null) {
            String scStr = SimpleJson.strNonBlank(map, "scenario", "OFFICE_WEEKDAY");
            try { sc = WhatIfRoiSimulator.TrafficScenario.valueOf(scStr); } catch (IllegalArgumentException ignored) {}
        }
        int curSpots = Math.max(20, Math.min(1000, parkingService.getAllSpots().size()));
        int curFloors = Math.max(1, Math.min(6, parkingService.getConfiguredFloorCount()));
        int curEntry = Math.max(1, Math.min(8, parkingService.getEntryLaneCount()));
        int curExit = Math.max(1, Math.min(8, parkingService.getExitLaneCount()));
        int spots = map != null ? Math.max(20, Math.min(1000, SimpleJson.intVal(map, "totalSpots", curSpots))) : curSpots;
        int quotaPct = map != null ? Math.max(0, Math.min(80, SimpleJson.intVal(map, "residentQuotaPct", 30))) : 30;
        double curSubKw = parkingService.getEvSubstationLimitKw();
        double subKw = map != null
                ? Math.max(40.0, Math.min(ParkingService.MAX_EV_SUBSTATION_LIMIT_KW, SimpleJson.doubleVal(map, "evSubstationLimitKw", curSubKw)))
                : curSubKw;
        LocalDateTime now = simClock.getCurrentTime();
        long baseSub = parkingService.getAllSubscriptions().stream()
                .filter(s -> s.isValidAt(now)).mapToLong(Subscription::getMonthlyFee).sum();
        if (baseSub == 0L) baseSub = 25_000_000L;
        long subMonthly = quotaPct <= 0 ? 0L : Math.round(baseSub * (spots / 60.0) * (quotaPct / 30.0));

        if (map == null) {
            return new WhatIfRoiSimulator.SimulationParameters(
                    sc, spots, curFloors, curEntry, curExit, quotaPct, 28, true, true, subMonthly,
                    20_000L, 5_000L, 4_500L, FinancialAnalyzer.EV_ELECTRICITY_COGS_PER_KWH_VND,
                    FinancialAnalyzer.STAFF_HOURLY_WAGE_VND, FinancialAnalyzer.FLOOR_ELECTRICITY_PER_HOUR_VND, 12, subKw);
        }
        return new WhatIfRoiSimulator.SimulationParameters(
                sc,
                spots,
                Math.max(1, Math.min(6, SimpleJson.intVal(map, "floorCount", curFloors))),
                Math.max(1, Math.min(8, SimpleJson.intVal(map, "entryLanes", curEntry))),
                Math.max(1, Math.min(8, SimpleJson.intVal(map, "exitLanes", curExit))),
                quotaPct,
                Math.max(5, Math.min(75, SimpleJson.intVal(map, "evSharePct", 28))),
                SimpleJson.bool(map, "enableEcoFloor", true),
                SimpleJson.bool(map, "enableMultiSlotMoto", true),
                SimpleJson.longVal(map, "monthlySubRevenueVnd", subMonthly),
                SimpleJson.longVal(map, "carFirstBlockFee", 20_000L),
                SimpleJson.longVal(map, "motoFirstBlockFee", 5_000L),
                SimpleJson.longVal(map, "evSellPricePerKwh", 4_500L),
                SimpleJson.longVal(map, "evBuyPricePerKwh", FinancialAnalyzer.EV_ELECTRICITY_COGS_PER_KWH_VND),
                SimpleJson.longVal(map, "staffHourlyWage", FinancialAnalyzer.STAFF_HOURLY_WAGE_VND),
                SimpleJson.longVal(map, "floorElecPerHour", FinancialAnalyzer.FLOOR_ELECTRICITY_PER_HOUR_VND),
                Math.max(4, Math.min(24, SimpleJson.intVal(map, "monteCarloRuns", 12))),
                subKw
        );
    }

    private String feeStrategyKey() {
        var s = parkingService.getBaseFeeStrategy();
        if (s instanceof HourlyFee) return "HOURLY";
        if (s instanceof FlatFee) return "FLAT";
        return "PROGRESSIVE";
    }

    private String allocStrategyKey() {
        var a = parkingService.getAllocationStrategy();
        if (a instanceof SpotAllocationStrategy.StrictSizeAllocationStrategy) return "STRICT";
        if (a instanceof SpotAllocationStrategy.BestFitOverflowAllocationStrategy) return "BEST_FIT";
        return "HYBRID";
    }

    private static SpotSize parseSpotSize(String raw) {
        try { return SpotSize.valueOf(raw.trim().toUpperCase()); }
        catch (IllegalArgumentException ignored) { return SpotSize.MEDIUM; }
    }

    private static PaymentMethod parsePaymentMethod(String raw) {
        try { return PaymentMethod.valueOf(raw.trim().toUpperCase()); }
        catch (IllegalArgumentException ignored) { return PaymentMethod.QR_TRANSFER; }
    }

    private boolean requirePost(HttpExchange ex) throws IOException {
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
            ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
            ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
            ex.sendResponseHeaders(204, -1);
            return false;
        }
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, Map.of("error", "POST only"));
            return false;
        }
        return true;
    }

    private static final int MAX_REQUEST_BODY_BYTES = 12 * 1024 * 1024;

    private Map<String, Object> readJson(HttpExchange ex) throws IOException {
        try (InputStream is = ex.getRequestBody()) {
            java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int total = 0;
            int read;
            while ((read = is.read(chunk)) != -1) {
                total += read;
                if (total > MAX_REQUEST_BODY_BYTES) {
                    throw new IllegalArgumentException("Request too large (max 12 MB).");
                }
                buf.write(chunk, 0, read);
            }
            String raw = buf.toString(StandardCharsets.UTF_8);
            return SimpleJson.parseObject(raw);
        }
    }

    private static Map<String, String> parseQuery(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) return out;
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String k = java.net.URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                String v = java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                out.put(k, v);
            }
        }
        return out;
    }

    private void sendJson(HttpExchange ex, int status, Object payload) throws IOException {
        byte[] bytes = SimpleJson.toJson(payload).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }

    private void sendText(HttpExchange ex, int status, String text, String contentType) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }

    private static String contentTypeFor(String path) {
        String p = path.toLowerCase();
        if (p.endsWith(".html")) return "text/html; charset=utf-8";
        if (p.endsWith(".css")) return "text/css; charset=utf-8";
        if (p.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".json")) return "application/json; charset=utf-8";
        return "application/octet-stream";
    }

    private static String safeMsg(Throwable t) {
        String m = t.getMessage();
        return (m == null || m.isBlank()) ? t.getClass().getSimpleName() : m;
    }
}
