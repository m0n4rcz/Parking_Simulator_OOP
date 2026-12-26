package com.parking.ui;

import com.parking.economics.FinancialAnalyzer;
import com.parking.economics.ProposalReportExporter;
import com.parking.economics.WhatIfRoiSimulator;
import com.parking.model.CustomerType;
import com.parking.model.HardwareConfiguration;
import com.parking.model.Subscription;
import com.parking.service.ParkingService;
import com.parking.service.SimClock;
import com.parking.service.Stats;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.SpinnerNumberModel;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;
import java.io.File;
import java.io.IOException;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.util.List;
import java.util.Map;

/**
 * Tab Phân tích Tài chính P&L, Biểu đồ Java2D trực quan và Bộ so sánh Hoàn vốn What-If ROI 4 gói phần cứng.
 */
public class AnalyticsAndRoiPanel extends UiTheme.RoundedPanel {
    private final ParkingService parkingService;
    private final SimClock simClock;
    private final FinancialAnalyzer financialAnalyzer = new FinancialAnalyzer();
    private final WhatIfRoiSimulator roiSimulator = new WhatIfRoiSimulator();

    // P&L Labels
    private final JLabel grossRevVal = new JLabel("0 ₫");
    private final JLabel totalOpexVal = new JLabel("0 ₫");
    private final JLabel netProfitVal = new JLabel("0 ₫");
    private final JLabel revPasVal = new JLabel("0 ₫/ô/ngày");
    private final JLabel lostRevVal = new JLabel("0 ₫");
    private final JLabel opexDetailLbl = new JLabel(" ");

    // Charts
    private final OccupancyChartPanel occupancyChart;
    private final RevenueBarChartPanel revenueChart;

    // What-If ROI Controls & Table
    private final JComboBox<WhatIfRoiSimulator.TrafficScenario> scenarioCombo;
    private final JSpinner quotaSpinner;
    private final JCheckBox ecoCheck;
    private final JCheckBox multiSlotCheck;
    private final DefaultTableModel roiTableModel;
    private List<WhatIfRoiSimulator.ConfigRoiResult> latestComparisons = List.of();
    private WhatIfRoiSimulator.SimulationParameters latestParams;

    public AnalyticsAndRoiPanel(ParkingService parkingService) {
        this(parkingService, null);
    }

    public AnalyticsAndRoiPanel(ParkingService parkingService, SimClock simClock) {
        super(12, UiTheme.BG_SURFACE, UiTheme.BORDER_DEFAULT);
        this.parkingService = parkingService;
        this.simClock = simClock;
        setLayout(new BorderLayout(0, 10));
        setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));

        // 1. TOP: P&L Financial Strip
        JPanel topWrap = new JPanel(new BorderLayout(0, 6));
        topWrap.setOpaque(false);

        JLabel title = new JLabel("Báo cáo Tài chính Thực (P&L) · Chi phí OPEX & Chi phí cơ hội");
        title.setFont(UiTheme.FONT_SECTION);
        title.setForeground(UiTheme.TEXT_PRIMARY);
        topWrap.add(title, BorderLayout.NORTH);

        JPanel pnlStrip = new JPanel(new GridLayout(1, 5, 8, 0));
        pnlStrip.setOpaque(false);
        pnlStrip.add(buildMiniStatCard("DOANH THU GỘP", grossRevVal, UiTheme.PRIMARY));
        pnlStrip.add(buildMiniStatCard("CHI PHÍ OPEX", totalOpexVal, UiTheme.WARNING));
        pnlStrip.add(buildMiniStatCard("LỢI NHUẬN RÒNG", netProfitVal, UiTheme.SUCCESS));
        pnlStrip.add(buildMiniStatCard("CHỈ SỐ RevPAS", revPasVal, new Color(0x7C, 0x3A, 0xED)));
        pnlStrip.add(buildMiniStatCard("TIỀN MẤT (TỪ CHỐI)", lostRevVal, UiTheme.DANGER));
        topWrap.add(pnlStrip, BorderLayout.CENTER);

        opexDetailLbl.setFont(UiTheme.FONT_CAPTION);
        opexDetailLbl.setForeground(UiTheme.TEXT_SECONDARY);
        topWrap.add(opexDetailLbl, BorderLayout.SOUTH);
        add(topWrap, BorderLayout.NORTH);

        // 2. CENTER: 2 Biểu đồ Java2D song song
        JPanel chartsRow = new JPanel(new GridLayout(1, 2, 10, 0));
        chartsRow.setOpaque(false);
        occupancyChart = new OccupancyChartPanel();
        revenueChart = new RevenueBarChartPanel();
        chartsRow.add(occupancyChart);
        chartsRow.add(revenueChart);
        chartsRow.setPreferredSize(new Dimension(700, 175));
        add(chartsRow, BorderLayout.CENTER);

        // 3. BOTTOM: Bộ so sánh What-If & Hoàn vốn ROI 4 gói phần cứng (chia 2 hàng gọn gàng để không bao giờ tràn!)
        UiTheme.RoundedPanel roiCard = new UiTheme.RoundedPanel(10, UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT);
        roiCard.setLayout(new BorderLayout(0, 6));
        roiCard.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));

        JPanel roiControlsWrap = new JPanel(new GridLayout(2, 1, 0, 4));
        roiControlsWrap.setOpaque(false);

        JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row1.setOpaque(false);
        JLabel roiTitle = new JLabel("So sánh ROI 4 Gói Phần cứng (24h What-If):");
        roiTitle.setFont(UiTheme.FONT_BODY_BOLD);
        row1.add(roiTitle);

        scenarioCombo = new JComboBox<>(WhatIfRoiSimulator.TrafficScenario.values());
        UiTheme.styleComboBox(scenarioCombo);
        row1.add(scenarioCombo);

        UiTheme.ActionButton runRoiBtn = new UiTheme.ActionButton(
                "Tính ROI & Hoàn vốn", UiTheme.PRIMARY, UiTheme.PRIMARY_HOVER, Color.WHITE, UiTheme.PRIMARY);
        runRoiBtn.setMargin(new java.awt.Insets(4, 10, 4, 10));
        runRoiBtn.addActionListener(e -> runRoiBenchmark());
        row1.add(runRoiBtn);

        UiTheme.ActionButton csvBomBtn = new UiTheme.ActionButton(
                "Xuất BOM CSV", UiTheme.BG_SURFACE, UiTheme.BORDER_LIGHT, UiTheme.TEXT_PRIMARY, UiTheme.BORDER_DEFAULT);
        csvBomBtn.setMargin(new java.awt.Insets(4, 8, 4, 8));
        csvBomBtn.addActionListener(e -> exportBomCsvInteractive());
        row1.add(csvBomBtn);

        UiTheme.ActionButton htmlPropBtn = new UiTheme.ActionButton(
                "Xuất Proposal", UiTheme.SUCCESS, UiTheme.SUCCESS_HOVER, Color.WHITE, UiTheme.SUCCESS);
        htmlPropBtn.setMargin(new java.awt.Insets(4, 8, 4, 8));
        htmlPropBtn.addActionListener(e -> exportProposalInteractive());
        row1.add(htmlPropBtn);

        JPanel row2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        row2.setOpaque(false);
        row2.add(new JLabel("Quota Cư dân (%):"));
        quotaSpinner = new JSpinner(new SpinnerNumberModel(30, 10, 60, 5));
        row2.add(quotaSpinner);

        ecoCheck = new JCheckBox("Đóng tầng 3 ECO đêm", true);
        ecoCheck.setOpaque(false);
        row2.add(ecoCheck);

        multiSlotCheck = new JCheckBox("Multi-slot 3 Xe máy / 1 Ô tô", true);
        multiSlotCheck.setOpaque(false);
        row2.add(multiSlotCheck);

        roiControlsWrap.add(row1);
        roiControlsWrap.add(row2);
        roiCard.add(roiControlsWrap, BorderLayout.NORTH);

        String[] cols = {"Phương án", "CAPEX", "DT/Th", "OPEX/Th", "Thất thoát", "Lãi ròng/Th", "ROI/Năm", "Hoàn vốn", "Chờ/Bỏ hàng", "Đánh giá"};
        roiTableModel = new DefaultTableModel(cols, 0) {
            @Override
            public boolean isCellEditable(int row, int col) {
                return false;
            }
        };
        JTable roiTable = new JTable(roiTableModel);
        roiTable.setFont(UiTheme.FONT_CAPTION);
        roiTable.setRowHeight(23);
        roiTable.getTableHeader().setFont(UiTheme.FONT_CAPTION);
        JScrollPane sp = new JScrollPane(roiTable);
        sp.setPreferredSize(new Dimension(620, 122));
        roiCard.add(sp, BorderLayout.CENTER);

        add(roiCard, BorderLayout.SOUTH);

        refreshAnalytics();
        runRoiBenchmark();
    }

    private JPanel buildMiniStatCard(String label, JLabel valueLabel, Color accent) {
        UiTheme.RoundedPanel card = new UiTheme.RoundedPanel(8, UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT);
        card.setLayout(new BorderLayout(0, 2));
        card.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        JLabel t = new JLabel(label);
        t.setFont(new Font(UiTheme.UI_FONT_NAME, Font.BOLD, 10));
        t.setForeground(UiTheme.TEXT_SECONDARY);
        valueLabel.setFont(new Font(UiTheme.NUMERIC_FONT_NAME, Font.BOLD, 16));
        valueLabel.setForeground(accent);
        card.add(t, BorderLayout.NORTH);
        card.add(valueLabel, BorderLayout.CENTER);
        return card;
    }

    private java.time.LocalDateTime currentTime() {
        return simClock != null ? simClock.getCurrentTime() : java.time.LocalDateTime.now();
    }

    public void refreshAnalytics() {
        HardwareConfiguration hwCfg = parkingService.getHardwareConfig();
        FinancialAnalyzer.PnLSnapshot pnl = financialAnalyzer.computeSnapshot(
                parkingService.getStats(),
                parkingService.getAllSubscriptions(),
                hwCfg,
                parkingService.getSimulatedHoursElapsed(),
                parkingService.getActiveFloorsCount(),
                parkingService.isFloor3EcoMode(),
                currentTime()
        );
        grossRevVal.setText(UiTheme.formatVnd(pnl.totalGrossRevenue()));
        totalOpexVal.setText(UiTheme.formatVnd(pnl.totalOpex()));
        netProfitVal.setText(UiTheme.formatVnd(pnl.netProfit()));
        netProfitVal.setForeground(pnl.netProfit() >= 0 ? UiTheme.SUCCESS : UiTheme.DANGER);
        revPasVal.setText(UiTheme.formatVnd(pnl.revPasDailyVnd()) + "/ô");
        lostRevVal.setText(UiTheme.formatVnd(pnl.lostRevenueFromRejections()));

        opexDetailLbl.setText(String.format(
                "<html>OPEX (%s · %.1fh ảo): Nhân sự <b>%s</b> | Điện hầm <b>%s</b> (ECO tiết kiệm %s) | Giá vốn EV <b>%s</b> | Bảo trì %s | Thất thoát ước tính %s</html>",
                hwCfg.getConfigName(),
                parkingService.getSimulatedHoursElapsed(),
                UiTheme.formatVnd(pnl.staffingCost()),
                UiTheme.formatVnd(pnl.floorElectricityCost()),
                UiTheme.formatVnd(pnl.ecoElectricitySavedVnd()),
                UiTheme.formatVnd(pnl.evElectricityCogs()),
                UiTheme.formatVnd(pnl.hardwareOpexCost()),
                UiTheme.formatVnd(pnl.estimatedLeakageVnd())
        ));
        opexDetailLbl.setPreferredSize(new Dimension(620, 32));
        occupancyChart.repaint();
        revenueChart.repaint();
    }

    public void runRoiBenchmark() {
        WhatIfRoiSimulator.TrafficScenario sc = (WhatIfRoiSimulator.TrafficScenario) scenarioCombo.getSelectedItem();
        int quota = (Integer) quotaSpinner.getValue();
        java.time.LocalDateTime now = currentTime();
        long subMonthly = parkingService.getAllSubscriptions().stream()
                .filter(s -> s.isValidAt(now)).mapToLong(Subscription::getMonthlyFee).sum();
        if (subMonthly == 0) subMonthly = 25_000_000L;

        latestParams = new WhatIfRoiSimulator.SimulationParameters(
                sc != null ? sc : WhatIfRoiSimulator.TrafficScenario.OFFICE_WEEKDAY,
                Math.max(20, parkingService.getAllSpots().size()),
                3, 2, 2, quota, 28,
                ecoCheck.isSelected(), multiSlotCheck.isSelected(), subMonthly,
                20_000L, 5_000L, 4_500L, 2_850L, 35_000L, 18_000L, 12
        );

        HardwareConfiguration currentCfg = parkingService.getHardwareConfig();
        latestComparisons = roiSimulator.compareCustomAgainstPresets(currentCfg, latestParams);

        roiTableModel.setRowCount(0);
        for (WhatIfRoiSimulator.ConfigRoiResult r : latestComparisons) {
            String name = r.isCustom() ? "★ " + r.configName() : r.configName();
            String badge = r.recommended() ? "★ TỐI ƯU NHẤT"
                    : (r.isCustom() ? "BOM hiện tại" : (r.violationsCaughtPerDay() + " vp/ng"));
            roiTableModel.addRow(new Object[]{
                    name,
                    formatMillion(r.capexVnd()),
                    formatMillion(r.monthlyGrossRevenueVnd()),
                    formatMillion(r.monthlyOpexVnd()),
                    formatMillion(r.monthlyLeakageVnd()),
                    formatMillion(r.monthlyNetProfitVnd()),
                    String.format("%.1f%%", r.annualRoiPct()),
                    r.paybackMonths() >= 999 ? "N/A" : String.format("%.1f th", r.paybackMonths()),
                    String.format("%.1fs / %d", r.avgEntryWaitSeconds(), r.balkedAtGatePerDay()),
                    badge
            });
        }
    }

    private void exportBomCsvInteractive() {
        if (latestComparisons.isEmpty()) runRoiBenchmark();
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Xuất Bảng BOM & ROI (CSV Excel)");
        chooser.setSelectedFile(new File("Smart_Parking_BOM_ROI.csv"));
        chooser.setFileFilter(new FileNameExtensionFilter("CSV File (*.csv)", "csv"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File file = chooser.getSelectedFile();
        if (!file.getName().toLowerCase().endsWith(".csv")) {
            file = new File(file.getParentFile(), file.getName() + ".csv");
        }
        try {
            ProposalReportExporter.exportBomAndRoiCsv(file, parkingService.getHardwareConfig(), latestComparisons);
            JOptionPane.showMessageDialog(this, "Đã xuất BOM & ROI CSV:\n" + file.getAbsolutePath(),
                    "Thành công", JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Lỗi ghi file: " + ex.getMessage(), "Lỗi", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void exportProposalInteractive() {
        if (latestComparisons.isEmpty() || latestParams == null) runRoiBenchmark();
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Xuất Báo cáo Đề xuất Đầu tư (HTML in PDF)");
        chooser.setSelectedFile(new File("Smart_Parking_Proposal.html"));
        chooser.setFileFilter(new FileNameExtensionFilter("HTML Report (*.html)", "html"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File file = chooser.getSelectedFile();
        if (!file.getName().toLowerCase().endsWith(".html")) {
            file = new File(file.getParentFile(), file.getName() + ".html");
        }
        try {
            ProposalReportExporter.exportProposalHtml(file, parkingService.getHardwareConfig(), latestParams, latestComparisons, List.of());
            JOptionPane.showMessageDialog(this, "Đã xuất Proposal HTML:\n" + file.getAbsolutePath(),
                    "Thành công", JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Lỗi ghi file: " + ex.getMessage(), "Lỗi", JOptionPane.ERROR_MESSAGE);
        }
    }

    private static String formatMillion(long vnd) {
        return String.format("%.1f tr", vnd / 1_000_000.0);
    }

    // --------------------------------------------------- Java2D Chart 1: Occupancy Trend Line

    private class OccupancyChartPanel extends UiTheme.RoundedPanel {
        OccupancyChartPanel() {
            super(10, UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();

            g2.setFont(UiTheme.FONT_BODY_BOLD);
            g2.setColor(UiTheme.TEXT_PRIMARY);
            g2.drawString("Xu hướng Tỷ lệ lấp đầy (% theo SimClock)", 12, 20);

            int padL = 36, padR = 14, padT = 30, padB = 24;
            int chartW = Math.max(40, w - padL - padR);
            int chartH = Math.max(40, h - padT - padB);

            // Grid ngang 0%, 50%, 100%
            g2.setFont(new Font(UiTheme.UI_FONT_NAME, Font.PLAIN, 9));
            for (int pct : new int[]{0, 50, 100}) {
                int y = padT + chartH - (int) (chartH * (pct / 100.0));
                g2.setColor(UiTheme.BORDER_LIGHT);
                g2.drawLine(padL, y, padL + chartW, y);
                g2.setColor(UiTheme.TEXT_MUTED);
                g2.drawString(pct + "%", 6, y + 3);
            }

            List<Stats.OccupancyPoint> pts = parkingService.getStats().getOccupancyTrend();
            if (pts.size() < 2) {
                g2.setColor(UiTheme.TEXT_MUTED);
                g2.setFont(UiTheme.FONT_CAPTION);
                g2.drawString("Bật mô phỏng để ghi nhận đường cong lấp đầy theo giờ...", padL + 12, padT + chartH / 2);
                g2.dispose();
                return;
            }

            g2.setColor(UiTheme.PRIMARY);
            g2.setStroke(new BasicStroke(2.2f));
            for (int i = 1; i < pts.size(); i++) {
                int x1 = padL + (int) ((i - 1) * (double) chartW / (pts.size() - 1));
                int y1 = padT + chartH - (int) (chartH * Math.min(100.0, pts.get(i - 1).occupancyPct()) / 100.0);
                int x2 = padL + (int) (i * (double) chartW / (pts.size() - 1));
                int y2 = padT + chartH - (int) (chartH * Math.min(100.0, pts.get(i).occupancyPct()) / 100.0);
                g2.drawLine(x1, y1, x2, y2);
            }
            g2.setColor(UiTheme.TEXT_SECONDARY);
            g2.setFont(new Font(UiTheme.UI_FONT_NAME, Font.PLAIN, 9));
            g2.drawString(pts.get(0).label(), padL, h - 8);
            g2.drawString(pts.get(pts.size() - 1).label(), padL + chartW - 28, h - 8);
            g2.dispose();
        }
    }

    // --------------------------------------------------- Java2D Chart 2: Revenue by Customer Type

    private class RevenueBarChartPanel extends UiTheme.RoundedPanel {
        RevenueBarChartPanel() {
            super(10, UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();

            g2.setFont(UiTheme.FONT_BODY_BOLD);
            g2.setColor(UiTheme.TEXT_PRIMARY);
            g2.drawString("Doanh thu theo 4 Nhóm khách (Lượt + Vé tháng quy đổi)", 12, 20);

            Map<CustomerType, Long> map = parkingService.getStats().getRevenueByCustomerType();
            java.time.LocalDateTime now = currentTime();
            double monthFrac = Math.max(1.0, parkingService.getSimulatedHoursElapsed()) / (24.0 * 30.0);
            long resSub = parkingService.getAllSubscriptions().stream()
                    .filter(s -> s.isValidAt(now) && s.getCustomerType() == CustomerType.RESIDENT)
                    .mapToLong(Subscription::getMonthlyFee).sum();
            long vipSub = parkingService.getAllSubscriptions().stream()
                    .filter(s -> s.isValidAt(now) && s.getCustomerType() == CustomerType.VIP)
                    .mapToLong(Subscription::getMonthlyFee).sum();
            long resEvBill = parkingService.getAllSubscriptions().stream()
                    .filter(s -> s.getCustomerType() == CustomerType.RESIDENT)
                    .mapToLong(Subscription::getMonthlyEvBillVnd).sum();
            long vipEvBill = parkingService.getAllSubscriptions().stream()
                    .filter(s -> s.getCustomerType() == CustomerType.VIP)
                    .mapToLong(Subscription::getMonthlyEvBillVnd).sum();
            map.merge(CustomerType.RESIDENT, Math.round(resSub * monthFrac) + resEvBill, Long::sum);
            map.merge(CustomerType.VIP, Math.round(vipSub * monthFrac) + vipEvBill, Long::sum);
            CustomerType[] types = CustomerType.values();
            Color[] colors = {UiTheme.PRIMARY, UiTheme.SUCCESS, new Color(0x7C, 0x3A, 0xED), UiTheme.WARNING};
            long max = 1L;
            for (CustomerType ct : types) {
                max = Math.max(max, map.getOrDefault(ct, 0L));
            }

            int padL = 18, padR = 18, padT = 36, padB = 34;
            int chartW = Math.max(60, w - padL - padR);
            int chartH = Math.max(40, h - padT - padB);
            int slotW = chartW / types.length;

            for (int i = 0; i < types.length; i++) {
                long val = map.getOrDefault(types[i], 0L);
                int barW = Math.min(54, slotW - 18);
                int barH = (int) Math.round((val * (double) chartH) / max);
                int x = padL + i * slotW + (slotW - barW) / 2;
                int y = padT + chartH - barH;

                g2.setColor(colors[i]);
                g2.fillRoundRect(x, y, barW, Math.max(4, barH), 6, 6);

                g2.setColor(UiTheme.TEXT_PRIMARY);
                g2.setFont(new Font(UiTheme.NUMERIC_FONT_NAME, Font.BOLD, 10));
                String vStr = val >= 1_000_000 ? String.format("%.1ftr", val / 1e6) : String.format("%dk", val / 1000);
                g2.drawString(vStr, x + 4, Math.max(padT - 2, y - 4));

                g2.setColor(UiTheme.TEXT_SECONDARY);
                g2.setFont(new Font(UiTheme.UI_FONT_NAME, Font.PLAIN, 10));
                String lbl = switch (types[i]) {
                    case TRANSIENT -> "Vãng lai";
                    case RESIDENT -> "Cư dân";
                    case VIP -> "VIP";
                    case PRE_BOOKING -> "Đặt trước";
                };
                g2.drawString(lbl, x + 2, h - 12);
            }
            g2.dispose();
        }
    }
}
