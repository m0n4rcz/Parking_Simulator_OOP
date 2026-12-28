class DigitalTwinCanvas {
  constructor(canvas, tooltipEl, onSpotClick) {
    this.canvas = canvas;
    this.tooltipEl = tooltipEl;
    this.ctx = canvas.getContext("2d");
    this.onSpotClick = onSpotClick;
    this.activeFloor = 0;
    this.state = null;
    this.hoveredSpotId = null;
    this.logicalW = 1000;
    this.logicalH = 620;
    this.rafId = null;

    this.resize();
    window.addEventListener("resize", () => this.resize());
    document.addEventListener("visibilitychange", () => {
      if (!document.hidden) this.requestRender();
    });
    this.canvas.addEventListener("mousemove", e => this.handleHover(e));
    this.canvas.addEventListener("mouseleave", () => {
      this.hoveredSpotId = null;
      this.hideTooltip();
      this.requestRender();
    });
    this.canvas.addEventListener("click", e => this.handleClick(e));
    this.requestRender();
  }

  needsContinuousLoop() {
    if (document.hidden || !this.state || !this.state.sim) return false;
    const sim = this.state.sim;
    const anyEnBar = Array.isArray(sim.entryBarriers) && sim.entryBarriers.some(v => v > 0.01);
    const anyExBar = Array.isArray(sim.exitBarriers) && sim.exitBarriers.some(v => v > 0.01);
    const anyEnFlash = Array.isArray(sim.entryScanFlashes) && sim.entryScanFlashes.some(Boolean);
    const anyExFlash = Array.isArray(sim.exitScanFlashes) && sim.exitScanFlashes.some(Boolean);
    const anyRamp = Array.isArray(sim.floorRampPulses) && sim.floorRampPulses.some(Boolean);
    return !!(
      sim.running ||
      (sim.entities && sim.entities.length > 0) ||
      anyEnBar || anyExBar || anyEnFlash || anyExFlash || anyRamp ||
      sim.entryGuestBarrier > 0.01 ||
      sim.entryResBarrier > 0.01 ||
      sim.exit1Barrier > 0.01 ||
      sim.exit2Barrier > 0.01 ||
      sim.exitLockAlarmFlash
    );
  }

  laneY(idx, count) {
    if (count <= 1) return 260;
    if (count === 2) return idx === 0 ? 155 : 345;
    return 96 + idx * (368 / (count - 1));
  }

  getSpotRect(i, count) {
    if (count <= 25) {
      const row = Math.floor(i / 5);
      const col = i % 5;
      return { x: 305 + col * 88, y: 102 + row * 74, w: 80, h: 64 };
    }
    const maxCols = count > 200 ? 28 : 14;
    const cols = Math.min(maxCols, Math.ceil(Math.sqrt(count * (count > 200 ? 1.45 : 1.15))));
    const rows = Math.ceil(count / cols);
    const gapX = cols >= 18 ? 2 : (cols >= 10 ? 4 : 6);
    const gapY = rows >= 16 ? 2 : (rows >= 8 ? 4 : 6);
    const w = Math.max(4, (428 - (cols - 1) * gapX) / cols);
    const h = Math.max(4, (392 - (rows - 1) * gapY) / rows);
    const row = Math.floor(i / cols);
    const col = i % cols;
    return { x: 302 + col * (w + gapX), y: 82 + row * (h + gapY), w, h };
  }

  requestRender() {
    if (this.rafId != null || document.hidden) return;
    this.rafId = requestAnimationFrame(() => {
      this.rafId = null;
      this.draw();
      if (this.needsContinuousLoop()) {
        this.requestRender();
      }
    });
  }

  setState(state) {
    this.state = state;
    this.requestRender();
  }

  setFloor(floor) {
    this.activeFloor = floor;
    this.hideTooltip();
    this.requestRender();
  }

  resize() {
    const parent = this.canvas.parentElement;
    if (!parent) return;
    const rect = parent.getBoundingClientRect();
    const dpr = window.devicePixelRatio || 1;
    this.canvas.width = Math.max(1, Math.round(rect.width * dpr));
    this.canvas.height = Math.max(1, Math.round(rect.height * dpr));
    this.requestRender();
  }

  toLogical(e) {
    const rect = this.canvas.getBoundingClientRect();
    const scale = Math.min(rect.width / this.logicalW, rect.height / this.logicalH);
    const ox = (rect.width - this.logicalW * scale) / 2;
    const oy = (rect.height - this.logicalH * scale) / 2;
    return {
      x: (e.clientX - rect.left - ox) / scale,
      y: (e.clientY - rect.top - oy) / scale,
      localX: e.clientX - rect.left,
      localY: e.clientY - rect.top,
      rectW: rect.width,
      rectH: rect.height
    };
  }

  getActiveFloorCount() {
    const total = Math.max(1, Math.min(6, this.state?.garageScale?.floorCount || 3));
    return Math.min(total, Math.max(1, this.state?.policy?.activeFloorCount || total));
  }

  getAllFloorsSections() {
    if (!this.state || !this.state.spots) return [];
    const activeFl = this.getActiveFloorCount();
    const cols = activeFl <= 3 ? 1 : 2;
    const rows = Math.ceil(activeFl / cols);
    const padX = 290, padY = 72, totalW = 450, totalH = 528;
    const gapX = 10, gapY = 8;
    const secW = (totalW - (cols - 1) * gapX) / cols;
    const secH = (totalH - (rows - 1) * gapY) / rows;
    const sections = [];
    for (let f = 1; f <= activeFl; f++) {
      const idx = f - 1;
      const r = Math.floor(idx / cols);
      const c = idx % cols;
      const sx = padX + c * (secW + gapX);
      const sy = padY + r * (secH + gapY);
      const spots = this.state.spots.filter(s => s.floor === f);
      const headerH = 19;
      const innerX = sx + 6, innerY = sy + headerH + 3;
      const innerW = secW - 12, innerH = secH - headerH - 7;
      const n = spots.length;
      const sCols = cols === 1
        ? (n <= 15 ? 5 : (n <= 20 ? 10 : (n <= 25 ? 9 : 10)))
        : Math.max(1, Math.min(8, Math.ceil(Math.sqrt(n * (innerW / Math.max(1, innerH))))));
      const sRows = Math.max(1, Math.ceil(n / sCols));
      const sgx = sCols >= 10 ? 4 : 6;
      const sgy = sRows >= 4 ? 4 : 6;
      const sw = Math.max(6, (innerW - (sCols - 1) * sgx) / sCols);
      const sh = Math.max(6, (innerH - (sRows - 1) * sgy) / sRows);
      const items = spots.map((spot, i) => ({
        spot,
        rect: {
          x: innerX + (i % sCols) * (sw + sgx),
          y: innerY + Math.floor(i / sCols) * (sh + sgy),
          w: sw,
          h: sh
        }
      }));
      sections.push({ floor: f, x: sx, y: sy, w: secW, h: secH, spots, items });
    }
    return sections;
  }

  getSpotRectById(spotId) {
    if (!spotId) return null;
    for (const sec of this.getAllFloorsSections()) {
      for (const it of sec.items) {
        if (it.spot.spotId === spotId) return it.rect;
      }
    }
    return null;
  }

  floorSpots() {
    if (!this.state || !this.state.spots) return [];
    if (this.activeFloor === 0) {
      const activeFl = this.getActiveFloorCount();
      return this.state.spots.filter(s => s.floor <= activeFl);
    }
    return this.state.spots.filter(s => s.floor === this.activeFloor);
  }

  hitTestSpot(pt) {
    if (this.activeFloor === 0) {
      for (const sec of this.getAllFloorsSections()) {
        for (const it of sec.items) {
          const r = it.rect;
          if (pt.x >= r.x && pt.x <= r.x + r.w && pt.y >= r.y && pt.y <= r.y + r.h) {
            return it.spot;
          }
        }
      }
      return null;
    }
    const spots = this.floorSpots();
    for (let i = 0; i < spots.length; i++) {
      const r = this.getSpotRect(i, spots.length);
      if (pt.x >= r.x && pt.x <= r.x + r.w && pt.y >= r.y && pt.y <= r.y + r.h) {
        return spots[i];
      }
    }
    return null;
  }

  handleHover(e) {
    const pt = this.toLogical(e);
    const hit = this.hitTestSpot(pt);
    const nextHover = hit ? hit.spotId : null;
    if (nextHover !== this.hoveredSpotId) {
      this.hoveredSpotId = nextHover;
      this.requestRender();
    }
    this.canvas.style.cursor = hit ? "pointer" : "default";
    if (!hit) {
      this.hideTooltip();
      return;
    }
    this.showTooltip(hit, pt);
  }

  showTooltip(s, pt) {
    if (!this.tooltipEl) return;
    const esc = v => String(v ?? "").replace(/[&<>"]/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", "\"": "&quot;" }[c]));
    const devs = [];
    if (s.hasEvCharger) {
      devs.push(s.evFastDc ? "60kW DC Fast Charger" : (s.size === "SMALL" ? "2kW E-Moto Charger" : "22kW EV Charger"));
    }
    if (s.hasFloorLock) devs.push(`Floor Lock (${s.floorLockRaised ? "Raised" : "Lowered"})`);
    if (s.hasPgsCamera) devs.push("PGS Camera");
    const hasRamp = (this.state?.hardwareConfig?.quantities?.RAMP_ZONE_SENSOR || 0) >= s.floor;
    const devText = devs.length
      ? devs.join(" · ")
      : (hasRamp ? "No bay device (floor counter installed)" : "No bay/floor sensor (gate-only)");

    let bodyHtml = `<strong>${esc(s.spotId)} · ${esc(s.zoneLabel)}</strong>`;
    bodyHtml += `<div>Bay size: ${esc(s.sizeLabel)} · ${esc(s.statusLabel)}</div>`;
    bodyHtml += `<div>Devices: ${esc(devText)}</div>`;

    if (s.parkedCount > 0 && s.sessions && s.sessions.length) {
      const ss = s.sessions[0];
      const unflaggedWrong = s.status !== "VIOLATION" && (
        (!ss.electric && (s.hasEvCharger || s.zoneType === "EV_CHARGING")) ||
        (ss.customerType === "TRANSIENT" && (s.zoneType === "RESERVED_BAY" || s.zoneType === "VIP_DEDICATED"))
      );
      bodyHtml += `<div style="margin-top:4px;border-top:1px solid rgba(148,163,184,0.25);padding-top:4px;">`;
      bodyHtml += `Vehicle: <b class="mono">${esc(ss.plate)}</b> (${esc(ss.customerLabel)})</div>`;
      if (ss.electric && s.hasEvCharger && ss.evSwiped) {
        bodyHtml += `<div class="tt-cyan">Charging: ${ss.evPct}% (${ss.evKwh} kWh)</div>`;
        if (s.requestedKw > 0) {
          const throttled = s.allocatedKw < s.requestedKw - 0.1;
          bodyHtml += `<div class="${throttled ? "tt-warn" : "tt-cyan"}">Power: ${s.allocatedKw} / ${s.requestedKw} kW${throttled ? " (load-balanced)" : ""}</div>`;
        }
      } else if (ss.electric && !s.hasEvCharger) {
        bodyHtml += `<div class="tt-warn">No charger at this bay (parking only)</div>`;
      }
      if (unflaggedWrong) {
        bodyHtml += `<div class="tt-warn">Wrong-zone not auto-flagged (no bay camera) - click to flag</div>`;
      }
      if (ss.vehicleLocked) bodyHtml += `<div class="tt-warn">Anti-theft lock enabled</div>`;
    } else if (s.dedicatedPlate) {
      bodyHtml += `<div class="tt-warn">Dedicated for ${esc(s.dedicatedPlate)}</div>`;
    } else if (s.reservedForPlate) {
      bodyHtml += `<div class="tt-warn">Reserved for ${esc(s.reservedForPlate)}</div>`;
    } else {
      bodyHtml += `<div style="color:#93c5fd;margin-top:3px;">Click for details or device setup</div>`;
    }

    this.tooltipEl.innerHTML = bodyHtml;
    const left = Math.min(pt.rectW - 256, Math.max(8, pt.localX + 14));
    const top = Math.min(pt.rectH - 158, Math.max(8, pt.localY - 18));
    this.tooltipEl.style.left = `${left}px`;
    this.tooltipEl.style.top = `${top}px`;
    this.tooltipEl.classList.add("visible");
  }

  hideTooltip() {
    if (this.tooltipEl) this.tooltipEl.classList.remove("visible");
  }

  handleClick(e) {
    const hit = this.hitTestSpot(this.toLogical(e));
    if (hit && this.onSpotClick) this.onSpotClick(hit);
  }

  draw() {
    const ctx = this.ctx;
    const cw = this.canvas.width;
    const ch = this.canvas.height;
    if (!cw || !ch) return;

    ctx.save();
    ctx.setTransform(1, 0, 0, 1, 0, 0);
    ctx.fillStyle = "#0c1322";
    ctx.fillRect(0, 0, cw, ch);

    const scale = Math.min(cw / this.logicalW, ch / this.logicalH);
    const ox = (cw - this.logicalW * scale) / 2;
    const oy = (ch - this.logicalH * scale) / 2;
    ctx.translate(ox, oy);
    ctx.scale(scale, scale);

    this.drawBlueprintGrid(ctx);
    this.drawStructure(ctx);
    this.drawGates(ctx);
    this.drawRampLed(ctx);
    this.drawSpots(ctx);
    this.drawVehicles(ctx);

    ctx.restore();
  }

  drawBlueprintGrid(ctx) {
    ctx.strokeStyle = "rgba(148, 163, 184, 0.06)";
    ctx.lineWidth = 1;
    for (let x = 20; x < 1000; x += 28) {
      ctx.beginPath(); ctx.moveTo(x, 0); ctx.lineTo(x, this.logicalH); ctx.stroke();
    }
    for (let y = 20; y < this.logicalH; y += 28) {
      ctx.beginPath(); ctx.moveTo(0, y); ctx.lineTo(1000, y); ctx.stroke();
    }
  }

  roundRect(ctx, x, y, w, h, r) {
    const safeR = Math.max(0, Math.min(r, w / 2, h / 2));
    ctx.beginPath();
    ctx.roundRect(x, y, w, h, safeR);
  }

  drawStructure(ctx) {
    const entryCount = Math.max(1, Math.min(8, this.state?.garageScale?.entryLanes || 2));
    const exitCount = Math.max(1, Math.min(8, this.state?.garageScale?.exitLanes || 2));
    const enLaneH = entryCount <= 2 ? 62 : Math.max(26, Math.min(46, Math.floor(300 / entryCount)));
    const exLaneH = exitCount <= 2 ? 62 : Math.max(26, Math.min(46, Math.floor(300 / exitCount)));

    ctx.fillStyle = "#172033";
    for (let i = 0; i < entryCount; i++) {
      const ly = this.laneY(i, entryCount);
      ctx.fillRect(0, ly - enLaneH / 2, 260, enLaneH);
    }
    for (let i = 0; i < exitCount; i++) {
      const ly = this.laneY(i, exitCount);
      ctx.fillRect(748, ly - exLaneH / 2, 252, exLaneH);
    }
    ctx.fillRect(212, 70, 52, 535);
    ctx.fillRect(748, 70, 48, 535);

    ctx.save();
    ctx.strokeStyle = "rgba(148, 163, 184, 0.35)";
    ctx.lineWidth = entryCount >= 5 ? 1.4 : 2;
    ctx.setLineDash([10, 8]);
    for (let i = 0; i < entryCount; i++) {
      const ly = this.laneY(i, entryCount);
      ctx.beginPath(); ctx.moveTo(8, ly); ctx.lineTo(212, ly); ctx.stroke();
    }
    for (let i = 0; i < exitCount; i++) {
      const ly = this.laneY(i, exitCount);
      ctx.beginPath(); ctx.moveTo(796, ly); ctx.lineTo(992, ly); ctx.stroke();
    }
    ctx.restore();

    ctx.fillStyle = "#0f172a";
    this.roundRect(ctx, 282, 66, 466, 542, 12);
    ctx.fill();
    ctx.strokeStyle = "#334155";
    ctx.lineWidth = 1.4;
    ctx.stroke();

    ctx.font = "700 10.5px Inter, Segoe UI, sans-serif";
    ctx.fillStyle = "#93c5fd";
    ctx.fillText(`ENTRY GATE (${entryCount} LANES)`, 22, 30);
    ctx.fillText(`EXIT GATE (${exitCount} LANES)`, 762, 30);

    const ecoFloor = this.state?.policy?.ecoFloorNumber || 3;
    const ecoOn = !!this.state?.policy?.floor3EcoMode && this.activeFloor === ecoFloor;
    const baseLabels = {
      1: "FLOOR 1 · TRANSIENT, EV & RESERVED",
      2: "FLOOR 2 · CARS, VIP & EV CHARGING",
      3: "FLOOR 3 · LARGE VEHICLES & RESIDENTS",
      4: "FLOOR 4 · CARS & EV CHARGING",
      5: "FLOOR 5 · CARS & EV CHARGING",
      6: "FLOOR 6 · CARS & EV CHARGING"
    };
    const heading = this.activeFloor === 0
      ? `ALL ${this.getActiveFloorCount()} FLOORS · GARAGE OVERVIEW`
      : (baseLabels[this.activeFloor] || `FLOOR ${this.activeFloor}`) + (ecoOn ? " (ECO STANDBY)" : "");
    ctx.fillStyle = ecoOn ? "#38bdf8" : "#e2e8f0";
    ctx.fillText(heading, 295, 30);

    ctx.fillStyle = "#1e3a8a";
    this.roundRect(ctx, 214, 72, 48, 22, 5);
    ctx.fill();
    ctx.fillStyle = "#bfdbfe";
    ctx.font = "700 7.8px Inter, sans-serif";
    ctx.fillText("RAMP", 218, 86);
  }

  drawGates(ctx) {
    const qtys = this.state?.hardwareConfig?.quantities || {};
    const sim = this.state?.sim || {};
    const lpr = qtys.LPR_CAMERA || 0;
    const rfid = qtys.RFID_UHF_READER || 0;
    const fastB = qtys.HIGH_SPEED_BARRIER || 0;
    const pof = qtys.PAY_ON_FOOT_KIOSK || 0;

    const entryCount = Math.max(1, Math.min(8, this.state?.garageScale?.entryLanes || 2));
    const exitCount = Math.max(1, Math.min(8, this.state?.garageScale?.exitLanes || 2));
    const enLaneH = entryCount <= 2 ? 62 : Math.max(26, Math.min(46, Math.floor(300 / entryCount)));
    const exLaneH = exitCount <= 2 ? 62 : Math.max(26, Math.min(46, Math.floor(300 / exitCount)));
    const resLanes = entryCount >= 4 ? 2 : (entryCount >= 2 ? 1 : 0);

    for (let i = 0; i < entryCount; i++) {
      const ly = this.laneY(i, entryCount);
      const isRes = entryCount > 1 && i >= entryCount - resLanes;
      const flash = Array.isArray(sim.entryScanFlashes) ? !!sim.entryScanFlashes[i] : (i === 0 ? sim.entryGuestScanFlash : sim.entryResScanFlash);
      const openRatio = Array.isArray(sim.entryBarriers) ? (sim.entryBarriers[i] || 0) : (i === 0 ? (sim.entryGuestBarrier || 0) : (sim.entryResBarrier || 0));
      const title = entryCount <= 2
        ? (isRes ? "RESIDENT / VIP LANE" : "GUEST LANE")
        : (isRes ? `IN ${i + 1} · RESIDENT` : `IN ${i + 1} · GUEST`);
      const sub = isRes
        ? `${rfid > 0 ? "RFID Tag" : "Tap Card"}${lpr >= 2 ? " + ALPR" : ""}`
        : `${lpr > 0 ? "ALPR Scan" : "Ticket"} · ${fastB >= 1 ? "Fast" : "Std"}`;
      const accent = isRes ? "#34d399" : "#38bdf8";

      if (entryCount <= 2) {
        this.drawKiosk(ctx, 64, ly - 69, title, sub, flash, accent, false, ly);
      } else if (entryCount <= 5) {
        this.drawKiosk(ctx, 18, ly - enLaneH / 2 - 26, title, sub, flash, accent, true, ly);
      } else {
        this.drawKiosk(ctx, 10, ly - enLaneH / 2 - 19, title, "", flash, accent, true, ly);
      }
      this.drawBarrier(ctx, 186, ly - enLaneH / 2 + 2, enLaneH - 4, openRatio, false);
    }

    const alarm = !!sim.exitLockAlarmFlash;
    for (let i = 0; i < exitCount; i++) {
      const ly = this.laneY(i, exitCount);
      const isLast = i === exitCount - 1;
      const flash = Array.isArray(sim.exitScanFlashes) ? !!sim.exitScanFlashes[i] : sim.exitScanFlash;
      const openRatio = Array.isArray(sim.exitBarriers) ? (sim.exitBarriers[i] || 0) : (i === 0 ? (sim.exit1Barrier || 0) : (sim.exit2Barrier || 0));
      const title = `EXIT GATE ${i + 1}`;
      const sub = isLast && alarm ? "Gate Locked!" : "Pay at Gate";
      const accent = isLast && alarm ? "#ef4444" : (isLast ? "#38bdf8" : "#60a5fa");

      if (exitCount <= 2) {
        this.drawKiosk(ctx, 804, ly - 69, title, isLast ? (alarm ? "Gate Locked!" : "Lock Check") : sub, flash || (isLast && alarm), accent, false, ly);
      } else if (exitCount <= 5) {
        this.drawKiosk(ctx, 804, ly - exLaneH / 2 - 26, title, sub, flash || (isLast && alarm), accent, true, ly);
      } else {
        this.drawKiosk(ctx, 804, ly - exLaneH / 2 - 19, title, "", flash || (isLast && alarm), accent, true, ly);
      }
      this.drawBarrier(ctx, 874, ly - exLaneH / 2 + 2, exLaneH - 4, openRatio, isLast && alarm);
    }
  }

  drawKiosk(ctx, x, y, title, sub, flash, accent, compact = false, laneCenterY = 0) {
    const kh = compact ? (sub ? 22 : 16) : 32;
    const kw = compact ? (sub ? 132 : 96) : 114;
    const drawY = Math.max(38, y);
    ctx.fillStyle = flash ? accent : "#1e293b";
    this.roundRect(ctx, x, drawY, kw, kh, compact ? 5 : 7);
    ctx.fill();
    ctx.strokeStyle = accent;
    ctx.lineWidth = 1.2;
    ctx.stroke();

    ctx.fillStyle = flash ? "#0b1220" : "#f8fafc";
    ctx.font = `700 ${compact ? 7.5 : 8.5}px Inter, sans-serif`;
    ctx.fillText(title, x + 6, drawY + (compact ? (sub ? 9.5 : 11) : 13));
    if (sub) {
      ctx.fillStyle = flash ? "#0b1220" : accent;
      ctx.font = `500 ${compact ? 6.8 : 8}px Inter, sans-serif`;
      ctx.fillText(sub, x + 6, drawY + (compact ? 18.5 : 25));
    }

    if (flash && laneCenterY > 0) {
      ctx.save();
      ctx.strokeStyle = accent;
      ctx.globalAlpha = 0.45;
      ctx.lineWidth = 2;
      ctx.beginPath(); ctx.arc(x + 56, laneCenterY, 14, 0, Math.PI * 2); ctx.stroke();
      ctx.restore();
    }
  }

  drawBarrier(ctx, px, py, len, openRatio, alarm) {
    ctx.fillStyle = alarm ? "#ef4444" : "#f59e0b";
    this.roundRect(ctx, px - 6, py - 6, 12, 12, 4);
    ctx.fill();

    ctx.save();
    ctx.translate(px, py);
    ctx.rotate(-openRatio * (Math.PI / 2.2));
    ctx.strokeStyle = alarm ? "#ef4444" : "#f8fafc";
    ctx.lineWidth = 5;
    ctx.lineCap = "round";
    ctx.beginPath(); ctx.moveTo(0, 0); ctx.lineTo(0, len); ctx.stroke();
    ctx.strokeStyle = "#ef4444";
    ctx.setLineDash([7, 7]);
    ctx.beginPath(); ctx.moveTo(0, 5); ctx.lineTo(0, len); ctx.stroke();
    ctx.restore();
  }

  drawRampLed(ctx) {
    const spots = this.floorSpots();
    const avail = spots.filter(s => s.status === "AVAILABLE" && !s.parkedCount).length;
    const occ = spots.filter(s => s.parkedCount > 0).length;
    const qtys = this.state?.hardwareConfig?.quantities || {};
    const guided = (qtys.RAMP_ZONE_SENSOR || 0) >= this.activeFloor || (qtys.PGS_SPOT_CAMERA || 0) >= spots.length * this.activeFloor;
    const pulse = Array.isArray(this.state?.sim?.floorRampPulses)
      ? !!this.state.sim.floorRampPulses[this.activeFloor]
      : ((this.activeFloor === 2 && this.state?.sim?.rampFloor2Pulse) || (this.activeFloor === 3 && this.state?.sim?.rampFloor3Pulse));

    ctx.fillStyle = pulse ? "#064e3b" : "#020617";
    this.roundRect(ctx, 295, 42, 442, 20, 6);
    ctx.fill();
    ctx.strokeStyle = pulse ? "#10b981" : "#334155";
    ctx.lineWidth = 1;
    ctx.stroke();

    ctx.font = "700 9.5px JetBrains Mono, monospace";
    if (this.activeFloor === 0) {
      ctx.fillStyle = avail === 0 ? "#f87171" : "#34d399";
      const txt = `ALL FLOORS (${this.getActiveFloorCount()} FLOOR): OPEN ${avail}/${spots.length}  ·  PARKED: ${occ}`;
      ctx.fillText(txt, 306, 56);
      return;
    }
    ctx.fillStyle = !guided ? "#fbbf24" : (avail === 0 ? "#f87171" : "#34d399");
    const txt = guided
      ? `FLOOR ${this.activeFloor}: OPEN ${avail}/${spots.length}  ·  PARKED: ${occ}  ·  RESIDENT HOLD: ${this.state?.policy?.residentQuotaHold ?? 4}`
      : `FLOOR ${this.activeFloor}: NO FLOOR COUNTER  ·  SELF-SEARCH`;
    ctx.fillText(txt, 306, 56);
  }

  drawSpots(ctx) {
    if (this.activeFloor === 0) {
      const ecoFloor = this.state?.policy?.ecoFloorNumber || 3;
      const sections = this.getAllFloorsSections();
      sections.forEach(sec => {
        const ecoOn = !!this.state?.policy?.floor3EcoMode && sec.floor === ecoFloor;
        const avail = sec.spots.filter(s => s.status === "AVAILABLE" && !s.parkedCount).length;
        const qtys = this.state?.hardwareConfig?.quantities || {};
        const hasRamp = (qtys.RAMP_ZONE_SENSOR || 0) >= sec.floor
          || (sec.spots.length > 0 && sec.spots.every(s => s.hasPgsCamera));
        const zones = new Set(sec.spots.map(s => s.zoneType));
        const zTags = [];
        if (zones.has("STANDARD")) {
          const hasMoto = sec.spots.some(s => s.zoneType === "STANDARD" && s.size === "SMALL");
          const hasLarge = sec.spots.some(s => s.zoneType === "STANDARD" && s.size === "LARGE");
          if (hasMoto) zTags.push("Moto");
          if (hasLarge) zTags.push("Truck");
          if (!hasMoto && !hasLarge) zTags.push("Transient");
        }
        if (zones.has("MIXED_QUOTA")) zTags.push("Shared");
        if (zones.has("RESIDENT_ONLY")) zTags.push("Resident");
        if (zones.has("EV_CHARGING") || sec.spots.some(s => s.hasEvCharger)) zTags.push("EV Charger");
        if (zones.has("VIP_DEDICATED")) zTags.push("VIP");
        if (zones.has("RESERVED_BAY")) zTags.push("Reserved");
        const zoneLine = zTags.slice(0, 3).join(" · ");

        ctx.fillStyle = ecoOn ? "rgba(12, 74, 110, 0.35)" : "rgba(30, 41, 59, 0.58)";
        this.roundRect(ctx, sec.x, sec.y, sec.w, sec.h, 8);
        ctx.fill();
        ctx.strokeStyle = ecoOn ? "#0284c7" : "#334155";
        ctx.lineWidth = 1;
        ctx.stroke();

        // Floor zone header sign
        ctx.fillStyle = ecoOn ? "#38bdf8" : "#f1f5f9";
        ctx.font = "700 8.2px Inter, sans-serif";
        ctx.fillText(`FLOOR ${sec.floor}${ecoOn ? " (ECO)" : ""}`, sec.x + 8, sec.y + 13);
        if (zoneLine && sec.w > 240) {
          ctx.fillStyle = "#94a3b8";
          ctx.font = "600 7.2px Inter, sans-serif";
          ctx.fillText(zoneLine, sec.x + 56, sec.y + 13);
        }
        ctx.fillStyle = !hasRamp ? "#fbbf24" : (avail === 0 ? "#f87171" : "#6ee7b7");
        ctx.font = "700 7.6px JetBrains Mono, monospace";
        ctx.textAlign = "right";
        ctx.fillText(hasRamp ? `${avail}/${sec.spots.length} open` : "No counter", sec.x + sec.w - 8, sec.y + 13);
        ctx.textAlign = "left";

        sec.items.forEach(({ spot, rect }) => this.drawSingleSpot(ctx, spot, rect));
      });
      return;
    }
    const spots = this.floorSpots();
    const total = spots.length;
    spots.forEach((s, i) => {
      const r = this.getSpotRect(i, total);
      this.drawSingleSpot(ctx, s, r);
    });
  }

  drawSingleSpot(ctx, s, r) {
    {
      const { x, y, w, h } = r;

      const colors = this.spotPalette(s);
      const compact = w < 78 || h < 58;
      const micro = w < 42 || h < 36;
      ctx.fillStyle = colors.fill;
      this.roundRect(ctx, x, y, w, h, micro ? 4 : (compact ? 6 : 8));
      ctx.fill();

      const hovered = this.hoveredSpotId === s.spotId;
      ctx.save();
      if (s.status === "AVAILABLE" && s.zoneType === "MIXED_QUOTA" && !s.hasEvCharger) {
        ctx.setLineDash([4, 2]);
      }
      ctx.strokeStyle = hovered ? "#ffffff" : colors.border;
      ctx.lineWidth = hovered ? 2.2 : (s.status === "VIOLATION" ? 2.2 : 1.3);
      ctx.stroke();
      ctx.restore();

      if (micro) {
        const shortNum = s.spotId.includes("-") ? s.spotId.split("-")[1] : s.spotId;
        this.centerText(ctx, shortNum, x + w / 2, y + h / 2 + 3,
          s.parkedCount > 0 ? "#ffffff" : (s.hasEvCharger ? "#67e8f9" : "#a7f3d0"),
          "700 7.2px Inter, sans-serif");
        if (s.hasPgsCamera) {
          ctx.fillStyle = (s.status === "OCCUPIED" || s.status === "VIOLATION") ? "#ef4444" : "#22c55e";
          ctx.beginPath(); ctx.arc(x + w - 4, y + 4, 2, 0, Math.PI * 2); ctx.fill();
        }
        return;
      }

      if (compact) {
        ctx.fillStyle = "#f8fafc";
        ctx.font = "700 7.5px Inter, sans-serif";
        ctx.fillText(s.spotId, x + 4, y + 11);

        if (s.hasPgsCamera) {
          ctx.fillStyle = (s.status === "OCCUPIED" || s.status === "VIOLATION") ? "#ef4444"
            : (s.status === "RESERVED" ? "#f59e0b" : (s.status === "AVAILABLE" ? "#22c55e" : "#94a3b8"));
          ctx.beginPath(); ctx.arc(x + w - 7, y + 8, 2.3, 0, Math.PI * 2); ctx.fill();
        }

        if (s.hasFloorLock) {
          ctx.fillStyle = s.floorLockRaised ? "#f59e0b" : "#94a3b8";
          ctx.fillRect(x + 4, y + h - 5, Math.min(14, Math.max(8, w - 16)), 2.5);
        }
        if (s.status === "MAINTENANCE") {
          this.centerText(ctx, "BT", x + w / 2, y + h / 2 + 6, "#94a3b8", "700 8px Inter, sans-serif");
        } else if (s.status === "ECO_SHUTDOWN") {
          this.centerText(ctx, "OFF", x + w / 2, y + h / 2 + 6, "#38bdf8", "700 8px Inter, sans-serif");
        } else if (s.parkedCount > 0 && s.sessions && s.sessions.length) {
          const sess = s.sessions[0];
          ctx.fillStyle = sess.electric ? (s.hasEvCharger ? "#0284c7" : "#475569")
            : (s.status === "VIOLATION" ? "#dc2626" : "#e11d48");
          this.roundRect(ctx, x + 3, y + 18, w - 6, h - 24, 4);
          ctx.fill();
          const shortPlate = s.parkedCount > 1 ? `${s.parkedCount}/3 XM` : (sess.plate.length > 9 ? sess.plate.slice(-6) : sess.plate);
          this.centerText(ctx, shortPlate, x + w / 2, y + h / 2 + 9, "#ffffff", "700 7.2px JetBrains Mono, monospace");
        } else {
          const sizeTag = s.size === "SMALL" ? "XM" : (s.size === "LARGE" ? "TRUCK" : "CAR");
          const subTag = s.hasEvCharger
            ? (s.evFastDc ? "60kW" : (s.size === "SMALL" ? "2kW" : "22kW"))
            : ({ VIP_DEDICATED: "VIP", RESERVED_BAY: "BOOK", RESIDENT_ONLY: "CD", MIXED_QUOTA: "SHARED" }[s.zoneType] || sizeTag);
          const tagColor = s.hasEvCharger ? "#7dd3fc"
            : (s.zoneType === "VIP_DEDICATED" ? "#fde047"
            : (s.zoneType === "RESERVED_BAY" ? "#fdba74"
            : (s.zoneType === "RESIDENT_ONLY" ? "#c4b5fd"
            : (s.zoneType === "MIXED_QUOTA" ? "#5eead4" : "#6ee7b7"))));
          this.centerText(ctx, subTag, x + w / 2, y + h / 2 + 7, tagColor, "700 7.3px Inter, sans-serif");
        }
        return;
      }

      ctx.fillStyle = "#f8fafc";
      ctx.font = "700 9px Inter, sans-serif";
      ctx.fillText(s.spotId, x + 6, y + 13);

      if (s.hasPgsCamera) {
        ctx.fillStyle = (s.status === "OCCUPIED" || s.status === "VIOLATION") ? "#ef4444"
          : (s.status === "RESERVED" ? "#f59e0b" : (s.status === "AVAILABLE" ? "#22c55e" : "#94a3b8"));
        ctx.beginPath(); ctx.arc(x + w / 2, y + 8, 2.8, 0, Math.PI * 2); ctx.fill();
      }

      const tag = s.hasEvCharger ? (s.evFastDc ? "60kW" : "EV")
        : ({ VIP_DEDICATED: "VIP", RESERVED_BAY: "BOOK", RESIDENT_ONLY: "RES", MIXED_QUOTA: "SHARED" }[s.zoneType] || (s.size === "SMALL" ? "MOTO" : (s.size === "LARGE" ? "LRG" : "CAR")));
      ctx.fillStyle = s.evFastDc ? "#22d3ee" : colors.border;
      ctx.font = "700 8px Inter, sans-serif";
      const tw = ctx.measureText(tag).width;
      ctx.fillText(tag, x + w - tw - 6, y + 13);

      if (s.status === "MAINTENANCE") {
        this.centerText(ctx, "MAINT", x + w / 2, y + 38, "#94a3b8", "700 9px Inter, sans-serif");
      } else if (s.status === "ECO_SHUTDOWN") {
        this.centerText(ctx, "ECO OFF", x + w / 2, y + 38, "#38bdf8", "700 9px Inter, sans-serif");
      } else if (s.parkedCount > 0 && s.sessions && s.sessions.length) {
        const sess = s.sessions[0];
        const evNoCharger = sess.electric && !s.hasEvCharger;
        const unflaggedWrong = s.status !== "VIOLATION" && (
          (!sess.electric && (s.hasEvCharger || s.zoneType === "EV_CHARGING")) ||
          (sess.customerType === "TRANSIENT" && (s.zoneType === "RESERVED_BAY" || s.zoneType === "VIP_DEDICATED"))
        );
        ctx.fillStyle = sess.electric ? (evNoCharger ? "#475569" : "#0284c7")
          : (s.status === "VIOLATION" ? "#dc2626" : "#e11d48");
        this.roundRect(ctx, x + 5, y + 20, w - 10, 21, 5);
        ctx.fill();
        const label = s.parkedCount > 1 ? `${s.parkedCount}/3 MOTO` : sess.plate;
        this.centerText(ctx, label, x + w / 2, y + 34, "#ffffff", `700 ${label.length >= 11 ? 7.5 : 8.5}px JetBrains Mono, monospace`);

        if (sess.evSwiped && s.hasEvCharger) {
          ctx.fillStyle = "#0f172a";
          ctx.fillRect(x + 8, y + 47, w - 16, 9);
          ctx.fillStyle = sess.evPct >= 100 ? "#f59e0b" : "#22c55e";
          ctx.fillRect(x + 8, y + 47, ((w - 16) * Math.min(100, sess.evPct)) / 100, 9);
          this.centerText(ctx, sess.evPct >= 100 ? "FULL 100%" : `CHG ${sess.evPct}%`, x + w / 2, y + 54.5, "#ffffff", "700 7.5px Inter, sans-serif");
        } else if (evNoCharger) {
          this.centerText(ctx, "NO CHARGER", x + w / 2, y + 55, "#cbd5e1", "700 7.5px Inter, sans-serif");
        } else if (s.sessions.some(ss => ss.vehicleLocked)) {
          this.centerText(ctx, "LOCKED", x + w / 2, y + 55, "#fbbf24", "700 8px Inter, sans-serif");
        } else if (s.sessions.some(ss => ss.paidAt)) {
          this.centerText(ctx, "PAID", x + w / 2, y + 55, "#34d399", "700 8px Inter, sans-serif");
        } else if (s.status === "VIOLATION") {
          this.centerText(ctx, "VIOLATION", x + w / 2, y + 55, "#fca5a5", "700 8px Inter, sans-serif");
        } else if (unflaggedWrong) {
          this.centerText(ctx, "UNFLAGGED", x + w / 2, y + 55, "#fbbf24", "700 7.5px Inter, sans-serif");
        }
      } else if (s.hasFloorLock && s.floorLockRaised) {
        ctx.fillStyle = "#f59e0b";
        const lockW = Math.min(36, Math.max(18, w - 24));
        this.roundRect(ctx, x + (w - lockW) / 2, y + 33, lockW, 6, 3);
        ctx.fill();
        this.centerText(ctx, s.status === "RESERVED" ? "LOCK BOOK" : "LOCK VIP", x + w / 2, y + 52, "#fbbf24", "700 8px Inter, sans-serif");
      } else {
        this.centerText(ctx, "OPEN", x + w / 2, y + 37, "#6ee7b7", "700 9px Inter, sans-serif");
        if (s.hasEvCharger) {
          this.centerText(ctx, s.evFastDc ? "60kW DC" : (s.size === "SMALL" ? "2kW EV" : "22kW AC"), x + w / 2, y + 54, s.evFastDc ? "#22d3ee" : "#67e8f9", "700 8px Inter, sans-serif");
        }
      }
    }
  }

  centerText(ctx, text, cx, y, color, font) {
    ctx.font = font;
    ctx.fillStyle = color;
    const w = ctx.measureText(text).width;
    ctx.fillText(text, cx - w / 2, y);
  }

  spotPalette(s) {
    if (s.status === "VIOLATION") return { fill: "#450a0a", border: "#ef4444" };
    if (s.status === "OCCUPIED") return { fill: "#2a1220", border: "#f87171" };
    if (s.status === "RESERVED") return { fill: "#431407", border: "#fb923c" };
    if (s.status === "MAINTENANCE") return { fill: "#1e293b", border: "#64748b" };
    if (s.status === "ECO_SHUTDOWN") return { fill: "#0c2740", border: "#38bdf8" };
    if (s.hasEvCharger || s.zoneType === "EV_CHARGING") return { fill: "#082f49", border: "#38bdf8" };
    if (s.zoneType === "VIP_DEDICATED") return { fill: "#422006", border: "#facc15" };
    if (s.zoneType === "RESERVED_BAY") return { fill: "#431407", border: "#fb923c" };
    if (s.zoneType === "RESIDENT_ONLY") return { fill: "#2e1065", border: "#a78bfa" };
    if (s.zoneType === "MIXED_QUOTA") return { fill: "#042f2e", border: "#2dd4bf" };
    return { fill: "#052e23", border: "#10b981" };
  }

  drawVehicles(ctx) {
    const entities = this.state?.sim?.entities || [];
    const rampFloors = new Set();
    for (const e of entities) {
      const inGate = e.x < 262 || e.x > 745;
      if (this.activeFloor === 0 && e.targetSpotId) {
        const sr = this.getSpotRectById(e.targetSpotId);
        if (sr) {
          const sx = sr.x + sr.w / 2;
          const sy = sr.y + sr.h / 2;
          const isExiting = !e.entering;
          const routeColor = isExiting ? "#f59e0b" : "#38bdf8";
          ctx.save();
          ctx.strokeStyle = routeColor;
          ctx.lineWidth = 2.0;
          ctx.setLineDash([6, 4]);
          ctx.beginPath();
          if (isExiting) {
            ctx.moveTo(sx, sy);
            ctx.lineTo(758, sy);
            ctx.lineTo(758, e.y);
          } else {
            ctx.moveTo(248, e.y);
            ctx.lineTo(248, sy);
            ctx.lineTo(sx, sy);
          }
          ctx.stroke();
          ctx.setLineDash([]);
          ctx.strokeStyle = isExiting ? "#fbbf24" : "#7dd3fc";
          ctx.lineWidth = 2.4;
          this.roundRect(ctx, sr.x - 1, sr.y - 1, sr.w + 2, sr.h + 2, 6);
          ctx.stroke();
          ctx.restore();
        }
      }
      if (!inGate && this.activeFloor === 0) {
        const sr = e.targetSpotId ? this.getSpotRectById(e.targetSpotId) : null;
        if (!sr) continue;
        // Interpolate vehicle path along target floor on full-garage map
        const t = Math.max(0, Math.min(1, (e.x - 250) / 500));
        const sx = sr.x + sr.w / 2;
        const sy = sr.y + sr.h / 2;
        const drawX = e.entering
          ? (248 + (sx - 248) * t)
          : (sx + (756 - sx) * t);
        const drawY = sy;
        ctx.save();
        ctx.translate(drawX, drawY);
        const body = e.electric ? "#06b6d4" : (e.customerType === "VIP" ? "#f59e0b" : (e.customerType === "RESIDENT" ? "#10b981" : "#3b82f6"));
        ctx.fillStyle = body;
        this.roundRect(ctx, -14, -7, 28, 14, 4);
        ctx.fill();
        ctx.strokeStyle = "#ffffff";
        ctx.lineWidth = 1.2;
        ctx.stroke();
        ctx.restore();
        continue;
      }
      if (!inGate && this.activeFloor !== 0 && e.targetFloor !== this.activeFloor) {
        if (e.phase === "DRIVING_TO_SPOT" && !rampFloors.has(e.targetFloor)) {
          rampFloors.add(e.targetFloor);
          const by = 96 + (rampFloors.size - 1) * 19;
          ctx.fillStyle = "#0284c7";
          this.roundRect(ctx, 202, by, 72, 16, 6);
          ctx.fill();
          this.centerText(ctx, `-> FLOOR ${e.targetFloor}`, 238, by + 11, "#fff", "700 8px Inter, sans-serif");
        }
        continue;
      }

      const w = e.size === "SMALL" ? 28 : (e.size === "LARGE" ? 46 : 38);
      const h = e.size === "SMALL" ? 14 : (e.size === "LARGE" ? 24 : 20);
      const body = e.electric ? "#06b6d4"
        : (e.customerType === "VIP" ? "#f59e0b"
        : (e.customerType === "RESIDENT" ? "#10b981"
        : (e.size === "LARGE" ? "#fb923c" : "#3b82f6")));

      ctx.save();
      ctx.translate(e.x, e.y);
      ctx.rotate(e.angleRad || 0);
      ctx.fillStyle = body;
      this.roundRect(ctx, -w / 2, -h / 2, w, h, 6);
      ctx.fill();
      ctx.strokeStyle = "#f8fafc";
      ctx.lineWidth = 1.2;
      ctx.stroke();
      ctx.fillStyle = "rgba(226,232,240,0.85)";
      this.roundRect(ctx, w / 6, -h / 2 + 3, w / 5, h - 6, 2);
      ctx.fill();
      ctx.restore();

      const label = e.bubble || e.plate;
      ctx.font = "700 8.5px Inter, sans-serif";
      const bw = ctx.measureText(label).width + 12;
      const bx = Math.max(8, Math.min(this.logicalW - bw - 8, e.x - bw / 2));
      const below = (e.y >= 135 && e.y <= 175 && (e.x < 210 || e.x > 790))
        || (e.y >= 325 && e.y <= 365 && (e.x < 210 || e.x > 790));
      const by = below ? e.y + h / 2 + 6 : e.y - h / 2 - 20;

      ctx.fillStyle = e.bubbleAlert ? "#b91c1c" : "rgba(15, 23, 42, 0.94)";
      this.roundRect(ctx, bx, by, bw, 16, 6);
      ctx.fill();
      ctx.strokeStyle = e.bubbleAlert ? "#fca5a5" : body;
      ctx.lineWidth = 1;
      ctx.stroke();
      ctx.fillStyle = "#ffffff";
      ctx.fillText(label, bx + 6, by + 11);
    }
  }
}

window.DigitalTwinCanvas = DigitalTwinCanvas;
