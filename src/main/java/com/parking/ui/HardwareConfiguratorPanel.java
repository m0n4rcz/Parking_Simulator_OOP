package com.parking.ui;

import com.parking.economics.ProposalReportExporter;
import com.parking.economics.WhatIfRoiSimulator;
import com.parking.model.HardwareConfiguration;
import com.parking.model.HardwareDeviceType;
import com.parking.model.SensingTier;
import com.parking.model.Subscription;
import com.parking.service.ParkingService;
import com.parking.service.SimClock;

import javax.swing.BorderFactory;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.event.TableModelEvent;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.io.File;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Tab B2B Modular Hardware Configurator & ROI Proposal:
 * - Lắp ghép tùy chọn 10 thiết bị (như Build PC) + sửa đơn giá CAPEX / bảo trì theo báo giá riêng
 * - Nhập quy mô dự án (20–1000 ô, 1–6 tầng, đa làn, % xe điện EV)
 * - Phân tích ROI biên từng thiết bị (Marginal ROI Advisor)
 * - Đồng bộ thiết bị lên Digital Twin 2D & Xuất Proposal HTML (in PDF có SVG dòng tiền 36 tháng) / CSV BOM.
 */
public class HardwareConfiguratorPanel extends UiTheme.RoundedPanel {
    private final ParkingService parkingService;
    private final SimClock simClock;
    private final Runnable onConfigApplied;
    private final WhatIfRoiSimulator roiSimulator = new WhatIfRoiSimulator();

    private HardwareConfiguration workingConfig;
    private boolean loadingTable = false;
    private boolean syncingPreset = false;

    private final JTextField projectNameField;
    private final JComboBox<SensingTier> presetCombo;
    private final JSpinner spotsSpinner;
    private final JSpinner floorsSpinner;
    private final JSpinner entryLanesSpinner;
    private final JSpinner exitLanesSpinner;
    private final JSpinner evShareSpinner;
    private final JComboBox<WhatIfRoiSimulator.TrafficScenario> scenarioCombo;

    private final DefaultTableModel bomTableModel;
    private final JLabel capexSummaryVal = new JLabel("0 ₫");
    private final JLabel maintSummaryVal = new JLabel("0 ₫/th");
    private final JLabel gateSpeedVal = new JLabel("0.0s / 0.0s");
    private final JLabel detectLeakVal = new JLabel("0% / 0%");

    private final JComboBox<HardwareDeviceType> trialDeviceCombo;
    private final JSpinner trialQtySpinner;
    private final JLabel marginalResultLabel;

    public HardwareConfiguratorPanel(ParkingService parkingService,
                                     SimClock simClock,
                                     Runnable onConfigApplied) {
        super(12, UiTheme.BG_SURFACE, UiTheme.BORDER_DEFAULT);
        this.parkingService = parkingService;
        this.simClock = simClock;
        this.onConfigApplied = onConfigApplied;
        this.workingConfig = parkingService.getHardwareConfig();

        setLayout(new BorderLayout(0, 8));
        setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));

        // 1. NORTH: Preset, Project Name, Scale Parameters & Actions
        JPanel topWrap = new JPanel(new GridLayout(2, 1, 0, 5));
        topWrap.setOpaque(false);

        JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        row1.setOpaque(false);
        JLabel title = new JLabel("Dự án:");
        title.setFont(UiTheme.FONT_BODY_BOLD);
        row1.add(title);

        projectNameField = new JTextField(workingConfig.getProjectName(), 16);
        UiTheme.styleTextField(projectNameField);
        row1.add(projectNameField);

        row1.add(new JLabel("Mẫu:"));
        presetCombo = new JComboBox<>(SensingTier.values());
        presetCombo.setSelectedItem(workingConfig.getBasePreset() != null ? workingConfig.getBasePreset() : SensingTier.HYBRID_SMART);
        presetCombo.setPreferredSize(new Dimension(175, 26));
        UiTheme.styleComboBox(presetCombo);
        presetCombo.addActionListener(e -> {
            if (syncingPreset) return;
            SensingTier t = (SensingTier) presetCombo.getSelectedItem();
            if (t != null) {
                loadPresetIntoEditor(t);
            }
        });
        row1.add(presetCombo);

        UiTheme.ActionButton applyBtn = new UiTheme.ActionButton(
                "Áp dụng Hầm 2D", UiTheme.PRIMARY, UiTheme.PRIMARY_HOVER, Color.WHITE, UiTheme.PRIMARY);
        applyBtn.setMargin(new java.awt.Insets(4, 9, 4, 9));
        applyBtn.addActionListener(e -> applyToGarage(true));
        row1.add(applyBtn);

        UiTheme.ActionButton resetPriceBtn = new UiTheme.ActionButton(
                "Giá gốc", UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT, UiTheme.TEXT_PRIMARY, UiTheme.BORDER_DEFAULT);
        resetPriceBtn.setMargin(new java.awt.Insets(4, 8, 4, 8));
        resetPriceBtn.addActionListener(e -> {
            workingConfig.resetDefaultPricing();
            refreshBomTable();
            updateCapabilityStrip();
        });
        row1.add(resetPriceBtn);

        UiTheme.ActionButton exportHtmlBtn = new UiTheme.ActionButton(
                "Xuất Proposal", UiTheme.SUCCESS, UiTheme.SUCCESS_HOVER, Color.WHITE, UiTheme.SUCCESS);
        exportHtmlBtn.setMargin(new java.awt.Insets(4, 9, 4, 9));
        exportHtmlBtn.addActionListener(e -> exportProposalHtmlInteractive());
        row1.add(exportHtmlBtn);

        JPanel row2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        row2.setOpaque(false);
        row2.add(new JLabel("Quy mô ROI — Ô:"));
        spotsSpinner = new JSpinner(new SpinnerNumberModel(60, 20, 1000, 10));
        spotsSpinner.setPreferredSize(new Dimension(58, 24));
        row2.add(spotsSpinner);

        row2.add(new JLabel("Tầng:"));
        floorsSpinner = new JSpinner(new SpinnerNumberModel(3, 1, 6, 1));
        floorsSpinner.setPreferredSize(new Dimension(44, 24));
        row2.add(floorsSpinner);

        row2.add(new JLabel("Làn vào:"));
        entryLanesSpinner = new JSpinner(new SpinnerNumberModel(2, 1, 8, 1));
        entryLanesSpinner.setPreferredSize(new Dimension(44, 24));
        row2.add(entryLanesSpinner);

        row2.add(new JLabel("Ra:"));
        exitLanesSpinner = new JSpinner(new SpinnerNumberModel(2, 1, 8, 1));
        exitLanesSpinner.setPreferredSize(new Dimension(44, 24));
        row2.add(exitLanesSpinner);

        row2.add(new JLabel("% EV:"));
        evShareSpinner = new JSpinner(new SpinnerNumberModel(28, 5, 70, 5));
        evShareSpinner.setPreferredSize(new Dimension(48, 24));
        row2.add(evShareSpinner);

        scenarioCombo = new JComboBox<>(WhatIfRoiSimulator.TrafficScenario.values());
        scenarioCombo.setPreferredSize(new Dimension(175, 24));
        UiTheme.styleComboBox(scenarioCombo);
        row2.add(scenarioCombo);

        for (JSpinner sp : new JSpinner[]{spotsSpinner, floorsSpinner, entryLanesSpinner, exitLanesSpinner, evShareSpinner}) {
            sp.addChangeListener(e -> updateCapabilityStrip());
        }

        topWrap.add(row1);
        topWrap.add(row2);
        add(topWrap, BorderLayout.NORTH);

        // 2. CENTER: Interactive BOM Table (10 devices)
        String[] cols = {"Nhóm", "Thiết bị (Sửa SL / Đơn giá trực tiếp)", "SL", "ĐG CAPEX (tr)", "Bảo trì/th (k)", "Thành tiền", "Tác động vận hành"};
        bomTableModel = new DefaultTableModel(cols, 0) {
            @Override
            public boolean isCellEditable(int row, int col) {
                return col == 2 || col == 3 || col == 4;
            }

            @Override
            public Class<?> getColumnClass(int col) {
                return switch (col) {
                    case 2, 4 -> Integer.class;
                    case 3 -> Double.class;
                    default -> String.class;
                };
            }
        };
        JTable bomTable = new JTable(bomTableModel);
        bomTable.setFont(UiTheme.FONT_CAPTION);
        bomTable.setRowHeight(24);
        bomTable.getTableHeader().setFont(UiTheme.FONT_CAPTION);
        bomTable.getColumnModel().getColumn(0).setPreferredWidth(76);
        bomTable.getColumnModel().getColumn(1).setPreferredWidth(185);
        bomTable.getColumnModel().getColumn(2).setPreferredWidth(42);
        bomTable.getColumnModel().getColumn(3).setPreferredWidth(78);
        bomTable.getColumnModel().getColumn(4).setPreferredWidth(78);
        bomTable.getColumnModel().getColumn(5).setPreferredWidth(84);
        bomTable.getColumnModel().getColumn(6).setPreferredWidth(210);

        bomTableModel.addTableModelListener(e -> {
            if (loadingTable || e.getType() != TableModelEvent.UPDATE) return;
            int row = e.getFirstRow();
            if (row < 0 || row >= HardwareDeviceType.values().length) return;
            handleBomCellEdited(row, e.getColumn());
        });

        JScrollPane tableScroll = new JScrollPane(bomTable);
        tableScroll.setPreferredSize(new Dimension(640, 220));
        add(tableScroll, BorderLayout.CENTER);

        // 3. SOUTH: Capability Summary Strip + Marginal ROI Advisor
        JPanel bottomWrap = new JPanel(new BorderLayout(0, 6));
        bottomWrap.setOpaque(false);

        JPanel strip = new JPanel(new GridLayout(1, 4, 8, 0));
        strip.setOpaque(false);
        strip.add(buildMiniCard("TỔNG CAPEX THIẾT BỊ", capexSummaryVal, UiTheme.PRIMARY));
        strip.add(buildMiniCard("BẢO TRÌ / THÁNG", maintSummaryVal, UiTheme.WARNING_HOVER));
        strip.add(buildMiniCard("TỐC ĐỘ CỔNG (VÀO / RA)", gateSpeedVal, UiTheme.SUCCESS));
        strip.add(buildMiniCard("BẮT VI PHẠM / THẤT THOÁT", detectLeakVal, new Color(0x7C, 0x3A, 0xED)));
        bottomWrap.add(strip, BorderLayout.NORTH);

        UiTheme.RoundedPanel marginalCard = new UiTheme.RoundedPanel(10, UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT);
        marginalCard.setLayout(new BorderLayout(0, 5));
        marginalCard.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));

        JPanel trialRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        trialRow.setOpaque(false);
        JLabel mTitle = new JLabel("Phân tích ROI biên (Thử lắp thêm):");
        mTitle.setFont(UiTheme.FONT_BODY_BOLD);
        trialRow.add(mTitle);

        trialDeviceCombo = new JComboBox<>(HardwareDeviceType.values());
        trialDeviceCombo.setSelectedItem(HardwareDeviceType.EV_CHARGER_DC_FAST);
        trialDeviceCombo.setPreferredSize(new Dimension(195, 25));
        UiTheme.styleComboBox(trialDeviceCombo);
        trialRow.add(trialDeviceCombo);

        trialRow.add(new JLabel("SL +"));
        trialQtySpinner = new JSpinner(new SpinnerNumberModel(2, 1, 30, 1));
        trialQtySpinner.setPreferredSize(new Dimension(48, 25));
        trialRow.add(trialQtySpinner);

        UiTheme.ActionButton evalBtn = new UiTheme.ActionButton(
                "Tính ROI biên", UiTheme.PRIMARY, UiTheme.PRIMARY_HOVER, Color.WHITE, UiTheme.PRIMARY);
        evalBtn.setMargin(new java.awt.Insets(3, 9, 3, 9));
        evalBtn.addActionListener(e -> evaluateMarginalTrial());
        trialRow.add(evalBtn);

        UiTheme.ActionButton commitAddBtn = new UiTheme.ActionButton(
                "Thêm vào BOM", UiTheme.BG_SURFACE, UiTheme.PRIMARY_SOFT, UiTheme.PRIMARY, UiTheme.PRIMARY);
        commitAddBtn.setMargin(new java.awt.Insets(3, 9, 3, 9));
        commitAddBtn.addActionListener(e -> commitTrialIntoBom());
        trialRow.add(commitAddBtn);

        marginalCard.add(trialRow, BorderLayout.NORTH);

        marginalResultLabel = new JLabel("Chọn 1 thiết bị & số lượng để đo lợi nhuận ròng biên, giảm chờ cổng và thời gian hoàn vốn riêng.");
        marginalResultLabel.setFont(UiTheme.FONT_CAPTION);
        marginalResultLabel.setForeground(UiTheme.TEXT_SECONDARY);
        marginalCard.add(marginalResultLabel, BorderLayout.CENTER);

        bottomWrap.add(marginalCard, BorderLayout.SOUTH);
        add(bottomWrap, BorderLayout.SOUTH);

        refreshBomTable();
        updateCapabilityStrip();
    }

    private JPanel buildMiniCard(String label, JLabel valueLbl, Color accent) {
        UiTheme.RoundedPanel card = new UiTheme.RoundedPanel(8, UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT);
        card.setLayout(new BorderLayout(0, 2));
        card.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        JLabel t = new JLabel(label);
        t.setFont(new Font(UiTheme.UI_FONT_NAME, Font.BOLD, 9));
        t.setForeground(UiTheme.TEXT_SECONDARY);
        valueLbl.setFont(new Font(UiTheme.NUMERIC_FONT_NAME, Font.BOLD, 13));
        valueLbl.setForeground(accent);
        card.add(t, BorderLayout.NORTH);
        card.add(valueLbl, BorderLayout.CENTER);
        return card;
    }

    public WhatIfRoiSimulator.SimulationParameters buildSimulationParameters() {
        WhatIfRoiSimulator.TrafficScenario sc = (WhatIfRoiSimulator.TrafficScenario) scenarioCombo.getSelectedItem();
        if (sc == null) sc = WhatIfRoiSimulator.TrafficScenario.OFFICE_WEEKDAY;
        int spots = (Integer) spotsSpinner.getValue();
        int floors = (Integer) floorsSpinner.getValue();
        int entryLanes = (Integer) entryLanesSpinner.getValue();
        int exitLanes = (Integer) exitLanesSpinner.getValue();
        int evPct = (Integer) evShareSpinner.getValue();
        LocalDateTime now = simClock != null ? simClock.getCurrentTime() : LocalDateTime.now();
        long subMonthly = parkingService.getAllSubscriptions().stream()
                .filter(s -> s.isValidAt(now))
                .mapToLong(Subscription::getMonthlyFee)
                .sum();
        if (subMonthly == 0) subMonthly = 25_000_000L;
        if (spots != 60) {
            subMonthly = Math.round(subMonthly * (spots / 60.0));
        }

        return new WhatIfRoiSimulator.SimulationParameters(
                sc, spots, floors, entryLanes, exitLanes,
                30, evPct, true, true, subMonthly,
                20_000L, 5_000L, 4_500L, 2_850L, 35_000L, 18_000L, 12
        );
    }

    public void syncFromService() {
        this.workingConfig = parkingService.getHardwareConfig();
        projectNameField.setText(workingConfig.getProjectName());
        syncingPreset = true;
        if (workingConfig.getBasePreset() != null) {
            presetCombo.setSelectedItem(workingConfig.getBasePreset());
        }
        syncingPreset = false;
        refreshBomTable();
        updateCapabilityStrip();
    }

    private void loadPresetIntoEditor(SensingTier tier) {
        int spots = (Integer) spotsSpinner.getValue();
        int floors = (Integer) floorsSpinner.getValue();
        int eLanes = (Integer) entryLanesSpinner.getValue();
        int xLanes = (Integer) exitLanesSpinner.getValue();

        HardwareConfiguration next = (spots == 60 && floors == 3 && eLanes == 2 && xLanes == 2)
                ? HardwareConfiguration.fromPreset(tier)
                : HardwareConfiguration.fromPresetScaled(tier, spots, floors, eLanes, xLanes);
        next.setProjectName(projectNameField.getText());
        next.copyPricingFrom(workingConfig);
        this.workingConfig = next;
        refreshBomTable();
        updateCapabilityStrip();
    }

    private void handleBomCellEdited(int row, int col) {
        HardwareDeviceType type = HardwareDeviceType.values()[row];
        Object val = bomTableModel.getValueAt(row, col);
        if (val == null) return;
        try {
            if (col == 2) {
                int qty = Math.max(0, Integer.parseInt(val.toString().trim()));
                workingConfig.setQuantity(type, qty);
            } else if (col == 3) {
                double capexMil = Math.max(0.0, Double.parseDouble(val.toString().trim()));
                workingConfig.setCustomUnitCapex(type, Math.round(capexMil * 1_000_000.0));
            } else if (col == 4) {
                int maintK = Math.max(0, Integer.parseInt(val.toString().trim()));
                workingConfig.setCustomMonthlyMaint(type, maintK * 1_000L);
            }
            workingConfig.setBasePreset(null);
            workingConfig.setConfigName("Tự thiết kế (Custom)");
            loadingTable = true;
            bomTableModel.setValueAt(formatMillion(workingConfig.getLineCapex(type)), row, 5);
            loadingTable = false;
            updateCapabilityStrip();
        } catch (NumberFormatException ignored) {
            refreshBomTable();
        }
    }

    private void refreshBomTable() {
        loadingTable = true;
        bomTableModel.setRowCount(0);
        for (HardwareDeviceType type : HardwareDeviceType.values()) {
            bomTableModel.addRow(new Object[]{
                    type.getCategory().getDisplayName(),
                    type.getDisplayName(),
                    workingConfig.getQuantity(type),
                    Math.round((workingConfig.getUnitCapex(type) / 1_000_000.0) * 100.0) / 100.0,
                    (int) Math.round(workingConfig.getUnitMonthlyMaint(type) / 1_000.0),
                    formatMillion(workingConfig.getLineCapex(type)),
                    type.getImpactSummary()
            });
        }
        loadingTable = false;
    }

    private void updateCapabilityStrip() {
        int spots = (Integer) spotsSpinner.getValue();
        int floors = (Integer) floorsSpinner.getValue();
        int eLanes = (Integer) entryLanesSpinner.getValue();
        int xLanes = (Integer) exitLanesSpinner.getValue();

        HardwareConfiguration.DerivedCapabilities caps = workingConfig.computeCapabilities(spots, floors, eLanes, xLanes);
        capexSummaryVal.setText(formatMillion(caps.totalCapexVnd()));
        maintSummaryVal.setText(formatMillion(caps.monthlyMaintenanceVnd()) + "/th");
        gateSpeedVal.setText(String.format("%.1fs / %.1fs", caps.entryGateServiceSeconds(), caps.exitGateServiceSeconds()));
        detectLeakVal.setText(String.format("%.0f%% / %.1f%%",
                caps.violationDetectionRate() * 100.0, caps.revenueLeakageRate() * 100.0));
    }

    private void applyToGarage(boolean syncPhysicalSpots) {
        workingConfig.setProjectName(projectNameField.getText());
        LocalDateTime now = simClock != null ? simClock.getCurrentTime() : LocalDateTime.now();
        parkingService.applyHardwareConfigurationToGarage(workingConfig, syncPhysicalSpots, now);
        syncFromService();
        if (onConfigApplied != null) onConfigApplied.run();
        JOptionPane.showMessageDialog(this,
                "Đã áp dụng cấu hình \"" + workingConfig.getConfigName() + "\" vào Digital Twin 2D & lưu SQLite!\n"
                        + "Tổng CAPEX thiết bị: " + UiTheme.formatVnd(workingConfig.computeTotalCapex()),
                "Đã đồng bộ phần cứng", JOptionPane.INFORMATION_MESSAGE);
    }

    private void evaluateMarginalTrial() {
        HardwareDeviceType type = (HardwareDeviceType) trialDeviceCombo.getSelectedItem();
        int qty = (Integer) trialQtySpinner.getValue();
        if (type == null) return;
        WhatIfRoiSimulator.SimulationParameters params = buildSimulationParameters();
        WhatIfRoiSimulator.MarginalDeviceImpact m = roiSimulator.evaluateMarginalDeviceImpact(workingConfig, params, type, qty);

        Color col = m.deltaMonthlyNetProfitVnd() > 0 && m.marginalPaybackMonths() <= 24.0
                ? UiTheme.SUCCESS : (m.deltaMonthlyNetProfitVnd() > 0 ? UiTheme.WARNING_HOVER : UiTheme.DANGER);
        marginalResultLabel.setForeground(col);
        marginalResultLabel.setText(String.format(
                "<html>Thử thêm <b>+%d %s</b>: CAPEX <b>+%s</b> | Δ Lãi ròng <b>%+.1f tr/th</b> | Δ Bỏ hàng <b>%d xe/ngày</b> | Δ Chờ cổng <b>%+.1fs</b> | Hoàn vốn riêng: <b>%s</b> — %s</html>",
                m.deltaQty(), m.deviceType().getDisplayName(), formatMillion(m.addedCapexVnd()),
                m.deltaMonthlyNetProfitVnd() / 1_000_000.0, m.deltaBalkingPerDay(), m.deltaWaitSeconds(),
                m.marginalPaybackMonths() >= 999 ? "N/A" : String.format("%.1f tháng", m.marginalPaybackMonths()),
                m.verdict()
        ));
    }

    private void commitTrialIntoBom() {
        HardwareDeviceType type = (HardwareDeviceType) trialDeviceCombo.getSelectedItem();
        int qty = (Integer) trialQtySpinner.getValue();
        if (type == null) return;
        workingConfig.setQuantity(type, workingConfig.getQuantity(type) + qty);
        workingConfig.setBasePreset(null);
        workingConfig.setConfigName("Tự thiết kế (Custom)");
        refreshBomTable();
        updateCapabilityStrip();
        evaluateMarginalTrial();
    }

    public void exportProposalHtmlInteractive() {
        workingConfig.setProjectName(projectNameField.getText());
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
            WhatIfRoiSimulator.SimulationParameters params = buildSimulationParameters();
            List<WhatIfRoiSimulator.ConfigRoiResult> comparisons = roiSimulator.compareCustomAgainstPresets(workingConfig, params);
            List<WhatIfRoiSimulator.MarginalDeviceImpact> marginals = computeTopMarginalImpacts(params);
            ProposalReportExporter.exportProposalHtml(file, workingConfig, params, comparisons, marginals);
            int open = JOptionPane.showConfirmDialog(this,
                    "Đã xuất Proposal HTML thành công:\n" + file.getAbsolutePath()
                            + "\n\nBạn có muốn mở ngay trên trình duyệt để xem biểu đồ & in PDF (Ctrl+P) không?",
                    "Xuất Báo cáo Hoàn tất", JOptionPane.YES_NO_OPTION);
            if (open == JOptionPane.YES_OPTION && Desktop.isDesktopSupported()) {
                Desktop.getDesktop().browse(file.toURI());
            }
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Lỗi ghi file: " + ex.getMessage(), "Lỗi", JOptionPane.ERROR_MESSAGE);
        }
    }

    private List<WhatIfRoiSimulator.MarginalDeviceImpact> computeTopMarginalImpacts(WhatIfRoiSimulator.SimulationParameters params) {
        List<WhatIfRoiSimulator.MarginalDeviceImpact> list = new ArrayList<>();
        HardwareDeviceType[] candidates = {
                HardwareDeviceType.LPR_CAMERA,
                HardwareDeviceType.HIGH_SPEED_BARRIER,
                HardwareDeviceType.PAY_ON_FOOT_KIOSK,
                HardwareDeviceType.EV_CHARGER_AC,
                HardwareDeviceType.EV_CHARGER_DC_FAST,
                HardwareDeviceType.ECO_LIGHTING_CONTROLLER
        };
        for (HardwareDeviceType t : candidates) {
            int step = (t == HardwareDeviceType.LPR_CAMERA || t == HardwareDeviceType.HIGH_SPEED_BARRIER) ? 2 : 1;
            list.add(roiSimulator.evaluateMarginalDeviceImpact(workingConfig, params, t, step));
        }
        list.sort(Comparator.comparingLong(WhatIfRoiSimulator.MarginalDeviceImpact::deltaMonthlyNetProfitVnd).reversed());
        return list;
    }

    private static String formatMillion(long vnd) {
        return String.format("%.1f tr", vnd / 1_000_000.0);
    }
}
