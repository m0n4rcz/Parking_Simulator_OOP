class DigitalTwinCanvas {
  constructor(canvas, tooltipEl, onSpotClick) {
    this.canvas = canvas;
    this.tooltipEl = tooltipEl;
    this.ctx = canvas.getContext("2d");
    this.onSpotClick = onSpotClick;
    this.activeFloor = 1;
    this.state = null;
    this.hoveredSpotId = null;
    this.logicalW = 1000;
    this.logicalH = 520;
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
    const cols = Math.min(14, Math.ceil(Math.sqrt(count * 1.15)));
    const rows = Math.ceil(count / cols);
    const gapX = cols >= 10 ? 4 : 6;
    const gapY = rows >= 8 ? 4 : 6;
    const w = (428 - (cols - 1) * gapX) / cols;
    const h = (392 - (rows - 1) * gapY) / rows;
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

  floorSpots() {
    if (!this.state || !this.state.spots) return [];
    return this.state.spots.filter(s => s.floor === this.activeFloor);
  }

  hitTestSpot(pt) {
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
      devs.push(s.evFastDc ? "Trụ sạc nhanh 60kW" : (s.size === "SMALL" ? "Điểm sạc xe máy 2kW" : "Trụ sạc ô tô 22kW"));
    }
    if (s.hasFloorLock) devs.push(`Khóa gập (${s.floorLockRaised ? "Đang dựng" : "Đã hạ"})`);
    if (s.hasPgsCamera) devs.push("Camera báo trống");
    const hasRamp = (this.state?.hardwareConfig?.quantities?.RAMP_ZONE_SENSOR || 0) >= s.floor;
    const devText = devs.length
      ? devs.join(" · ")
      : (hasRamp ? "Chưa lắp thiết bị tại ô (có cảm biến đếm tầng)" : "Chưa lắp cảm biến tại ô và tầng (chỉ kiểm soát cổng)");

    let bodyHtml = `<strong>${esc(s.spotId)} · ${esc(s.zoneLabel)}</strong>`;
    bodyHtml += `<div>Cỡ ô: ${esc(s.sizeLabel)} · ${esc(s.statusLabel)}</div>`;
    bodyHtml += `<div>Thiết bị: ${esc(devText)}</div>`;

    if (s.parkedCount > 0 && s.sessions && s.sessions.length) {
      const ss = s.sessions[0];
      const unflaggedWrong = s.status !== "VIOLATION" && (
        (!ss.electric && (s.hasEvCharger || s.zoneType === "EV_CHARGING")) ||
        (ss.customerType === "TRANSIENT" && (s.zoneType === "RESERVED_BAY" || s.zoneType === "VIP_DEDICATED"))
      );
      bodyHtml += `<div style="margin-top:4px;border-top:1px solid rgba(148,163,184,0.25);padding-top:4px;">`;
      bodyHtml += `Xe: <b class="mono">${esc(ss.plate)}</b> (${esc(ss.customerLabel)})</div>`;
      if (ss.electric && s.hasEvCharger && ss.evSwiped) {
        bodyHtml += `<div class="tt-cyan">Đang sạc điện: ${ss.evPct}% (${ss.evKwh} kWh)</div>`;
        if (s.requestedKw > 0) {
          const throttled = s.allocatedKw < s.requestedKw - 0.1;
          bodyHtml += `<div class="${throttled ? "tt-warn" : "tt-cyan"}">Công suất cấp: ${s.allocatedKw} / ${s.requestedKw} kW${throttled ? " (đang chia tải)" : ""}</div>`;
        }
      } else if (ss.electric && !s.hasEvCharger) {
        bodyHtml += `<div class="tt-warn">Ô này không có trụ sạc (chỉ đỗ)</div>`;
      }
      if (unflaggedWrong) {
        bodyHtml += `<div class="tt-warn">Đỗ sai chưa được tự báo (chưa lắp camera ô) — bấm để báo thủ công</div>`;
      }
      if (ss.vehicleLocked) bodyHtml += `<div class="tt-warn">Đang bật khóa chống trộm</div>`;
    } else if (s.dedicatedPlate) {
      bodyHtml += `<div class="tt-warn">Dành riêng cho xe ${esc(s.dedicatedPlate)}</div>`;
    } else if (s.reservedForPlate) {
      bodyHtml += `<div class="tt-warn">Đang giữ chỗ cho xe ${esc(s.reservedForPlate)}</div>`;
    } else {
      bodyHtml += `<div style="color:#93c5fd;margin-top:3px;">Bấm để xem chi tiết hoặc lắp thiết bị</div>`;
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
      ctx.beginPath(); ctx.moveTo(x, 0); ctx.lineTo(x, 520); ctx.stroke();
    }
    for (let y = 20; y < 520; y += 28) {
      ctx.beginPath(); ctx.moveTo(0, y); ctx.lineTo(1000, y); ctx.stroke();
    }
  }

  roundRect(ctx, x, y, w, h, r) {
    ctx.beginPath();
    ctx.roundRect(x, y, w, h, r);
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
    ctx.fillRect(212, 70, 52, 415);
    ctx.fillRect(748, 70, 48, 415);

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
    this.roundRect(ctx, 285, 68, 462, 422, 12);
    ctx.fill();
    ctx.strokeStyle = "#334155";
    ctx.lineWidth = 1.4;
    ctx.stroke();

    ctx.font = "700 10.5px Inter, Segoe UI, sans-serif";
    ctx.fillStyle = "#93c5fd";
    ctx.fillText(`CỔNG VÀO (${entryCount} LÀN)`, 22, 30);
    ctx.fillText(`CỔNG RA (${exitCount} LÀN)`, 762, 30);

    const ecoOn = this.state?.policy?.floor3EcoMode && this.activeFloor === 3;
    const floorLabels = {
      1: "TẦNG 1 · VÃNG LAI, SẠC ĐIỆN & ĐẶT TRƯỚC",
      2: "TẦNG 2 · Ô TÔ, VIP & TRẠM SẠC ĐIỆN",
      3: `TẦNG 3 · XE LỚN & CƯ DÂN${ecoOn ? " (ĐANG TIẾT KIỆM ĐIỆN)" : ""}`,
      4: "TẦNG 4 · Ô TÔ & TRẠM SẠC ĐIỆN",
      5: "TẦNG 5 · Ô TÔ & TRẠM SẠC ĐIỆN",
      6: "TẦNG 6 · Ô TÔ & TRẠM SẠC ĐIỆN"
    };
    const heading = floorLabels[this.activeFloor] || `TẦNG ${this.activeFloor}`;
    ctx.fillStyle = ecoOn ? "#38bdf8" : "#e2e8f0";
    ctx.fillText(heading, 295, 30);

    ctx.fillStyle = "#1e3a8a";
    this.roundRect(ctx, 214, 72, 48, 22, 5);
    ctx.fill();
    ctx.fillStyle = "#bfdbfe";
    ctx.font = "700 7.8px Inter, sans-serif";
    ctx.fillText("LỐI DỐC", 218, 86);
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
        ? (isRes ? "LÀN CƯ DÂN / VIP" : "LÀN VÃNG LAI")
        : (isRes ? `VÀO ${i + 1} · CƯ DÂN` : `VÀO ${i + 1} · VÃNG LAI`);
      const sub = isRes
        ? `${rfid > 0 ? "Thẻ tự động" : "Quẹt thẻ"}${lpr >= 2 ? " + biển số" : ""}`
        : `${lpr > 0 ? "Nhận diện biển" : "Lấy vé tay"} · ${fastB >= 1 ? "Nhanh" : "Chuẩn"}`;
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
      const title = `CỔNG RA ${i + 1}`;
      const sub = isLast && alarm ? "Đang khóa cổng!" : (pof > 0 ? "Trả trước" : "Thu tại cổng");
      const accent = isLast && alarm ? "#ef4444" : (isLast ? "#38bdf8" : "#60a5fa");

      if (exitCount <= 2) {
        this.drawKiosk(ctx, 804, ly - 69, title, isLast ? (alarm ? "Đang khóa cổng!" : "Kiểm tra khóa xe") : sub, flash || (isLast && alarm), accent, false, ly);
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
    ctx.fillStyle = !guided ? "#fbbf24" : (avail === 0 ? "#f87171" : "#34d399");
    const txt = guided
      ? `TẦNG ${this.activeFloor}: TRỐNG ${avail}/${spots.length}  ·  ĐANG GỬI: ${occ}  ·  GIỮ CHO CƯ DÂN: ${this.state?.policy?.residentQuotaHold ?? 4} Ô`
      : `TẦNG ${this.activeFloor}: CHƯA LẮP CẢM BIẾN ĐẾM TẦNG  ·  XE TỰ TÌM CHỖ`;
    ctx.fillText(txt, 306, 56);
  }

  drawSpots(ctx) {
    const spots = this.floorSpots();
    const total = spots.length;
    spots.forEach((s, i) => {
      const r = this.getSpotRect(i, total);
      const { x, y, w, h } = r;

      const colors = this.spotPalette(s);
      const compact = w < 64 || h < 54;
      const micro = w < 42 || h < 36;
      ctx.fillStyle = colors.fill;
      this.roundRect(ctx, x, y, w, h, micro ? 4 : (compact ? 6 : 8));
      ctx.fill();

      const hovered = this.hoveredSpotId === s.spotId;
      ctx.strokeStyle = hovered ? "#ffffff" : colors.border;
      ctx.lineWidth = hovered ? 2.2 : (s.status === "VIOLATION" ? 2.0 : 1.2);
      ctx.stroke();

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

        if (s.status === "MAINTENANCE") {
          this.centerText(ctx, "BT", x + w / 2, y + h / 2 + 6, "#94a3b8", "700 8px Inter, sans-serif");
        } else if (s.status === "ECO_SHUTDOWN") {
          this.centerText(ctx, "TẮT", x + w / 2, y + h / 2 + 6, "#38bdf8", "700 8px Inter, sans-serif");
        } else if (s.parkedCount > 0 && s.sessions && s.sessions.length) {
          const sess = s.sessions[0];
          ctx.fillStyle = sess.electric ? (s.hasEvCharger ? "#0284c7" : "#475569")
            : (s.status === "VIOLATION" ? "#dc2626" : "#e11d48");
          this.roundRect(ctx, x + 3, y + 18, w - 6, h - 24, 4);
          ctx.fill();
          const shortPlate = s.parkedCount > 1 ? `${s.parkedCount}/3 XM` : (sess.plate.length > 9 ? sess.plate.slice(-6) : sess.plate);
          this.centerText(ctx, shortPlate, x + w / 2, y + h / 2 + 9, "#ffffff", "700 7.2px JetBrains Mono, monospace");
        } else {
          const subTag = s.hasEvCharger ? (s.evFastDc ? "60kW" : (s.size === "SMALL" ? "2kW" : "22kW"))
            : ({ VIP_DEDICATED: "VIP", RESERVED_BAY: "ĐẶT", RESIDENT_ONLY: "CD" }[s.zoneType] || "TRỐNG");
          this.centerText(ctx, subTag, x + w / 2, y + h / 2 + 7,
            s.hasEvCharger ? "#67e8f9" : (s.zoneType === "VIP_DEDICATED" || s.zoneType === "RESERVED_BAY" ? "#fbbf24" : "#6ee7b7"),
            "700 7.8px Inter, sans-serif");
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

      const tag = s.hasEvCharger ? (s.evFastDc ? "60kW" : "SẠC")
        : ({ VIP_DEDICATED: "VIP", RESERVED_BAY: "ĐẶT", RESIDENT_ONLY: "CD", MIXED_QUOTA: "CHUNG" }[s.zoneType] || (s.size === "SMALL" ? "XM" : (s.size === "LARGE" ? "LỚN" : "ÔT")));
      ctx.fillStyle = s.evFastDc ? "#22d3ee" : colors.border;
      ctx.font = "700 8px Inter, sans-serif";
      const tw = ctx.measureText(tag).width;
      ctx.fillText(tag, x + w - tw - 6, y + 13);

      if (s.status === "MAINTENANCE") {
        this.centerText(ctx, "BẢO TRÌ", x + w / 2, y + 38, "#94a3b8", "700 9px Inter, sans-serif");
      } else if (s.status === "ECO_SHUTDOWN") {
        this.centerText(ctx, "TẮT ĐÈN", x + w / 2, y + 38, "#38bdf8", "700 9px Inter, sans-serif");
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
        const label = s.parkedCount > 1 ? `${s.parkedCount}/3 XE MÁY` : sess.plate;
        this.centerText(ctx, label, x + w / 2, y + 34, "#ffffff", `700 ${label.length >= 11 ? 7.5 : 8.5}px JetBrains Mono, monospace`);

        if (sess.evSwiped && s.hasEvCharger) {
          ctx.fillStyle = "#0f172a";
          ctx.fillRect(x + 8, y + 47, w - 16, 9);
          ctx.fillStyle = sess.evPct >= 100 ? "#f59e0b" : "#22c55e";
          ctx.fillRect(x + 8, y + 47, ((w - 16) * Math.min(100, sess.evPct)) / 100, 9);
          this.centerText(ctx, sess.evPct >= 100 ? "ĐẦY 100%" : `SẠC ${sess.evPct}%`, x + w / 2, y + 54.5, "#ffffff", "700 7.5px Inter, sans-serif");
        } else if (evNoCharger) {
          this.centerText(ctx, "KHÔNG SẠC", x + w / 2, y + 55, "#cbd5e1", "700 7.5px Inter, sans-serif");
        } else if (s.sessions.some(ss => ss.vehicleLocked)) {
          this.centerText(ctx, "ĐÃ KHÓA", x + w / 2, y + 55, "#fbbf24", "700 8px Inter, sans-serif");
        } else if (s.sessions.some(ss => ss.paidAt)) {
          this.centerText(ctx, "ĐÃ TRẢ", x + w / 2, y + 55, "#34d399", "700 8px Inter, sans-serif");
        } else if (s.status === "VIOLATION") {
          this.centerText(ctx, "ĐỖ SAI", x + w / 2, y + 55, "#fca5a5", "700 8px Inter, sans-serif");
        } else if (unflaggedWrong) {
          this.centerText(ctx, "CHƯA BÁO", x + w / 2, y + 55, "#fbbf24", "700 7.5px Inter, sans-serif");
        }
      } else if (s.hasFloorLock && s.floorLockRaised) {
        ctx.fillStyle = "#f59e0b";
        this.roundRect(ctx, x + 22, y + 33, 36, 6, 3);
        ctx.fill();
        this.centerText(ctx, s.status === "RESERVED" ? "KHÓA ĐẶT" : "KHÓA VIP", x + w / 2, y + 52, "#fbbf24", "700 8px Inter, sans-serif");
      } else {
        this.centerText(ctx, "TRỐNG", x + w / 2, y + 37, "#6ee7b7", "700 9px Inter, sans-serif");
        if (s.hasEvCharger) {
          this.centerText(ctx, s.evFastDc ? "Sạc 60kW" : (s.size === "SMALL" ? "Sạc 2kW" : "Sạc 22kW"), x + w / 2, y + 54, s.evFastDc ? "#22d3ee" : "#67e8f9", "700 8px Inter, sans-serif");
        }
      }
    });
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
    if (s.status === "RESERVED") return { fill: "#3b2306", border: "#f59e0b" };
    if (s.status === "MAINTENANCE") return { fill: "#1e293b", border: "#64748b" };
    if (s.status === "ECO_SHUTDOWN") return { fill: "#0c2740", border: "#38bdf8" };
    if (s.hasEvCharger || s.zoneType === "EV_CHARGING") return { fill: "#083344", border: "#06b6d4" };
    if (s.zoneType === "VIP_DEDICATED") return { fill: "#1f2937", border: "#f59e0b" };
    return { fill: "#052e23", border: "#10b981" };
  }

  drawVehicles(ctx) {
    const entities = this.state?.sim?.entities || [];
    const rampFloors = new Set();
    for (const e of entities) {
      const inGate = e.x < 262 || e.x > 745;
      if (!inGate && e.targetFloor !== this.activeFloor) {
        if (e.phase === "DRIVING_TO_SPOT" && !rampFloors.has(e.targetFloor)) {
          rampFloors.add(e.targetFloor);
          const by = 96 + (rampFloors.size - 1) * 19;
          ctx.fillStyle = "#0284c7";
          this.roundRect(ctx, 202, by, 72, 16, 6);
          ctx.fill();
          this.centerText(ctx, `-> TẦNG ${e.targetFloor}`, 238, by + 11, "#fff", "700 8px Inter, sans-serif");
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
