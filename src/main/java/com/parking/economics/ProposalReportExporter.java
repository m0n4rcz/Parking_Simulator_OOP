package com.parking.economics;

import com.parking.model.HardwareConfiguration;
import com.parking.model.HardwareDeviceType;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Bộ xuất Báo cáo Đề xuất Đầu tư B2B (Proposal HTML5 tự chứa có biểu đồ SVG dòng tiền 36 tháng để in PDF)
 * và bảng tính BOM/ROI dạng CSV (UTF-8 có BOM mở chuẩn trên Microsoft Excel).
 */
public final class ProposalReportExporter {
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private ProposalReportExporter() {
    }

    public static void exportProposalHtml(File targetFile,
                                          HardwareConfiguration config,
                                          WhatIfRoiSimulator.SimulationParameters params,
                                          List<WhatIfRoiSimulator.ConfigRoiResult> comparisons,
                                          List<WhatIfRoiSimulator.MarginalDeviceImpact> marginalImpacts) throws IOException {
        WhatIfRoiSimulator.ConfigRoiResult custom = comparisons.stream()
                .filter(WhatIfRoiSimulator.ConfigRoiResult::isCustom)
                .findFirst()
                .orElse(comparisons.isEmpty() ? null : comparisons.get(0));

        StringBuilder html = new StringBuilder(16_384);
        html.append("""
                <!DOCTYPE html>
                <html lang="vi">
                <head>
                <meta charset="UTF-8">
                <title>Báo cáo Dự toán &amp; Hiệu quả Đầu tư Bãi đỗ xe</title>
                <style>
                  @page { size: A4; margin: 14mm; }
                  body { font-family: 'Segoe UI', Arial, sans-serif; color: #0f172a; background: #f8fafc; margin: 0; padding: 20px; line-height: 1.45; }
                  .page { max-width: 980px; margin: 0 auto; background: #fff; border: 1px solid #e2e8f0; border-radius: 12px; padding: 28px 32px; }
                  .header { display: flex; justify-content: space-between; align-items: flex-start; border-bottom: 3px solid #2563eb; padding-bottom: 14px; margin-bottom: 20px; }
                  .brand { font-size: 12px; font-weight: 700; color: #2563eb; letter-spacing: 0.08em; text-transform: uppercase; }
                  h1 { margin: 4px 0 4px 0; font-size: 24px; color: #0f172a; }
                  .meta { font-size: 12px; color: #475569; text-align: right; }
                  .kpis { display: grid; grid-template-columns: repeat(4, 1fr); gap: 12px; margin-bottom: 22px; }
                  .kpi { background: #f1f5f9; border: 1px solid #e2e8f0; border-radius: 10px; padding: 12px 14px; }
                  .kpi .lbl { font-size: 10px; font-weight: 700; color: #64748b; text-transform: uppercase; }
                  .kpi .val { font-size: 20px; font-weight: 800; color: #0f172a; margin-top: 4px; }
                  .kpi .sub { font-size: 11px; color: #475569; margin-top: 2px; }
                  h2 { font-size: 15px; margin: 22px 0 10px 0; color: #1e293b; border-left: 4px solid #2563eb; padding-left: 10px; }
                  table { width: 100%; border-collapse: collapse; font-size: 12px; margin-bottom: 12px; }
                  th { background: #1e293b; color: #fff; padding: 8px 9px; text-align: left; font-weight: 600; }
                  td { border-bottom: 1px solid #e2e8f0; padding: 7px 9px; vertical-align: top; }
                  tr:nth-child(even) td { background: #f8fafc; }
                  tr.highlight-custom td { background: #eff6ff; font-weight: 600; }
                  tr.highlight-rec td { background: #ecfdf5; }
                  .num { text-align: right; font-variant-numeric: tabular-nums; white-space: nowrap; }
                  .badge-ok { background: #dcfce7; color: #166534; padding: 2px 7px; border-radius: 99px; font-size: 10px; font-weight: 700; }
                  .badge-custom { background: #dbeafe; color: #1d4ed8; padding: 2px 7px; border-radius: 99px; font-size: 10px; font-weight: 700; }
                  .chart-box { border: 1px solid #e2e8f0; border-radius: 10px; padding: 14px; background: #fff; margin-bottom: 16px; }
                  .footer { margin-top: 22px; font-size: 11px; color: #64748b; border-top: 1px solid #e2e8f0; padding-top: 10px; display: flex; justify-content: space-between; }
                  @media print { body { background: #fff; padding: 0; } .page { border: none; padding: 0; } }
                </style>
                </head>
                <body><div class="page">
                """);

        // Header
        html.append("<div class='header'><div>")
                .append("<div class='brand'>Báo cáo Dự toán &amp; Hiệu quả Đầu tư Bãi đỗ xe</div>")
                .append("<h1>Đề xuất Đầu tư: ").append(esc(config.getProjectName())).append("</h1>")
                .append("<div style='font-size:13px;color:#334155;'>Cấu hình: <b>").append(esc(friendlyPlanName(config.getConfigName()))).append("</b></div>")
                .append("</div><div class='meta'>")
                .append("Ngày xuất: ").append(LocalDateTime.now().format(DATE_FMT)).append("<br>")
                .append(String.format("Quy mô: %d ô · %d tầng · %d vào / %d ra<br>",
                        params.totalSpots(), params.floorCount(), params.entryLanes(), params.exitLanes()))
                .append(String.format("Mức độ đông xe: %s (Tỷ lệ xe điện %d%%)",
                        esc(params.scenario().getDisplayName()), params.evSharePct()))
                .append("</div></div>");

        // KPIs
        if (custom != null) {
            html.append("<div class='kpis'>");
            html.append(kpiCard("Chi phí đầu tư thiết bị", fmtMillion(custom.capexVnd()), "Chưa gồm xây lắp dân dụng", "#1d4ed8"));
            html.append(kpiCard("Lãi ròng dự kiến/tháng", fmtMillion(custom.monthlyNetProfitVnd()),
                    "Khoảng ước tính: " + fmtMillion(custom.netProfitMinVnd()) + " – " + fmtMillion(custom.netProfitMaxVnd()),
                    custom.monthlyNetProfitVnd() >= 0 ? "#15803d" : "#b91c1c"));
            html.append(kpiCard("Tỷ suất lợi nhuận/năm", String.format("%.1f%%", custom.annualRoiPct()),
                    "Lợi nhuận ròng × 12 / Chi phí đầu tư", "#7c3aed"));
            html.append(kpiCard("Thời gian hoàn vốn",
                    custom.paybackMonths() >= 999 ? "Chưa hoàn vốn" : String.format("%.1f tháng", custom.paybackMonths()),
                    String.format("Chờ cổng TB: %.1fs · Bỏ lượt: %d xe/ngày", custom.avgEntryWaitSeconds(), custom.balkedAtGatePerDay()),
                    "#0f766e"));
            html.append("</div>");
        }

        // 1. Device Table
        html.append("<h2>1. Danh mục Thiết bị &amp; Dự toán Chi phí</h2>");
        html.append("<table><thead><tr><th>Nhóm</th><th>Thiết bị</th><th class='num'>SL</th>")
                .append("<th class='num'>Đơn giá</th><th class='num'>Thành tiền</th>")
                .append("<th class='num'>Bảo trì/tháng</th><th>Tác động vận hành</th></tr></thead><tbody>");
        for (HardwareDeviceType type : HardwareDeviceType.values()) {
            int qty = config.getQuantity(type);
            if (qty <= 0) continue;
            html.append("<tr>")
                    .append("<td>").append(esc(type.getCategory().getDisplayName())).append("</td>")
                    .append("<td><b>").append(esc(friendlyDeviceName(type))).append("</b></td>")
                    .append("<td class='num'>").append(qty).append("</td>")
                    .append("<td class='num'>").append(fmtVnd(config.getUnitCapex(type))).append("</td>")
                    .append("<td class='num'>").append(fmtVnd(config.getLineCapex(type))).append("</td>")
                    .append("<td class='num'>").append(fmtVnd(config.getLineMonthlyMaint(type))).append("</td>")
                    .append("<td>").append(esc(friendlyImpact(type.getImpactSummary()))).append("</td>")
                    .append("</tr>");
        }
        html.append("<tr style='background:#e2e8f0;font-weight:800;'>")
                .append("<td colspan='4'>TỔNG CỘNG DỰ TOÁN THIẾT BỊ</td>")
                .append("<td class='num'>").append(fmtVnd(config.computeTotalCapex())).append("</td>")
                .append("<td class='num'>").append(fmtVnd(config.computeTotalMonthlyMaintenance())).append("</td>")
                .append("<td>Tự động hóa &amp; tối ưu vận hành</td></tr></tbody></table>");

        // 2. Plan Comparison Table
        html.append("<h2>2. So sánh Cấu hình đang chọn với 4 Gói chuẩn</h2>");
        html.append("<table><thead><tr><th>Phương án</th><th class='num'>Chi phí đầu tư</th><th class='num'>Doanh thu/tháng</th>")
                .append("<th class='num'>Chi phí vận hành/tháng</th><th class='num'>Thất thoát</th><th class='num'>Lãi ròng/tháng</th>")
                .append("<th class='num'>Lợi nhuận/năm</th><th class='num'>Hoàn vốn</th><th class='num'>Chờ cổng</th>")
                .append("<th class='num'>Bỏ lượt</th><th>Ghi chú</th></tr></thead><tbody>");
        for (WhatIfRoiSimulator.ConfigRoiResult r : comparisons) {
            String rowCls = r.isCustom() ? "highlight-custom" : (r.recommended() ? "highlight-rec" : "");
            html.append("<tr class='").append(rowCls).append("'>")
                    .append("<td>").append(esc(friendlyPlanName(r.configName()))).append(" ");
            if (r.isCustom()) html.append("<span class='badge-custom'>ĐANG CHỌN</span>");
            if (r.recommended()) html.append(" <span class='badge-ok'>ĐỀ XUẤT</span>");
            html.append("</td>")
                    .append("<td class='num'>").append(fmtMillion(r.capexVnd())).append("</td>")
                    .append("<td class='num'>").append(fmtMillion(r.monthlyGrossRevenueVnd())).append("</td>")
                    .append("<td class='num'>").append(fmtMillion(r.monthlyOpexVnd())).append("</td>")
                    .append("<td class='num'>").append(fmtMillion(r.monthlyLeakageVnd())).append("</td>")
                    .append("<td class='num'>").append(fmtMillion(r.monthlyNetProfitVnd())).append("</td>")
                    .append("<td class='num'>").append(String.format("%.1f%%", r.annualRoiPct())).append("</td>")
                    .append("<td class='num'>").append(r.paybackMonths() >= 999 ? "—" : String.format("%.1f tháng", r.paybackMonths())).append("</td>")
                    .append("<td class='num'>").append(String.format("%.1fs", r.avgEntryWaitSeconds())).append("</td>")
                    .append("<td class='num'>").append(r.balkedAtGatePerDay()).append(" xe</td>")
                    .append("<td>").append(r.evSessionsPerDay()).append(" lượt sạc · ").append(r.violationsCaughtPerDay()).append(" vi phạm</td>")
                    .append("</tr>");
        }
        html.append("</tbody></table>");

        // 3. SVG Cumulative Cashflow 36 Months
        html.append("<h2>3. Biểu đồ Dòng tiền Tích lũy &amp; Điểm Hòa vốn (36 tháng)</h2>");
        html.append("<div class='chart-box'>").append(buildCashflowSvg(comparisons)).append("</div>");

        // 4. Marginal Impacts
        if (marginalImpacts != null && !marginalImpacts.isEmpty()) {
            html.append("<h2>4. Hiệu quả khi lắp thêm thiết bị</h2>");
            html.append("<table><thead><tr><th>Thiết bị thử lắp thêm</th><th class='num'>SL</th><th class='num'>+Chi phí</th>")
                    .append("<th class='num'>Δ Lãi ròng/tháng</th><th class='num'>Δ Bỏ lượt/ngày</th><th class='num'>Δ Chờ cổng</th>")
                    .append("<th class='num'>Hoàn vốn riêng</th><th>Nhận định</th></tr></thead><tbody>");
            for (WhatIfRoiSimulator.MarginalDeviceImpact m : marginalImpacts) {
                html.append("<tr>")
                        .append("<td><b>").append(esc(friendlyDeviceName(m.deviceType()))).append("</b></td>")
                        .append("<td class='num'>+").append(m.deltaQty()).append("</td>")
                        .append("<td class='num'>").append(fmtMillion(m.addedCapexVnd())).append("</td>")
                        .append("<td class='num'>").append(fmtSignedMillion(m.deltaMonthlyNetProfitVnd())).append("</td>")
                        .append("<td class='num'>").append(m.deltaBalkingPerDay()).append(" xe</td>")
                        .append("<td class='num'>").append(String.format("%+.1fs", m.deltaWaitSeconds())).append("</td>")
                        .append("<td class='num'>").append(m.marginalPaybackMonths() >= 999 ? "—" : String.format("%.1f tháng", m.marginalPaybackMonths())).append("</td>")
                        .append("<td>").append(esc(m.verdict())).append("</td>")
                        .append("</tr>");
            }
            html.append("</tbody></table>");
        }

        html.append("<div class='footer'>")
                .append("<span>Báo cáo tạo tự động từ ParkSim - Hệ thống mô phỏng quản lý bãi đỗ xe</span>")
                .append("<span>Mẹo lưu PDF: Nhấn Ctrl+P &rarr; Lưu dưới dạng PDF (A4)</span>")
                .append("</div></div></body></html>");

        try (BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(targetFile), StandardCharsets.UTF_8))) {
            writer.write(html.toString());
        }
    }

    public static void exportBomAndRoiCsv(File targetFile,
                                          HardwareConfiguration config,
                                          List<WhatIfRoiSimulator.ConfigRoiResult> comparisons) throws IOException {
        try (BufferedWriter w = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(targetFile), StandardCharsets.UTF_8))) {
            w.write('\uFEFF'); // BOM UTF-8 cho Microsoft Excel hiển thị chuẩn tiếng Việt
            w.write("PHẦN 1: DANH MỤC THIẾT BỊ — " + csv(config.getProjectName()) + "\n");
            w.write("Nhóm,Thiết bị,Số lượng,Đơn giá đầu tư (VND),Thành tiền (VND),Bảo trì/tháng (VND),Tác động vận hành\n");
            for (HardwareDeviceType type : HardwareDeviceType.values()) {
                w.write(String.join(",",
                        csv(type.getCategory().getDisplayName()),
                        csv(friendlyDeviceName(type)),
                        String.valueOf(config.getQuantity(type)),
                        String.valueOf(config.getUnitCapex(type)),
                        String.valueOf(config.getLineCapex(type)),
                        String.valueOf(config.getLineMonthlyMaint(type)),
                        csv(friendlyImpact(type.getImpactSummary()))
                ));
                w.write('\n');
            }
            w.write("TỔNG CỘNG,,," + "," + config.computeTotalCapex() + "," + config.computeTotalMonthlyMaintenance() + ",\n\n");

            w.write("PHẦN 2: SO SÁNH HIỆU QUẢ ĐẦU TƯ\n");
            w.write("Phương án,Chi phí đầu tư (VND),Doanh thu/tháng (VND),Chi phí vận hành/tháng (VND),Thất thoát/tháng (VND),Lãi ròng/tháng (VND),Tỷ suất lợi nhuận/năm (%),Hoàn vốn (tháng),Chờ cổng TB (s),Bỏ lượt/ngày,Đề xuất\n");
            for (WhatIfRoiSimulator.ConfigRoiResult r : comparisons) {
                w.write(String.join(",",
                        csv(friendlyPlanName(r.configName())),
                        String.valueOf(r.capexVnd()),
                        String.valueOf(r.monthlyGrossRevenueVnd()),
                        String.valueOf(r.monthlyOpexVnd()),
                        String.valueOf(r.monthlyLeakageVnd()),
                        String.valueOf(r.monthlyNetProfitVnd()),
                        String.format("%.1f", r.annualRoiPct()),
                        r.paybackMonths() >= 999 ? "—" : String.format("%.1f", r.paybackMonths()),
                        String.format("%.1f", r.avgEntryWaitSeconds()),
                        String.valueOf(r.balkedAtGatePerDay()),
                        r.recommended() ? "Có" : "Không"
                ));
                w.write('\n');
            }
        }
    }

    private static String buildCashflowSvg(List<WhatIfRoiSimulator.ConfigRoiResult> comparisons) {
        if (comparisons == null || comparisons.isEmpty()) {
            return "<div style='color:#64748b;font-size:12px;'>Chưa có dữ liệu mô phỏng.</div>";
        }
        int w = 860, h = 250;
        int padL = 68, padR = 190, padT = 18, padB = 34;
        int cw = w - padL - padR;
        int ch = h - padT - padB;

        long minV = 0L, maxV = 0L;
        for (WhatIfRoiSimulator.ConfigRoiResult r : comparisons) {
            for (long v : r.cumulativeCashflow36m()) {
                minV = Math.min(minV, v);
                maxV = Math.max(maxV, v);
            }
        }
        if (maxV == minV) maxV = minV + 100_000_000L;

        String[] palette = {"#94a3b8", "#f59e0b", "#10b981", "#7c3aed", "#2563eb"};
        StringBuilder svg = new StringBuilder(4096);
        svg.append(String.format("<svg viewBox='0 0 %d %d' width='100%%' xmlns='http://www.w3.org/2000/svg' style='font-family:Segoe UI,Arial,sans-serif;'>", w, h));

        // Grid + axis labels
        for (int i = 0; i <= 4; i++) {
            double frac = i / 4.0;
            int y = padT + (int) Math.round(ch * frac);
            long val = maxV - Math.round((maxV - minV) * frac);
            svg.append(String.format("<line x1='%d' y1='%d' x2='%d' y2='%d' stroke='#e2e8f0' stroke-width='1'/>", padL, y, padL + cw, y));
            svg.append(String.format("<text x='%d' y='%d' font-size='10' fill='#64748b' text-anchor='end'>%s</text>", padL - 6, y + 3, esc(fmtMillionShort(val))));
        }

        // Break-even y=0 line
        if (minV < 0 && maxV > 0) {
            int yZero = padT + (int) Math.round(ch * ((double) maxV / (maxV - minV)));
            svg.append(String.format("<line x1='%d' y1='%d' x2='%d' y2='%d' stroke='#dc2626' stroke-dasharray='5,4' stroke-width='1.5'/>",
                    padL, yZero, padL + cw, yZero));
            svg.append(String.format("<text x='%d' y='%d' font-size='9' fill='#dc2626'>Hòa vốn (0 đ)</text>", padL + 4, yZero - 4));
        }

        // X-axis months
        for (int m : new int[]{1, 6, 12, 18, 24, 30, 36}) {
            int x = padL + (int) Math.round(cw * ((m - 1) / 35.0));
            svg.append(String.format("<text x='%d' y='%d' font-size='10' fill='#64748b' text-anchor='middle'>T%d</text>", x, h - 10, m));
        }

        // Series lines + legend
        for (int idx = 0; idx < comparisons.size(); idx++) {
            WhatIfRoiSimulator.ConfigRoiResult r = comparisons.get(idx);
            String color = r.isCustom() ? "#2563eb" : palette[idx % palette.length];
            String strokeW = r.isCustom() ? "3.2" : (r.recommended() ? "2.4" : "1.6");
            String dash = r.isCustom() ? "" : (r.recommended() ? "" : "stroke-dasharray='4,3'");
            long[] cf = r.cumulativeCashflow36m();
            StringBuilder pts = new StringBuilder();
            for (int m = 0; m < cf.length; m++) {
                int x = padL + (int) Math.round(cw * (m / (double) Math.max(1, cf.length - 1)));
                int y = padT + (int) Math.round(ch * ((double) (maxV - cf[m]) / (maxV - minV)));
                if (m > 0) pts.append(' ');
                pts.append(x).append(',').append(y);
            }
            svg.append(String.format("<polyline fill='none' stroke='%s' stroke-width='%s' %s points='%s'/>",
                    color, strokeW, dash, pts));

            int ly = padT + 14 + idx * 24;
            svg.append(String.format("<line x1='%d' y1='%d' x2='%d' y2='%d' stroke='%s' stroke-width='%s' %s/>",
                    padL + cw + 14, ly, padL + cw + 34, ly, color, strokeW, dash));
            String legendName = friendlyPlanName(r.configName());
            if (legendName.length() > 22) legendName = legendName.substring(0, 21) + "…";
            svg.append(String.format("<text x='%d' y='%d' font-size='10' fill='#1e293b' font-weight='%s'>%s</text>",
                    padL + cw + 40, ly + 3, r.isCustom() ? "700" : "400", esc(legendName)));
        }

        svg.append("</svg>");
        return svg.toString();
    }

    private static String friendlyDeviceName(HardwareDeviceType type) {
        return switch (type) {
            case LPR_CAMERA -> "Camera nhận diện biển số";
            case RFID_UHF_READER -> "Đầu đọc thẻ tầm xa";
            case HIGH_SPEED_BARRIER -> "Thanh chắn tốc độ cao";
            case PAY_ON_FOOT_KIOSK -> "Máy thanh toán trước";
            case RAMP_ZONE_SENSOR -> "Cảm biến đếm xe theo tầng";
            case PGS_SPOT_CAMERA -> "Camera báo trống từng ô";
            case SMART_FLOOR_LOCK -> "Khóa gập mặt đất";
            case ECO_LIGHTING_CONTROLLER -> "Điều khiển đèn tiết kiệm điện";
            case EV_CHARGER_MOTO -> "Điểm sạc xe máy điện (2kW)";
            case EV_CHARGER_AC -> "Trụ sạc ô tô điện (22kW)";
            case EV_CHARGER_DC_FAST -> "Trụ sạc nhanh ô tô điện (60kW)";
        };
    }

    private static String friendlyPlanName(String name) {
        if (name == null || name.isBlank()) return "Tùy chỉnh";
        return name
                .replace("Gói 1: Gate-Only (Chỉ cổng LPR)", "Tiết kiệm (Chỉ kiểm soát cổng)")
                .replace("Gói 2: Cảm biến ram dốc + QR", "Tiêu chuẩn (Đếm xe theo tầng)")
                .replace("Gói Đề xuất: Hybrid 3 tầng", "Tối ưu theo khu vực (Đề xuất)")
                .replace("Gói 3: Full Camera PGS 60 ô", "Giám sát 100% từng ô")
                .replace("Tự thiết kế (Custom)", "Tùy chỉnh")
                .replace("Tự thiết kế (BOM hiện tại)", "Tùy chỉnh");
    }

    private static String friendlyImpact(String text) {
        if (text == null) return "";
        return text
                .replace("Anti-Passback 2FA", "chống quay vòng thẻ")
                .replace("ECO_STANDBY", "tiết kiệm điện ban đêm")
                .replace("Find My Car & ", "")
                .replace("Idle Fee", "phí đỗ quá giờ sạc")
                .replace("Quota cư dân", "giữ chỗ cư dân")
                .replace("trụ AC", "trụ thường")
                .replace("VIP/đặt trước", "VIP và đặt trước");
    }

    private static String kpiCard(String label, String value, String sub, String color) {
        return String.format("<div class='kpi'><div class='lbl'>%s</div><div class='val' style='color:%s;'>%s</div><div class='sub'>%s</div></div>",
                esc(label), color, esc(value), esc(sub));
    }

    private static String fmtVnd(long vnd) {
        return String.format("%,d ₫", vnd);
    }

    private static String fmtMillion(long vnd) {
        return String.format("%.1f tr", vnd / 1_000_000.0);
    }

    private static String fmtSignedMillion(long vnd) {
        return String.format("%+.1f tr", vnd / 1_000_000.0);
    }

    private static String fmtMillionShort(long vnd) {
        return Math.abs(vnd) >= 1_000_000_000L
                ? String.format("%.2f tỷ", vnd / 1_000_000_000.0)
                : String.format("%.0f tr", vnd / 1_000_000.0);
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static String csv(String s) {
        return csvEscape(s);
    }

    /**
     * Chuẩn hóa chuỗi CSV và chống lỗ hổng CSV Formula Injection (=, +, -, @, tab, CR) khi mở bằng Excel.
     */
    public static String csvEscape(String raw) {
        if (raw == null) return "\"\"";
        String safe = raw;
        if (!safe.isEmpty()) {
            char first = safe.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                safe = "'" + safe;
            }
        }
        return "\"" + safe.replace("\"", "\"\"") + "\"";
    }
}
