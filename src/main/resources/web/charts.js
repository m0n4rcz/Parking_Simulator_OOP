window.ParkCharts = {
  esc(s) {
    return String(s ?? "").replace(/[&<>"]/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", "\"": "&quot;" }[c]));
  },

  fmtMilShort(v) {
    const abs = Math.abs(v);
    if (abs >= 1e9) return `${(v / 1e9).toFixed(2)} tỷ`;
    return `${(v / 1e6).toFixed(0)} tr`;
  },

  fmtMoneyShort(v) {
    const abs = Math.abs(v);
    if (abs >= 1e6) return `${(v / 1e6).toFixed(1)} tr`;
    if (abs >= 1e3) return `${Math.round(v / 1e3)}k`;
    return `${Math.round(v)} đ`;
  },

  renderCashflow(container, results) {
    if (!container) return;
    if (!results || !results.length) {
      container.innerHTML = `<div style="color:#64748b;font-size:12px;padding:40px 0;text-align:center;">Chưa có dữ liệu tính toán.</div>`;
      return;
    }
    const W = 680, H = 250;
    const padL = 62, padR = 162, padT = 18, padB = 34;
    const cw = W - padL - padR;
    const ch = H - padT - padB;

    let minV = 0, maxV = 0;
    for (const r of results) {
      for (const v of (r.cashflow36m || [])) {
        if (v < minV) minV = v;
        if (v > maxV) maxV = v;
      }
    }
    if (maxV === minV) maxV = minV + 100_000_000;

    const palette = ["#94a3b8", "#d97706", "#059669", "#0891b2", "#1d4ed8"];
    const parts = [`<svg viewBox="0 0 ${W} ${H}" width="100%" height="250" xmlns="http://www.w3.org/2000/svg" style="font-family:Inter,Segoe UI,sans-serif;">`];

    for (let i = 0; i <= 4; i++) {
      const f = i / 4;
      const y = padT + ch * f;
      const val = maxV - (maxV - minV) * f;
      parts.push(`<line x1="${padL}" y1="${y.toFixed(1)}" x2="${padL + cw}" y2="${y.toFixed(1)}" stroke="#e2e8f0" stroke-width="1"/>`);
      parts.push(`<text x="${padL - 8}" y="${(y + 3.5).toFixed(1)}" font-size="10" fill="#64748b" text-anchor="end">${this.esc(this.fmtMilShort(val))}</text>`);
    }

    if (minV < 0 && maxV > 0) {
      const y0 = padT + ch * (maxV / (maxV - minV));
      parts.push(`<line x1="${padL}" y1="${y0.toFixed(1)}" x2="${padL + cw}" y2="${y0.toFixed(1)}" stroke="#dc2626" stroke-width="1.3" stroke-dasharray="5,4"/>`);
      parts.push(`<text x="${(padL + cw - 4).toFixed(1)}" y="${(y0 - 5).toFixed(1)}" font-size="9.5" font-weight="600" fill="#dc2626" text-anchor="end">Mốc hòa vốn (0 ₫)</text>`);
    }

    for (const m of [1, 6, 12, 18, 24, 30, 36]) {
      const x = padL + cw * ((m - 1) / 35);
      parts.push(`<text x="${x.toFixed(1)}" y="${H - 10}" font-size="10" fill="#64748b" text-anchor="middle">T${m}</text>`);
    }

    results.forEach((r, idx) => {
      const color = r.isCustom ? "#1d4ed8" : palette[idx % palette.length];
      const sw = r.isCustom ? 3 : (r.recommended ? 2.2 : 1.5);
      const dash = r.isCustom ? "" : (r.recommended ? "" : `stroke-dasharray="4,3"`);
      const cf = r.cashflow36m || [];
      const pts = cf.map((v, m) => {
        const x = padL + cw * (m / Math.max(1, cf.length - 1));
        const y = padT + ch * ((maxV - v) / (maxV - minV));
        return `${x.toFixed(1)},${y.toFixed(1)}`;
      }).join(" ");
      parts.push(`<polyline fill="none" stroke="${color}" stroke-width="${sw}" ${dash} stroke-linejoin="round" points="${pts}"/>`);

      const ly = padT + 14 + idx * 24;
      const rawName = r.isCustom
        ? "★ Cấu hình đang chọn"
        : r.configName
            .replace("Gói Đề xuất: Hybrid 3 tầng", "Kết hợp (đề xuất)")
            .replace("Gói Đề xuất: ", "Đề xuất: ")
            .replace("Gói 1: Gate-Only (Chỉ cổng LPR)", "Cơ bản")
            .replace("Gói 2: Cảm biến ram dốc + QR", "Cảm biến tầng")
            .replace("Gói 3: Full Camera PGS 60 ô", "Toàn diện");
      const shortName = rawName.length > 22 ? rawName.slice(0, 21) + "…" : rawName;
      parts.push(`<line x1="${padL + cw + 12}" y1="${ly}" x2="${padL + cw + 30}" y2="${ly}" stroke="${color}" stroke-width="${sw}" ${dash}/>`);
      parts.push(`<text x="${padL + cw + 36}" y="${ly + 3.5}" font-size="10" font-weight="${r.isCustom ? 700 : 500}" fill="${r.isCustom ? "#1d4ed8" : "#0f172a"}">${this.esc(shortName)}</text>`);
    });

    parts.push(`</svg>`);
    container.innerHTML = parts.join("");
  },

  renderCustomerRevenue(container, revMap) {
    if (!container) return;
    const rows = [
      { key: "TRANSIENT", label: "Vãng lai", color: "#1d4ed8" },
      { key: "RESIDENT", label: "Cư dân", color: "#059669" },
      { key: "VIP", label: "VIP", color: "#0891b2" },
      { key: "PRE_BOOKING", label: "Đặt trước", color: "#d97706" }
    ];
    const max = Math.max(1, ...rows.map(r => (revMap && revMap[r.key]) || 0));
    const W = 420, H = 250;
    const padL = 18, padR = 18, padT = 32, padB = 34;
    const cw = W - padL - padR;
    const ch = H - padT - padB;
    const slotW = cw / rows.length;

    const parts = [`<svg viewBox="0 0 ${W} ${H}" width="100%" height="250" xmlns="http://www.w3.org/2000/svg" style="font-family:Inter,Segoe UI,sans-serif;">`];
    parts.push(`<line x1="${padL}" y1="${padT + ch}" x2="${W - padR}" y2="${padT + ch}" stroke="#e2e8f0" stroke-width="1"/>`);

    rows.forEach((r, i) => {
      const val = (revMap && revMap[r.key]) || 0;
      const barW = Math.min(58, slotW - 24);
      const barH = Math.max(4, Math.round((val / max) * ch));
      const x = padL + i * slotW + (slotW - barW) / 2;
      const y = padT + ch - barH;
      parts.push(`<rect x="${x.toFixed(1)}" y="${y.toFixed(1)}" width="${barW}" height="${barH}" rx="6" fill="${r.color}"/>`);
      parts.push(`<text x="${(x + barW / 2).toFixed(1)}" y="${Math.max(16, y - 6)}" font-size="10.5" font-weight="700" fill="#0f172a" text-anchor="middle">${this.esc(this.fmtMoneyShort(val))}</text>`);
      parts.push(`<text x="${(x + barW / 2).toFixed(1)}" y="${H - 12}" font-size="11" font-weight="500" fill="#475569" text-anchor="middle">${this.esc(r.label)}</text>`);
    });

    parts.push(`</svg>`);
    container.innerHTML = parts.join("");
  },

  renderBenchmarkBars(container, results) {
    if (!container) return;
    if (!results || !results.length) {
      container.innerHTML = `<div style="color:#64748b;font-size:12px;padding:30px 0;text-align:center;">Chưa có dữ liệu đối chứng.</div>`;
      return;
    }
    const palette = { HYBRID: "#1b4bd8", STRICT: "#64748b", BEST_FIT: "#047857" };
    const W = 420, H = 175;
    const labelW = 132, barMaxW = 205, rowH = 44, startY = 24;
    const parts = [`<svg viewBox="0 0 ${W} ${H}" width="100%" height="${H}" xmlns="http://www.w3.org/2000/svg" style="font-family:Inter,Segoe UI,sans-serif;">`];
    parts.push(`<text x="0" y="13" font-size="11" font-weight="600" fill="#64748b">Tỷ lệ phục vụ (%) trên cùng tập xe</text>`);

    results.forEach((r, i) => {
      const y = startY + i * rowH;
      const pct = Math.max(0, Math.min(100, Number(r.serviceRatePct || 0)));
      const bw = Math.max(4, (pct / 100) * barMaxW);
      const color = palette[r.strategyKey] || "#1b4bd8";
      parts.push(`<text x="0" y="${y + 18}" font-size="11.5" font-weight="600" fill="#0f172a">${this.esc(r.strategyName)}</text>`);
      parts.push(`<rect x="${labelW}" y="${y + 6}" width="${barMaxW}" height="16" rx="6" fill="#eff2f6"/>`);
      parts.push(`<rect x="${labelW}" y="${y + 6}" width="${bw.toFixed(1)}" height="16" rx="6" fill="${color}"/>`);
      parts.push(`<text x="${labelW + barMaxW + 10}" y="${y + 18}" font-size="11.5" font-weight="700" fill="${color}">${pct.toFixed(1)}%</text>`);
    });

    parts.push(`</svg>`);
    container.innerHTML = parts.join("");
  },

  renderEvPowerChart(container, history) {
    if (!container) return;
    if (!history || !history.length) {
      container.innerHTML = `<div style="color:#64748b;font-size:12px;padding:36px 0;text-align:center;">Chưa có dữ liệu phụ tải điện.</div>`;
      return;
    }
    const W = 680, H = 215;
    const padL = 52, padR = 20, padT = 28, padB = 34;
    const cw = W - padL - padR;
    const ch = H - padT - padB;
    const maxVal = Math.max(60, ...history.flatMap(p => [p.limitKw || 0, p.requestedKw || 0, p.allocatedKw || 0])) * 1.15;

    const xAt = i => padL + (history.length <= 1 ? cw / 2 : (cw * i) / (history.length - 1));
    const yAt = v => padT + ch * (1 - Math.max(0, v) / maxVal);

    const parts = [`<svg viewBox="0 0 ${W} ${H}" width="100%" height="${H}" xmlns="http://www.w3.org/2000/svg" style="font-family:Inter,Segoe UI,sans-serif;">`];

    // Gridlines
    for (let i = 0; i <= 4; i++) {
      const val = (maxVal * (4 - i)) / 4;
      const y = padT + (ch * i) / 4;
      parts.push(`<line x1="${padL}" y1="${y.toFixed(1)}" x2="${padL + cw}" y2="${y.toFixed(1)}" stroke="#e2e8f0" stroke-width="1"/>`);
      parts.push(`<text x="${padL - 8}" y="${(y + 3.5).toFixed(1)}" font-size="10" fill="#64748b" text-anchor="end">${Math.round(val)} kW</text>`);
    }

    // Legend top-left
    parts.push(`<g font-size="10.5" fill="#475569">
      <line x1="${padL}" y1="12" x2="${padL + 18}" y2="12" stroke="#1b4bd8" stroke-width="2.5"/>
      <text x="${padL + 23}" y="15.5">Thực cấp (kW)</text>
      <line x1="${padL + 115}" y1="12" x2="${padL + 133}" y2="12" stroke="#d97706" stroke-width="2" stroke-dasharray="5,3"/>
      <text x="${padL + 138}" y="15.5">Nhu cầu sạc (kW)</text>
      <line x1="${padL + 248}" y1="12" x2="${padL + 266}" y2="12" stroke="#b91c1c" stroke-width="1.8" stroke-dasharray="6,4"/>
      <text x="${padL + 271}" y="15.5">Giới hạn trạm điện</text>
    </g>`);

    // Area under allocated kW
    const allocPts = history.map((p, i) => `${xAt(i).toFixed(1)},${yAt(p.allocatedKw).toFixed(1)}`);
    const areaPath = `M ${xAt(0).toFixed(1)},${(padT + ch).toFixed(1)} L ${allocPts.join(" L ")} L ${xAt(history.length - 1).toFixed(1)},${(padT + ch).toFixed(1)} Z`;
    parts.push(`<path d="${areaPath}" fill="rgba(27,75,216,0.10)"/>`);

    // Limit line (red dashed)
    const limPts = history.map((p, i) => `${xAt(i).toFixed(1)},${yAt(p.limitKw).toFixed(1)}`).join(" ");
    parts.push(`<polyline fill="none" stroke="#b91c1c" stroke-width="1.8" stroke-dasharray="6,4" points="${limPts}"/>`);

    // Requested line (amber dashed)
    const reqPts = history.map((p, i) => `${xAt(i).toFixed(1)},${yAt(p.requestedKw).toFixed(1)}`).join(" ");
    parts.push(`<polyline fill="none" stroke="#d97706" stroke-width="2" stroke-dasharray="5,3" points="${reqPts}"/>`);

    // Allocated line (blue solid)
    parts.push(`<polyline fill="none" stroke="#1b4bd8" stroke-width="2.6" stroke-linejoin="round" points="${allocPts.join(" ")}"/>`);

    // Dots & X labels
    const labelStep = Math.max(1, Math.ceil(history.length / 8));
    history.forEach((p, i) => {
      const cx = xAt(i), cy = yAt(p.allocatedKw);
      parts.push(`<circle cx="${cx.toFixed(1)}" cy="${cy.toFixed(1)}" r="3" fill="${p.throttled ? "#b45309" : "#1b4bd8"}"/>`);
      if (i % labelStep === 0 || i === history.length - 1) {
        parts.push(`<text x="${cx.toFixed(1)}" y="${H - 12}" font-size="9.5" fill="#64748b" text-anchor="middle">${this.esc(p.time)}</text>`);
      }
    });

    parts.push(`</svg>`);
    container.innerHTML = parts.join("");
  }
};
