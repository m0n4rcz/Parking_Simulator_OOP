(() => {
  const $ = id => document.getElementById(id);
  const fmtVnd = v => `${Math.round(v || 0).toLocaleString("vi-VN")} ₫`;
  const fmtMil = v => `${((v || 0) / 1e6).toFixed(1)} tr`;
  const esc = s => String(s ?? "").replace(/[&<>"]/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", "\"": "&quot;" }[c]));

  const appState = {
    server: null,
    activeView: "twin",
    activeAnalyticsTab: "overview",
    activeFloor: 1,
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
    if (!name) return "Tùy chỉnh";
    return String(name)
      .replace("Gói 1: Gate-Only (Chỉ cổng LPR)", "Tiết kiệm (Chỉ kiểm soát cổng)")
      .replace("Gói 2: Cảm biến ram dốc + QR", "Tiêu chuẩn (Đếm xe theo tầng)")
      .replace("Gói Đề xuất: Hybrid 3 tầng", "Tối ưu theo khu vực (Đề xuất)")
      .replace("Gói 3: Full Camera PGS 60 ô", "Giám sát 100% từng ô")
      .replace("Tự thiết kế (Custom)", "Tùy chỉnh");
  }

  function prettyDeviceName(name) {
    if (!name) return "";
    return String(name)
      .replace("Camera AI LPR (Biển số)", "Camera nhận diện biển số")
      .replace("Đầu đọc UHF/eTag tầm xa", "Đầu đọc thẻ tầm xa")
      .replace("Barie tốc độ cao 1.5s", "Thanh chắn tốc độ cao")
      .replace("Kiosk Pay-on-Foot / VietQR", "Máy thanh toán trước")
      .replace("Cảm biến Ram dốc + LED tầng", "Cảm biến đếm xe theo tầng")
      .replace("Camera PGS từng ô (LED)", "Camera báo trống từng ô")
      .replace("Khóa gập mặt đất (VIP/Đặt)", "Khóa gập mặt đất")
      .replace("Đèn & Thông gió ECO tự động", "Điều khiển đèn tiết kiệm điện")
      .replace("Điểm sạc xe máy điện (2kW)", "Điểm sạc xe máy điện (2kW)")
      .replace("Trụ sạc ô tô điện (11–22kW)", "Trụ sạc ô tô điện (22kW)")
      .replace("Trụ sạc nhanh ô tô điện (60kW)", "Trụ sạc nhanh ô tô điện (60kW)")
      .replace("Trụ sạc EV AC (11–22kW)", "Trụ sạc ô tô điện (22kW)")
      .replace("Trụ sạc nhanh EV DC (60kW)", "Trụ sạc nhanh ô tô điện (60kW)");
  }

  function prettyDeviceImpact(text) {
    if (!text) return "";
    return String(text)
      .replace(/Anti-Passback 2FA/g, "chống quay vòng thẻ")
      .replace(/ECO_STANDBY/g, "tiết kiệm điện ban đêm")
      .replace(/Find My Car & /g, "")
      .replace(/Idle Fee/g, "phí đỗ quá giờ sạc")
      .replace(/Quota cư dân/gi, "giữ chỗ cư dân")
      .replace(/trụ AC/g, "trụ thường")
      .replace(/VIP\/đặt trước/g, "VIP và đặt trước");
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
      residentQuotaPct: Math.max(0, Math.min(80, parseInt($("paramQuotaPct").value, 10) || 30)),
      enableEcoFloor: true,
      enableMultiSlotMoto: true,
      monteCarloRuns: 12
    };
  }

  function updateScaleSummary() {
    const p = currentSimParams();
    $("scaleSummaryText").textContent =
      `${p.totalSpots} ô · ${p.floorCount} tầng · ${p.entryLanes}/${p.exitLanes} làn · trạm ${Math.round(p.evSubstationLimitKw)} kW · ${p.evSharePct}% xe điện`;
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
    twin: "Sơ đồ bãi xe",
    hardware: "Thiết bị & Chi phí",
    analytics: "Tài chính & Hoàn vốn",
    operations: "Quản lý bãi xe"
  };

  function switchView(view) {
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

  async function pollState() {
    if (appState.pollInFlight) return;
    appState.pollInFlight = true;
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

      // Đồng bộ danh sách các lần mô phỏng đã lưu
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
            `Chế độ: ${data.evPower.strategyName} · Thực cấp: ${data.evPower.totalAllocatedKw} / ${data.evPower.maxSubstationKw} kW${data.evPower.throttled ? " (đang chia tải)" : ""}`;
        }
      }
      if (appState.selectedSpotId && $("spotDrawer").classList.contains("open")) {
        const s = data.spots.find(x => x.spotId === appState.selectedSpotId);
        if (s && s.parkedCount > 0) {
          const ss = s.sessions[0] || {};
          const sig = `${s.status}:${ss.plate || ""}:${ss.estimatedPayable || 0}:${ss.evPct || 0}:${ss.evSwiped ? 1 : 0}:${ss.vehicleLocked ? 1 : 0}:${ss.paidAt || ""}:${s.sessions.length}`;
          if (sig !== appState.lastSpotDrawerSig) {
            appState.lastSpotDrawerSig = sig;
            renderSpotDrawer(s);
          }
        }
      }
    } catch (_) {
      if ($("engineStatusText")) $("engineStatusText").textContent = "Đang kết nối lại...";
      if ($("clockLabel")) $("clockLabel").textContent = "Mất kết nối";
    } finally {
      appState.pollInFlight = false;
      scheduleNextPoll();
    }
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
    const tabsWrap = $("floorTabs");
    if (tabsWrap && appState.renderedFloorCount !== floorCount) {
      appState.renderedFloorCount = floorCount;
      tabsWrap.innerHTML = Array.from({ length: floorCount }, (_, idx) => {
        const f = idx + 1;
        const active = f === appState.activeFloor;
        return `<button class="floor-tab ${active ? "active" : ""}" role="tab" aria-selected="${active}" data-floor="${f}" type="button">Tầng ${f} <span class="tab-count" id="f${f}Count">trống --/--</span></button>`;
      }).join("");
      tabsWrap.querySelectorAll(".floor-tab").forEach(b =>
        b.addEventListener("click", () => setFloor(Number(b.dataset.floor))));
    }
    const sel = $("activeFloorsSelect");
    if (sel && sel.options.length !== floorCount) {
      sel.innerHTML = Array.from({ length: floorCount }, (_, idx) => {
        const f = idx + 1;
        const cnt = (d.spots || []).filter(s => s.floor <= f).length;
        return `<option value="${f}">${f} tầng (${cnt} ô)</option>`;
      }).join("");
      sel.value = String(Math.min(floorCount, d.policy?.activeFloorCount || floorCount));
    }
    const activeFl = Math.min(floorCount, d.policy?.activeFloorCount || floorCount);
    document.querySelectorAll("#floorTabs .floor-tab").forEach(b => {
      b.classList.toggle("hidden", Number(b.dataset.floor) > activeFl);
    });
    if (appState.activeFloor > activeFl) {
      setFloor(activeFl);
    }
  }

  function renderChrome(d) {
    $("clockLabel").textContent = d.clockShort;
    const pill = $("engineStatusPill");
    if (pill) pill.classList.toggle("paused", !d.sim.running);
    if ($("engineStatusText")) {
      $("engineStatusText").textContent = d.sim.running ? `Đang chạy · ${d.sim.speed}x` : "Đang tạm dừng";
    }

    $("simToggleBtn").textContent = d.sim.running ? "Tạm dừng" : "Chạy mô phỏng";
    $("simToggleBtn").classList.toggle("btn-danger", d.sim.running);
    $("simToggleBtn").classList.toggle("btn-primary", !d.sim.running);

    document.querySelectorAll(".seg-btn").forEach(b => b.classList.toggle("active", Number(b.dataset.speed) === d.sim.speed));
    if (document.activeElement !== $("topScenarioSelect")) $("topScenarioSelect").value = d.sim.scenario;
    if (document.activeElement !== $("roleSelect")) $("roleSelect").value = d.policy.operatorRole;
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
      dynBtn.textContent = dynOn ? "Giá linh hoạt theo độ đông: Bật" : "Giá linh hoạt theo độ đông: Tắt";
      dynBtn.classList.toggle("btn-eco-on", dynOn);
    }
    const activePreset = d.hardwareConfig?.basePreset || "CUSTOM";
    const draftPreset = (appState.configDirty && appState.workingConfig)
      ? (appState.workingConfig.basePreset || "CUSTOM")
      : activePreset;
    if ($("planSelect") && document.activeElement !== $("planSelect")) $("planSelect").value = activePreset;
    if ($("activePlanLabel")) {
      $("activePlanLabel").textContent = prettyPlanName(d.hardwareConfig?.configName || "Tùy chỉnh");
    }
    document.querySelectorAll("[data-preset]").forEach(btn => btn.classList.toggle("active", btn.dataset.preset === draftPreset));

    const ecoFloorNum = d.policy.ecoFloorNumber || Math.max(2, d.policy.activeFloorCount || 3);
    const totalCfgFloors = d.policy.configuredFloorCount || d.garageScale?.floorCount || 3;
    const ecoBtn = $("ecoToggleBtn");
    ecoBtn.disabled = totalCfgFloors < 2;
    ecoBtn.textContent = totalCfgFloors < 2
      ? "Tiết kiệm điện theo tầng (cần từ 2 tầng)"
      : (d.policy.floor3EcoMode
        ? `Tiết kiệm điện tầng ${ecoFloorNum}: Bật`
        : `Tiết kiệm điện tầng ${ecoFloorNum}: Tắt`);
    ecoBtn.classList.toggle("btn-eco-on", !!d.policy.floor3EcoMode && totalCfgFloors >= 2);

    // Đồng bộ cấu hình mô hình bãi xe trực tiếp (số tầng & nhóm khách)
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
      ? "tự báo đỗ sai toàn bãi"
      : (camCount > 0 ? "tự báo khu trọng điểm" : "chưa tự báo đỗ sai");
    el.innerHTML =
      `Đang dùng: <strong>${esc(prettyPlanName(hw.configName))}</strong>` +
      ` · ${totalSpots} ô · ${entryLanes}/${exitLanes} làn` +
      ` · Cổng ~${entrySec.toFixed(1)}s/xe` +
      ` · Đếm tầng: ${hasRamp ? "Có" : "Không"}` +
      ` · Camera ô: ${camCount}/${totalSpots} (${detectText})` +
      ` · Khóa sàn: ${lockCount}` +
      ` · Sạc: ${evCount}`;
  }

  function renderGuidedRunBar(d) {
    const bar = $("guidedRunBar");
    if (!bar) return;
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
      titleEl.textContent = `Đang mô phỏng 1 ngày vận hành — ${prettyPlanName(g.configName)}`;
      metaEl.textContent = `${g.progressPct || 0}% · ${Number(g.elapsedHours || 0).toFixed(1)} / ${g.targetHours || 12} giờ`;
      fillEl.style.width = `${Math.min(100, Math.max(4, g.progressPct || 0))}%`;
      cntEl.textContent = `Xe đã phục vụ: ${g.liveServed || 0} · Bỏ hàng: ${g.liveBalked || 0} · Sạc điện: ${Number(g.liveEvKwh || 0).toFixed(1)} kWh · Doanh thu tạm: ${fmtVnd(g.liveRevenue || 0)}`;
      finishBtn.classList.remove("hidden");
      viewBtn.classList.add("hidden");
      dismissBtn.classList.add("hidden");
    } else {
      titleEl.textContent = `Hoàn tất minh họa sơ đồ + dự toán 12 ngày (Lần #${g.completedRunId || ""})`;
      metaEl.textContent = `100% · ${g.targetHours || 12} / ${g.targetHours || 12} giờ`;
      fillEl.style.width = "100%";
      cntEl.textContent = `Xe đã phục vụ: ${g.liveServed || 0} · Bỏ hàng: ${g.liveBalked || 0} · Sạc điện: ${Number(g.liveEvKwh || 0).toFixed(1)} kWh · Doanh thu tạm: ${fmtVnd(g.liveRevenue || 0)}`;
      finishBtn.classList.add("hidden");
      viewBtn.classList.remove("hidden");
      dismissBtn.classList.remove("hidden");
    }
  }

  function renderTwinOverview(d) {
    renderPlanCapBar(d);
    renderGuidedRunBar(d);
    const st = d.stats;
    const activeFl = d.policy?.activeFloorCount || 3;
    if (activeFl < 3 && d.spots) {
      const openSpots = d.spots.filter(s => s.floor <= activeFl);
      const openAvail = openSpots.filter(s => s.status === "AVAILABLE" && !s.parkedCount).length;
      const openUsed = openSpots.length - openAvail;
      const openPct = openSpots.length ? Math.round((openUsed * 100) / openSpots.length) : 0;
      $("kpiAvailable").textContent = `${openAvail} / ${openSpots.length}`;
      $("kpiOccMeta").textContent = `${openPct}% đang sử dụng (${activeFl} tầng mở)`;
    } else {
      $("kpiAvailable").textContent = `${st.availableSpots} / ${st.totalSpots}`;
      $("kpiOccMeta").textContent = `${st.occupancyRate.toFixed(0)}% đang sử dụng`;
    }
    $("kpiRevenue").textContent = fmtVnd(st.totalRevenue);
    $("kpiAccruedMeta").textContent = `Tạm tính xe đang gửi: ${fmtVnd(st.unbilledAccruedRevenue || 0)}`;
    if ($("kpiSurgeMeta")) {
      const dynOn = !!d.policy?.dynamicPricingEnabled;
      $("kpiSurgeMeta").classList.toggle("hidden", !dynOn);
      if (dynOn) {
        $("kpiSurgeMeta").textContent = `Giá linh hoạt: ×${Number(d.policy.surgeMultiplier || 1).toFixed(1)}`;
      }
    }

    const z = d.zoneSummary;
    if (z) {
      const evFull = z.evCarTotal > 0 && z.evCarUsed >= z.evCarTotal;
      $("kpiEvStatus").textContent = `${z.evCarUsed} / ${z.evCarTotal} ô`;
      $("kpiEvMeta").textContent = evFull
        ? `Đã hết trụ trống${z.evOverflowCount ? ` (${z.evOverflowCount} xe đỗ thường)` : ""}`
        : `Còn ${Math.max(0, z.evCarTotal - z.evCarUsed)} trụ trống tại tầng 2`;
      $("evMetricCell").classList.toggle("ev-full", evFull);
      $("quickAddDcBtn").classList.toggle("hidden", !evFull);
    }
    if ($("kpiEvPowerMeta") && d.evPower) {
      const p = d.evPower;
      $("kpiEvPowerMeta").classList.toggle("throttled", !!p.throttled);
      $("kpiEvPowerMeta").textContent = p.throttled
        ? `Tải: ${p.totalAllocatedKw} / ${p.maxSubstationKw} kW (chia tải)`
        : `Tải: ${p.totalAllocatedKw} / ${p.maxSubstationKw} kW`;
    }

    const totalFloors = Math.max(1, Math.min(6, d.garageScale?.floorCount || 3));
    for (let f = 1; f <= totalFloors; f++) {
      const floorSpots = d.spots.filter(s => s.floor === f);
      const avail = floorSpots.filter(s => s.status === "AVAILABLE" && !s.parkedCount).length;
      const badge = $(`f${f}Count`);
      if (badge) badge.textContent = `trống ${avail}/${floorSpots.length}`;
    }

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
      ).join("") || `<div style="color:#64748b;font-size:12.5px;">Chưa có sự kiện nào.</div>`;
    }
  }

  function renderPnlSummary(d) {
    const p = d.pnl;
    $("pnlGross").textContent = fmtVnd(p.grossRevenue);
    $("pnlHours").textContent = `${d.simulatedHours} giờ mô phỏng`;
    $("pnlOpex").textContent = fmtVnd(p.totalOpex);
    const ecoFloorNum = d.policy?.ecoFloorNumber || Math.max(2, d.policy?.activeFloorCount || 3);
    $("pnlEcoSaved").textContent = `Tiết kiệm điện tầng ${ecoFloorNum}: ${fmtVnd(p.ecoSaved)}`;
    $("pnlNet").textContent = fmtVnd(p.netProfit);
    $("pnlNet").classList.toggle("accent-emerald", p.netProfit >= 0);
    $("pnlNet").classList.toggle("accent-red", p.netProfit < 0);
    $("pnlMargin").textContent = `Biên lợi nhuận: ${p.marginPct}%`;

    $("opexBreakdownText").innerHTML =
      `Chi tiết chi phí vận hành: Nhân sự <b>${fmtVnd(p.staffingCost)}</b> · Điện hầm <b>${fmtVnd(p.floorElectricityCost)}</b> · ` +
      `Điện sạc xe <b>${fmtVnd(p.evElectricityCogs)}</b> · Bảo trì thiết bị <b>${fmtVnd(p.hardwareOpexCost)}</b> · ` +
      `Phí thanh toán <b>${fmtVnd(p.gatewayCost)}</b>`;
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
  function populateTrialDeviceSelect() {
    if (!appState.server) return;
    const sel = $("trialDeviceSelect");
    if (sel.options.length > 0) return;
    sel.innerHTML = appState.server.deviceCatalog.map(d =>
      `<option value="${esc(d.key)}">${esc(prettyDeviceName(d.name))}</option>`
    ).join("");
    sel.value = "EV_CHARGER_DC_FAST";
  }

  function renderDeviceTable() {
    if (!appState.server || !appState.workingConfig) return;
    populateTrialDeviceSelect();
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
            <button type="button" class="qty-dec" data-key="${esc(dev.key)}" aria-label="Giảm">-</button>
            <input type="number" class="qty-val tabular" min="0" max="1000" data-key="${esc(dev.key)}" value="${qty}" />
            <button type="button" class="qty-inc" data-key="${esc(dev.key)}" aria-label="Tăng">+</button>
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
    appState.workingConfig.configName = "Tùy chỉnh";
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
    $("hwConfigName").textContent = prettyPlanName(cfg.configName) + (stale ? " (chưa mô phỏng)" : "");
    const activeDraftPreset = cfg.basePreset || "CUSTOM";
    document.querySelectorAll("[data-preset]").forEach(btn => btn.classList.toggle("active", btn.dataset.preset === activeDraftPreset));
    $("hwMaintMeta").textContent = `Bảo trì ước tính: ${fmtMil(totalMaint)}/tháng`;
    if ($("simStaleBanner")) $("simStaleBanner").classList.toggle("hidden", !stale);

    const netEl = $("hwLiveNet");
    const payEl = $("hwLivePayback");
    const matched = findLatestMatchingRun();
    if (!stale && matched && matched.financial) {
      netEl.classList.remove("metric-pending");
      payEl.classList.remove("metric-pending");
      netEl.textContent = `${fmtMil(matched.financial.monthlyNet)}/tháng`;
      netEl.classList.toggle("accent-emerald", matched.financial.monthlyNet >= 0);
      netEl.classList.toggle("accent-red", matched.financial.monthlyNet < 0);
      payEl.textContent = totalCapex === 0
        ? "Không tốn đầu tư"
        : (matched.financial.paybackMonths >= 999
          ? "Chưa hoàn vốn"
          : `${Number(matched.financial.paybackMonths).toFixed(1)} tháng`);
      $("hwMaintMeta").textContent = `Theo lần mô phỏng #${matched.runId} · Bảo trì ${fmtMil(totalMaint)}/tháng`;
    } else {
      netEl.classList.add("metric-pending");
      netEl.classList.remove("accent-emerald", "accent-red");
      netEl.textContent = "Chưa mô phỏng";
      payEl.classList.add("metric-pending");
      payEl.textContent = "Chờ mô phỏng";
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
    $("hwGateSpeed").textContent = gateDevices === 0
      ? `Vận hành thủ công: ~${entrySec.toFixed(1)} giây/xe`
      : `Thời gian qua cổng: ~${entrySec.toFixed(1)} giây/xe`;

    const evNote = $("evTransformerNote");
    if (evNote) {
      const totalEvKw = (cfg.quantities.EV_CHARGER_MOTO || 0) * 2
        + (cfg.quantities.EV_CHARGER_AC || 0) * 22
        + (cfg.quantities.EV_CHARGER_DC_FAST || 0) * 60;
      const limitKw = Math.round(params.evSubstationLimitKw || 120);
      if (totalEvKw > limitKw) {
        evNote.classList.remove("hidden");
        evNote.textContent = `Tổng công suất sạc dự kiến ${totalEvKw} kW vượt công suất trạm điện đã nhập (${limitKw} kW) — hãy tăng công suất trạm trong mục Tùy chỉnh quy mô hoặc dự trù kinh phí nâng cấp trạm biến áp.`;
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
      const activeVehicles = (appState.server.activeSessions || []).length;
      const layoutChanges = (params.totalSpots !== (gs.totalSpots || 60))
        || (params.floorCount !== (gs.floorCount || 3));
      if (activeVehicles > 0 && layoutChanges) {
        const ok = window.confirm(
          `Hiện đang có ${activeVehicles} xe gửi trong bãi.\n` +
          `Thay đổi quy mô sang ${params.totalSpots} ô · ${params.floorCount} tầng sẽ đặt lại danh sách xe đang đỗ trên sơ đồ. Tiếp tục?`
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
        await pollState();
        toast(res.message || "Đang chạy mô phỏng 1 ngày vận hành trên sơ đồ...", "ok");
      } else {
        if (res.run) {
          appState.latestSimRun = res.run;
          appState.selectedRunId = res.run.runId;
          appState.selectedRunDetail = res.run;
        }
        if (Array.isArray(res.history)) appState.simulationRuns = res.history;
        updateHardwareSummary();
        renderAnalyticsView();
        toast(res.message || `Đã hoàn tất lần mô phỏng #${res.run?.runId}.`, "ok");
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
        bannerText.innerHTML = `Cấu hình thiết bị hoặc đơn giá đã thay đổi và chưa chạy mô phỏng.${activeRun ? ` Đang tạm hiển thị <strong>Lần mô phỏng #${activeRun.runId}</strong>.` : ""}`;
      } else if (activeRun) {
        bannerText.innerHTML = `Dữ liệu từ <strong>Lần mô phỏng #${activeRun.runId}</strong> · ${esc(prettyPlanName(activeRun.configName))} · ${esc(activeRun.modeLabel)} · ${esc(activeRun.time)}`;
      } else {
        bannerText.textContent = "Chưa có lần mô phỏng nào. Nhấn Mô phỏng nhanh hoặc Mô phỏng trên sơ đồ ở mục Thiết bị & Chi phí.";
      }
    }

    const runs = appState.simulationRuns || [];
    if ($("simRunsCountBadge")) {
      $("simRunsCountBadge").textContent = String(runs.length);
    }

    const histBody = $("simHistoryTableBody");
    if (!histBody) return;
    if (runs.length === 0) {
      histBody.innerHTML = `<tr><td colspan="9" style="text-align:center;color:#64748b;">Chưa có lần mô phỏng nào được lưu.</td></tr>`;
      return;
    }
    const selId = appState.selectedRunDetail?.runId || appState.latestSimRun?.runId;
    histBody.innerHTML = runs.map(r => {
      const isSel = r.runId === selId;
      return `<tr class="${isSel ? "row-selected-run" : ""}">
        <td><strong>#${r.runId}</strong><span class="dev-sub">${esc(r.mode === "VISUAL" ? "Trên sơ đồ" : "Nhanh 12 ngày")}</span></td>
        <td><strong>${esc(prettyPlanName(r.configName))}</strong><span class="dev-sub">${esc(r.configSummary || "")}</span></td>
        <td class="right tabular">${fmtMil(r.capex)}</td>
        <td class="right tabular">${r.servedPerDay} / <span class="${r.balkedPerDay > 0 ? "accent-amber" : ""}">${r.balkedPerDay}</span></td>
        <td class="right tabular">${Number(r.evKwhPerDay || 0).toFixed(1)} kWh</td>
        <td class="right tabular">${fmtMil(r.monthlyOpex)}</td>
        <td class="right tabular"><strong class="${r.monthlyNet >= 0 ? "accent-emerald" : "accent-red"}">${fmtMil(r.monthlyNet)}</strong></td>
        <td class="right tabular">${r.paybackMonths >= 999 ? "—" : `${Number(r.paybackMonths).toFixed(1)} th`}</td>
        <td class="center">${isSel
          ? `<span class="badge badge-blue">Đang xem</span>`
          : `<button class="btn btn-outline btn-sm" data-view-run="${r.runId}" type="button">Xem</button>`}</td>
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
      toast(`Đang xem dữ liệu Lần mô phỏng #${runId}.`, "ok");
      return;
    }
    try {
      const res = await ParkApi.get("/api/sim/runs");
      const found = (res.runs || []).find(r => r.runId === runId);
      if (found) {
        appState.selectedRunId = runId;
        appState.selectedRunDetail = found;
        switchAnalyticsTab("overview");
        toast(`Đang xem dữ liệu Lần mô phỏng #${runId}.`, "ok");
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
      $("analyticsScaleMeta").textContent = `Lần mô phỏng #${run.runId} · ${p.totalSpots} ô · ${p.floorCount} tầng · ${p.entryLanes} làn vào / ${p.exitLanes} làn ra · ${p.evSharePct}% xe điện`;
    }
    if ($("opEvidenceSubtitle")) {
      $("opEvidenceSubtitle").textContent =
        `Trung bình mỗi ngày qua ${op.simulatedDays || 12} ngày mô phỏng — mọi khoản thu và chi phí bên dưới đều tính từ các con số này`;
    }
    if ($("opServed")) $("opServed").textContent = `${op.servedPerDay ?? "—"} lượt/ngày`;
    if ($("opServedMeta")) $("opServedMeta").textContent =
      `Bỏ hàng: ${op.balkedPerDay ?? 0} · Hết ô: ${op.rejectedPerDay ?? 0} · Chờ TB: ${Number(op.avgWaitSec || 0).toFixed(1)}s`;
    if ($("opEvSessions")) $("opEvSessions").textContent = `${op.evSessionsPerDay ?? 0} lượt/ngày`;
    if ($("opEvMeta")) $("opEvMeta").textContent =
      `Điện sạc: ${Number(op.evKwhPerDay || 0).toFixed(1)} kWh/ngày · Vốn điện: ${fmtMil(fin.evCogs || 0)}/tháng`;
    if ($("opViolations")) $("opViolations").textContent = `Bắt ${op.violationsCaughtPerDay ?? 0} ca/ngày`;
    if ($("opViolationsMeta")) $("opViolationsMeta").textContent =
      `Bỏ lọt: ${op.violationsMissedPerDay ?? 0} ca/ngày (do thiếu camera ô)`;
    if ($("opOccupancy")) $("opOccupancy").textContent = `${Number(op.avgOccPct || 0).toFixed(1)}%`;
    if ($("opOccMeta")) $("opOccMeta").textContent =
      `Cao điểm: ${Number(op.peakOccPct || 0).toFixed(1)}% · Nhân sự & điện: ${fmtMil((fin.staffCost || 0) + (fin.floorElecCost || 0))}/tháng`;

    if ($("roiProjCapex")) {
      $("roiProjCapex").textContent = fmtVnd(run.capex || 0);
      $("roiProjPlan").textContent = `${prettyPlanName(run.configName)} (Lần #${run.runId})`;
      const netEl = $("roiProjNet");
      netEl.textContent = `${fmtMil(fin.monthlyNet || 0)}/tháng`;
      netEl.classList.toggle("accent-emerald", (fin.monthlyNet || 0) >= 0);
      netEl.classList.toggle("accent-red", (fin.monthlyNet || 0) < 0);
      $("roiProjRevOpex").textContent = `Doanh thu ${fmtMil(fin.monthlyGross || 0)} · Vận hành ${fmtMil(fin.monthlyOpex || 0)}`;
      $("roiProjPayback").textContent = (run.capex || 0) === 0
        ? "Không tốn đầu tư"
        : ((fin.paybackMonths || 999) >= 999 ? "Chưa hoàn vốn" : `${Number(fin.paybackMonths).toFixed(1)} tháng`);
      $("roiProjWait").textContent = `Chờ cổng trung bình: ~${Number(op.avgWaitSec || 0).toFixed(1)} giây/xe`;
    }

    const comparisons = run.comparisons || [];
    if (comparisons.length > 0) {
      ParkCharts.renderCashflow($("cashflowChart"), comparisons);
      $("roiTableBody").innerHTML = comparisons.map(r => {
        const cls = r.isCustom ? "row-custom" : (r.recommended ? "row-best" : "");
        const tag = r.recommended ? `<span class="badge badge-green">Đề xuất</span>`
          : (r.isCustom ? `<span class="badge badge-blue">Lần #${run.runId}</span>` : `<span class="badge badge-neutral">Tham chiếu</span>`);
        return `<tr class="${cls}">
          <td>${esc(prettyPlanName(r.configName))}</td>
          <td class="right tabular">${fmtMil(r.capex)}</td>
          <td class="right tabular">${fmtMil(r.monthlyGross)}</td>
          <td class="right tabular">${fmtMil(r.monthlyOpex)}</td>
          <td class="right tabular"><strong>${fmtMil(r.monthlyNet)}</strong></td>
          <td class="right tabular">${r.paybackMonths >= 999 ? "—" : `${Number(r.paybackMonths).toFixed(1)} tháng`}</td>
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
      await pollState();
      syncWorkingConfigFromServer(true);
      renderDeviceTable();
      updateHardwareSummary();
      if (appState.activeView === "analytics") renderAnalyticsView();
      toast(res.message || `Đã chuyển sang mức ${prettyPlanName(res.hardwareConfig.configName)}.`, "ok");
    } catch (err) {
      toast(err.message, "err");
      pollState();
    }
  }

  async function applyWorkingHardware() {
    try {
      const p = currentSimParams();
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
      await pollState();
      syncWorkingConfigFromServer(true);
    } catch (err) { toast(err.message, "err"); }
  }

  async function openPlanCompareModal() {
    const wrap = $("planCompareTableWrap");
    openModal("planCompareModal");
    const p = currentSimParams();
    $("planCompareMeta").textContent = `So sánh 4 gói chuẩn theo quy mô ${p.totalSpots} ô · ${p.floorCount} tầng · ${p.entryLanes} làn vào / ${p.exitLanes} làn ra · ${p.evSharePct}% xe điện`;
    wrap.innerHTML = `<div style="color:#64748b;font-size:13px;padding:24px 0;text-align:center;">Đang tải bảng so sánh...</div>`;
    try {
      const res = await ParkApi.post("/api/hardware/plans", { params: p });
      const plans = res.plans || [];
      const mark = (yes, label) => yes
        ? `<span class="cmp-check">✓</span> ${label ? esc(label) : ""}`
        : `<span class="cmp-dash">—</span>`;
      const rows = [
        { group: "Hiệu quả đầu tư" },
        { label: "Chi phí đầu tư", fn: pl => `<strong>${fmtMil(pl.capex)}</strong>` },
        { label: "Lãi ròng dự kiến / tháng", fn: pl => `<strong class="${pl.monthlyNet >= 0 ? "accent-emerald" : "accent-red"}">${fmtMil(pl.monthlyNet)}</strong>` },
        { label: "Thời gian hoàn vốn", fn: pl => pl.paybackMonths >= 999 ? "—" : `${pl.paybackMonths.toFixed(1)} tháng` },
        { group: "Vận hành cổng & dẫn đường" },
        { label: "Thời gian qua cổng", fn: pl => `~${pl.avgWaitSec.toFixed(1)} giây/xe` },
        { label: "Camera nhận diện biển & thanh chắn nhanh", fn: pl => mark((pl.quantities.LPR_CAMERA || 0) > 0, `${pl.quantities.LPR_CAMERA || 0} cam · ${pl.quantities.HIGH_SPEED_BARRIER || 0} thanh chắn`) },
        { label: "Cảm biến đếm xe theo tầng", fn: pl => mark((pl.quantities.RAMP_ZONE_SENSOR || 0) > 0, `${pl.quantities.RAMP_ZONE_SENSOR || 0} tầng`) },
        { label: "Máy thanh toán trước", fn: pl => mark((pl.quantities.PAY_ON_FOOT_KIOSK || 0) > 0, `${pl.quantities.PAY_ON_FOOT_KIOSK || 0} máy`) },
        { label: "Điều khiển đèn tiết kiệm điện", fn: pl => mark((pl.quantities.ECO_LIGHTING_CONTROLLER || 0) > 0, `${pl.quantities.ECO_LIGHTING_CONTROLLER || 0} bộ`) },
        { group: "An ninh từng ô & sạc xe điện" },
        { label: "Camera báo trống từng ô", fn: pl => mark((pl.quantities.PGS_SPOT_CAMERA || 0) > 0, `${pl.quantities.PGS_SPOT_CAMERA || 0}/${pl.totalSpots} ô`) },
        { label: "Tự phát hiện đỗ sai & phụ thu", fn: pl => {
          const cam = pl.quantities.PGS_SPOT_CAMERA || 0;
          if (cam >= pl.totalSpots) return mark(true, "Toàn bãi");
          if (cam > 0) return mark(true, "Khu trọng điểm");
          return `<span class="cmp-dash">Thủ công</span>`;
        }},
        { label: "Khóa gập mặt đất (chống cướp chỗ)", fn: pl => mark((pl.quantities.SMART_FLOOR_LOCK || 0) > 0, `${pl.quantities.SMART_FLOOR_LOCK || 0} ô`) },
        { label: "Sạc xe điện (xe máy / ô tô / nhanh)", fn: pl => {
          const moto = pl.quantities.EV_CHARGER_MOTO || 0;
          const ac = pl.quantities.EV_CHARGER_AC || 0;
          const dc = pl.quantities.EV_CHARGER_DC_FAST || 0;
          const parts = [];
          if (moto > 0) parts.push(`${moto} xe máy`);
          if (ac > 0) parts.push(`${ac} ô tô`);
          if (dc > 0) parts.push(`${dc} nhanh`);
          return parts.length ? parts.join(" · ") : "Không lắp";
        }}
      ];

      const headCols = plans.map(pl => {
        const badge = pl.active ? `<span class="badge badge-blue">Đang dùng</span>`
          : (pl.recommended ? `<span class="badge badge-green">Đề xuất</span>` : "");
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
            ? `<button class="btn btn-outline btn-sm" disabled>Đang sử dụng</button>`
            : `<button class="btn btn-primary btn-sm" data-pick-plan="${esc(pl.tier)}">Chọn mức này</button>`
        }</td>`
      ).join("")}</tr>`;

      wrap.innerHTML = `<table class="data-table compare-table"><thead><tr><th>Tiêu chí so sánh</th>${headCols}</tr></thead><tbody>${bodyRows}${actionRow}</tbody></table>`;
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
        `Thêm <strong>${m.deltaQty} ${esc(prettyDeviceName(m.deviceName))}</strong>: ` +
        `chi phí <strong>+${fmtMil(m.addedCapex)}</strong> · lợi nhuận <strong>${m.deltaMonthlyNet >= 0 ? "+" : ""}${fmtMil(m.deltaMonthlyNet)}/tháng</strong> · ` +
        `hoàn vốn riêng: <strong>${m.paybackMonths >= 999 ? "Chưa hoàn vốn" : `${m.paybackMonths} tháng`}</strong>.`;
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
    sumEl.textContent = `Đang chạy thử nghiệm ${vehicleCount} lượt xe trên bãi ${floorCount} tầng...`;
    try {
      const res = await ParkApi.post("/api/benchmark/allocation", {
        vehicleCount, floorCount, evSharePct, residentHold,
        enableResident, enableVip, enablePreBooking, seed: 2026
      });
      const rep = res.report;
      appState.benchmarkLoaded = true;
      sumEl.className = "marginal-result good";
      sumEl.textContent = rep.summaryText;
      ParkCharts.renderBenchmarkBars(chartEl, rep.results);
      bodyEl.innerHTML = (rep.results || []).map(r => `<tr>
        <td><strong>${esc(r.strategyName)}</strong>${r.motoSharedSavedCarBays > 0 ? `<span class="dev-sub">Tiết kiệm ${r.motoSharedSavedCarBays} ô nhờ ghép xe máy</span>` : ""}</td>
        <td class="right tabular">${r.servedCount}</td>
        <td class="right tabular">${r.rejectedCount}</td>
        <td class="right tabular"><strong>${Number(r.serviceRatePct).toFixed(1)}%</strong></td>
        <td class="right tabular">${Number(r.avgOccupancyPct).toFixed(1)}%</td>
        <td class="right tabular"><strong>${fmtMil(r.estimatedRevenueVnd)}</strong></td>
      </tr>`).join("");
    } catch (err) {
      sumEl.className = "marginal-result bad";
      sumEl.textContent = err.message || "Không thể chạy đối chứng.";
    }
  }

  async function recognizePlateImageDataUrl(dataUrl) {
    const box = $("visionResultBox");
    const imgEl = $("visionCropImg");
    const plateEl = $("visionPlateText");
    const noteEl = $("visionNoteText");
    if (!box) return;
    box.classList.remove("hidden");
    plateEl.textContent = "Đang đọc biển số...";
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
        noteEl.textContent = `Độ tin cậy ${res.confidencePct}% · ${res.plateColor} · ${res.elapsedMs} ms`;
        $("plateInput").value = res.plate;
        toast(`Đã đọc biển số: ${res.plate} (${res.confidencePct}%).`, "ok");
      } else {
        plateEl.textContent = res.plate || "Chưa nhận diện rõ";
        noteEl.textContent = res.note || "Vui lòng chọn ảnh rõ nét hơn hoặc nhập biển số thủ công.";
        toast(noteEl.textContent, "err");
      }
    } catch (err) {
      plateEl.textContent = "Không đọc được ảnh";
      noteEl.textContent = err.message;
      toast(err.message, "err");
    }
  }

  function readAndCompressImageFile(file) {
    return new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onerror = () => reject(new Error("Không thể đọc tệp ảnh."));
      reader.onload = () => {
        const img = new Image();
        img.onerror = () => reject(new Error("Tệp không phải hình ảnh hợp lệ."));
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
    $("drawerTitle").textContent = `Ô ${spot.spotId} · Tầng ${spot.floor}`;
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
          <div class="info-item"><span>Biển số xe</span><strong class="mono">${esc(s.plate)}</strong></div>
          <div class="info-item"><span>Mã vé</span><strong class="mono">${esc(s.ticketCode)}</strong></div>
          <div class="info-item"><span>Nhóm khách</span><strong>${esc(s.customerLabel)}</strong></div>
          <div class="info-item"><span>Thời gian gửi</span><strong>${s.durationMinutes} phút</strong></div>
          <div class="info-item"><span>Khóa chống trộm</span><strong>${s.vehicleLocked ? "Đang bật" : "Đang tắt"}</strong></div>
          <div class="info-item"><span>Phí tạm tính</span><strong class="accent-blue tabular">${fmtVnd(s.estimatedPayable)}</strong></div>
        </div>
        ${spot.status === "VIOLATION" ? `<div class="marginal-result bad">Xe đang đỗ sai khu vực — đã áp dụng phụ thu vi phạm.</div>` : ""}
        ${isUnflaggedWrongSpot ? `
          <div class="drawer-section">
            <div class="marginal-result warn">Ô này chưa lắp camera báo trống nên hệ thống chưa tự ghi nhận đỗ sai.</div>
            <button class="btn btn-danger btn-sm" id="drFlagViolationBtn">Báo đỗ sai (kiểm tra thủ công)</button>
          </div>` : ""}
        ${evNoCharger ? `<div class="marginal-result warn">Ô này chưa có trụ sạc — xe chỉ đỗ thường.</div>` : ""}
        ${spot.hasEvCharger && s.electric ? `
          <div class="drawer-section">
            <h3>Sạc điện (${spot.evFastDc ? "60kW" : "22kW"})</h3>
            <div class="progress-track"><div class="progress-fill" style="width:${s.evPct}%;background:${s.evPct >= 100 ? "#b45309" : "#047857"}"></div></div>
            <div style="font-size:12.5px;color:#415066;">Pin hiện tại: <b>${s.evPct}%</b> (${s.evKwh} kWh)${spot.requestedKw > 0 ? ` · Cấp: <b>${spot.allocatedKw} / ${spot.requestedKw} kW</b>${spot.allocatedKw < spot.requestedKw - 0.1 ? " (đang chia tải)" : ""}` : ""}</div>
            <button class="btn btn-outline btn-sm" id="drEvToggleBtn">${s.evSwiped ? "Dừng sạc" : "Bắt đầu sạc"}</button>
          </div>` : ""}
        <div class="drawer-section">
          <h3>Thanh toán &amp; Bảo mật</h3>
          <div class="btn-group" style="flex-wrap:wrap;">
            <button class="btn btn-outline btn-sm" id="drLockBtn">${s.vehicleLocked ? "Mở khóa chống trộm" : "Bật khóa chống trộm"}</button>
            <button class="btn btn-outline btn-sm" id="drPofBtn">Thanh toán trước</button>
          </div>
          <div class="input-row">
            <select id="drPayMethod" class="input-control">
              <option value="QR_TRANSFER">Chuyển khoản</option>
              <option value="CASH">Tiền mặt</option>
              <option value="CARD">Thẻ ngân hàng</option>
              <option value="MONTHLY_PASS">Vé tháng</option>
            </select>
            <input id="drVoucher" class="input-control" placeholder="Mã giảm giá" />
          </div>
          <button class="btn btn-primary btn-sm" id="drCheckOutBtn">Cho xe ra &amp; In biên lai</button>
        </div>`;

      const evBtn = $("drEvToggleBtn");
      if (evBtn) evBtn.onclick = () => spotAction({ action: "ev_toggle", spotId: spot.spotId });
      const flagBtn = $("drFlagViolationBtn");
      if (flagBtn) flagBtn.onclick = () => spotAction({ action: "flag_violation", spotId: spot.spotId, plate: s.plate });
      $("drLockBtn").onclick = () => spotAction({ action: "vehicle_lock", spotId: spot.spotId, plate: s.plate, enabled: !s.vehicleLocked });
      $("drPofBtn").onclick = () => spotAction({ action: "pay_on_foot", spotId: spot.spotId, plate: s.plate, paymentMethod: $("drPayMethod").value, voucherCode: $("drVoucher").value });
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
        <div class="info-item"><span>Trạng thái</span><strong>${esc(spot.statusLabel)}</strong></div>
        <div class="info-item"><span>Kích cỡ</span><strong>${esc(spot.sizeLabel)}</strong></div>
        <div class="info-item"><span>Khu vực</span><strong>${esc(spot.zoneLabel)}</strong></div>
        <div class="info-item"><span>Ghi chú</span><strong>${esc(spot.dedicatedPlate || spot.reservedForPlate || "Không")}</strong></div>
      </div>

      <div class="drawer-section">
        <h3>Thiết bị tại ô</h3>
        <div class="toggle-list">
          <label class="toggle-row"><div><strong>Trụ sạc 22kW</strong><small>Cho phép xe điện sạc tại ô này</small></div><input type="checkbox" id="hwEvChk" ${spot.hasEvCharger ? "checked" : ""} /></label>
          <label class="toggle-row"><div><strong>Nâng cấp sạc nhanh 60kW</strong><small>${allowDc ? "Sạc nhanh cho ô ô tô" : "Chỉ áp dụng cho ô ô tô"}</small></div><input type="checkbox" id="hwDcChk" ${spot.evFastDc ? "checked" : ""} ${!allowDc || !spot.hasEvCharger ? "disabled" : ""} /></label>
          <label class="toggle-row"><div><strong>Khóa gập mặt đất</strong><small>Giữ chỗ riêng chống đỗ nhầm</small></div><input type="checkbox" id="hwLockChk" ${spot.hasFloorLock ? "checked" : ""} /></label>
          <label class="toggle-row"><div><strong>Camera báo trống</strong><small>Hiển thị đèn xanh, đỏ trực tiếp</small></div><input type="checkbox" id="hwPgsChk" ${spot.hasPgsCamera ? "checked" : ""} /></label>
        </div>
        <button class="btn btn-primary btn-sm" id="drSaveHwBtn">Lưu thay đổi</button>
      </div>

      <div class="drawer-section">
        <h3>Thao tác tại ô</h3>
        <div class="input-row">
          <input id="drDirectPlate" class="input-control mono" placeholder="Nhập biển số xe" />
          <button class="btn btn-emerald btn-sm" id="drDirectInBtn">Đưa xe vào</button>
        </div>
        <button class="btn btn-outline btn-sm" id="drMaintBtn">${spot.status === "MAINTENANCE" ? "Mở lại ô" : "Tạm khóa bảo trì"}</button>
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
      if (!plate) return toast("Vui lòng nhập biển số xe.", "err");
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
      .replace(/Gói 1: Gate-Only \(Chỉ cổng LPR\)/gi, "Tiết kiệm (Chỉ kiểm soát cổng)")
      .replace(/Gói 2: Cảm biến ram dốc \+ QR/gi, "Tiêu chuẩn (Đếm xe theo tầng)")
      .replace(/Gói Đề xuất: Hybrid 3 tầng/gi, "Tối ưu theo khu vực (Đề xuất)")
      .replace(/Gói 3: Full Camera PGS 60 ô/gi, "Giám sát 100% từng ô")
      .replace(/Tự thiết kế \(Custom\)/gi, "Tùy chỉnh")
      .replace(/thuyết trình mẫu/gi, "ban đầu")
      .replace(/trụ EV F2/g, "trụ sạc tầng 2")
      .replace(/danh sách đen/gi, "danh sách chặn")
      .replace(/Vehicle Lock/gi, "khóa chống trộm")
      .replace(/\bCAPEX\b/gi, "chi phí đầu tư")
      .replace(/\bOPEX\b/gi, "chi phí vận hành")
      .replace(/\bLPR\b/g, "nhận diện biển")
      .replace(/\bRFID\b/g, "thẻ từ")
      .replace(/\bPoF\b/g, "máy trả trước")
      .replace(/\bPGS\b/g, "camera ô")
      .replace(/\bHybrid\b/gi, "Kết hợp")
      .replace(/Idle Fee/gi, "phí đỗ quá giờ sạc")
      .replace(/\bGATE-IN\b/g, "Cổng vào");
  }

  function renderOpsTable(force = false) {
    if (!appState.server) return;
    const d = appState.server;
    const head = $("opsTableHead"), body = $("opsTableBody");
    const t = appState.activeSubtab;
    if ($("blacklistAddBar")) $("blacklistAddBar").classList.toggle("hidden", t !== "blacklist");
    const sig = computeOpsSig(d, t);
    if (!force && sig === appState.lastOpsSig) return;
    appState.lastOpsSig = sig;
    if (t === "subs") {
      head.innerHTML = `<tr><th>Căn hộ</th><th>Chủ xe</th><th>Mã thẻ</th><th>Biển số</th><th>Nhóm</th><th>Hạn</th><th>Khóa chống trộm</th></tr>`;
      body.innerHTML = d.subscriptions.map(s => `<tr>
        <td>${esc(s.apartment)}</td><td><strong>${esc(s.holderName)}</strong></td><td class="mono">${esc(s.cardId)}</td>
        <td class="mono">${esc(s.plate)}</td>
        <td><span class="badge ${s.customerType === "VIP" ? "badge-amber" : "badge-blue"}">${s.customerType === "VIP" ? "VIP" : "Cư dân"}</span></td>
        <td><span class="badge ${s.valid ? "badge-green" : "badge-red"}">${esc(s.validUntil)}</span></td>
        <td><button class="btn btn-outline btn-sm" data-sub-lock="${s.subId}" data-locked="${s.vehicleLocked}">${s.vehicleLocked ? "Mở khóa" : "Bật khóa"}</button></td>
      </tr>`).join("");
      body.querySelectorAll("[data-sub-lock]").forEach(b => b.addEventListener("click", () => spotAction({ action: "sub_lock", subId: Number(b.dataset.subLock), enabled: b.dataset.locked !== "true" })));
    } else if (t === "reservations") {
      head.innerHTML = `<tr><th>Mã đặt chỗ</th><th>Biển số</th><th>Ô giữ</th><th>Hết hạn</th><th class="right">Tiền cọc</th><th>Trạng thái</th></tr>`;
      body.innerHTML = d.reservations.map(r => `<tr>
        <td class="mono"><strong>${esc(r.bookingCode)}</strong></td><td class="mono">${esc(r.plate)}</td><td class="mono">${esc(r.spotId)}</td>
        <td>${esc(r.expiresAt)}</td><td class="right tabular">${fmtVnd(r.depositFee)}</td>
        <td><span class="badge badge-neutral">${r.status === "ACTIVE" ? "Đang giữ" : (r.status === "FULFILLED" ? "Đã vào bãi" : "Quá hạn")}</span></td>
      </tr>`).join("") || `<tr><td colspan="6" style="text-align:center;color:#64748b;">Chưa có đơn đặt chỗ nào.</td></tr>`;
    } else if (t === "incidents") {
      head.innerHTML = `<tr><th>Thời gian</th><th>Nội dung</th><th>Ô / Biển số</th><th>Mức độ</th><th>Xử lý</th></tr>`;
      body.innerHTML = d.incidents.map(i => `<tr>
        <td class="mono">${esc(i.time)}</td><td>${esc(cleanAuditText(i.description))}</td>
        <td class="mono">${esc(cleanAuditText(i.spotId || ""))} ${esc(i.plate || "")}</td>
        <td><span class="badge ${i.severity === "CRITICAL" ? "badge-red" : (i.severity === "WARNING" ? "badge-amber" : "badge-blue")}">${i.severity === "CRITICAL" ? "Nghiêm trọng" : (i.severity === "WARNING" ? "Cảnh báo" : "Thông tin")}</span></td>
        <td>${i.resolved ? `<span class="badge badge-green">Đã đóng</span>` : `<button class="btn btn-outline btn-sm" data-inc="${i.incidentId}">Đóng</button>`}</td>
      </tr>`).join("") || `<tr><td colspan="5" style="text-align:center;color:#64748b;">Không có cảnh báo nào.</td></tr>`;
      body.querySelectorAll("[data-inc]").forEach(b => b.addEventListener("click", () => spotAction({ action: "resolve_incident", incidentId: Number(b.dataset.inc) })));
    } else if (t === "blacklist") {
      head.innerHTML = `<tr><th>Biển số</th><th>Lý do chặn</th><th>Ngày thêm</th><th>Thao tác</th></tr>`;
      body.innerHTML = d.blacklist.map(b => `<tr>
        <td class="mono"><strong>${esc(b.plate)}</strong></td><td>${esc(b.reason)}</td><td>${esc(b.createdAt)}</td>
        <td><button class="btn btn-outline btn-sm" data-unbl="${esc(b.plate)}">Gỡ chặn</button></td>
      </tr>`).join("");
      body.querySelectorAll("[data-unbl]").forEach(btn => btn.addEventListener("click", () => spotAction({ action: "remove_blacklist", plate: btn.dataset.unbl })));
    } else if (t === "history") {
      head.innerHTML = `<tr><th>Mã vé</th><th>Biển số</th><th>Nhóm khách</th><th>Ô</th><th class="right">Thời gian</th><th class="right">Phí thu</th><th>Giờ ra</th></tr>`;
      body.innerHTML = d.history.map(h => `<tr>
        <td class="mono">${esc(h.ticketCode)}</td><td class="mono"><strong>${esc(h.plate)}</strong></td><td>${esc(h.customerType)}</td>
        <td class="mono">${esc(h.spotId)}</td><td class="right tabular">${h.durationMinutes} phút</td>
        <td class="right tabular"><strong>${fmtVnd(h.fee)}</strong></td><td>${esc(h.exitTime)}</td>
      </tr>`).join("") || `<tr><td colspan="7" style="text-align:center;color:#64748b;">Chưa có lịch sử gửi xe.</td></tr>`;
    } else {
      head.innerHTML = `<tr><th>Thời gian</th><th>Vai trò</th><th>Thao tác</th><th>Đối tượng</th><th>Ghi chú</th></tr>`;
      const actionMap = {
        RESET_DEMO_STATE: "Đặt lại bãi xe",
        RESET_GARAGE_STATE: "Đặt lại bãi xe",
        APPLY_HARDWARE_CONFIG: "Áp dụng gói thiết bị",
        CONFIGURE_SPOT_HARDWARE: "Chỉnh thiết bị ô",
        FORCE_UNLOCK_EXIT: "Mở khóa cho xe ra",
        RELOCATE_VEHICLE: "Chuyển ô đỗ",
        SPOT_MAINTENANCE_ON: "Bật bảo trì ô",
        SPOT_MAINTENANCE_OFF: "Tắt bảo trì ô",
        FLOOR3_ECO_ON: "Bật tiết kiệm tầng 3",
        FLOOR3_ECO_OFF: "Tắt tiết kiệm tầng 3",
        FLOOR_ECO_ON: "Bật tiết kiệm điện tầng",
        FLOOR_ECO_OFF: "Tắt tiết kiệm điện tầng",
        RESIZE_GARAGE_LAYOUT: "Đổi quy mô bãi xe",
        CONFIGURE_GARAGE_PROFILE: "Cập nhật mô hình bãi",
        ADD_SUBSCRIPTION: "Thêm vé tháng",
        RENEW_SUBSCRIPTION: "Gia hạn vé tháng",
        VEHICLE_LOCK_ON: "Bật khóa chống trộm",
        VEHICLE_LOCK_OFF: "Tắt khóa chống trộm",
        BLACKLIST_ADD: "Thêm danh sách chặn",
        BLACKLIST_REMOVE: "Gỡ khỏi danh sách chặn",
        RESOLVE_INCIDENT: "Xử lý cảnh báo",
        MANUAL_FLAG_VIOLATION: "Ghi nhận đỗ sai thủ công",
        LOST_TICKET_CHECKOUT: "Trả xe mất vé"
      };
      body.innerHTML = d.auditLogs.map(a => `<tr>
        <td class="mono">${esc(a.time)}</td><td><span class="badge ${a.role === "ADMIN" ? "badge-red" : "badge-neutral"}">${a.role === "ADMIN" ? "Quản trị" : "Nhân viên"}</span></td>
        <td><strong>${esc(actionMap[a.action] || a.action)}</strong></td><td class="mono">${esc(cleanAuditText(a.target || ""))}</td><td>${esc(cleanAuditText(a.reason))}</td>
      </tr>`).join("") || `<tr><td colspan="5" style="text-align:center;color:#64748b;">Chưa có thao tác nào được ghi nhận.</td></tr>`;
    }
  }

  async function exportHtmlProposal() {
    try {
      const cfg = { ...(appState.workingConfig || appState.server.hardwareConfig), projectName: $("projectNameInput").value || "Bãi đỗ xe" };
      await ParkApi.downloadPost("/api/proposal/html", { params: currentSimParams(), config: cfg }, "Bao_Cao_Bai_Do_Xe.html", true);
      toast("Đã mở báo cáo (nhấn Ctrl+P để lưu PDF).", "ok");
    } catch (err) { toast(err.message, "err"); }
  }
  async function exportCsvBom() {
    try {
      const cfg = { ...(appState.workingConfig || appState.server.hardwareConfig), projectName: $("projectNameInput").value || "Bãi đỗ xe" };
      await ParkApi.downloadPost("/api/proposal/csv", { params: currentSimParams(), config: cfg }, "Bang_Chi_Phi_Bai_Do_Xe.csv", false);
      toast("Đã tải bảng chi phí Excel.", "ok");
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
    document.querySelectorAll(".subtab").forEach(b => b.addEventListener("click", () => {
      appState.activeSubtab = b.dataset.subtab;
      document.querySelectorAll(".subtab").forEach(x => {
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
        toast(!cur ? `Đã bật chế độ tiết kiệm điện tầng ${ecoFloorNum}.` : `Đã tắt chế độ tiết kiệm điện tầng ${ecoFloorNum}.`, "ok");
        pollState();
      } catch (err) { toast(err.message, "err"); }
    });

    $("roleSelect").addEventListener("change", async e => {
      await ParkApi.post("/api/policy", { operatorRole: e.target.value });
      toast(`Đã chuyển sang vai trò ${e.target.value === "ADMIN" ? "Quản trị viên" : "Nhân viên trực"}.`, "ok");
      pollState();
    });

    if ($("planSelect")) {
      $("planSelect").addEventListener("change", async e => {
        const tier = e.target.value;
        if (tier === "CUSTOM") {
          switchView("hardware");
          toast("Hãy tùy chỉnh số lượng từng thiết bị rồi nhấn Áp dụng lên sơ đồ.", "ok");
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
          toast("Đã đổi chế độ cân bằng tải trạm sạc.", "ok");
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
          toast(`Đã đặt giới hạn trạm điện ${kw} kW.`, "ok");
          pollState();
        });
      });
    }
    if ($("dynamicPriceToggleBtn")) {
      $("dynamicPriceToggleBtn").addEventListener("click", async () => {
        const cur = !!appState.server?.policy?.dynamicPricingEnabled;
        try {
          await ParkApi.post("/api/policy", { dynamicPricingEnabled: !cur });
          toast(!cur ? "Đã bật giá linh hoạt theo độ đông bãi." : "Đã tắt giá linh hoạt theo độ đông bãi.", "ok");
          pollState();
        } catch (err) { toast(err.message, "err"); }
      });
    }
    if ($("runBenchmarkBtn")) {
      $("runBenchmarkBtn").addEventListener("click", runAllocationBenchmark);
    }
    $("allocStrategySelect").addEventListener("change", e => ParkApi.post("/api/policy", { allocationStrategy: e.target.value }).then(pollState));

    document.querySelectorAll("[data-demo]").forEach(b => b.addEventListener("click", async () => {
      closeQuickMenu();
      try {
        const res = await ParkApi.post("/api/sim/control", { action: "demo", demoType: b.dataset.demo });
        toast(res.message, res.message.startsWith("Đã kín") ? "err" : "ok");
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
        toast("Đã cập nhật mô hình bãi xe.", "ok");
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
            $("evPowerModalMeta").textContent = `Chế độ: ${p.strategyName} · Thực cấp: ${p.totalAllocatedKw} / ${p.maxSubstationKw} kW${p.throttled ? " (đang chia tải)" : ""}`;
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
      if (!plate) return toast("Vui lòng nhập biển số xe.", "err");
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
      if (!query) return toast("Vui lòng nhập biển số, mã ô hoặc mã vé.", "err");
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
        toast(`Đã chọn mức ${prettyPlanName(res.hardwareConfig.configName)} — nhấn Mô phỏng ngay để xem vận hành và tính dữ liệu.`, "ok");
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
          toast(`Đã hoàn tất lần mô phỏng #${res.run?.runId || ""} và tổng hợp chi phí.`, "ok");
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
      toast("Đã đặt lại đơn giá mặc định — nhấn Mô phỏng để cập nhật kết quả.", "ok");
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
            toast(`Đã tự động điều chỉnh số lượng thiết bị theo quy mô ${p.totalSpots} ô · ${p.floorCount} tầng.`, "ok");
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

    $("evalMarginalBtn").addEventListener("click", evaluateMarginal);
    $("commitTrialBtn").addEventListener("click", () => {
      const key = $("trialDeviceSelect").value;
      const qty = Math.max(1, parseInt($("trialQtyInput").value, 10) || 1);
      adjustQty(key, qty);
      toast(`Đã thêm ${qty} thiết bị vào danh sách.`, "ok");
      evaluateMarginal();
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
      if (!spot) return toast(`Không tìm thấy xe hoặc ô "${q}".`, "err");
      setFloor(spot.floor);
      switchView("twin");
      openSpotDrawer(spot);
    });

    $("blAddBtn").addEventListener("click", async () => {
      const plate = $("blPlateInput").value.trim();
      if (!plate) return toast("Vui lòng nhập biển số cần chặn.", "err");
      const reason = $("blReasonInput").value.trim() || "Vi phạm quy định bãi xe";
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
