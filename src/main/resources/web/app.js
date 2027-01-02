(() => {
  const $ = id => document.getElementById(id);
  const fmtVnd = v => `${Math.round(v || 0).toLocaleString("vi-VN")}\u00A0₫`;
  const fmtMil = v => `${((v || 0) / 1e6).toFixed(1)}\u00A0M`;
  const esc = s => String(s ?? "").replace(/[&<>"]/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", "\"": "&quot;" }[c]));

  const appState = {
    server: null,
    activeView: "twin",
    activeAnalyticsTab: "overview",
    activeFloor: 0,
    activeSubtab: "subs",
    lastDemoFocusSeq: 0,
    renderedFloorCount: 0,
    scaleSyncedFromServer: false,
    workingConfig: null,
    configDirty: false,
    selectedSpotId: null,
    selectedRunId: null,
    selectedRunDetail: null,
    simulationRuns: [],
    latestSimRun: null,
    simRunningExperiment: false,
    pollTimer: null,
    pollInFlight: false,
    lastLogSig: "",
    lastOpsSig: "",
    lastSpotDrawerSig: "",
    lastFocusedEl: null,
    benchmarkLoaded: false
  };

  let twinCanvas = null;

  function toast(message, kind = "") {
    const el = document.createElement("div");
    el.className = `toast ${kind}`;
    el.textContent = message;
    $("toastStack").appendChild(el);
    setTimeout(() => el.remove(), 3600);
  }

  function prettyPlanName(name) {
    if (!name) return "Custom";
    return String(name)
      .replace("Gói 1: Gate-Only (Chỉ cổng LPR)", "Budget (Gate-Only)")
      .replace("Gói 2: Cảm biến ram dốc + QR", "Standard (Floor Counters)")
      .replace("Gói Khuyến nghị: Hybrid 3 tầng", "Hybrid Smart (Recommended)")
      .replace("Gói Recommended: Hybrid 3 tầng", "Hybrid Smart (Recommended)")
      .replace("Gói 3: Full Camera PGS 60 ô", "Full PGS (All Bays)")
      .replace("Tự thiết kế (Custom)", "Custom")
      .replace("Tiết kiệm (Chỉ kiểm soát cổng)", "Budget (Gate Only)")
      .replace("Tiêu chuẩn (Đếm xe theo tầng)", "Standard (Floor Counters)")
      .replace("Tối ưu theo khu vực (Đề xuất)", "Hybrid Smart (Recommended)")
      .replace("Tối ưu theo khu vực", "Hybrid Smart")
      .replace("Tối ưu theo khu", "Hybrid Smart")
      .replace("Giám sát 100% từng ô", "Full PGS (All Bays)")
      .replace("Giám sát 100%", "Full PGS")
      .replace("Tiết kiệm", "Budget")
      .replace("Tiêu chuẩn", "Standard")
      .replace("Tùy chỉnh", "Custom");
  }

  function prettyDeviceName(name) {
    if (!name) return "";
    return String(name)
      .replace("Camera AI LPR (License Plate)", "Plate Camera")
      .replace("Đầu đọc UHF/eTag tầm xa", "Card Reader")
      .replace("Barie tốc độ cao 1.5s", "Fast Barrier (1.5s)")
      .replace("Kiosk Pay-on-Foot / VietQR", "Payment Kiosk (QR)")
      .replace("Cảm biến Ram dốc + LED tầng", "Floor Counter + LED")
      .replace("Camera PGS từng ô (LED)", "Bay Camera (LED)")
      .replace("Khóa gập mặt đất (VIP/Đặt)", "Floor Lock (VIP/Book)")
      .replace("Đèn & Thông gió ECO tự động", "Auto Eco Lights")
      .replace("Điểm sạc xe máy điện (2kW)", "E-Moto Charger (2kW)")
      .replace("Trụ sạc ô tô điện (11–22kW)", "EV Car Charger (22kW)")
      .replace("Trụ sạc nhanh ô tô điện (60kW)", "Fast EV Charger (60kW)")
      .replace("Trụ sạc EV AC (11–22kW)", "EV Car Charger (22kW)")
      .replace("Trụ sạc nhanh EV DC (60kW)", "Fast EV Charger (60kW)");
  }

  function prettyDeviceImpact(text) {
    if (!text) return "";
    return String(text)
      .replace(/Anti-Passback 2FA/g, "Anti-Passback 2FA")
      .replace(/ECO_STANDBY/g, "ECO standby mode")
      .replace(/Find My Car & /g, "")
      .replace(/Idle Fee/g, "EV idle fee")
      .replace(/Quota cư dân/gi, "resident quota")
      .replace(/trụ AC/g, "AC charger")
      .replace(/VIP\/đặt trước/g, "VIP and reserved");
  }

  function currentSimParams() {
    return {
      scenario: $("paramScenario").value,
      totalSpots: Math.max(20, Math.min(1000, parseInt($("paramSpots").value, 10) || 60)),
      floorCount: Math.max(1, Math.min(6, parseInt($("paramFloors").value, 10) || 3)),
      entryLanes: Math.max(1, Math.min(8, parseInt($("paramEntryLanes").value, 10) || 2)),
      exitLanes: Math.max(1, Math.min(8, parseInt($("paramExitLanes").value, 10) || 2)),
      evSubstationLimitKw: Math.max(40, Math.min(5000, parseFloat($("paramSubstationKw")?.value) || 120)),
      evSharePct: Math.max(5, Math.min(70, parseInt($("paramEvPct").value, 10) || 28)),
      residentQuotaPct: (() => {
        const raw = parseInt($("paramQuotaPct").value, 10);
        return Math.max(0, Math.min(80, Number.isNaN(raw) ? 30 : raw));
      })(),
      enableEcoFloor: true,
      enableMultiSlotMoto: true,
      monteCarloRuns: 12
    };
  }

  function updateScaleSummary() {
    const p = currentSimParams();
    $("scaleSummaryText").textContent =
      `${p.totalSpots} bays · ${p.floorCount} floors · ${p.entryLanes}/${p.exitLanes} lanes · ${Math.round(p.evSubstationLimitKw)} kW grid · ${p.evSharePct}% EV`;
  }

  function computeDraftFingerprint(cfg, params) {
    if (!cfg || !appState.server?.deviceCatalog) return "";
    const p = params || currentSimParams();
    const parts = appState.server.deviceCatalog.map(dev => {
      const k = dev.key;
      const qty = Math.max(0, Math.round(cfg.quantities[k] ?? 0));
      const cap = Math.max(0, Math.round(cfg.unitCapex[k] ?? dev.defaultCapex));
      const mnt = Math.max(0, Math.round(cfg.unitMonthlyMaint[k] ?? dev.defaultMaint));
      return `${k}:${qty}:${cap}:${mnt}`;
    });
    return `${parts.join(",")}|s=${p.totalSpots},f=${p.floorCount},en=${p.entryLanes},ex=${p.exitLanes},ev=${p.evSharePct},q=${p.residentQuotaPct},sc=${p.scenario},kw=${Math.round(p.evSubstationLimitKw)}`;
  }

  function findLatestMatchingRun() {
    if (!appState.workingConfig) return appState.latestSimRun;
    const fp = computeDraftFingerprint(appState.workingConfig, currentSimParams());
    if (appState.latestSimRun && appState.latestSimRun.fingerprint === fp) {
      return appState.latestSimRun;
    }
    return null;
  }

  function isDraftStale() {
    if (!appState.workingConfig) return false;
    if (!appState.latestSimRun) return true;
    return computeDraftFingerprint(appState.workingConfig, currentSimParams()) !== appState.latestSimRun.fingerprint;
  }

  function syncWorkingConfigFromServer(force = false) {
    if (!appState.server) return;
    if (!appState.workingConfig || (!appState.configDirty && force)) {
      const hw = appState.server.hardwareConfig;
      appState.workingConfig = {
        projectName: hw.projectName,
        configName: hw.configName,
        basePreset: hw.basePreset,
        quantities: { ...hw.quantities },
        unitCapex: { ...hw.unitCapex },
        unitMonthlyMaint: { ...hw.unitMonthlyMaint }
      };
      $("projectNameInput").value = appState.workingConfig.projectName;
      renderDeviceTable();
      updateHardwareSummary();
    }
  }

  const pageTitles = {
    twin: "Live Map",
    hardware: "Hardware & Costs",
    analytics: "Financials & ROI",
    operations: "Operations"
  };

  function applyRoleVisibility(role) {
    const isAdmin = role === "ADMIN";
    document.querySelectorAll("[data-admin-only='true']").forEach(el => {
      el.classList.toggle("hidden", !isAdmin);
    });
    const rail = $("twinMetricRail");
    if (rail) {
      rail.classList.toggle("metric-rail-3", isAdmin);
      rail.classList.toggle("metric-rail-2", !isAdmin);
    }
    if (!isAdmin && $("guidedRunBar")) {
      $("guidedRunBar").classList.add("hidden");
    }
    if (!isAdmin && (appState.activeView === "hardware" || appState.activeView === "analytics")) {
      switchView("twin");
    }
    if (!isAdmin && appState.activeSubtab === "audit") {
      appState.activeSubtab = "incidents";
      document.querySelectorAll(".subtab").forEach(b => {
        const active = b.dataset.subtab === "incidents";
        b.classList.toggle("active", active);
        b.setAttribute("aria-selected", String(active));
      });
      renderOpsTable(true);
    }
    const blBar = $("blacklistAddBar");
    if (blBar && !isAdmin) blBar.classList.add("hidden");
  }

  function switchView(view) {
    const isAdmin = (appState.server?.policy?.operatorRole || "OPERATOR") === "ADMIN";
    if (!isAdmin && (view === "hardware" || view === "analytics")) {
      view = "twin";
    }
    closeQuickMenu();
    appState.activeView = view;
    document.querySelectorAll(".nav-item").forEach(b => b.classList.toggle("active", b.dataset.view === view));
    document.querySelectorAll(".view").forEach(v => v.classList.toggle("active", v.id === `view-${view}`));
    document.querySelectorAll(".topbar-group").forEach(g => g.classList.toggle("hidden", g.id !== `topbar-${view}`));
    $("pageTitle").textContent = pageTitles[view];
    if (view === "twin") setTimeout(() => twinCanvas && twinCanvas.resize(), 40);
    if (view === "hardware") { syncWorkingConfigFromServer(false); updateScaleSummary(); updateHardwareSummary(); }
    if (view === "analytics") {
      renderAnalyticsView();
      if (appState.activeAnalyticsTab === "engineering" && !appState.benchmarkLoaded) {
        runAllocationBenchmark();
      }
    }
    if (view === "operations") renderOpsTable(true);
  }

  function switchAnalyticsTab(tab) {
    appState.activeAnalyticsTab = tab;
    document.querySelectorAll("[data-atab]").forEach(btn => {
      const active = btn.dataset.atab === tab;
      btn.classList.toggle("active", active);
      btn.setAttribute("aria-selected", String(active));
    });
    document.querySelectorAll(".atab-panel").forEach(panel => {
      const active = panel.id === `atab-${tab}`;
      panel.classList.toggle("active", active);
      panel.classList.toggle("hidden", !active);
    });
    if (tab === "overview") renderAnalyticsView();
    if (tab === "history") renderAnalyticsBannerAndHistory();
    if (tab === "engineering") {
      if (appState.server) ParkCharts.renderEvPowerChart($("evPowerChartAnalytics"), appState.server.evPowerHistory);
      if (!appState.benchmarkLoaded) runAllocationBenchmark();
    }
  }

  function switchGateTab(tab) {
    document.querySelectorAll("[data-gate-tab]").forEach(btn => {
      const active = btn.dataset.gateTab === tab;
      btn.classList.toggle("active", active);
      btn.setAttribute("aria-selected", String(active));
    });
    document.querySelectorAll(".drawer-tab-panel").forEach(panel => {
      const active = panel.id === `gate-tab-${tab}`;
      panel.classList.toggle("active", active);
      panel.classList.toggle("hidden", !active);
    });
  }

  function closeQuickMenu() {
    const pop = $("quickMenuPopover");
    const btn = $("quickMenuBtn");
    if (pop) pop.classList.add("hidden");
    if (btn) btn.setAttribute("aria-expanded", "false");
  }

  function toggleQuickMenu() {
    const pop = $("quickMenuPopover");
    const btn = $("quickMenuBtn");
    if (!pop || !btn) return;
    const willOpen = pop.classList.contains("hidden");
    pop.classList.toggle("hidden", !willOpen);
    btn.setAttribute("aria-expanded", String(willOpen));
  }

  function rememberFocus() {
    if (!appState.lastFocusedEl) {
      appState.lastFocusedEl = document.activeElement;
    }
  }

  function focusInto(containerEl) {
    if (!containerEl) return;
    requestAnimationFrame(() => {
      const target = containerEl.querySelector(".icon-close, button:not([disabled]), input, select");
      if (target && typeof target.focus === "function") target.focus();
    });
  }

  function restoreFocus() {
    const el = appState.lastFocusedEl;
    appState.lastFocusedEl = null;
    if (el && document.contains(el) && typeof el.focus === "function") {
      el.focus();
    }
  }

  function closeModal(modalId) {
    const m = $(modalId);
    if (!m || !m.classList.contains("open")) return;
    m.classList.remove("open");
    restoreFocus();
  }

  function openModal(modalId) {
    rememberFocus();
    const m = $(modalId);
    if (m) {
      m.classList.add("open");
      focusInto(m);
    }
  }

  function closeAllDrawers() {
    const wasOpen = Array.from(document.querySelectorAll(".drawer")).some(d => d.classList.contains("open"));
    appState.selectedSpotId = null;
    appState.lastSpotDrawerSig = "";
    $("drawerBackdrop").classList.remove("open");
    document.querySelectorAll(".drawer").forEach(d => d.classList.remove("open"));
    if (wasOpen) restoreFocus();
  }

  function openDrawer(drawerId) {
    rememberFocus();
    document.querySelectorAll(".drawer").forEach(d => d.classList.remove("open"));
    $("drawerBackdrop").classList.add("open");
    const el = $(drawerId);
    el.classList.add("open");
    focusInto(el);
  }

  function nextPollDelay(d) {
    if (!d || !d.sim) return 1000;
    const sim = d.sim;
    const busy = sim.running
      || (sim.entities && sim.entities.length > 0)
      || sim.entryGuestBarrier > 0.01
      || sim.entryResBarrier > 0.01
      || sim.exit1Barrier > 0.01
      || sim.exit2Barrier > 0.01
      || sim.entryGuestScanFlash
      || sim.entryResScanFlash
      || sim.exitScanFlash
      || sim.exitLockAlarmFlash
      || sim.rampFloor2Pulse > 0
      || sim.rampFloor3Pulse > 0;
    return busy ? 300 : 1500;
  }

  function scheduleNextPoll() {
    clearTimeout(appState.pollTimer);
    if (document.hidden) return;
    appState.pollTimer = setTimeout(pollState, nextPollDelay(appState.server));
  }

  async function pollState(force = false) {
    if (appState.pollInFlight) {
      if (!force) return;
      if (appState.pollPromise) {
        try { await appState.pollPromise; } catch (_) {}
      }
      if (appState.pollInFlight) return;
    }
    appState.pollInFlight = true;
    const task = (async () => {
      try {
        const data = await ParkApi.get("/api/state");
        appState.server = data;
        twinCanvas.setState(data);

        if (data.garageScale && !appState.scaleSyncedFromServer) {
          syncScaleInputsFromServer(data.garageScale);
          appState.scaleSyncedFromServer = true;
        }

        if (data.sim.demoFocusSeq && data.sim.demoFocusSeq !== appState.lastDemoFocusSeq) {
          appState.lastDemoFocusSeq = data.sim.demoFocusSeq;
          const maxFl = data.garageScale?.floorCount || 3;
          if (data.sim.demoFocusFloor >= 1 && data.sim.demoFocusFloor <= maxFl) setFloor(data.sim.demoFocusFloor);
        }

        renderChrome(data);
        renderTwinOverview(data);
        renderPnlSummary(data);

        // Sync saved simulation runs
        if (Array.isArray(data.simulationRuns)) {
          appState.simulationRuns = data.simulationRuns;
        }
        const prevLatestId = appState.latestSimRun?.runId || 0;
        if (data.latestSimulationRun) {
          appState.latestSimRun = data.latestSimulationRun;
          if (!appState.selectedRunId || data.latestSimulationRun.runId > prevLatestId) {
            if (!appState.selectedRunDetail || appState.selectedRunId === prevLatestId || !appState.selectedRunId) {
              appState.selectedRunId = data.latestSimulationRun.runId;
              appState.selectedRunDetail = data.latestSimulationRun;
            }
          }
        }

        syncWorkingConfigFromServer(false);
        if (appState.activeView === "hardware") updateHardwareSummary();

        if (appState.activeView === "operations") renderOpsTable(false);
        if (appState.activeView === "analytics") {
          ParkCharts.renderCustomerRevenue($("customerRevChart"), data.stats.revenueByCustomerType);
          ParkCharts.renderEvPowerChart($("evPowerChartAnalytics"), data.evPowerHistory);
          renderAnalyticsBannerAndHistory();
        }
        if ($("evPowerModal") && $("evPowerModal").classList.contains("open")) {
          ParkCharts.renderEvPowerChart($("evPowerModalChart"), data.evPowerHistory);
          if (data.evPower && $("evPowerModalMeta")) {
            $("evPowerModalMeta").textContent =
              `Mode: ${data.evPower.strategyName} · Allocated: ${data.evPower.totalAllocatedKw} / ${data.evPower.maxSubstationKw} kW${data.evPower.throttled ? " (load-balanced)" : ""}`;
          }
        }
        if (appState.selectedSpotId && $("spotDrawer").classList.contains("open")) {
          const s = data.spots.find(x => x.spotId === appState.selectedSpotId);
          if (s) {
            const ss = (s.sessions && s.sessions[0]) || {};
            const sig = `${s.status}:${s.parkedCount}:${ss.plate || ""}:${ss.estimatedPayable || 0}:${ss.evPct || 0}:${ss.evSwiped ? 1 : 0}:${ss.vehicleLocked ? 1 : 0}:${ss.paidAt || ""}`;
            const editingDrawerInput = document.activeElement
              && $("spotDrawer").contains(document.activeElement)
              && (document.activeElement.tagName === "INPUT" || document.activeElement.tagName === "SELECT");
            if (sig !== appState.lastSpotDrawerSig && (!editingDrawerInput || s.parkedCount === 0)) {
              const savedVoucher = $("drVoucher")?.value ?? "";
              const savedPayMethod = $("drPayMethod")?.value ?? "";
              appState.lastSpotDrawerSig = sig;
              renderSpotDrawer(s);
              if (s.parkedCount > 0) {
                if ($("drVoucher") && savedVoucher) $("drVoucher").value = savedVoucher;
                if ($("drPayMethod") && savedPayMethod) $("drPayMethod").value = savedPayMethod;
              }
            }
          }
        }
      } catch (_) {
        if ($("engineStatusText")) $("engineStatusText").textContent = "Reconnecting...";
        if ($("clockLabel")) $("clockLabel").textContent = "Offline";
      } finally {
        appState.pollInFlight = false;
        appState.pollPromise = null;
        scheduleNextPoll();
      }
    })();
    appState.pollPromise = task;
    return task;
  }

  function syncScaleInputsFromServer(gs) {
    if (!gs) return;
    if ($("paramSpots") && document.activeElement !== $("paramSpots")) $("paramSpots").value = gs.totalSpots;
    if ($("paramFloors") && document.activeElement !== $("paramFloors")) $("paramFloors").value = gs.floorCount;
    if ($("paramEntryLanes") && document.activeElement !== $("paramEntryLanes")) $("paramEntryLanes").value = gs.entryLanes;
    if ($("paramExitLanes") && document.activeElement !== $("paramExitLanes")) $("paramExitLanes").value = gs.exitLanes;
    if ($("paramSubstationKw") && document.activeElement !== $("paramSubstationKw") && gs.evSubstationLimitKw != null) {
      $("paramSubstationKw").value = Math.round(gs.evSubstationLimitKw);
    }
    updateScaleSummary();
  }

  function syncFloorTabs(d) {
    const floorCount = Math.max(1, Math.min(6, d.garageScale?.floorCount || 3));
    const sel = $("activeFloorsSelect");
    if (sel && sel.options.length !== floorCount) {
      sel.innerHTML = Array.from({ length: floorCount }, (_, idx) => {
        const f = idx + 1;
        const cnt = (d.spots || []).filter(s => s.floor <= f).length;
        return `<option value="${f}">${f} floor${f > 1 ? "s" : ""} (${cnt} bays)</option>`;
      }).join("");
      sel.value = String(Math.min(floorCount, d.policy?.activeFloorCount || floorCount));
    }
    appState.activeFloor = 0;
    if (twinCanvas) twinCanvas.setFloor(0);
  }

  function renderChrome(d) {
    $("clockLabel").textContent = d.clockShort;
    const pill = $("engineStatusPill");
    if (pill) pill.classList.toggle("paused", !d.sim.running);
    if ($("engineStatusText")) {
      $("engineStatusText").textContent = d.sim.running ? `Running · ${d.sim.speed}x` : "Paused";
    }

    $("simToggleBtn").textContent = d.sim.running ? "Pause" : "Run Simulation";
    $("simToggleBtn").classList.toggle("btn-danger", d.sim.running);
    $("simToggleBtn").classList.toggle("btn-primary", !d.sim.running);

    document.querySelectorAll(".seg-btn").forEach(b => b.classList.toggle("active", Number(b.dataset.speed) === d.sim.speed));
    if (document.activeElement !== $("topScenarioSelect")) $("topScenarioSelect").value = d.sim.scenario;
    if (document.activeElement !== $("roleSelect")) $("roleSelect").value = d.policy.operatorRole;
    applyRoleVisibility(d.policy.operatorRole);
    if (document.activeElement !== $("feeStrategySelect")) $("feeStrategySelect").value = d.policy.feeStrategy;
    if (document.activeElement !== $("allocStrategySelect")) $("allocStrategySelect").value = d.policy.allocationStrategy;
    if ($("evLoadStrategySelect") && document.activeElement !== $("evLoadStrategySelect") && d.policy.evLoadStrategy) {
      $("evLoadStrategySelect").value = d.policy.evLoadStrategy;
    }
    if ($("evLimitKwInput") && document.activeElement !== $("evLimitKwInput") && d.policy.evLimitKw != null) {
      $("evLimitKwInput").value = Math.round(d.policy.evLimitKw);
    }
    const dynBtn = $("dynamicPriceToggleBtn");
    if (dynBtn) {
      const dynOn = !!d.policy.dynamicPricingEnabled;
      dynBtn.textContent = dynOn ? "Dynamic Pricing: On" : "Dynamic Pricing: Off";
      dynBtn.classList.toggle("btn-eco-on", dynOn);
    }
    const activePreset = d.hardwareConfig?.basePreset || "CUSTOM";
    const draftPreset = (appState.configDirty && appState.workingConfig)
      ? (appState.workingConfig.basePreset || "CUSTOM")
      : activePreset;
    if ($("planSelect") && document.activeElement !== $("planSelect")) $("planSelect").value = activePreset;
    if ($("activePlanLabel")) {
      $("activePlanLabel").textContent = prettyPlanName(d.hardwareConfig?.configName || "Custom");
    }
    document.querySelectorAll("[data-preset]").forEach(btn => btn.classList.toggle("active", btn.dataset.preset === draftPreset));

    const ecoFloorNum = d.policy.ecoFloorNumber || Math.max(2, d.policy.activeFloorCount || 3);
    const totalCfgFloors = d.policy.configuredFloorCount || d.garageScale?.floorCount || 3;
    const ecoBtn = $("ecoToggleBtn");
    ecoBtn.disabled = totalCfgFloors < 2;
    ecoBtn.textContent = totalCfgFloors < 2
      ? "Floor Eco Mode (requires 2+ floors)"
      : (d.policy.floor3EcoMode
        ? `Floor ${ecoFloorNum} Eco Mode: On`
        : `Floor ${ecoFloorNum} Eco Mode: Off`);
    ecoBtn.classList.toggle("btn-eco-on", !!d.policy.floor3EcoMode && totalCfgFloors >= 2);

    // Sync live garage model (floors & customer groups)
    const activeFl = d.policy.activeFloorCount || 3;
    const enRes = d.policy.enableResident !== false;
    const enVip = d.policy.enableVip !== false;
    const enBook = d.policy.enablePreBooking !== false;
    if ($("activeFloorsSelect") && document.activeElement !== $("activeFloorsSelect")) {
      $("activeFloorsSelect").value = String(activeFl);
    }
    if ($("liveResChk") && document.activeElement !== $("liveResChk")) $("liveResChk").checked = enRes;
    if ($("liveVipChk") && document.activeElement !== $("liveVipChk")) $("liveVipChk").checked = enVip;
    if ($("liveBookChk") && document.activeElement !== $("liveBookChk")) $("liveBookChk").checked = enBook;

    document.querySelectorAll(".floor-tab").forEach(b => {
      b.classList.toggle("hidden", Number(b.dataset.floor) > activeFl);
    });
    if (appState.activeFloor > activeFl) {
      setFloor(activeFl);
    }
    syncFloorTabs(d);
    const resChip = document.querySelector('[data-demo="resident"]');
    const vipChip = document.querySelector('[data-demo="vip"]');
    if (resChip) resChip.classList.toggle("hidden", !enRes);
    if (vipChip) vipChip.classList.toggle("hidden", !enVip);
  }

  function renderPlanCapBar(d) {
    const el = $("planCapText");
    if (!el || !d.hardwareConfig) return;
    const hw = d.hardwareConfig;
    const qtys = hw.quantities || {};
    const gs = d.garageScale || {};
    const totalSpots = d.spots?.length || gs.totalSpots || 60;
    const floorCount = gs.floorCount || d.policy?.configuredFloorCount || 3;
    const entryLanes = gs.entryLanes || 2;
    const exitLanes = gs.exitLanes || 2;
    const camCount = d.spots ? d.spots.filter(s => s.hasPgsCamera).length : (qtys.PGS_SPOT_CAMERA || 0);
    const lockCount = d.spots ? d.spots.filter(s => s.hasFloorLock).length : (qtys.SMART_FLOOR_LOCK || 0);
    const evCount = d.spots ? d.spots.filter(s => s.hasEvCharger).length
      : ((qtys.EV_CHARGER_MOTO || 0) + (qtys.EV_CHARGER_AC || 0) + (qtys.EV_CHARGER_DC_FAST || 0));
    const hasRamp = (qtys.RAMP_ZONE_SENSOR || 0) >= floorCount || camCount >= totalSpots;
    const entrySec = Number(d.capabilities?.entryGateSeconds || 14.0);
    const detectText = camCount >= totalSpots
      ? "full-garage auto violation detection"
      : (camCount > 0 ? "key-zone auto detection" : "manual violation check");
    el.innerHTML =
      `Active: <strong>${esc(prettyPlanName(hw.configName))}</strong>` +
      ` · ${totalSpots} bays · ${entryLanes}/${exitLanes} lanes` +
      ` · Gate ~${entrySec.toFixed(1)}s/veh` +
      ` · Floor Counter: ${hasRamp ? "Yes" : "No"}` +
      ` · Bay Camera: ${camCount}/${totalSpots} (${detectText})` +
      ` · Floor Locks: ${lockCount}` +
      ` · EV Chargers: ${evCount}`;
  }

  function renderGuidedRunBar(d) {
    const bar = $("guidedRunBar");
    if (!bar) return;
    if ((d.policy?.operatorRole || "OPERATOR") !== "ADMIN") {
      bar.classList.add("hidden");
      return;
    }
    const g = d.sim?.guidedRun;
    if (!g || (!g.active && !g.completed)) {
      bar.classList.add("hidden");
      return;
    }
    bar.classList.remove("hidden");
    bar.classList.toggle("completed", !g.active && !!g.completed);
    const titleEl = $("guidedRunTitle");
    const metaEl = $("guidedRunMeta");
    const fillEl = $("guidedProgressFill");
    const cntEl = $("guidedCountersText");
    const finishBtn = $("guidedFinishNowBtn");
    const viewBtn = $("guidedViewAnalyticsBtn");
    const dismissBtn = $("guidedDismissBtn");

    if (g.active) {
      titleEl.textContent = `Simulating 1 operating day - ${prettyPlanName(g.configName)}`;
      metaEl.textContent = `${g.progressPct || 0}% · ${Number(g.elapsedHours || 0).toFixed(1)} / ${g.targetHours || 12} hrs`;
      fillEl.style.width = `${Math.min(100, Math.max(4, g.progressPct || 0))}%`;
      cntEl.textContent = `Served: ${g.liveServed || 0} · Balked: ${g.liveBalked || 0} · EV Energy: ${Number(g.liveEvKwh || 0).toFixed(1)} kWh · Est. Revenue: ${fmtVnd(g.liveRevenue || 0)}`;
      finishBtn.classList.remove("hidden");
      viewBtn.classList.add("hidden");
      dismissBtn.classList.add("hidden");
    } else {
      titleEl.textContent = `Completed live demo + 12-day projection (Run #${g.completedRunId || ""})`;
      metaEl.textContent = `100% · ${g.targetHours || 12} / ${g.targetHours || 12} hrs`;
      fillEl.style.width = "100%";
      cntEl.textContent = `Served: ${g.liveServed || 0} · Balked: ${g.liveBalked || 0} · EV Energy: ${Number(g.liveEvKwh || 0).toFixed(1)} kWh · Est. Revenue: ${fmtVnd(g.liveRevenue || 0)}`;
      finishBtn.classList.add("hidden");
      viewBtn.classList.remove("hidden");
      dismissBtn.classList.remove("hidden");
    }
  }

  function renderGateGuardPanel(d) {
    const btn = $("toggleManualGateBtn");
    const countBadge = $("gatePendingCount");
    const list = $("gateGuardList");
    const tabEn = $("gateTabEntry");
    const tabEx = $("gateTabExit");
    if (!btn || !countBadge || !list) return;
    const manual = !!d.sim?.manualGateMode;
    btn.textContent = manual ? "Manual (1x)" : "Auto";
    btn.classList.toggle("btn-primary", manual);
    btn.classList.toggle("btn-outline", !manual);

    const checks = d.sim?.pendingGateChecks || [];
    const entryChecks = checks.filter(c => c.direction === "ENTRY");
    const exitChecks = checks.filter(c => c.direction === "EXIT");
    countBadge.textContent = `${checks.length} waiting`;
    countBadge.className = `badge ${checks.length > 0 ? "badge-amber" : "badge-neutral"}`;
    if (tabEn) tabEn.textContent = `Entry Gate (${entryChecks.length})`;
    if (tabEx) tabEx.textContent = `Exit Gate (${exitChecks.length})`;

    const activeTab = appState.activeGateTab || "ENTRY";
    if (tabEn) { tabEn.classList.toggle("active", activeTab === "ENTRY"); tabEn.setAttribute("aria-selected", String(activeTab === "ENTRY")); }
    if (tabEx) { tabEx.classList.toggle("active", activeTab === "EXIT"); tabEx.setAttribute("aria-selected", String(activeTab === "EXIT")); }

    const visibleChecks = activeTab === "ENTRY" ? entryChecks : exitChecks;
    const sig = `${manual}|${activeTab}|` + JSON.stringify(visibleChecks.map(c => [c.entityId, c.severity, c.issue, c.canApprove, c.feeEstimate]));
    if (sig === appState.lastGateSig) return;
    appState.lastGateSig = sig;

    if (!manual && visibleChecks.length === 0) {
      list.innerHTML = `<div class="gate-empty">Auto mode is active. Click <b>Auto</b> above to switch to manual barrier approval.</div>`;
      return;
    }
    if (visibleChecks.length === 0) {
      list.innerHTML = `<div class="gate-empty">No vehicles waiting at ${activeTab === "ENTRY" ? "entry" : "exit"} gate.</div>`;
      return;
    }
    list.innerHTML = visibleChecks.map(c => {
      const isEntry = c.direction === "ENTRY";
      const dirLabel = `LANE ${c.lane}`;
      const idInfo = c.cardId ? ` · Card: <b>${esc(c.cardId)}</b>` : (c.bookingCode ? ` · Code: <b>${esc(c.bookingCode)}</b>` : "");
      const evInfo = c.electric && !isEntry ? ` · Pin ${c.evPct}% (${c.evKwh} kWh)` : "";
      const feeInfo = !isEntry ? ` · Est. Fee: <b>${fmtVnd(c.feeEstimate || 0)}</b>` : "";
      const okLabel = isEntry ? "Approve & Open" : (c.vehicleLocked ? "Admin Unlock & Release" : "Collect & Open");
      const noLabel = isEntry ? "Deny Entry" : "Hold Vehicle";
      return `<div class="gate-card ${esc(c.severity)}">
        <div class="gate-card-top">
          <span class="badge ${isEntry ? "badge-blue" : "badge-amber"}">${dirLabel}</span>
          <span class="gate-card-plate mono">${esc(c.plate)}</span>
        </div>
        <div class="gate-card-meta">
          ${esc(c.vehicleType)}${c.electric ? " (EV)" : ""} · ${esc(c.customerLabel)}${idInfo}<br/>
          Bay: <b class="mono">${esc(c.spotId || "Auto")}</b>${evInfo}${feeInfo}
        </div>
        <div class="gate-card-issue">${esc(String(c.issue || "").replace(/\s*—\s*/g, ": "))}</div>
        <div class="gate-card-actions">
          <button class="btn btn-primary btn-sm" type="button" data-gate-approve="${c.entityId}" ${c.canApprove ? "" : "disabled"}>${c.canApprove ? okLabel : "Admin unlock required"}</button>
          <button class="btn btn-outline btn-sm" type="button" data-gate-reject="${c.entityId}">${noLabel}</button>
        </div>
      </div>`;
    }).join("");

    list.querySelectorAll("[data-gate-approve]").forEach(b => b.addEventListener("click", async () => {
      try {
        const res = await ParkApi.post("/api/gate/decision", { entityId: Number(b.dataset.gateApprove), approve: true });
        toast(String(res.message || "").replace(/\s*—\s*/g, ": "), res.ok ? "ok" : "err");
        if (res.formattedReceipt) { $("receiptPre").textContent = res.formattedReceipt; openModal("receiptModal"); }
        pollState();
      } catch (err) { toast(err.message, "err"); }
    }));
    list.querySelectorAll("[data-gate-reject]").forEach(b => b.addEventListener("click", async () => {
      try {
        const res = await ParkApi.post("/api/gate/decision", { entityId: Number(b.dataset.gateReject), approve: false });
        toast(String(res.message || "").replace(/\s*—\s*/g, ": "), "warn");
        pollState();
      } catch (err) { toast(err.message, "err"); }
    }));
  }

  function renderTwinOverview(d) {
    renderPlanCapBar(d);
    renderGuidedRunBar(d);
    renderGateGuardPanel(d);
    const st = d.stats;
    const activeFl = d.policy?.activeFloorCount || 3;
    if (activeFl < 3 && d.spots) {
      const openSpots = d.spots.filter(s => s.floor <= activeFl);
      const openAvail = openSpots.filter(s => s.status === "AVAILABLE" && !s.parkedCount).length;
      const openUsed = openSpots.length - openAvail;
      const openPct = openSpots.length ? Math.round((openUsed * 100) / openSpots.length) : 0;
      $("kpiAvailable").textContent = `${openAvail} / ${openSpots.length}`;
      $("kpiOccMeta").textContent = `${openPct}% occupied (${activeFl} floor${activeFl > 1 ? "s" : ""} open)`;
    } else {
      $("kpiAvailable").textContent = `${st.availableSpots} / ${st.totalSpots}`;
      $("kpiOccMeta").textContent = `${st.occupancyRate.toFixed(0)}% occupied`;
    }
    $("kpiRevenue").textContent = fmtVnd(st.totalRevenue);
    $("kpiAccruedMeta").textContent = `Accrued active stays: ${fmtVnd(st.unbilledAccruedRevenue || 0)}`;
    if ($("kpiSurgeMeta")) {
      const dynOn = !!d.policy?.dynamicPricingEnabled;
      $("kpiSurgeMeta").classList.toggle("hidden", !dynOn);
      if (dynOn) {
        $("kpiSurgeMeta").textContent = `Dynamic pricing: ×${Number(d.policy.surgeMultiplier || 1).toFixed(1)}`;
      }
    }

    const z = d.zoneSummary;
    if (z) {
      const evFull = z.evCarTotal > 0 && z.evCarUsed >= z.evCarTotal;
      $("kpiEvStatus").textContent = `${z.evCarUsed} / ${z.evCarTotal} bays`;
      $("kpiEvMeta").textContent = evFull
        ? `All chargers full${z.evOverflowCount ? ` (${z.evOverflowCount} in regular bays)` : ""}`
        : `${Math.max(0, z.evCarTotal - z.evCarUsed)} chargers free on Floor 2`;
      $("evMetricCell").classList.toggle("ev-full", evFull);
      $("quickAddDcBtn").classList.toggle("hidden", !evFull);
    }
    if ($("kpiEvPowerMeta") && d.evPower) {
      const p = d.evPower;
      $("kpiEvPowerMeta").classList.toggle("throttled", !!p.throttled);
      $("kpiEvPowerMeta").textContent = p.throttled
        ? `Load: ${p.totalAllocatedKw} / ${p.maxSubstationKw} kW (balanced)`
        : `Load: ${p.totalAllocatedKw} / ${p.maxSubstationKw} kW`;
    }

    const totalFloors = Math.max(1, Math.min(6, d.garageScale?.floorCount || 3));
    const activeFlCount = Math.min(totalFloors, d.policy?.activeFloorCount || totalFloors);
    let allAvail = 0, allTotal = 0;
    for (let f = 1; f <= totalFloors; f++) {
      const floorSpots = d.spots.filter(s => s.floor === f);
      const avail = floorSpots.filter(s => s.status === "AVAILABLE" && !s.parkedCount).length;
      if (f <= activeFlCount) { allAvail += avail; allTotal += floorSpots.length; }
      const badge = $(`f${f}Count`);
      if (badge) badge.textContent = `open ${avail}/${floorSpots.length}`;
    }
    const allBadge = $("f0Count");
    if (allBadge) allBadge.textContent = `open ${allAvail}/${allTotal}`;

    const tone = d.sim.lastDecision?.tone || "info";
    $("statusLine").className = `status-line ${tone}`;
    $("telemetryText").textContent = d.sim.lastTelemetry;

    const logs = d.sim.logs || [];
    $("logCountBadge").textContent = logs.length;
    const logSig = `${logs.length}:${logs[0]?.time || ""}:${logs[0]?.message || ""}`;
    if (logSig !== appState.lastLogSig) {
      appState.lastLogSig = logSig;
      $("liveLogFeed").innerHTML = logs.slice(0, 30).map(l =>
        `<div class="log-item log-${esc(l.level)}"><span class="log-dot"></span><div><span class="log-time">${esc(l.time)}</span>${esc(l.message)}</div></div>`
      ).join("") || `<div style="color:#64748b;font-size:12.5px;">No events yet.</div>`;
    }
  }

  function renderPnlSummary(d) {
    const p = d.pnl;
    $("pnlGross").textContent = fmtVnd(p.grossRevenue);
    $("pnlHours").textContent = `${d.simulatedHours} simulated hours`;
    $("pnlOpex").textContent = fmtVnd(p.totalOpex);
    const ecoFloorNum = d.policy?.ecoFloorNumber || Math.max(2, d.policy?.activeFloorCount || 3);
    $("pnlEcoSaved").textContent = `Floor ${ecoFloorNum} Eco saved: ${fmtVnd(p.ecoSaved)}`;
    $("pnlNet").textContent = fmtVnd(p.netProfit);
    $("pnlNet").classList.toggle("accent-emerald", p.netProfit >= 0);
    $("pnlNet").classList.toggle("accent-red", p.netProfit < 0);
    $("pnlMargin").textContent = `Profit margin: ${p.marginPct}%`;

    const pnlDiff = Math.round((p.grossRevenue - p.totalOpex) - p.netProfit);
    const leakText = Math.abs(pnlDiff) > 0 ? ` · Deductions/other: <b>${fmtVnd(pnlDiff)}</b>` : "";
    $("opexBreakdownText").innerHTML =
      `Costs: Staffing <b>${fmtVnd(p.staffingCost)}</b> · Lighting <b>${fmtVnd(p.floorElectricityCost)}</b> · ` +
      `EV Energy <b>${fmtVnd(p.evElectricityCogs)}</b> · Maintenance <b>${fmtVnd(p.hardwareOpexCost)}</b> · ` +
      `Payment fees <b>${fmtVnd(p.gatewayCost)}</b>${leakText}`;
  }

  function setFloor(floor) {
    appState.activeFloor = floor;
    twinCanvas.setFloor(floor);
    document.querySelectorAll(".floor-tab").forEach(b => {
      const active = Number(b.dataset.floor) === floor;
      b.classList.toggle("active", active);
      b.setAttribute("aria-selected", String(active));
    });
  }

  // ------------------------------------------------------- Device Table
  function renderDeviceTable() {
    if (!appState.server || !appState.workingConfig) return;
    const cfg = appState.workingConfig;
    const body = $("bomTableBody");
    body.innerHTML = appState.server.deviceCatalog.map(dev => {
      const qty = cfg.quantities[dev.key] || 0;
      const capexMil = ((cfg.unitCapex[dev.key] ?? dev.defaultCapex) / 1e6).toFixed(1);
      const maintK = Math.round((cfg.unitMonthlyMaint[dev.key] ?? dev.defaultMaint) / 1e3);
      const lineCapex = qty * (cfg.unitCapex[dev.key] ?? dev.defaultCapex);
      return `<tr data-key="${esc(dev.key)}">
        <td><strong>${esc(prettyDeviceName(dev.name))}</strong><span class="dev-sub">${esc(prettyDeviceImpact(dev.impact))}</span></td>
        <td class="center">
          <div class="stepper">
            <button type="button" class="qty-dec" data-key="${esc(dev.key)}" aria-label="Decrease">-</button>
            <input type="number" class="qty-val tabular" min="0" max="1000" data-key="${esc(dev.key)}" value="${qty}" />
            <button type="button" class="qty-inc" data-key="${esc(dev.key)}" aria-label="Increase">+</button>
          </div>
        </td>
        <td class="right"><input type="number" class="inline-num capex-val" min="0" step="0.5" data-key="${esc(dev.key)}" value="${capexMil}" /></td>
        <td class="right"><input type="number" class="inline-num maint-val" min="0" step="50" data-key="${esc(dev.key)}" value="${maintK}" /></td>
        <td class="right tabular"><strong class="line-capex">${fmtMil(lineCapex)}</strong></td>
      </tr>`;
    }).join("");

    body.querySelectorAll(".qty-dec").forEach(b => b.addEventListener("click", () => adjustQty(b.dataset.key, -1)));
    body.querySelectorAll(".qty-inc").forEach(b => b.addEventListener("click", () => adjustQty(b.dataset.key, 1)));
    body.querySelectorAll(".qty-val").forEach(inp => inp.addEventListener("change", () => setQty(inp.dataset.key, Math.max(0, parseInt(inp.value, 10) || 0))));
    body.querySelectorAll(".capex-val").forEach(inp => inp.addEventListener("change", () => {
      cfg.unitCapex[inp.dataset.key] = Math.max(0, Math.round((parseFloat(inp.value) || 0) * 1e6));
      markConfigDirty(inp.dataset.key);
    }));
    body.querySelectorAll(".maint-val").forEach(inp => inp.addEventListener("change", () => {
      cfg.unitMonthlyMaint[inp.dataset.key] = Math.max(0, Math.round((parseFloat(inp.value) || 0) * 1e3));
      markConfigDirty(inp.dataset.key);
    }));
  }

  function adjustQty(key, delta) { setQty(key, Math.max(0, (appState.workingConfig.quantities[key] || 0) + delta)); }
  function setQty(key, val) {
    appState.workingConfig.quantities[key] = val;
    const row = document.querySelector(`tr[data-key="${key}"]`);
    if (row) row.querySelector(".qty-val").value = val;
    markConfigDirty(key);
  }

  function markConfigDirty(changedKey) {
    appState.configDirty = true;
    appState.workingConfig.basePreset = null;
    appState.workingConfig.configName = "Custom";
    if (changedKey) {
      const row = document.querySelector(`tr[data-key="${changedKey}"]`);
      if (row) {
        const line = (appState.workingConfig.quantities[changedKey] || 0) * (appState.workingConfig.unitCapex[changedKey] || 0);
        row.querySelector(".line-capex").textContent = fmtMil(line);
      }
    }
    updateHardwareSummary();
  }

  function updateHardwareSummary() {
    if (!appState.workingConfig) return;
    const cfg = appState.workingConfig;
    const params = currentSimParams();
    const totalCapex = Object.keys(cfg.quantities).reduce((s, k) => s + (cfg.quantities[k] || 0) * (cfg.unitCapex[k] || 0), 0);
    const totalMaint = Object.keys(cfg.quantities).reduce((s, k) => s + (cfg.quantities[k] || 0) * (cfg.unitMonthlyMaint[k] || 0), 0);
    $("hwTotalCapex").textContent = fmtVnd(totalCapex);
    const stale = isDraftStale();
    if ($("hwConfigName")) $("hwConfigName").textContent = prettyPlanName(cfg.configName) + (stale ? " (not simulated)" : "");
    const activeDraftPreset = cfg.basePreset || "CUSTOM";
    document.querySelectorAll("[data-preset]").forEach(btn => btn.classList.toggle("active", btn.dataset.preset === activeDraftPreset));
    if ($("hwMaintMeta")) $("hwMaintMeta").textContent = `Est. maint.: ${fmtMil(totalMaint)}/mo`;
    if ($("simStaleBanner")) $("simStaleBanner").classList.toggle("hidden", !stale);

    const netEl = $("hwLiveNet");
    const payEl = $("hwLivePayback");
    const matched = findLatestMatchingRun();
    if (!stale && matched && matched.financial) {
      netEl.classList.remove("metric-pending");
      payEl.classList.remove("metric-pending");
      netEl.textContent = `${fmtMil(matched.financial.monthlyNet)}/mo`;
      netEl.classList.toggle("accent-emerald", matched.financial.monthlyNet >= 0);
      netEl.classList.toggle("accent-red", matched.financial.monthlyNet < 0);
      payEl.textContent = totalCapex === 0
        ? "Zero CapEx"
        : (matched.financial.paybackMonths >= 999
          ? "Not recovered"
          : `${Number(matched.financial.paybackMonths).toFixed(1)} mo`);
      if ($("hwMaintMeta")) $("hwMaintMeta").textContent = `From Run #${matched.runId} · Maint. ${fmtMil(totalMaint)}/mo`;
    } else {
      netEl.classList.add("metric-pending");
      netEl.classList.remove("accent-emerald", "accent-red");
      netEl.textContent = "Not simulated";
      payEl.classList.add("metric-pending");
      payEl.textContent = "Pending";
    }

    const totalLanes = params.entryLanes + params.exitLanes;
    const gateDevices = (cfg.quantities.LPR_CAMERA || 0)
      + (cfg.quantities.RFID_UHF_READER || 0)
      + (cfg.quantities.HIGH_SPEED_BARRIER || 0)
      + (cfg.quantities.PAY_ON_FOOT_KIOSK || 0);
    let entrySec;
    if (gateDevices === 0) {
      entrySec = 24.0;
    } else {
      const lpr = Math.min(1, (cfg.quantities.LPR_CAMERA || 0) / totalLanes);
      const rfid = Math.min(1, (cfg.quantities.RFID_UHF_READER || 0) / params.entryLanes);
      const fastB = Math.min(1, (cfg.quantities.HIGH_SPEED_BARRIER || 0) / totalLanes);
      entrySec = Math.max(2.8, Math.min(15, 14 - 6.2 * lpr - 2.6 * rfid - 2.0 * fastB));
    }
    if ($("hwGateSpeed")) {
      $("hwGateSpeed").textContent = gateDevices === 0
        ? `Manual gate: ~${entrySec.toFixed(1)} s/veh`
        : `Avg gate time: ~${entrySec.toFixed(1)} s/veh`;
    }

    const evNote = $("evTransformerNote");
    if (evNote) {
      const totalEvKw = (cfg.quantities.EV_CHARGER_MOTO || 0) * 2
        + (cfg.quantities.EV_CHARGER_AC || 0) * 22
        + (cfg.quantities.EV_CHARGER_DC_FAST || 0) * 60;
      const limitKw = Math.round(params.evSubstationLimitKw || 120);
      if (totalEvKw > limitKw) {
        evNote.classList.remove("hidden");
        evNote.textContent = `Total peak EV demand (${totalEvKw} kW) exceeds substation limit (${limitKw} kW). Increase the substation limit in Customize Scale or budget a transformer upgrade.`;
      } else {
        evNote.classList.add("hidden");
      }
    }
  }

  async function runSimulationExperiment(mode) {
    if (appState.simRunningExperiment) return;
    if (!appState.workingConfig) syncWorkingConfigFromServer(false);
    const cfg = {
      ...appState.workingConfig,
      projectName: $("projectNameInput").value || appState.workingConfig.projectName
    };
    const params = currentSimParams();
    if (mode === "VISUAL" && appState.server) {
      const gs = appState.server.garageScale || {};
      const activeVehicles = appState.server.stats?.activeVehicles || 0;
      const layoutChanges = (params.totalSpots !== (gs.totalSpots || 60))
        || (params.floorCount !== (gs.floorCount || 3));
      if (activeVehicles > 0 && layoutChanges) {
        const ok = window.confirm(
          `There are currently ${activeVehicles} vehicles inside the garage.\n` +
          `Resizing to ${params.totalSpots} bays · ${params.floorCount} floors will reset parked vehicles on the map. Continue?`
        );
        if (!ok) return;
      }
    }
    appState.simRunningExperiment = true;
    try {
      const res = await ParkApi.post("/api/sim/run-experiment", {
        mode,
        config: cfg,
        params,
        applyToGarage: mode === "VISUAL"
      });
      if (mode === "VISUAL") {
        appState.configDirty = false;
        switchView("twin");
        await pollState(true);
        syncWorkingConfigFromServer(true);
        toast(res.message || "Running 1-day visual simulation on the map...", "ok");
      } else {
        if (res.run) {
          appState.latestSimRun = res.run;
          appState.selectedRunId = res.run.runId;
          appState.selectedRunDetail = res.run;
        }
        if (Array.isArray(res.history)) appState.simulationRuns = res.history;
        updateHardwareSummary();
        renderAnalyticsView();
        toast(res.message || `Completed simulation Run #${res.run?.runId}.`, "ok");
      }
    } catch (err) {
      toast(err.message, "err");
    } finally {
      appState.simRunningExperiment = false;
    }
  }

  function renderAnalyticsBannerAndHistory() {
    const banner = $("analyticsSimBanner");
    const bannerText = $("analyticsSimBannerText");
    const activeRun = appState.selectedRunDetail || appState.latestSimRun;
    const stale = isDraftStale();

    if (banner && bannerText) {
      banner.classList.toggle("stale", stale);
      if ($("analyticsStaleActions")) {
        $("analyticsStaleActions").classList.toggle("hidden", !stale);
      }
      if (stale) {
        bannerText.innerHTML = `Hardware or pricing changed since the last simulation.${activeRun ? ` Showing previous <strong>Run #${activeRun.runId}</strong>.` : ""}`;
      } else if (activeRun) {
        bannerText.innerHTML = `Data from <strong>Run #${activeRun.runId}</strong> · ${esc(prettyPlanName(activeRun.configName))} · ${esc(activeRun.modeLabel)} · ${esc(activeRun.time)}`;
      } else {
        bannerText.textContent = "No simulation runs yet. Click Fast Simulation or Visual Simulation in Hardware & Costs.";
      }
    }

    const runs = appState.simulationRuns || [];
    if ($("simRunsCountBadge")) {
      $("simRunsCountBadge").textContent = String(runs.length);
    }

    const histBody = $("simHistoryTableBody");
    if (!histBody) return;
    if (runs.length === 0) {
      histBody.innerHTML = `<tr><td colspan="9" style="text-align:center;color:#64748b;">No saved simulation runs yet.</td></tr>`;
      return;
    }
    const selId = appState.selectedRunDetail?.runId || appState.latestSimRun?.runId;
    histBody.innerHTML = runs.map(r => {
      const isSel = r.runId === selId;
      const summaryEn = String(r.configSummary || "")
        .replace(/(\d+)\s*ô/g, "$1 bays")
        .replace(/(\d+)\s*tầng/g, "$1 floors")
        .replace(/làn/g, "lanes")
        .replace(/trạm\s*/g, "")
        .replace(/camera bays/g, "cameras")
        .replace(/camera ô/g, "cameras")
        .replace(/khóa sàn/g, "locks")
        .replace(/điểm\/trụ sạc/g, "chargers");
      return `<tr class="${isSel ? "row-selected-run" : ""}">
        <td><strong>#${r.runId}</strong><span class="dev-sub">${esc(r.mode === "VISUAL" ? "Live Visual" : "Fast 12-day")}</span></td>
        <td><strong>${esc(prettyPlanName(r.configName))}</strong><span class="dev-sub">${esc(summaryEn)}</span></td>
        <td class="right tabular">${fmtMil(r.capex)}</td>
        <td class="right tabular">${r.servedPerDay} / <span class="${r.balkedPerDay > 0 ? "accent-amber" : ""}">${r.balkedPerDay}</span></td>
        <td class="right tabular">${Number(r.evKwhPerDay || 0).toFixed(1)}\u00A0kWh</td>
        <td class="right tabular">${fmtMil(r.monthlyOpex)}</td>
        <td class="right tabular"><strong class="${r.monthlyNet >= 0 ? "accent-emerald" : "accent-red"}">${fmtMil(r.monthlyNet)}</strong></td>
        <td class="right tabular">${r.paybackMonths >= 999 ? "-" : `${Number(r.paybackMonths).toFixed(1)}\u00A0mo`}</td>
        <td class="center">${isSel
          ? `<span class="badge-static">Viewing</span>`
          : `<button class="btn btn-outline btn-sm" data-view-run="${r.runId}" type="button">View</button>`}</td>
      </tr>`;
    }).join("");

    histBody.querySelectorAll("[data-view-run]").forEach(btn => {
      btn.addEventListener("click", async () => {
        const targetId = Number(btn.dataset.viewRun);
        await selectSimulationRun(targetId);
      });
    });
  }

  async function selectSimulationRun(runId) {
    if (appState.latestSimRun?.runId === runId) {
      appState.selectedRunId = runId;
      appState.selectedRunDetail = appState.latestSimRun;
      switchAnalyticsTab("overview");
      toast(`Viewing data from Run #${runId}.`, "ok");
      return;
    }
    try {
      const res = await ParkApi.get("/api/sim/runs");
      const found = (res.runs || []).find(r => r.runId === runId);
      if (found) {
        appState.selectedRunId = runId;
        appState.selectedRunDetail = found;
        switchAnalyticsTab("overview");
        toast(`Viewing data from Run #${runId}.`, "ok");
      }
    } catch (err) {
      toast(err.message, "err");
    }
  }

  function renderAnalyticsView() {
    const run = appState.selectedRunDetail || appState.latestSimRun;
    renderAnalyticsBannerAndHistory();
    if (!run) return;

    const p = run.params || currentSimParams();
    const op = run.operational || {};
    const fin = run.financial || {};

    if ($("analyticsScaleMeta")) {
      $("analyticsScaleMeta").textContent = `Run #${run.runId} · ${p.totalSpots} bays · ${p.floorCount} floors · ${p.entryLanes} entry / ${p.exitLanes} exit lanes · ${p.evSharePct}% EV`;
    }
    if ($("opEvidenceSubtitle")) {
      $("opEvidenceSubtitle").textContent =
        `Daily average over ${op.simulatedDays || 12} simulated days. All revenue and cost metrics above derive from these numbers.`;
    }
    if ($("opServed")) $("opServed").textContent = `${op.servedPerDay ?? "—"} visits/day`;
    if ($("opServedMeta")) $("opServedMeta").textContent =
      `Balked: ${op.balkedPerDay ?? 0} · Full: ${op.rejectedPerDay ?? 0} · Avg wait: ${Number(op.avgWaitSec || 0).toFixed(1)}s`;
    if ($("opEvSessions")) $("opEvSessions").textContent = `${op.evSessionsPerDay ?? 0} visits/day`;
    if ($("opEvMeta")) $("opEvMeta").textContent =
      `Energy: ${Number(op.evKwhPerDay || 0).toFixed(1)}\u00A0kWh/day · Cost: ${fmtMil(fin.evCogs || 0)}/mo`;
    if ($("opViolations")) $("opViolations").textContent = `${op.violationsCaughtPerDay ?? 0} caught/day`;
    if ($("opViolationsMeta")) $("opViolationsMeta").textContent =
      `Missed: ${op.violationsMissedPerDay ?? 0}/day (no bay camera)`;
    if ($("opOccupancy")) $("opOccupancy").textContent = `${Number(op.avgOccPct || 0).toFixed(1)}%`;
    if ($("opOccMeta")) $("opOccMeta").textContent =
      `Peak: ${Number(op.peakOccPct || 0).toFixed(1)}% · ${p.totalSpots} bays / ${p.floorCount} floors`;

    if ($("roiProjCapex")) {
      $("roiProjCapex").textContent = fmtVnd(run.capex || 0);
      if ($("roiProjPlan")) $("roiProjPlan").textContent = `${prettyPlanName(run.configName)} (Run #${run.runId})`;
      const netEl = $("roiProjNet");
      netEl.textContent = `${fmtMil(fin.monthlyNet || 0)}/mo`;
      netEl.classList.toggle("accent-emerald", (fin.monthlyNet || 0) >= 0);
      netEl.classList.toggle("accent-red", (fin.monthlyNet || 0) < 0);
      const diffGap = Math.round(((fin.monthlyGross || 0) - (fin.monthlyOpex || 0)) - (fin.monthlyNet || 0));
      if ($("roiProjRevOpex")) {
        $("roiProjRevOpex").textContent = Math.abs(diffGap) > 50_000
          ? `Rev ${fmtMil(fin.monthlyGross || 0)} - OpEx ${fmtMil(fin.monthlyOpex || 0)} - Deductions ${fmtMil(diffGap)}`
          : `Revenue ${fmtMil(fin.monthlyGross || 0)} · OpEx ${fmtMil(fin.monthlyOpex || 0)}`;
      }
      $("roiProjPayback").textContent = (run.capex || 0) === 0
        ? "Zero CapEx"
        : ((!Number.isFinite(fin.paybackMonths) || fin.paybackMonths >= 999)
          ? "Not recovered"
          : `${Number(fin.paybackMonths).toFixed(1)}\u00A0mo`);
      if ($("roiProjWait")) {
        $("roiProjWait").textContent = (run.capex || 0) > 0 && Number.isFinite(fin.paybackMonths) && fin.paybackMonths < 999
          ? `CapEx ${fmtMil(run.capex || 0)} / Net ${fmtMil(fin.monthlyNet || 0)}`
          : "Setup cost / monthly profit";
      }
    }

    const comparisons = run.comparisons || [];
    if (comparisons.length > 0) {
      ParkCharts.renderCashflow($("cashflowChart"), comparisons);
      $("roiTableBody").innerHTML = comparisons.map(r => {
        const cls = r.isCustom ? "row-custom" : (r.recommended ? "row-best" : "");
        const tag = r.recommended ? `<span class="badge badge-green">Recommended</span>`
          : (r.isCustom ? `<span class="badge badge-blue">Run #${run.runId}</span>` : `<span class="badge badge-neutral">Baseline</span>`);
        return `<tr class="${cls}">
          <td>${esc(prettyPlanName(r.configName))}</td>
          <td class="right tabular">${fmtMil(r.capex)}</td>
          <td class="right tabular">${fmtMil(r.monthlyGross)}</td>
          <td class="right tabular">${fmtMil(r.monthlyOpex)}</td>
          <td class="right tabular"><strong>${fmtMil(r.monthlyNet)}</strong></td>
          <td class="right tabular">${r.paybackMonths >= 999 ? "—" : `${Number(r.paybackMonths).toFixed(1)} mo`}</td>
          <td>${tag}</td>
        </tr>`;
      }).join("");
    }
    if (appState.server) {
      ParkCharts.renderCustomerRevenue($("customerRevChart"), appState.server.stats.revenueByCustomerType);
      ParkCharts.renderEvPowerChart($("evPowerChartAnalytics"), appState.server.evPowerHistory);
    }
  }

  async function runRoiComparison() {
    await runSimulationExperiment("FAST");
  }

  async function applyPlanPreset(tier) {
    document.querySelectorAll("[data-preset]").forEach(btn => btn.classList.toggle("active", btn.dataset.preset === tier));
    const p = currentSimParams();
    try {
      const res = await ParkApi.post("/api/hardware/preset", {
        tier,
        totalSpots: p.totalSpots,
        floorCount: p.floorCount,
        entryLanes: p.entryLanes,
        exitLanes: p.exitLanes,
        projectName: $("projectNameInput").value,
        syncPhysicalSpots: true
      });
      appState.configDirty = false;
      await pollState(true);
      syncWorkingConfigFromServer(true);
      renderDeviceTable();
      updateHardwareSummary();
      if (appState.activeView === "analytics") renderAnalyticsView();
    } catch (err) {
      toast(err.message, "err");
      pollState(true);
    }
  }

  async function applyWorkingHardware() {
    try {
      const p = currentSimParams();
      if (appState.server) {
        const gs = appState.server.garageScale || {};
        const activeVehicles = appState.server.stats?.activeVehicles || 0;
        const layoutChanges = (p.totalSpots !== (gs.totalSpots || 60))
          || (p.floorCount !== (gs.floorCount || 3));
        if (activeVehicles > 0 && layoutChanges) {
          const ok = window.confirm(
            `There are currently ${activeVehicles} vehicles inside the garage.\n` +
            `Resizing to ${p.totalSpots} bays · ${p.floorCount} floors will reset parked vehicles on the map. Continue?`
          );
          if (!ok) return;
        }
      }
      const cfg = {
        ...appState.workingConfig,
        projectName: $("projectNameInput").value,
        syncPhysicalSpots: true,
        params: p
      };
      const res = await ParkApi.post("/api/hardware/apply", cfg);
      appState.configDirty = false;
      if (res.garageScale) {
        syncScaleInputsFromServer(res.garageScale);
      }
      toast(res.message, "ok");
      await pollState(true);
      syncWorkingConfigFromServer(true);
    } catch (err) { toast(err.message, "err"); }
  }

  async function openPlanCompareModal() {
    const wrap = $("planCompareTableWrap");
    openModal("planCompareModal");
    const p = currentSimParams();
    $("planCompareMeta").textContent = `Compare 4 preset plans for ${p.totalSpots} bays · ${p.floorCount} floors · ${p.entryLanes} entry / ${p.exitLanes} exit lanes · ${p.evSharePct}% EV`;
    wrap.innerHTML = `<div style="color:#64748b;font-size:13px;padding:24px 0;text-align:center;">Loading comparison table...</div>`;
    try {
      const res = await ParkApi.post("/api/hardware/plans", { params: p });
      const plans = res.plans || [];
      const mark = (yes, label) => yes
        ? `<span class="cmp-check">✓</span> ${label ? esc(label) : ""}`
        : `<span class="cmp-dash">—</span>`;
      const rows = [
        { group: "Financial Performance" },
        { label: "Hardware CapEx", fn: pl => `<strong>${fmtMil(pl.capex)}</strong>` },
        { label: "Est. Monthly Net Profit", fn: pl => `<strong class="${pl.monthlyNet >= 0 ? "accent-emerald" : "accent-red"}">${fmtMil(pl.monthlyNet)}</strong>` },
        { label: "Payback Period", fn: pl => pl.paybackMonths >= 999 ? "—" : `${pl.paybackMonths.toFixed(1)} mo` },
        { group: "Gate & Guidance" },
        { label: "Avg Gate Time", fn: pl => `~${pl.avgWaitSec.toFixed(1)} s/veh` },
        { label: "LPR Cameras & Fast Barriers", fn: pl => mark((pl.quantities.LPR_CAMERA || 0) > 0, `${pl.quantities.LPR_CAMERA || 0} cam · ${pl.quantities.HIGH_SPEED_BARRIER || 0} barriers`) },
        { label: "Floor Counter Sensors", fn: pl => mark((pl.quantities.RAMP_ZONE_SENSOR || 0) > 0, `${pl.quantities.RAMP_ZONE_SENSOR || 0} floors`) },
        { label: "Pay-on-Foot Kiosk", fn: pl => mark((pl.quantities.PAY_ON_FOOT_KIOSK || 0) > 0, `${pl.quantities.PAY_ON_FOOT_KIOSK || 0} kiosks`) },
        { label: "ECO Lighting Controller", fn: pl => mark((pl.quantities.ECO_LIGHTING_CONTROLLER || 0) > 0, `${pl.quantities.ECO_LIGHTING_CONTROLLER || 0} units`) },
        { group: "Bay Security & EV Charging" },
        { label: "Per-Bay PGS Camera", fn: pl => mark((pl.quantities.PGS_SPOT_CAMERA || 0) > 0, `${pl.quantities.PGS_SPOT_CAMERA || 0}/${pl.totalSpots} bays`) },
        { label: "Auto Violation Detection", fn: pl => {
          const cam = pl.quantities.PGS_SPOT_CAMERA || 0;
          if (cam >= pl.totalSpots) return mark(true, "Full garage");
          if (cam > 0) return mark(true, "Key zones");
          return `<span class="cmp-dash">Manual</span>`;
        }},
        { label: "Smart Floor Lock", fn: pl => mark((pl.quantities.SMART_FLOOR_LOCK || 0) > 0, `${pl.quantities.SMART_FLOOR_LOCK || 0} bays`) },
        { label: "EV Chargers (moto / AC / DC)", fn: pl => {
          const moto = pl.quantities.EV_CHARGER_MOTO || 0;
          const ac = pl.quantities.EV_CHARGER_AC || 0;
          const dc = pl.quantities.EV_CHARGER_DC_FAST || 0;
          const parts = [];
          if (moto > 0) parts.push(`${moto} moto`);
          if (ac > 0) parts.push(`${ac} AC`);
          if (dc > 0) parts.push(`${dc} nhanh`);
          return parts.length ? parts.join(" · ") : "None";
        }}
      ];

      const headCols = plans.map(pl => {
        const badge = pl.active ? `<span class="badge badge-blue">Active</span>`
          : (pl.recommended ? `<span class="badge badge-green">Recommended</span>` : "");
        return `<th class="col-plan ${pl.active ? "col-active" : ""}"><strong>${esc(pl.name)}</strong>${badge}</th>`;
      }).join("");

      const bodyRows = rows.map(row => {
        if (row.group) return `<tr class="cmp-group"><td colspan="5">${esc(row.group)}</td></tr>`;
        return `<tr><td>${esc(row.label)}</td>${plans.map(pl =>
          `<td class="col-plan cmp-val tabular ${pl.active ? "col-active" : ""}">${row.fn(pl)}</td>`
        ).join("")}</tr>`;
      }).join("");

      const actionRow = `<tr class="cmp-actions"><td></td>${plans.map(pl =>
        `<td class="col-plan ${pl.active ? "col-active" : ""}">${
          pl.active
            ? `<button class="btn btn-outline btn-sm" disabled>Active</button>`
            : `<button class="btn btn-primary btn-sm" data-pick-plan="${esc(pl.tier)}">Select Plan</button>`
        }</td>`
      ).join("")}</tr>`;

      wrap.innerHTML = `<table class="data-table compare-table"><thead><tr><th>Criteria</th>${headCols}</tr></thead><tbody>${bodyRows}${actionRow}</tbody></table>`;
      wrap.querySelectorAll("[data-pick-plan]").forEach(b => b.addEventListener("click", async () => {
        closeModal("planCompareModal");
        await applyPlanPreset(b.dataset.pickPlan);
      }));
    } catch (err) {
      wrap.innerHTML = `<div style="color:#b91c1c;font-size:13px;padding:24px 0;text-align:center;">${esc(err.message)}</div>`;
    }
  }

  async function evaluateMarginal() {
    try {
      const deviceType = $("trialDeviceSelect").value;
      const deltaQty = Math.max(1, parseInt($("trialQtyInput").value, 10) || 1);
      const res = await ParkApi.post("/api/roi/marginal", {
        params: currentSimParams(), config: appState.workingConfig, deviceType, deltaQty
      });
      const m = res.impact;
      const box = $("marginalResultBox");
      box.className = "marginal-result " + (m.deltaMonthlyNet > 0 && m.paybackMonths <= 24 ? "good" : (m.deltaMonthlyNet > 0 ? "warn" : "bad"));
      box.innerHTML =
        `Adding <strong>${m.deltaQty} ${esc(prettyDeviceName(m.deviceName))}</strong>: ` +
        `cost <strong>+${fmtMil(m.addedCapex)}</strong> · net profit <strong>${m.deltaMonthlyNet >= 0 ? "+" : ""}${fmtMil(m.deltaMonthlyNet)}/mo</strong> · ` +
        `payback: <strong>${m.paybackMonths >= 999 ? "Not recovered" : `${m.paybackMonths} mo`}</strong>.`;
    } catch (err) { toast(err.message, "err"); }
  }

  async function runAllocationBenchmark() {
    const sumEl = $("benchmarkSummary");
    const bodyEl = $("benchmarkTableBody");
    const chartEl = $("benchmarkChart");
    if (!sumEl || !bodyEl) return;
    const vehicleCount = Math.max(60, Math.min(1500, parseInt($("benchVehiclesInput")?.value, 10) || 300));
    const floorCount = Math.max(1, Math.min(5, parseInt($("benchFloorsSelect")?.value, 10) || 3));
    const evSharePct = Math.max(5, Math.min(80, parseInt($("benchEvPctInput")?.value, 10) || 28));
    const enableResident = $("benchResChk") ? $("benchResChk").checked : true;
    const enableVip = $("benchVipChk") ? $("benchVipChk").checked : false;
    const enablePreBooking = $("benchBookChk") ? $("benchBookChk").checked : false;
    const residentHold = enableResident ? Math.max(0, Math.min(10, parseInt($("benchHoldInput")?.value, 10) || 0)) : 0;

    sumEl.className = "marginal-result";
    sumEl.textContent = `Running benchmark for ${vehicleCount} vehicles across ${floorCount} floors...`;
    try {
      const res = await ParkApi.post("/api/benchmark/allocation", {
        vehicleCount, floorCount, evSharePct, residentHold,
        enableResident, enableVip, enablePreBooking, seed: 2026
      });
      const rep = res.report;
      appState.benchmarkLoaded = true;
      sumEl.className = "marginal-result good";
      sumEl.textContent = String(rep.summaryText || "")
        .replace(/(\d),(\d{3})(?!\d)/g, "$1.$2")
        .replace(/(\d),(\d{3})(?!\d)/g, "$1.$2")
        .replace(/\(\+([0-9.]+)%\)/g, "(+$1 pp)");
      ParkCharts.renderBenchmarkBars(chartEl, rep.results);
      bodyEl.innerHTML = (rep.results || []).map(r => `<tr>
        <td><strong>${esc(r.strategyName)}</strong>${r.motoSharedSavedCarBays > 0 ? `<span class="dev-sub">Saved ${r.motoSharedSavedCarBays} car bays via moto sharing</span>` : ""}</td>
        <td class="right tabular">${r.servedCount}</td>
        <td class="right tabular">${r.rejectedCount}</td>
        <td class="right tabular"><strong>${Number(r.serviceRatePct).toFixed(1)}%</strong></td>
        <td class="right tabular">${Number(r.avgOccupancyPct).toFixed(1)}%</td>
        <td class="right tabular"><strong>${fmtMil(r.estimatedRevenueVnd)}</strong></td>
      </tr>`).join("");
    } catch (err) {
      sumEl.className = "marginal-result bad";
      sumEl.textContent = err.message || "Benchmark failed.";
    }
  }

  async function recognizePlateImageDataUrl(dataUrl) {
    const box = $("visionResultBox");
    const imgEl = $("visionCropImg");
    const plateEl = $("visionPlateText");
    const noteEl = $("visionNoteText");
    if (!box) return;
    box.classList.remove("hidden");
    plateEl.textContent = "Scanning plate...";
    noteEl.textContent = "";
    try {
      const res = await ParkApi.post("/api/vision/recognize", { imageBase64: dataUrl });
      if (res.croppedPlateDataUrl) {
        imgEl.src = res.croppedPlateDataUrl;
        imgEl.classList.remove("hidden");
      } else {
        imgEl.classList.add("hidden");
      }
      if (res.recognized) {
        plateEl.textContent = res.plate;
        noteEl.textContent = `Confidence ${res.confidencePct}% · ${res.plateColor} · ${res.elapsedMs} ms`;
        $("plateInput").value = res.plate;
        toast(`Plate detected: ${res.plate} (${res.confidencePct}%).`, "ok");
      } else {
        plateEl.textContent = res.plate || "Unclear plate";
        noteEl.textContent = res.note || "Upload a clearer image or enter the plate manually.";
        toast(noteEl.textContent, "err");
      }
    } catch (err) {
      plateEl.textContent = "Could not read image";
      noteEl.textContent = err.message;
      toast(err.message, "err");
    }
  }

  function readAndCompressImageFile(file) {
    return new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onerror = () => reject(new Error("Could not read image file."));
      reader.onload = () => {
        const img = new Image();
        img.onerror = () => reject(new Error("File is not a valid image."));
        img.onload = () => {
          const maxW = 900;
          const scale = img.width > maxW ? maxW / img.width : 1;
          const canvas = document.createElement("canvas");
          canvas.width = Math.max(1, Math.round(img.width * scale));
          canvas.height = Math.max(1, Math.round(img.height * scale));
          canvas.getContext("2d").drawImage(img, 0, 0, canvas.width, canvas.height);
          resolve(canvas.toDataURL("image/png"));
        };
        img.src = reader.result;
      };
      reader.readAsDataURL(file);
    });
  }

  // ------------------------------------------------------- Spot Drawer
  function openSpotDrawer(spot) {
    appState.selectedSpotId = spot.spotId;
    renderSpotDrawer(spot);
    openDrawer("spotDrawer");
  }

  function renderSpotDrawer(spot) {
    $("drawerTitle").textContent = `Bay ${spot.spotId} · Floor ${spot.floor}`;
    $("drawerSubtitle").textContent = `${spot.zoneLabel} · ${spot.sizeLabel}`;
    const body = $("drawerBody");
    const allowDc = spot.size !== "SMALL";

    if (spot.sessions && spot.sessions.length > 0) {
      const s = spot.sessions[0];
      const evNoCharger = s.electric && !spot.hasEvCharger;
      const isUnflaggedWrongSpot = spot.status !== "VIOLATION" && (
        (!s.electric && (spot.hasEvCharger || spot.zoneType === "EV_CHARGING")) ||
        (s.customerType === "TRANSIENT" && (spot.zoneType === "RESERVED_BAY" || spot.zoneType === "VIP_DEDICATED"))
      );
      body.innerHTML = `
        <div class="info-grid">
          <div class="info-item"><span>License Plate xe</span><strong class="mono">${esc(s.plate)}</strong></div>
          <div class="info-item"><span>Ticket ID</span><strong class="mono">${esc(s.ticketCode)}</strong></div>
          <div class="info-item"><span>Group</span><strong>${esc(s.customerLabel)}</strong></div>
          <div class="info-item"><span>Duration</span><strong>${s.durationMinutes} min</strong></div>
          <div class="info-item"><span>Anti-theft Lock</span><strong>${s.vehicleLocked ? "Enabled" : "Off"}</strong></div>
          <div class="info-item"><span>Est. Fee</span><strong class="accent-blue tabular">${fmtVnd(s.estimatedPayable)}</strong></div>
        </div>
        ${spot.status === "VIOLATION" ? `<div class="marginal-result bad">Wrong-zone parking detected. Violation surcharge applied.</div>` : ""}
        ${isUnflaggedWrongSpot ? `
          <div class="drawer-section">
            <div class="marginal-result warn">No bay camera installed here, so wrong-zone parking is not auto-flagged.</div>
            <button class="btn btn-danger btn-sm" id="drFlagViolationBtn">Flag Violation (manual)</button>
          </div>` : ""}
        ${evNoCharger ? `<div class="marginal-result warn">No charger at this bay (regular parking only).</div>` : ""}
        ${spot.hasEvCharger && s.electric ? `
          <div class="drawer-section">
            <h3>EV Energy (${spot.evFastDc ? "60kW" : "22kW"})</h3>
            <div class="progress-track"><div class="progress-fill" style="width:${s.evPct}%;background:${s.evPct >= 100 ? "#b45309" : "#047857"}"></div></div>
            <div style="font-size:12.5px;color:#415066;">Battery: <b>${s.evPct}%</b> (${s.evKwh} kWh)${spot.requestedKw > 0 ? ` · Power: <b>${spot.allocatedKw} / ${spot.requestedKw} kW</b>${spot.allocatedKw < spot.requestedKw - 0.1 ? " (balanced)" : ""}` : ""}</div>
            <button class="btn btn-outline btn-sm" id="drEvToggleBtn">${s.evSwiped ? "Stop Charging" : "Start Charging"}</button>
          </div>` : ""}
        <div class="drawer-section">
          <h3>Payment &amp; Security</h3>
          <div class="btn-group" style="flex-wrap:wrap;">
            <button class="btn btn-outline btn-sm" id="drLockBtn">${s.vehicleLocked ? "Unlock Vehicle" : "Lock Vehicle"}</button>
          </div>
          <div class="input-row">
            <select id="drPayMethod" class="input-control">
              <option value="QR_TRANSFER">QR / Bank Transfer</option>
              <option value="CASH">Cash</option>
              <option value="CARD">Bank Card</option>
              <option value="MONTHLY_PASS">Monthly Pass</option>
            </select>
            <input id="drVoucher" class="input-control" placeholder="Voucher code" />
          </div>
          <button class="btn btn-primary btn-sm" id="drCheckOutBtn">Check Out &amp; Print Receipt</button>
        </div>`;

      const evBtn = $("drEvToggleBtn");
      if (evBtn) evBtn.onclick = () => spotAction({ action: "ev_toggle", spotId: spot.spotId });
      const flagBtn = $("drFlagViolationBtn");
      if (flagBtn) flagBtn.onclick = () => spotAction({ action: "flag_violation", spotId: spot.spotId, plate: s.plate });
      $("drLockBtn").onclick = () => spotAction({ action: "vehicle_lock", spotId: spot.spotId, plate: s.plate, enabled: !s.vehicleLocked });
      $("drCheckOutBtn").onclick = async () => {
        try {
          const r = await ParkApi.post("/api/checkout", {
            query: s.plate, paymentMethod: $("drPayMethod").value,
            voucherCode: $("drVoucher").value || null,
            forceUnlock: s.vehicleLocked && appState.server.policy.operatorRole === "ADMIN",
            animate: false
          });
          toast(r.message, "ok");
          if (r.receipt) { $("receiptPre").textContent = r.receipt.formattedText; openModal("receiptModal"); }
          closeAllDrawers();
          pollState();
        } catch (err) { toast(err.message, "err"); }
      };
      return;
    }

    body.innerHTML = `
      <div class="info-grid">
        <div class="info-item"><span>Status</span><strong>${esc(spot.statusLabel)}</strong></div>
        <div class="info-item"><span>Size</span><strong>${esc(spot.sizeLabel)}</strong></div>
        <div class="info-item"><span>Zone</span><strong>${esc(spot.zoneLabel)}</strong></div>
        <div class="info-item"><span>Notes</span><strong>${esc(spot.dedicatedPlate || spot.reservedForPlate || "None")}</strong></div>
      </div>

      <div class="drawer-section">
        <h3>Bay Devices</h3>
        <div class="toggle-list">
          <label class="toggle-row"><div><strong>22kW EV Charger</strong><small>Allow EV charging at this bay</small></div><input type="checkbox" id="hwEvChk" ${spot.hasEvCharger ? "checked" : ""} /></label>
          <label class="toggle-row"><div><strong>60kW DC Fast Upgrade</strong><small>${allowDc ? "Fast charging for car bays" : "Car bays only"}</small></div><input type="checkbox" id="hwDcChk" ${spot.evFastDc ? "checked" : ""} ${!allowDc || !spot.hasEvCharger ? "disabled" : ""} /></label>
          <label class="toggle-row"><div><strong>Smart Floor Lock</strong><small>Prevent unauthorized parking</small></div><input type="checkbox" id="hwLockChk" ${spot.hasFloorLock ? "checked" : ""} /></label>
          <label class="toggle-row"><div><strong>PGS Bay Camera</strong><small>Live green/red status &amp; alerts</small></div><input type="checkbox" id="hwPgsChk" ${spot.hasPgsCamera ? "checked" : ""} /></label>
        </div>
        <button class="btn btn-primary btn-sm" id="drSaveHwBtn">Save Changes</button>
      </div>

      <div class="drawer-section">
        <h3>Bay Actions</h3>
        <div class="input-row">
          <input id="drDirectPlate" class="input-control mono" placeholder="Enter license plate" />
          <button class="btn btn-emerald btn-sm" id="drDirectInBtn">Park Vehicle</button>
        </div>
        <button class="btn btn-outline btn-sm" id="drMaintBtn">${spot.status === "MAINTENANCE" ? "Reopen Bay" : "Set Maintenance"}</button>
      </div>`;

    const evChk = $("hwEvChk"), dcChk = $("hwDcChk");
    evChk.addEventListener("change", () => {
      if (!evChk.checked) dcChk.checked = false;
      dcChk.disabled = !allowDc || !evChk.checked;
    });
    $("drSaveHwBtn").onclick = async () => {
      try {
        const res = await ParkApi.post("/api/spot/hardware", {
          spotId: spot.spotId, evCharger: evChk.checked, fastDc: dcChk.checked,
          floorLock: $("hwLockChk").checked, pgsCamera: $("hwPgsChk").checked
        });
        toast(res.message, "ok");
        appState.configDirty = false;
        await pollState();
        syncWorkingConfigFromServer(true);
        closeAllDrawers();
      } catch (err) { toast(err.message, "err"); }
    };
    $("drDirectInBtn").onclick = async () => {
      const plate = $("drDirectPlate").value.trim();
      if (!plate) return toast("Please enter a license plate.", "err");
      try {
        const res = await ParkApi.post("/api/checkin", { plate, size: spot.size, electric: spot.hasEvCharger, preferredSpotId: spot.spotId, animate: false });
        toast(res.message, "ok");
        closeAllDrawers();
        pollState();
      } catch (err) { toast(err.message, "err"); }
    };
    $("drMaintBtn").onclick = () => { spotAction({ action: "maintenance", spotId: spot.spotId, enabled: spot.status !== "MAINTENANCE" }); closeAllDrawers(); };
  }

  async function spotAction(payload) {
    try {
      const res = await ParkApi.post("/api/spot/action", payload);
      toast(res.message, "ok");
      appState.lastOpsSig = "";
      appState.lastSpotDrawerSig = "";
      await pollState();
      if (appState.selectedSpotId) {
        const s = appState.server.spots.find(x => x.spotId === appState.selectedSpotId);
        if (s) renderSpotDrawer(s);
      }
    } catch (err) { toast(err.message, "err"); }
  }

  // ------------------------------------------------------- Operations Table
  function computeOpsSig(d, t) {
    if (t === "subs") return `subs:${d.subscriptions.length}:${d.subscriptions.map(s => `${s.subId}:${s.vehicleLocked ? 1 : 0}`).join(",")}`;
    if (t === "reservations") return `res:${d.reservations.length}:${d.reservations.map(r => `${r.bookingCode}:${r.status}`).join(",")}`;
    if (t === "incidents") return `inc:${d.incidents.length}:${d.incidents.map(i => `${i.incidentId}:${i.resolved ? 1 : 0}`).join(",")}`;
    if (t === "blacklist") return `bl:${d.blacklist.length}:${d.blacklist.map(b => b.plate).join(",")}`;
    if (t === "history") return `his:${d.history.length}:${d.history[0]?.sessionId || ""}:${d.history[0]?.fee || 0}`;
    return `aud:${d.auditLogs.length}:${d.auditLogs[0]?.logId || d.auditLogs[0]?.time || ""}`;
  }

  function cleanAuditText(s) {
    return String(s || "")
      .replace(/Gói 1: Gate-Only \(Chỉ cổng LPR\)/gi, "Budget (Gate-Only)")
      .replace(/Gói 2: Cảm biến ram dốc \+ QR/gi, "Standard (Floor Counters)")
      .replace(/Gói Khuyến nghị: Hybrid 3 tầng/gi, "Hybrid Smart (Recommended)")
      .replace(/Gói Recommended: Hybrid 3 tầng/gi, "Hybrid Smart (Recommended)")
      .replace(/Gói 3: Full Camera PGS 60 ô/gi, "Full PGS (All Bays)")
      .replace(/Tự thiết kế \(Custom\)/gi, "Custom")
      .replace(/thuyết trình mẫu/gi, "default")
      .replace(/trụ EV F2/g, "Floor 2 EV charger")
      .replace(/danh sách đen/gi, "blacklist")
      .replace(/\bGATE-IN\b/g, "Entry Gate");
  }

  function renderOpsTable(force = false) {
    if (!appState.server) return;
    const d = appState.server;
    const head = $("opsTableHead"), body = $("opsTableBody");
    const t = appState.activeSubtab;
    const isAdminOps = (d.policy?.operatorRole || "OPERATOR") === "ADMIN";
    if ($("blacklistAddBar")) $("blacklistAddBar").classList.toggle("hidden", t !== "blacklist" || !isAdminOps);
    const sig = computeOpsSig(d, t);
    if (!force && sig === appState.lastOpsSig) return;
    appState.lastOpsSig = sig;
    if (t === "subs") {
      head.innerHTML = `<tr><th>Unit</th><th>Holder</th><th>Card ID</th><th>License Plate</th><th>Group</th><th>Expiry</th><th>Anti-theft Lock</th></tr>`;
      body.innerHTML = d.subscriptions.map(s => `<tr>
        <td>${esc(s.apartment)}</td><td><strong>${esc(s.holderName)}</strong></td><td class="mono">${esc(s.cardId)}</td>
        <td class="mono">${esc(s.plate)}</td>
        <td><span class="badge ${s.customerType === "VIP" ? "badge-amber" : "badge-blue"}">${s.customerType === "VIP" ? "VIP" : "Resident"}</span></td>
        <td><span class="badge ${s.valid ? "badge-green" : "badge-red"}">${esc(s.validUntil)}</span></td>
        <td>${(!isAdminOps && s.vehicleLocked)
          ? `<span class="badge badge-amber" title="Only Administrator can unlock">Locked</span>`
          : `<button class="btn btn-outline btn-sm" data-sub-lock="${s.subId}" data-locked="${s.vehicleLocked}">${s.vehicleLocked ? "Unlock" : "Lock"}</button>`}</td>
      </tr>`).join("");
      body.querySelectorAll("[data-sub-lock]").forEach(b => b.addEventListener("click", () => spotAction({ action: "sub_lock", subId: Number(b.dataset.subLock), enabled: b.dataset.locked !== "true" })));
    } else if (t === "reservations") {
      head.innerHTML = `<tr><th>Code</th><th>License Plate</th><th>Bay</th><th>Expires</th><th class="right">Deposit</th><th>Status</th></tr>`;
      body.innerHTML = d.reservations.map(r => `<tr>
        <td class="mono"><strong>${esc(r.bookingCode)}</strong></td><td class="mono">${esc(r.plate)}</td><td class="mono">${esc(r.spotId)}</td>
        <td>${esc(r.expiresAt)}</td><td class="right tabular">${fmtVnd(r.depositFee)}</td>
        <td><span class="badge badge-neutral">${r.status === "ACTIVE" ? "Active" : (r.status === "FULFILLED" ? "Arrived" : "Expired")}</span></td>
      </tr>`).join("") || `<tr><td colspan="6" style="text-align:center;color:#64748b;">No reservations.</td></tr>`;
    } else if (t === "incidents") {
      head.innerHTML = `<tr><th>Time</th><th>Details</th><th>Bay / Plate</th><th>Severity</th><th>Action</th></tr>`;
      body.innerHTML = d.incidents.map(i => `<tr>
        <td class="mono">${esc(i.time)}</td><td>${esc(cleanAuditText(i.description))}</td>
        <td class="mono">${esc(cleanAuditText(i.spotId || ""))} ${esc(i.plate || "")}</td>
        <td><span class="badge ${i.severity === "CRITICAL" ? "badge-red" : (i.severity === "WARNING" ? "badge-amber" : "badge-blue")}">${i.severity === "CRITICAL" ? "Critical" : (i.severity === "WARNING" ? "Alerts" : "Info")}</span></td>
        <td>${i.resolved ? `<span class="badge badge-green">Resolved</span>` : `<button class="btn btn-outline btn-sm" data-inc="${i.incidentId}">Close</button>`}</td>
      </tr>`).join("") || `<tr><td colspan="5" style="text-align:center;color:#64748b;">No alerts.</td></tr>`;
      body.querySelectorAll("[data-inc]").forEach(b => b.addEventListener("click", () => spotAction({ action: "resolve_incident", incidentId: Number(b.dataset.inc) })));
    } else if (t === "blacklist") {
      head.innerHTML = isAdminOps
        ? `<tr><th>License Plate</th><th>Reason</th><th>Added</th><th>Action</th></tr>`
        : `<tr><th>License Plate</th><th>Reason</th><th>Added</th></tr>`;
      body.innerHTML = d.blacklist.map(b => `<tr>
        <td class="mono"><strong>${esc(b.plate)}</strong></td><td>${esc(b.reason)}</td><td>${esc(b.createdAt)}</td>
        ${isAdminOps ? `<td><button class="btn btn-outline btn-sm" data-unbl="${esc(b.plate)}">Unblock</button></td>` : ""}
      </tr>`).join("");
      if (isAdminOps) {
        body.querySelectorAll("[data-unbl]").forEach(btn => btn.addEventListener("click", () => spotAction({ action: "remove_blacklist", plate: btn.dataset.unbl })));
      }
    } else if (t === "history") {
      head.innerHTML = `<tr><th>Ticket</th><th>License Plate</th><th>Group</th><th>Bay</th><th class="right">Duration</th><th class="right">Fee</th><th>Exit Time</th></tr>`;
      body.innerHTML = d.history.map(h => `<tr>
        <td class="mono">${esc(h.ticketCode)}</td><td class="mono"><strong>${esc(h.plate)}</strong></td><td>${esc(h.customerType)}</td>
        <td class="mono">${esc(h.spotId)}</td><td class="right tabular">${h.durationMinutes} min</td>
        <td class="right tabular"><strong>${fmtVnd(h.fee)}</strong></td><td>${esc(h.exitTime)}</td>
      </tr>`).join("") || `<tr><td colspan="7" style="text-align:center;color:#64748b;">No completed sessions yet.</td></tr>`;
    } else {
      head.innerHTML = `<tr><th>Time</th><th>Role</th><th>Action</th><th>Target</th><th>Notes</th></tr>`;
      const actionMap = {
        RESET_DEMO_STATE: "Reset garage",
        RESET_GARAGE_STATE: "Reset garage",
        APPLY_HARDWARE_CONFIG: "Apply hardware plan",
        CONFIGURE_SPOT_HARDWARE: "Edit bay hardware",
        FORCE_UNLOCK_EXIT: "Unlock cho xe ra",
        RELOCATE_VEHICLE: "Relocate vehicle",
        SPOT_MAINTENANCE_ON: "Set bay maintenance",
        SPOT_MAINTENANCE_OFF: "Clear bay maintenance",
        FLOOR3_ECO_ON: "Enable Floor 3 Eco",
        FLOOR3_ECO_OFF: "Disable Floor 3 Eco",
        FLOOR_ECO_ON: "Enable Floor Eco",
        FLOOR_ECO_OFF: "Disable Floor Eco",
        RESIZE_GARAGE_LAYOUT: "Resize garage",
        CONFIGURE_GARAGE_PROFILE: "Update garage model",
        ADD_SUBSCRIPTION: "Add monthly pass",
        RENEW_SUBSCRIPTION: "Renew monthly pass",
        VEHICLE_LOCK_ON: "Lock Vehicle",
        VEHICLE_LOCK_OFF: "Disable anti-theft lock",
        BLACKLIST_ADD: "Add to blacklist",
        BLACKLIST_REMOVE: "Remove from blacklist",
        RESOLVE_INCIDENT: "Resolve incident",
        MANUAL_FLAG_VIOLATION: "Manual violation flag",
        LOST_TICKET_CHECKOUT: "Lost-ticket checkout"
      };
      body.innerHTML = d.auditLogs.map(a => `<tr>
        <td class="mono">${esc(a.time)}</td><td><span class="badge ${a.role === "ADMIN" ? "badge-red" : "badge-neutral"}">${a.role === "ADMIN" ? "Admin" : "Operator"}</span></td>
        <td><strong>${esc(actionMap[a.action] || a.action)}</strong></td><td class="mono">${esc(cleanAuditText(a.target || ""))}</td><td>${esc(cleanAuditText(a.reason))}</td>
      </tr>`).join("") || `<tr><td colspan="5" style="text-align:center;color:#64748b;">No audit records yet.</td></tr>`;
    }
  }

  async function exportHtmlProposal() {
    try {
      const cfg = { ...(appState.workingConfig || appState.server.hardwareConfig), projectName: $("projectNameInput").value || "Parking Garage" };
      await ParkApi.downloadPost("/api/proposal/html", { params: currentSimParams(), config: cfg }, "Bao_Cao_Bai_Do_Xe.html", true);
      toast("Report opened (press Ctrl+P to save as PDF).", "ok");
    } catch (err) { toast(err.message, "err"); }
  }
  async function exportCsvBom() {
    try {
      const cfg = { ...(appState.workingConfig || appState.server.hardwareConfig), projectName: $("projectNameInput").value || "Parking Garage" };
      await ParkApi.downloadPost("/api/proposal/csv", { params: currentSimParams(), config: cfg }, "Bang_Chi_Phi_Bai_Do_Xe.csv", false);
      toast("Downloaded Excel cost sheet.", "ok");
    } catch (err) { toast(err.message, "err"); }
  }

  function init() {
    twinCanvas = new DigitalTwinCanvas($("twinCanvas"), $("canvasTooltip"), spot => openSpotDrawer(spot));

    document.querySelectorAll(".nav-item").forEach(b => b.addEventListener("click", () => switchView(b.dataset.view)));
    document.querySelectorAll("[data-atab]").forEach(b => b.addEventListener("click", () => switchAnalyticsTab(b.dataset.atab)));
    document.querySelectorAll("[data-gate-tab]").forEach(b => b.addEventListener("click", () => switchGateTab(b.dataset.gateTab)));
    if ($("quickMenuBtn")) {
      $("quickMenuBtn").addEventListener("click", e => {
        e.stopPropagation();
        toggleQuickMenu();
      });
    }
    document.addEventListener("click", e => {
      if (!e.target.closest(".menu-wrap")) closeQuickMenu();
    });
    document.querySelectorAll(".floor-tab").forEach(b => b.addEventListener("click", () => setFloor(Number(b.dataset.floor))));
    document.querySelectorAll("[data-subtab]").forEach(b => b.addEventListener("click", () => {
      appState.activeSubtab = b.dataset.subtab;
      document.querySelectorAll("[data-subtab]").forEach(x => {
        const active = x === b;
        x.classList.toggle("active", active);
        x.setAttribute("aria-selected", String(active));
      });
      renderOpsTable(true);
    }));

    $("openGateDrawerBtn").addEventListener("click", () => openDrawer("gateDrawer"));
    $("openLogDrawerBtn").addEventListener("click", () => openDrawer("logDrawer"));
    $("toggleScaleBtn").addEventListener("click", () => $("scaleEditor").classList.toggle("hidden"));

    $("simToggleBtn").addEventListener("click", async () => {
      const running = appState.server?.sim?.running;
      try {
        const res = await ParkApi.post("/api/sim/control", { action: running ? "pause" : "start" });
        toast(res.message, "ok");
        pollState();
      } catch (err) { toast(err.message, "err"); }
    });

    $("resetBtn").addEventListener("click", async () => {
      try {
        const res = await ParkApi.post("/api/sim/reset-demo", {});
        appState.configDirty = false;
        appState.scaleSyncedFromServer = false;
        appState.simulationRuns = [];
        appState.latestSimRun = null;
        appState.selectedRunId = null;
        appState.selectedRunDetail = null;
        toast(res.message, "ok");
        await pollState();
        syncWorkingConfigFromServer(true);
        setFloor(2);
      } catch (err) { toast(err.message, "err"); }
    });

    $("quickAddDcBtn").addEventListener("click", async () => {
      try {
        const res = await ParkApi.post("/api/hardware/quick-add-ev", { fastDc: true });
        appState.configDirty = false;
        toast(res.message, "ok");
        await pollState();
        syncWorkingConfigFromServer(true);
        if (res.floor) setFloor(res.floor);
      } catch (err) { toast(err.message, "err"); }
    });

    document.querySelectorAll(".seg-btn").forEach(b => b.addEventListener("click", async () => {
      try { await ParkApi.post("/api/sim/control", { action: "speed", speed: Number(b.dataset.speed) }); pollState(); }
      catch (err) { toast(err.message, "err"); }
    }));

    $("topScenarioSelect").addEventListener("change", async e => {
      $("paramScenario").value = e.target.value;
      await ParkApi.post("/api/sim/control", { action: "scenario", scenario: e.target.value });
      pollState();
    });

    $("ecoToggleBtn").addEventListener("click", async () => {
      const cur = !!appState.server?.policy?.floor3EcoMode;
      const ecoFloorNum = appState.server?.policy?.ecoFloorNumber || Math.max(2, appState.server?.policy?.activeFloorCount || 3);
      try {
        await ParkApi.post("/api/policy", { floor3EcoMode: !cur });
        toast(!cur ? `Enabled Eco mode on Floor ${ecoFloorNum}.` : `Disabled Eco mode on Floor ${ecoFloorNum}.`, "ok");
        pollState();
      } catch (err) { toast(err.message, "err"); }
    });

    document.querySelectorAll(".gate-tab").forEach(b => {
      b.addEventListener("click", () => {
        appState.activeGateTab = b.dataset.gtab;
        appState.lastGateSig = "";
        if (appState.server) renderGateGuardPanel(appState.server);
      });
    });
    const manualGateBtn = $("toggleManualGateBtn");
    if (manualGateBtn) {
      manualGateBtn.addEventListener("click", async () => {
        const cur = !!appState.server?.sim?.manualGateMode;
        try {
          const r = await ParkApi.post("/api/sim/control", { action: "manual_gate", enabled: !cur });
          toast(r.message, "ok");
          pollState();
        } catch (err) { toast(err.message, "err"); }
      });
    }
    $("roleSelect").addEventListener("change", async e => {
      await ParkApi.post("/api/policy", { operatorRole: e.target.value });
      applyRoleVisibility(e.target.value);
      toast(`Switched role to ${e.target.value === "ADMIN" ? "Administrator" : "Gate Operator"}.`, "ok");
      pollState();
    });

    if ($("planSelect")) {
      $("planSelect").addEventListener("change", async e => {
        const tier = e.target.value;
        if (tier === "CUSTOM") {
          switchView("hardware");
          toast("Adjust device quantities and click Apply to Map.", "ok");
          return;
        }
        await applyPlanPreset(tier);
      });
    }

    ["openPlanCompareBtn", "twinCompareBtn", "hwCompareBtn"].forEach(id => {
      if ($(id)) $(id).addEventListener("click", openPlanCompareModal);
    });
    if ($("closePlanCompareBtn")) $("closePlanCompareBtn").addEventListener("click", () => closeModal("planCompareModal"));
    $("planCompareModal").addEventListener("click", e => {
      if (e.target === $("planCompareModal")) closeModal("planCompareModal");
    });

    $("feeStrategySelect").addEventListener("change", e => ParkApi.post("/api/policy", { feeStrategy: e.target.value }).then(pollState));
    if ($("evLoadStrategySelect")) {
      $("evLoadStrategySelect").addEventListener("change", e => {
        ParkApi.post("/api/policy", { evLoadStrategy: e.target.value }).then(() => {
          toast("Updated EV power sharing.", "ok");
          pollState();
        });
      });
    }
    if ($("evLimitKwInput")) {
      $("evLimitKwInput").addEventListener("change", e => {
        const kw = Math.max(40, Math.min(5000, parseFloat(e.target.value) || 120));
        e.target.value = kw;
        if ($("paramSubstationKw")) $("paramSubstationKw").value = kw;
        updateScaleSummary();
        ParkApi.post("/api/policy", { evLimitKw: kw }).then(() => {
          toast(`Power limit set to ${kw} kW.`, "ok");
          pollState();
        });
      });
    }
    if ($("dynamicPriceToggleBtn")) {
      $("dynamicPriceToggleBtn").addEventListener("click", async () => {
        const cur = !!appState.server?.policy?.dynamicPricingEnabled;
        try {
          await ParkApi.post("/api/policy", { dynamicPricingEnabled: !cur });
          toast(!cur ? "Dynamic pricing enabled." : "Dynamic pricing disabled.", "ok");
          pollState();
        } catch (err) { toast(err.message, "err"); }
      });
    }
    if ($("runBenchmarkBtn")) {
      $("runBenchmarkBtn").addEventListener("click", runAllocationBenchmark);
    }
    ["benchFloorsSelect", "benchVehiclesInput", "benchEvPctInput", "benchHoldInput", "benchResChk", "benchVipChk", "benchBookChk"].forEach(id => {
      const el = $(id);
      if (el) el.addEventListener("change", runAllocationBenchmark);
    });
    $("allocStrategySelect").addEventListener("change", e => ParkApi.post("/api/policy", { allocationStrategy: e.target.value }).then(pollState));

    document.querySelectorAll("[data-demo]").forEach(b => b.addEventListener("click", async () => {
      closeQuickMenu();
      try {
        const res = await ParkApi.post("/api/sim/control", { action: "demo", demoType: b.dataset.demo });
        toast(res.message, (res.message.startsWith("Đã kín") || res.message.startsWith("All ")) ? "err" : "ok");
        pollState();
      } catch (err) { toast(err.message, "err"); }
    }));

    $("randomPlateBtn").addEventListener("click", async () => {
      const [size, ev] = $("vehicleTypeSelect").value.split("|");
      const r = await ParkApi.get(`/api/random-plate?size=${size}&ev=${ev}`);
      $("plateInput").value = r.plate;
    });

    if ($("uploadPlateBtn") && $("plateImageInput")) {
      $("uploadPlateBtn").addEventListener("click", () => $("plateImageInput").click());
      $("plateImageInput").addEventListener("change", async e => {
        const file = e.target.files?.[0];
        if (!file) return;
        try {
          const dataUrl = await readAndCompressImageFile(file);
          await recognizePlateImageDataUrl(dataUrl);
        } catch (err) { toast(err.message, "err"); }
        e.target.value = "";
      });
    }
    if ($("samplePlateBtn")) {
      $("samplePlateBtn").addEventListener("click", async () => {
        const [size, ev] = $("vehicleTypeSelect").value.split("|");
        const kind = size === "SMALL" ? "moto" : (size === "LARGE" ? "truck" : (ev === "true" ? "ev" : "car"));
        try {
          const sample = await ParkApi.get(`/api/vision/sample?kind=${kind}`);
          await recognizePlateImageDataUrl(sample.imageDataUrl);
        } catch (err) { toast(err.message, "err"); }
      });
    }

    const pushGarageProfile = async () => {
      const payload = {
        activeFloorCount: parseInt($("activeFloorsSelect").value, 10) || 3,
        enableResident: $("liveResChk").checked,
        enableVip: $("liveVipChk").checked,
        enablePreBooking: $("liveBookChk").checked
      };
      try {
        await ParkApi.post("/api/policy", payload);
        toast("Garage model updated.", "ok");
        pollState();
      } catch (err) { toast(err.message, "err"); }
    };
    ["activeFloorsSelect", "liveResChk", "liveVipChk", "liveBookChk"].forEach(id => {
      if ($(id)) $(id).addEventListener("change", pushGarageProfile);
    });

    if ($("benchResChk") && $("benchHoldInput")) {
      $("benchResChk").addEventListener("change", () => {
        $("benchHoldInput").disabled = !$("benchResChk").checked;
      });
    }

    if ($("openEvPowerModalBtn")) {
      $("openEvPowerModalBtn").addEventListener("click", () => {
        openModal("evPowerModal");
        if (appState.server) {
          ParkCharts.renderEvPowerChart($("evPowerModalChart"), appState.server.evPowerHistory);
          if (appState.server.evPower && $("evPowerModalMeta")) {
            const p = appState.server.evPower;
            $("evPowerModalMeta").textContent = `Mode: ${p.strategyName} · Allocated: ${p.totalAllocatedKw} / ${p.maxSubstationKw} kW${p.throttled ? " (balanced)" : ""}`;
          }
        }
      });
    }
    if ($("closeEvPowerModalBtn")) $("closeEvPowerModalBtn").addEventListener("click", () => closeModal("evPowerModal"));
    if ($("evPowerModal")) {
      $("evPowerModal").addEventListener("click", e => {
        if (e.target === $("evPowerModal")) closeModal("evPowerModal");
      });
    }

    $("checkInBtn").addEventListener("click", async () => {
      const plate = $("plateInput").value.trim();
      if (!plate) return toast("Please enter a license plate.", "err");
      const [size, ev] = $("vehicleTypeSelect").value.split("|");
      try {
        const res = await ParkApi.post("/api/checkin", {
          plate, size, electric: ev === "true",
          cardOrBooking: $("cardBookingInput").value.trim(),
          animate: $("animateGateCheck").checked
        });
        toast(res.message, "ok");
        $("plateInput").value = "";
        $("cardBookingInput").value = "";
        closeAllDrawers();
        pollState();
      } catch (err) { toast(err.message, "err"); }
    });

    $("quickOutBtn").addEventListener("click", async () => {
      const query = $("quickOutInput").value.trim();
      if (!query) return toast("Please enter a plate, bay ID, or ticket ID.", "err");
      try {
        const res = await ParkApi.post("/api/checkout", { query, animate: $("animateGateCheck").checked });
        toast(res.message, "ok");
        if (res.receipt) { $("receiptPre").textContent = res.receipt.formattedText; openModal("receiptModal"); }
        $("quickOutInput").value = "";
        closeAllDrawers();
        pollState();
      } catch (err) { toast(err.message, "err"); }
    });

    document.querySelectorAll("[data-preset]").forEach(btn => btn.addEventListener("click", async () => {
      document.querySelectorAll("[data-preset]").forEach(x => x.classList.toggle("active", x === btn));
      const p = currentSimParams();
      try {
        const res = await ParkApi.post("/api/hardware/preset", {
          tier: btn.dataset.preset, totalSpots: p.totalSpots, floorCount: p.floorCount,
          entryLanes: p.entryLanes, exitLanes: p.exitLanes, projectName: $("projectNameInput").value, syncPhysicalSpots: false
        });
        appState.workingConfig = {
          projectName: res.hardwareConfig.projectName, configName: res.hardwareConfig.configName,
          basePreset: res.hardwareConfig.basePreset, quantities: { ...res.hardwareConfig.quantities },
          unitCapex: { ...res.hardwareConfig.unitCapex }, unitMonthlyMaint: { ...res.hardwareConfig.unitMonthlyMaint }
        };
        appState.configDirty = true;
        renderDeviceTable();
        updateHardwareSummary();
      } catch (err) { toast(err.message, "err"); }
    }));

    $("applyHardwareBtn").addEventListener("click", applyWorkingHardware);

    ["runVisualSimBtn", "staleVisualSimBtn", "analyticsVisualSimBtn"].forEach(id => {
      if ($(id)) $(id).addEventListener("click", () => runSimulationExperiment("VISUAL"));
    });
    ["runFastSimBtn", "staleFastSimBtn", "analyticsFastSimBtn"].forEach(id => {
      if ($(id)) $(id).addEventListener("click", () => runSimulationExperiment("FAST"));
    });
    if ($("guidedFinishNowBtn")) {
      $("guidedFinishNowBtn").addEventListener("click", async () => {
        try {
          const res = await ParkApi.post("/api/sim/finish-guided", {});
          if (res.run) {
            appState.latestSimRun = res.run;
            appState.selectedRunId = res.run.runId;
            appState.selectedRunDetail = res.run;
          }
          if (Array.isArray(res.history)) appState.simulationRuns = res.history;
          await pollState();
          toast(`Completed Run #${res.run?.runId || ""} and updated financials.`, "ok");
        } catch (err) { toast(err.message, "err"); }
      });
    }
    if ($("guidedViewAnalyticsBtn")) {
      $("guidedViewAnalyticsBtn").addEventListener("click", () => {
        switchAnalyticsTab("overview");
        switchView("analytics");
      });
    }
    if ($("guidedDismissBtn")) {
      $("guidedDismissBtn").addEventListener("click", async () => {
        try {
          await ParkApi.post("/api/sim/dismiss-guided", {});
          await pollState();
        } catch (_) {}
      });
    }

    $("resetPricingBtn").addEventListener("click", () => {
      if (!appState.server || !appState.workingConfig) return;
      appState.server.deviceCatalog.forEach(d => {
        appState.workingConfig.unitCapex[d.key] = d.defaultCapex;
        appState.workingConfig.unitMonthlyMaint[d.key] = d.defaultMaint;
      });
      appState.configDirty = true;
      renderDeviceTable();
      updateHardwareSummary();
      toast("Reset to default unit prices. Run simulation to update.", "ok");
    });

    ["paramSpots", "paramFloors", "paramEntryLanes", "paramExitLanes"].forEach(id => {
      $(id).addEventListener("change", async () => {
        updateScaleSummary();
        const activePreset = appState.workingConfig?.basePreset;
        if (activePreset && !appState.autoRescalingPreset) {
          appState.autoRescalingPreset = true;
          try {
            const p = currentSimParams();
            const res = await ParkApi.post("/api/hardware/preset", {
              tier: activePreset,
              totalSpots: p.totalSpots,
              floorCount: p.floorCount,
              entryLanes: p.entryLanes,
              exitLanes: p.exitLanes,
              projectName: $("projectNameInput").value,
              syncPhysicalSpots: false
            });
            appState.workingConfig = {
              projectName: res.hardwareConfig.projectName,
              configName: res.hardwareConfig.configName,
              basePreset: res.hardwareConfig.basePreset,
              quantities: { ...res.hardwareConfig.quantities },
              unitCapex: { ...res.hardwareConfig.unitCapex },
              unitMonthlyMaint: { ...res.hardwareConfig.unitMonthlyMaint }
            };
            appState.configDirty = true;
            renderDeviceTable();
            updateHardwareSummary();
            toast(`Auto-scaled device quantities for ${p.totalSpots} bays · ${p.floorCount} floors.`, "ok");
            return;
          } catch (_) {
            // fallback to plain summary update
          } finally {
            appState.autoRescalingPreset = false;
          }
        }
        updateHardwareSummary();
      });
    });
    ["paramSubstationKw", "paramEvPct", "paramQuotaPct", "paramScenario"].forEach(id => {
      if ($(id)) $(id).addEventListener("change", () => { updateScaleSummary(); updateHardwareSummary(); });
    });

    if ($("recalcRoiBtn")) $("recalcRoiBtn").addEventListener("click", runRoiComparison);
    ["hwHtmlBtn", "roiHtmlBtn"].forEach(id => {
      if ($(id)) $(id).addEventListener("click", exportHtmlProposal);
    });
    if ($("roiCsvBtn")) $("roiCsvBtn").addEventListener("click", exportCsvBom);

    $("findCarBtn").addEventListener("click", () => {
      const q = $("findCarInput").value.trim().toUpperCase();
      if (!q || !appState.server) return;
      const spot = appState.server.spots.find(s =>
        s.spotId.toUpperCase() === q ||
        (s.sessions || []).some(ss => ss.plate.toUpperCase().includes(q) || ss.ticketCode.toUpperCase().includes(q))
      );
      if (!spot) return toast(`Vehicle or bay "${q}" not found.`, "err");
      setFloor(spot.floor);
      switchView("twin");
      openSpotDrawer(spot);
    });

    $("blAddBtn").addEventListener("click", async () => {
      const plate = $("blPlateInput").value.trim();
      if (!plate) return toast("Please enter a plate to block.", "err");
      const reason = $("blReasonInput").value.trim() || "Parking rule violation";
      await spotAction({ action: "add_blacklist", plate, reason });
      $("blPlateInput").value = "";
      $("blReasonInput").value = "";
    });

    document.querySelectorAll("[data-close-drawers]").forEach(b => b.addEventListener("click", closeAllDrawers));
    $("drawerBackdrop").addEventListener("click", closeAllDrawers);
    $("closeReceiptBtn").addEventListener("click", () => closeModal("receiptModal"));
    $("receiptOkBtn").addEventListener("click", () => closeModal("receiptModal"));
    $("receiptModal").addEventListener("click", e => {
      if (e.target === $("receiptModal")) closeModal("receiptModal");
    });
    document.addEventListener("keydown", e => {
      if (e.key === "Escape") {
        closeQuickMenu();
        closeModal("planCompareModal");
        closeModal("evPowerModal");
        closeModal("receiptModal");
        closeAllDrawers();
      }
    });
    document.addEventListener("visibilitychange", () => {
      if (document.hidden) {
        clearTimeout(appState.pollTimer);
      } else {
        pollState();
      }
    });

    pollState();
  }

  document.addEventListener("DOMContentLoaded", init);
})();
