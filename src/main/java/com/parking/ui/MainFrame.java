package com.parking.ui;

import com.parking.event.ParkingListener;
import com.parking.factory.VehicleFactory;
import com.parking.model.CustomerType;
import com.parking.model.HardwareConfiguration;
import com.parking.model.Incident;
import com.parking.model.OperatorRole;
import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.PaymentMethod;
import com.parking.model.Reservation;
import com.parking.model.SensingTier;
import com.parking.model.SpotSize;
import com.parking.model.Vehicle;
import com.parking.service.FeeStrategy;
import com.parking.service.FlatFee;
import com.parking.service.HourlyFee;
import com.parking.service.ParkingService;
import com.parking.service.ProgressiveTieredFee;
import com.parking.service.SimClock;
import com.parking.service.SpotAllocationStrategy;
import com.parking.service.Stats;
import com.parking.economics.WhatIfRoiSimulator;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import javax.swing.text.BadLocationException;
import javax.swing.text.Style;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;

/**
 * Cửa sổ trung tâm (MainFrame) — Smart Parking Operations & Digital Twin Console.
 * Tích hợp đầy đủ: Mô phỏng 2D thực thể thật, Sơ đồ 60 ô 3 tầng phức hợp, Tài chính P&L & ROI 4 gói phần cứng,
 * Quản trị Cư dân 2FA / Vehicle Lock / Đặt chỗ / Sự cố / Blacklist / AuditLog và Xuất CSV.
 */
public class MainFrame extends JFrame implements ParkingListener {
    private static final DateTimeFormatter LOG_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final DateTimeFormatter TABLE_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm dd/MM");
    private static final int MAX_LOG_CHARS = 45_000;

    private final ParkingService parkingService;
    private final SimulationController simController;
    private final SimClock simClock;

    private final FeeStrategy progressiveStrategy = new ProgressiveTieredFee();
    private final FeeStrategy hourlyStrategy = new HourlyFee();
    private final FeeStrategy flatStrategy = new FlatFee();

    private final SpotAllocationStrategy hybridAlloc = new SpotAllocationStrategy.SmartHybridAllocationStrategy();
    private final SpotAllocationStrategy strictAlloc = new SpotAllocationStrategy.StrictSizeAllocationStrategy();
    private final SpotAllocationStrategy bestFitAlloc = new SpotAllocationStrategy.BestFitOverflowAllocationStrategy();

    // Header
    private JComboBox<OperatorRole> roleCombo;
    private JComboBox<SensingTier> tierCombo;
    private JLabel simStateBadge;
    private JLabel clockLabel;

    // Dashboard KPIs
    private JLabel totalSpotsVal;
    private JLabel availableSpotsVal;
    private JLabel occupiedSpotsVal;
    private JLabel occupancySubVal;
    private JProgressBar occupancyBar;
    private JLabel revenueVal;
    private JLabel servedSubVal;
    private JLabel incidentsVal;
    private JLabel rejectedVal;

    // Left Workspace Tabs
    private LiveParkingCanvasPanel liveCanvasPanel;
    private FloorGridPanel floorGridPanel;
    private AnalyticsAndRoiPanel analyticsPanel;
    private HardwareConfiguratorPanel hardwareConfigPanel;
    private OperationsHubPanel operationsHubPanel;
    private boolean syncingTierCombo = false;

    // Manual Gate Controls
    private JTextField plateField;
    private JComboBox<VehicleOption> vehicleTypeCombo;
    private JTextField cardOrBookingField;
    private JCheckBox animateGateCheck;
    private JTextField quickCheckoutField;
    private JLabel feedbackLabel;

    // Simulation & Policy Controls
    private UiTheme.ActionButton simToggleBtn;
    private UiTheme.ActionButton speed1xBtn;
    private UiTheme.ActionButton speed2xBtn;
    private UiTheme.ActionButton speed5xBtn;
    private JComboBox<WhatIfRoiSimulator.TrafficScenario> scenarioCombo;
    private JComboBox<StrategyOption> feeStrategyCombo;
    private JComboBox<AllocOption> allocStrategyCombo;
    private JCheckBox ecoFloor3Check;

    // Logs & History
    private JTextPane logPane;
    private StyledDocument logDoc;
    private JTextField historyFilterField;
    private DefaultTableModel historyTableModel;

    public MainFrame(ParkingService parkingService, SimulationController simController, SimClock simClock) {
        this.parkingService = Objects.requireNonNull(parkingService, "parkingService không được null");
        this.simController = Objects.requireNonNull(simController, "simController không được null");
        this.simClock = Objects.requireNonNull(simClock, "simClock không được null");

        setTitle("Smart Parking Operations & Digital Twin — Hệ thống Quản lý & Mô phỏng Bãi xe Đa tầng");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setMinimumSize(new Dimension(1220, 740));
        setPreferredSize(new Dimension(1420, 840));

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                simController.shutdown();
            }
        });

        initLayout();
        refreshAllUi();
        appendStartupLog();
        pack();
        setLocationRelativeTo(null);
    }

    public void onSimulationFrame() {
        if (liveCanvasPanel != null) {
            liveCanvasPanel.repaintCanvas();
        }
    }

    private void appendStartupLog() {
        appendLog(simClock.getCurrentTime(),
                String.format("Hệ thống sẵn sàng: %d ô đỗ (3 tầng phức hợp), %d hợp đồng Cư dân/VIP, %d biển Blacklist.",
                        parkingService.getAllSpots().size(),
                        parkingService.getAllSubscriptions().size(),
                        parkingService.getBlacklist().size()),
                UiTheme.PRIMARY);
    }

    private void initLayout() {
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(UiTheme.BG_CANVAS);
        root.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));

        JPanel topArea = new JPanel(new BorderLayout(0, 10));
        topArea.setOpaque(false);
        topArea.add(buildHeaderBar(), BorderLayout.NORTH);
        topArea.add(buildKpiStrip(), BorderLayout.CENTER);
        root.add(topArea, BorderLayout.NORTH);

        // LEFT: 4-tab Workspace (Digital Twin 2D, Floor Grid 60 spots, P&L/ROI, Operations Hub)
        JTabbedPane leftTabs = new JTabbedPane();
        leftTabs.setFont(UiTheme.FONT_BODY_BOLD);

        liveCanvasPanel = new LiveParkingCanvasPanel(parkingService, simController, this::handleSpotClicked);
        floorGridPanel = new FloorGridPanel(parkingService, parkingService.getAllSpots(), this::handleSpotClicked);
        analyticsPanel = new AnalyticsAndRoiPanel(parkingService, simClock);
        hardwareConfigPanel = new HardwareConfiguratorPanel(parkingService, simClock, () -> {
            refreshAllUi();
            analyticsPanel.runRoiBenchmark();
        });
        operationsHubPanel = new OperationsHubPanel(
                this, parkingService, simController, simClock, this::refreshAllUi,
                () -> leftTabs.setSelectedIndex(0));

        leftTabs.addTab("Mô phỏng 2D (Digital Twin)", liveCanvasPanel);
        leftTabs.addTab("Sơ đồ 60 ô (3 Tầng)", floorGridPanel);
        leftTabs.addTab("Tài chính P&L & ROI", analyticsPanel);
        leftTabs.addTab("Thiết bị & Báo giá (B2B)", hardwareConfigPanel);
        leftTabs.addTab("Cư dân, Đặt chỗ & Sự cố", operationsHubPanel);

        JPanel rightColumn = buildRightColumn();
        rightColumn.setPreferredSize(new Dimension(420, 580));

        JSplitPane splitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftTabs, rightColumn);
        splitPane.setResizeWeight(0.68);
        splitPane.setDividerSize(10);
        splitPane.setBorder(BorderFactory.createEmptyBorder());
        splitPane.setOpaque(false);
        splitPane.setContinuousLayout(true);

        root.add(splitPane, BorderLayout.CENTER);
        setContentPane(root);
    }

    private JPanel buildHeaderBar() {
        UiTheme.RoundedPanel bar = new UiTheme.RoundedPanel(12, UiTheme.BG_SURFACE, UiTheme.BORDER_DEFAULT);
        bar.setLayout(new BorderLayout(10, 0));
        bar.setBorder(BorderFactory.createEmptyBorder(10, 14, 10, 14));

        JPanel titleGroup = new JPanel();
        titleGroup.setOpaque(false);
        titleGroup.setLayout(new BoxLayout(titleGroup, BoxLayout.Y_AXIS));

        JLabel title = new JLabel("Smart Parking Digital Twin");
        title.setFont(UiTheme.FONT_TITLE);
        title.setForeground(UiTheme.TEXT_PRIMARY);

        JLabel subtitle = new JLabel("4 Nhóm khách · 2FA · Vehicle Lock · EV · P&L & ROI");
        subtitle.setFont(UiTheme.FONT_CAPTION);
        subtitle.setForeground(UiTheme.TEXT_SECONDARY);

        titleGroup.add(title);
        titleGroup.add(Box.createVerticalStrut(2));
        titleGroup.add(subtitle);
        bar.add(titleGroup, BorderLayout.WEST);

        JPanel rightBadges = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        rightBadges.setOpaque(false);

        tierCombo = new JComboBox<>(SensingTier.values());
        tierCombo.setSelectedItem(parkingService.getSensingTier());
        tierCombo.setPreferredSize(new Dimension(205, 28));
        UiTheme.styleComboBox(tierCombo);
        tierCombo.setToolTipText("Gói phần cứng ảnh hưởng chi phí OPEX & khả năng phát hiện vi phạm");
        tierCombo.addActionListener(e -> {
            if (syncingTierCombo) return;
            SensingTier t = (SensingTier) tierCombo.getSelectedItem();
            if (t != null) {
                parkingService.setSensingTier(t);
                analyticsPanel.refreshAnalytics();
                analyticsPanel.runRoiBenchmark();
                if (hardwareConfigPanel != null) hardwareConfigPanel.syncFromService();
                appendLog(simClock.getCurrentTime(), "Chuyển cấu hình phần cứng sang " + t.getDisplayName(), UiTheme.PRIMARY);
            }
        });

        roleCombo = new JComboBox<>(OperatorRole.values());
        roleCombo.setSelectedItem(parkingService.getCurrentOperatorRole());
        roleCombo.setPreferredSize(new Dimension(168, 28));
        UiTheme.styleComboBox(roleCombo);
        roleCombo.setToolTipText("Chuyển quyền Operator / Admin (Admin được mở cưỡng bức Vehicle Lock)");
        roleCombo.addActionListener(e -> {
            OperatorRole r = (OperatorRole) roleCombo.getSelectedItem();
            if (r != null) {
                parkingService.setCurrentOperatorRole(r);
                appendLog(simClock.getCurrentTime(), "Đổi phiên trực sang quyền: " + r.getDisplayName(), UiTheme.PRIMARY);
            }
        });

        simStateBadge = new JLabel("THỦ CÔNG");
        simStateBadge.setFont(UiTheme.FONT_CAPTION);
        simStateBadge.setForeground(UiTheme.TEXT_SECONDARY);
        simStateBadge.setOpaque(true);
        simStateBadge.setBackground(UiTheme.BG_CANVAS);
        simStateBadge.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(UiTheme.BORDER_DEFAULT, 1),
                BorderFactory.createEmptyBorder(5, 8, 5, 8)));

        UiTheme.RoundedPanel clockBox = new UiTheme.RoundedPanel(8, UiTheme.BG_SUBTLE, UiTheme.BORDER_DEFAULT);
        clockBox.setLayout(new FlowLayout(FlowLayout.CENTER, 6, 4));
        clockLabel = new JLabel(simClock.format(), UiIcons.clockIcon(14, UiTheme.PRIMARY), JLabel.LEFT);
        clockLabel.setFont(UiTheme.FONT_CLOCK);
        clockLabel.setForeground(UiTheme.TEXT_PRIMARY);
        clockBox.add(clockLabel);

        rightBadges.add(tierCombo);
        rightBadges.add(roleCombo);
        rightBadges.add(simStateBadge);
        rightBadges.add(clockBox);
        bar.add(rightBadges, BorderLayout.EAST);

        return bar;
    }

    private JPanel buildKpiStrip() {
        JPanel strip = new JPanel(new GridLayout(1, 6, 10, 0));
        strip.setOpaque(false);

        totalSpotsVal = new JLabel("60");
        availableSpotsVal = new JLabel("0");
        occupiedSpotsVal = new JLabel("0");
        occupancySubVal = new JLabel("0.0% lấp đầy");
        revenueVal = new JLabel("0 ₫");
        servedSubVal = new JLabel("0 lượt · 0 kWh EV");
        incidentsVal = new JLabel("0");
        rejectedVal = new JLabel("0");

        strip.add(buildSimpleKpiCard("TỔNG Ô / ĐA CỠ", totalSpotsVal, UiTheme.TEXT_PRIMARY, new JLabel("3 tầng · 60 ô")));
        strip.add(buildSimpleKpiCard("Ô CÒN TRỐNG", availableSpotsVal, UiTheme.SUCCESS, new JLabel("Sẵn sàng đón xe")));

        // Card Lấp đầy kèm progress bar
        UiTheme.RoundedPanel occCard = new UiTheme.RoundedPanel(10, UiTheme.BG_SURFACE, UiTheme.BORDER_DEFAULT);
        occCard.setLayout(new BorderLayout(0, 3));
        occCard.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        JLabel occTitle = new JLabel("ĐANG ĐỖ (XE/Ô)");
        occTitle.setFont(UiTheme.FONT_CAPTION);
        occTitle.setForeground(UiTheme.TEXT_SECONDARY);
        occupiedSpotsVal.setFont(UiTheme.FONT_KPI_VALUE);
        occupiedSpotsVal.setForeground(UiTheme.SPOT_OCC_ACCENT);

        JPanel occBottom = new JPanel(new BorderLayout(0, 3));
        occBottom.setOpaque(false);
        occupancySubVal.setFont(UiTheme.FONT_CAPTION);
        occupancySubVal.setForeground(UiTheme.TEXT_SECONDARY);
        occupancyBar = new JProgressBar(0, 100);
        occupancyBar.setPreferredSize(new Dimension(100, 6));
        occupancyBar.setForeground(UiTheme.PRIMARY);
        occupancyBar.setBorderPainted(false);
        occBottom.add(occupancySubVal, BorderLayout.NORTH);
        occBottom.add(occupancyBar, BorderLayout.SOUTH);

        occCard.add(occTitle, BorderLayout.NORTH);
        occCard.add(occupiedSpotsVal, BorderLayout.CENTER);
        occCard.add(occBottom, BorderLayout.SOUTH);
        strip.add(occCard);

        strip.add(buildSimpleKpiCard("DOANH THU (SQLite)", revenueVal, UiTheme.PRIMARY, servedSubVal));
        strip.add(buildSimpleKpiCard("SỰ CỐ / VI PHẠM", incidentsVal, UiTheme.WARNING, new JLabel("Lock · EV · Sai ô")));
        strip.add(buildSimpleKpiCard("TỪ CHỐI / BỎ HÀNG", rejectedVal, UiTheme.DANGER, new JLabel("Ước tính thất thoát")));

        return strip;
    }

    private JPanel buildSimpleKpiCard(String titleText, JLabel valueLabel, Color valueColor, JLabel subLabel) {
        UiTheme.RoundedPanel card = new UiTheme.RoundedPanel(10, UiTheme.BG_SURFACE, UiTheme.BORDER_DEFAULT);
        card.setLayout(new BorderLayout(0, 3));
        card.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));

        JLabel title = new JLabel(titleText);
        title.setFont(UiTheme.FONT_CAPTION);
        title.setForeground(UiTheme.TEXT_SECONDARY);

        valueLabel.setFont(UiTheme.FONT_KPI_VALUE);
        valueLabel.setForeground(valueColor);

        card.add(title, BorderLayout.NORTH);
        card.add(valueLabel, BorderLayout.CENTER);
        subLabel.setFont(UiTheme.FONT_CAPTION);
        subLabel.setForeground(UiTheme.TEXT_SECONDARY);
        card.add(subLabel, BorderLayout.SOUTH);
        return card;
    }

    private JPanel buildRightColumn() {
        JPanel column = new JPanel(new GridBagLayout());
        column.setOpaque(false);
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.weightx = 1.0;
        gbc.fill = GridBagConstraints.HORIZONTAL;

        gbc.gridy = 0;
        gbc.insets = new Insets(0, 0, 8, 0);
        column.add(buildManualPanel(), gbc);

        gbc.gridy = 1;
        gbc.insets = new Insets(0, 0, 8, 0);
        column.add(buildSimulationPanel(), gbc);

        gbc.gridy = 2;
        gbc.weighty = 1.0;
        gbc.fill = GridBagConstraints.BOTH;
        gbc.insets = new Insets(0, 0, 0, 0);
        column.add(buildActivityPanel(), gbc);

        return column;
    }

    private JPanel buildManualPanel() {
        UiTheme.RoundedPanel card = new UiTheme.RoundedPanel(12, UiTheme.BG_SURFACE, UiTheme.BORDER_DEFAULT);
        card.setLayout(new BorderLayout(0, 8));
        card.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));

        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        JLabel title = new JLabel("Vận hành Cổng Thủ công (4 Nhóm khách)");
        title.setFont(UiTheme.FONT_SECTION);
        head.add(title, BorderLayout.WEST);

        animateGateCheck = new JCheckBox("Chạy xe qua cổng 2D", true);
        animateGateCheck.setOpaque(false);
        animateGateCheck.setFont(UiTheme.FONT_CAPTION);
        head.add(animateGateCheck, BorderLayout.EAST);
        card.add(head, BorderLayout.NORTH);

        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        GridBagConstraints g = new GridBagConstraints();
        g.insets = new Insets(3, 0, 3, 6);
        g.fill = GridBagConstraints.HORIZONTAL;

        // Hàng 1: Biển số + Ngẫu nhiên
        g.gridx = 0; g.gridy = 0; g.weightx = 0;
        form.add(makeFormLabel("Biển số:"), g);
        g.gridx = 1; g.weightx = 1.0;
        plateField = new JTextField();
        UiTheme.styleTextField(plateField);
        plateField.setToolTipText("VD: 30A-120.51 (Cư dân), 30A-888.88 (VIP), 30A-000.99 (Blacklist)");
        plateField.addActionListener(e -> handleManualCheckIn());
        form.add(plateField, g);
        g.gridx = 2; g.weightx = 0; g.insets = new Insets(3, 0, 3, 0);
        UiTheme.ActionButton rndBtn = new UiTheme.ActionButton("Ngẫu nhiên", UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT, UiTheme.TEXT_PRIMARY, UiTheme.BORDER_DEFAULT);
        rndBtn.addActionListener(e -> fillRandomPlate());
        form.add(rndBtn, g);

        // Hàng 2: Loại xe (có Xe điện EV) + Check-in
        g.gridx = 0; g.gridy = 1; g.weightx = 0; g.insets = new Insets(3, 0, 3, 6);
        form.add(makeFormLabel("Loại xe:"), g);
        g.gridx = 1; g.weightx = 1.0;
        vehicleTypeCombo = new JComboBox<>(new VehicleOption[]{
                new VehicleOption("Xe máy (SMALL)", SpotSize.SMALL, false),
                new VehicleOption("Xe máy điện (SMALL · EV)", SpotSize.SMALL, true),
                new VehicleOption("Ô tô con (MEDIUM)", SpotSize.MEDIUM, false),
                new VehicleOption("Ô tô điện (MEDIUM · EV)", SpotSize.MEDIUM, true),
                new VehicleOption("Xe tải / Lớn (LARGE)", SpotSize.LARGE, false)
        });
        UiTheme.styleComboBox(vehicleTypeCombo);
        form.add(vehicleTypeCombo, g);
        g.gridx = 2; g.weightx = 0; g.insets = new Insets(3, 0, 3, 0);
        UiTheme.ActionButton inBtn = new UiTheme.ActionButton("Check-in", UiTheme.PRIMARY, UiTheme.PRIMARY_HOVER, Color.WHITE, UiTheme.PRIMARY);
        inBtn.addActionListener(e -> handleManualCheckIn());
        form.add(inBtn, g);

        // Hàng 3: Mã thẻ 2FA / Mã đặt chỗ (tuỳ chọn)
        g.gridx = 0; g.gridy = 2; g.weightx = 0; g.insets = new Insets(3, 0, 3, 6);
        form.add(makeFormLabel("Thẻ/Booking:"), g);
        g.gridx = 1; g.gridwidth = 2; g.weightx = 1.0; g.insets = new Insets(3, 0, 3, 0);
        cardOrBookingField = new JTextField();
        UiTheme.styleTextField(cardOrBookingField);
        cardOrBookingField.setToolTipText("Để trống nếu khách vãng lai; nhập thẻ 2FA (VD: RES-A1205-1, VIP-001) hoặc mã BK-xxxx");
        form.add(cardOrBookingField, g);

        // Hàng 4: Trả xe nhanh theo Biển số / Ô / Mã vé
        g.gridwidth = 1;
        g.gridx = 0; g.gridy = 3; g.weightx = 0; g.insets = new Insets(5, 0, 2, 6);
        form.add(makeFormLabel("Trả xe nhanh:"), g);
        g.gridx = 1; g.weightx = 1.0;
        quickCheckoutField = new JTextField();
        UiTheme.styleTextField(quickCheckoutField);
        quickCheckoutField.setToolTipText("Nhập biển số, mã ô (F1-01) hoặc mã vé (TKT-0001)");
        quickCheckoutField.addActionListener(e -> handleQuickCheckOut());
        form.add(quickCheckoutField, g);
        g.gridx = 2; g.weightx = 0; g.insets = new Insets(5, 0, 2, 0);
        UiTheme.ActionButton outBtn = new UiTheme.ActionButton("Check-out", UiTheme.BG_SURFACE, UiTheme.SPOT_OCC_BG, UiTheme.DANGER, UiTheme.SPOT_OCC_BORDER);
        outBtn.addActionListener(e -> handleQuickCheckOut());
        form.add(outBtn, g);

        card.add(form, BorderLayout.CENTER);

        feedbackLabel = new JLabel(" ");
        feedbackLabel.setFont(UiTheme.FONT_CAPTION);
        feedbackLabel.setForeground(UiTheme.TEXT_SECONDARY);
        card.add(feedbackLabel, BorderLayout.SOUTH);
        return card;
    }

    private JPanel buildSimulationPanel() {
        UiTheme.RoundedPanel card = new UiTheme.RoundedPanel(12, UiTheme.BG_SURFACE, UiTheme.BORDER_DEFAULT);
        card.setLayout(new BorderLayout(0, 8));
        card.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));

        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        JLabel title = new JLabel("Mô phỏng, Biểu phí & Phân bổ");
        title.setFont(UiTheme.FONT_SECTION);
        head.add(title, BorderLayout.WEST);

        ecoFloor3Check = new JCheckBox("ECO Tầng 3 (-18k/h)", parkingService.isFloor3EcoMode());
        ecoFloor3Check.setOpaque(false);
        ecoFloor3Check.setFont(UiTheme.FONT_CAPTION);
        ecoFloor3Check.setForeground(new Color(0x03, 0x69, 0xA1));
        ecoFloor3Check.addActionListener(e -> {
            parkingService.toggleFloor3EcoMode(ecoFloor3Check.isSelected(), simClock.getCurrentTime());
            refreshAllUi();
            appendLog(simClock.getCurrentTime(),
                    ecoFloor3Check.isSelected() ? "Đã bật chế độ ECO đóng tầng 3 tiết kiệm điện." : "Đã mở lại tầng 3 đón xe.",
                    new Color(0x02, 0x84, 0xC7));
        });
        head.add(ecoFloor3Check, BorderLayout.EAST);
        card.add(head, BorderLayout.NORTH);

        JPanel body = new JPanel(new GridBagLayout());
        body.setOpaque(false);
        GridBagConstraints g = new GridBagConstraints();
        g.fill = GridBagConstraints.HORIZONTAL;
        g.insets = new Insets(3, 0, 3, 6);

        // Nút Start/Pause + tốc độ
        g.gridx = 0; g.gridy = 0; g.weightx = 1.0;
        simToggleBtn = new UiTheme.ActionButton("Bắt đầu mô phỏng", UiTheme.SUCCESS, UiTheme.SUCCESS_HOVER, Color.WHITE, UiTheme.SUCCESS);
        simToggleBtn.setIcon(UiIcons.playIcon(13, Color.WHITE));
        simToggleBtn.addActionListener(e -> toggleSimulation());
        body.add(simToggleBtn, g);

        g.gridx = 1; g.weightx = 0; g.insets = new Insets(3, 0, 3, 0);
        JPanel speedGroup = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        speedGroup.setOpaque(false);
        speed1xBtn = createSpeedButton(1);
        speed2xBtn = createSpeedButton(2);
        speed5xBtn = createSpeedButton(5);
        speedGroup.add(speed1xBtn);
        speedGroup.add(speed2xBtn);
        speedGroup.add(speed5xBtn);
        body.add(speedGroup, g);

        // Kịch bản lưu lượng
        g.gridx = 0; g.gridy = 1; g.gridwidth = 2; g.weightx = 1.0; g.insets = new Insets(3, 0, 3, 0);
        scenarioCombo = new JComboBox<>(WhatIfRoiSimulator.TrafficScenario.values());
        UiTheme.styleComboBox(scenarioCombo);
        scenarioCombo.addActionListener(e -> {
            WhatIfRoiSimulator.TrafficScenario sc = (WhatIfRoiSimulator.TrafficScenario) scenarioCombo.getSelectedItem();
            if (sc != null) {
                simController.setScenario(sc);
                appendLog(simClock.getCurrentTime(), "Đổi kịch bản lưu lượng: " + sc.getDisplayName(), UiTheme.PRIMARY);
            }
        });
        body.add(labeledRow("Kịch bản:", scenarioCombo), g);

        // Biểu phí (Strategy #1)
        g.gridy = 2;
        feeStrategyCombo = new JComboBox<>(new StrategyOption[]{
                new StrategyOption(progressiveStrategy),
                new StrategyOption(hourlyStrategy),
                new StrategyOption(flatStrategy)
        });
        UiTheme.styleComboBox(feeStrategyCombo);
        feeStrategyCombo.addActionListener(e -> {
            StrategyOption opt = (StrategyOption) feeStrategyCombo.getSelectedItem();
            if (opt != null) {
                parkingService.setFeeStrategy(opt.strategy());
                appendLog(simClock.getCurrentTime(), "Đổi biểu phí: " + opt.strategy().getStrategyName(), UiTheme.PRIMARY);
            }
        });
        body.add(labeledRow("Biểu phí:", feeStrategyCombo), g);

        // Phân bổ ô đỗ (Strategy #2)
        g.gridy = 3;
        allocStrategyCombo = new JComboBox<>(new AllocOption[]{
                new AllocOption(hybridAlloc),
                new AllocOption(strictAlloc),
                new AllocOption(bestFitAlloc)
        });
        UiTheme.styleComboBox(allocStrategyCombo);
        allocStrategyCombo.addActionListener(e -> {
            AllocOption opt = (AllocOption) allocStrategyCombo.getSelectedItem();
            if (opt != null) {
                parkingService.setAllocationStrategy(opt.strategy());
                appendLog(simClock.getCurrentTime(), "Đổi thuật toán xếp chỗ: " + opt.strategy().getStrategyName(), UiTheme.PRIMARY);
            }
        });
        body.add(labeledRow("Xếp chỗ:", allocStrategyCombo), g);

        card.add(body, BorderLayout.CENTER);
        updateSimulationControlsState();
        return card;
    }

    private JPanel buildActivityPanel() {
        UiTheme.RoundedPanel card = new UiTheme.RoundedPanel(12, UiTheme.BG_SURFACE, UiTheme.BORDER_DEFAULT);
        card.setLayout(new BorderLayout(0, 4));
        card.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));

        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(UiTheme.FONT_BODY_BOLD);

        // Tab 1: Nhật ký thời gian thực
        JPanel logTab = new JPanel(new BorderLayout(0, 4));
        logTab.setOpaque(false);
        logPane = new JTextPane();
        logPane.setEditable(false);
        logPane.setFont(UiTheme.FONT_LOG);
        logPane.setBackground(UiTheme.BG_SUBTLE);
        logDoc = logPane.getStyledDocument();
        logTab.add(new JScrollPane(logPane), BorderLayout.CENTER);

        JPanel logFoot = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 2));
        logFoot.setOpaque(false);
        UiTheme.ActionButton clearBtn = new UiTheme.ActionButton("Xóa nhật ký", UiTheme.BG_SURFACE, UiTheme.BG_CANVAS, UiTheme.TEXT_SECONDARY, UiTheme.BORDER_DEFAULT);
        clearBtn.setMargin(new Insets(3, 8, 3, 8));
        clearBtn.addActionListener(e -> logPane.setText(""));
        logFoot.add(clearBtn);
        logTab.add(logFoot, BorderLayout.SOUTH);

        // Tab 2: Lịch sử giao dịch + Lọc + Xuất CSV
        JPanel histTab = new JPanel(new BorderLayout(0, 6));
        histTab.setOpaque(false);
        JPanel filterBar = new JPanel(new BorderLayout(6, 0));
        filterBar.setOpaque(false);
        historyFilterField = new JTextField();
        UiTheme.styleTextField(historyFilterField);
        historyFilterField.setToolTipText("Lọc lịch sử theo biển số, nhóm khách, mã ô...");
        historyFilterField.addActionListener(e -> refreshHistoryTable());

        UiTheme.ActionButton filterBtn = new UiTheme.ActionButton("Lọc", UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT, UiTheme.TEXT_PRIMARY, UiTheme.BORDER_DEFAULT);
        filterBtn.setMargin(new Insets(3, 8, 3, 8));
        filterBtn.addActionListener(e -> refreshHistoryTable());

        UiTheme.ActionButton csvBtn = new UiTheme.ActionButton("Xuất CSV", UiTheme.SUCCESS, UiTheme.SUCCESS_HOVER, Color.WHITE, UiTheme.SUCCESS);
        csvBtn.setMargin(new Insets(3, 8, 3, 8));
        csvBtn.addActionListener(e -> exportHistoryCsv());

        JPanel rightBtns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        rightBtns.setOpaque(false);
        rightBtns.add(filterBtn);
        rightBtns.add(csvBtn);

        filterBar.add(historyFilterField, BorderLayout.CENTER);
        filterBar.add(rightBtns, BorderLayout.EAST);
        histTab.add(filterBar, BorderLayout.NORTH);

        String[] columns = {"Biển số", "Khách", "Ô", "Thời lượng", "Phí", "Giờ ra"};
        historyTableModel = new DefaultTableModel(columns, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        JTable historyTable = new JTable(historyTableModel);
        historyTable.setFont(UiTheme.FONT_CAPTION);
        historyTable.setRowHeight(22);
        historyTable.getTableHeader().setFont(UiTheme.FONT_CAPTION);
        histTab.add(new JScrollPane(historyTable), BorderLayout.CENTER);

        tabs.addTab("Nhật ký thời gian thực", logTab);
        tabs.addTab("Lịch sử & CSV", histTab);

        card.add(tabs, BorderLayout.CENTER);
        return card;
    }

    private JPanel labeledRow(String label, JComboBox<?> combo) {
        JPanel row = new JPanel(new BorderLayout(6, 0));
        row.setOpaque(false);
        JLabel l = makeFormLabel(label);
        l.setPreferredSize(new Dimension(64, 24));
        row.add(l, BorderLayout.WEST);
        row.add(combo, BorderLayout.CENTER);
        return row;
    }

    private JLabel makeFormLabel(String text) {
        JLabel l = new JLabel(text);
        l.setFont(UiTheme.FONT_CAPTION);
        l.setForeground(UiTheme.TEXT_SECONDARY);
        return l;
    }

    private UiTheme.ActionButton createSpeedButton(int factor) {
        UiTheme.ActionButton btn = new UiTheme.ActionButton(
                factor + "x", UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT, UiTheme.TEXT_PRIMARY, UiTheme.BORDER_DEFAULT);
        btn.setMargin(new Insets(5, 8, 5, 8));
        btn.addActionListener(e -> {
            simController.setSpeed(factor);
            updateSimulationControlsState();
            appendLog(simClock.getCurrentTime(), "Chuyển tốc độ mô phỏng sang " + factor + "x.", UiTheme.PRIMARY);
        });
        return btn;
    }

    // --------------------------------------------------------- User Actions

    private void fillRandomPlate() {
        VehicleOption sel = (VehicleOption) vehicleTypeCombo.getSelectedItem();
        SpotSize size = sel != null ? sel.size() : SpotSize.MEDIUM;
        boolean ev = sel != null && sel.electric();
        plateField.setText(VehicleFactory.randomLicensePlate(size, ev));
        plateField.requestFocusInWindow();
    }

    private void handleManualCheckIn() {
        String rawPlate = plateField.getText().trim().toUpperCase();
        if (rawPlate.isEmpty()) {
            showFeedback("Vui lòng nhập biển số xe trước khi Check-in.", UiTheme.DANGER);
            plateField.requestFocusInWindow();
            return;
        }
        VehicleOption sel = (VehicleOption) vehicleTypeCombo.getSelectedItem();
        SpotSize size = sel != null ? sel.size() : SpotSize.MEDIUM;
        boolean ev = sel != null && sel.electric();
        String cardOrBooking = cardOrBookingField.getText().trim();

        Vehicle vehicle;
        try {
            vehicle = VehicleFactory.createVehicle(size, rawPlate, ev);
        } catch (IllegalArgumentException ex) {
            showFeedback(ex.getMessage(), UiTheme.DANGER);
            return;
        }

        if (animateGateCheck.isSelected()) {
            var matchedSub = parkingService.findSubscriptionByPlate(rawPlate).orElse(null);
            boolean isVip = cardOrBooking.toUpperCase().startsWith("VIP-")
                    || (matchedSub != null && matchedSub.getCustomerType() == CustomerType.VIP);
            boolean isRes = isVip || matchedSub != null
                    || cardOrBooking.toUpperCase().startsWith("RES-");
            String booking = cardOrBooking.toUpperCase().startsWith("BK-") ? cardOrBooking : null;
            String card = booking == null && !cardOrBooking.isEmpty() ? cardOrBooking : null;
            CustomerType ct = booking != null ? CustomerType.PRE_BOOKING
                    : (isVip ? CustomerType.VIP : (isRes ? CustomerType.RESIDENT : CustomerType.TRANSIENT));
            simController.spawnEnteringVehicle(vehicle, ct, card, booking, isRes, false);
            plateField.setText("");
            cardOrBookingField.setText("");
            showFeedback("Xe " + rawPlate + " đang tiến vào cổng trên bản đồ Digital Twin 2D...", UiTheme.PRIMARY);
            return;
        }

        try {
            String booking = cardOrBooking.toUpperCase().startsWith("BK-") ? cardOrBooking : null;
            String card = booking == null && !cardOrBooking.isEmpty() ? cardOrBooking : null;
            ParkingService.CheckInOutcome out = parkingService.checkInDetailed(new ParkingService.CheckInRequest(
                    vehicle, simClock.getCurrentTime(), card, booking, null, false, true));
            if (out.success()) {
                plateField.setText("");
                cardOrBookingField.setText("");
                showFeedback(out.message(), UiTheme.SUCCESS);
            } else {
                showFeedback(out.message(), UiTheme.DANGER);
            }
        } catch (RuntimeException ex) {
            showFeedback(ex.getMessage(), UiTheme.DANGER);
        }
    }

    private void handleQuickCheckOut() {
        String query = quickCheckoutField.getText().trim();
        if (query.isEmpty()) {
            showFeedback("Nhập biển số, mã ô hoặc mã vé cần trả.", UiTheme.DANGER);
            return;
        }
        ParkingSession session = parkingService.findSessionForQuery(query);
        if (session == null) {
            showFeedback("Không tìm thấy xe đang đỗ khớp \"" + query + "\".", UiTheme.DANGER);
            return;
        }
        if (animateGateCheck.isSelected()) {
            simController.spawnExitingVehicle(session, false);
            quickCheckoutField.setText("");
            showFeedback("Xe " + session.getLicensePlate() + " đang chạy ra Cổng Ra trên Digital Twin 2D...", UiTheme.PRIMARY);
            return;
        }

        PaymentMethod inferredPm = (session.getCustomerType() == CustomerType.RESIDENT
                || session.getCustomerType() == CustomerType.VIP)
                ? PaymentMethod.MONTHLY_PASS
                : (session.getPaidAt() != null ? session.getPaymentMethod() : PaymentMethod.CASH);
        ParkingService.CheckOutOutcome out = parkingService.checkOutDetailed(new ParkingService.CheckOutRequest(
                session.getLicensePlate(), simClock.getCurrentTime(), null, session.getVoucherCode(),
                false, inferredPm, false, parkingService.getCurrentOperatorRole(), null));
        if (out.blockedByVehicleLock()) {
            showFeedback("[LOCK] " + out.message(), UiTheme.DANGER);
            JOptionPane.showMessageDialog(this, out.message()
                    + "\n\nBấm trực tiếp vào ô " + session.getSpotId() + " để mở khóa bằng quyền ADMIN!",
                    "BÁO ĐỘNG VEHICLE LOCK", JOptionPane.ERROR_MESSAGE);
            refreshAllUi();
        } else if (out.success()) {
            quickCheckoutField.setText("");
            showFeedback(out.message(), UiTheme.PRIMARY);
            if (out.receipt() != null) {
                SpotDetailDialog.showReceiptDialog(this, out.receipt());
            }
        } else {
            showFeedback(out.message(), UiTheme.DANGER);
        }
    }

    private void handleSpotClicked(ParkingSpot spot) {
        if (spot == null) return;
        SpotDetailDialog dialog = new SpotDetailDialog(this, parkingService, spot, simClock, this::refreshAllUi);
        dialog.setVisible(true);
    }

    private void toggleSimulation() {
        if (simController.isRunning()) {
            simController.pause();
            appendLog(simClock.getCurrentTime(), "Đã tạm dừng mô phỏng tự động.", UiTheme.WARNING);
        } else {
            simController.start();
            appendLog(simClock.getCurrentTime(), "Bắt đầu mô phỏng tự động (" + simController.getSpeed() + "x · "
                    + simController.getScenario().getDisplayName() + ").", UiTheme.SUCCESS);
        }
        updateSimulationControlsState();
    }

    private void exportHistoryCsv() {
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File("parking_report.csv"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File file = chooser.getSelectedFile();
        List<ParkingSession> all = parkingService.getHistorySessions(10_000);
        try (PrintWriter pw = new PrintWriter(new FileWriter(file, StandardCharsets.UTF_8))) {
            // Ghi UTF-8 BOM để Microsoft Excel trên Windows hiển thị tiếng Việt có dấu chuẩn 100%
            pw.write('\uFEFF');
            pw.println("SessionId,TicketCode,LicensePlate,VehicleType,CustomerType,SpotId,EntryTime,ExitTime,DurationMin,BaseFee,EvFee,IdleFee,PenaltyFee,DiscountFee,TotalFee,PaymentMethod,Strategy");
            for (ParkingSession s : all) {
                pw.printf("%d,%s,%s,%s,%s,%s,%s,%s,%d,%d,%d,%d,%d,%d,%d,%s,%s%n",
                        s.getSessionId(), csvEscape(s.getTicketCode()), csvEscape(s.getLicensePlate()),
                        csvEscape(s.getVehicleType()), s.getCustomerType().name(), csvEscape(s.getSpotId()),
                        s.getEntryTime(), s.getExitTime(),
                        s.getDurationMinutes(s.getExitTime()), s.getParkingFee(), s.getEvFee(), s.getIdleFee(),
                        s.getPenaltyFee(), s.getDiscountFee(), s.getFee() != null ? s.getFee() : 0L,
                        s.getPaymentMethod().name(), csvEscape(s.getFeeStrategyName()));
            }
            JOptionPane.showMessageDialog(this, "Đã xuất " + all.size() + " dòng giao dịch ra:\n" + file.getAbsolutePath(),
                    "Xuất CSV thành công", JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Lỗi xuất file: " + ex.getMessage(), "Lỗi", JOptionPane.ERROR_MESSAGE);
        }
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

    private void updateSimulationControlsState() {
        boolean running = simController.isRunning();
        int speed = simController.getSpeed();
        if (running) {
            simToggleBtn.setText("Tạm dừng");
            simToggleBtn.setIcon(UiIcons.pauseIcon(13, Color.WHITE));
            simToggleBtn.setColors(UiTheme.WARNING, UiTheme.WARNING_HOVER, Color.WHITE, UiTheme.WARNING);
            simStateBadge.setText("MÔ PHỎNG · " + speed + "x");
            simStateBadge.setForeground(UiTheme.WARNING_HOVER);
            simStateBadge.setBackground(UiTheme.WARNING_SOFT);
        } else {
            simToggleBtn.setText("Bắt đầu mô phỏng");
            simToggleBtn.setIcon(UiIcons.playIcon(13, Color.WHITE));
            simToggleBtn.setColors(UiTheme.SUCCESS, UiTheme.SUCCESS_HOVER, Color.WHITE, UiTheme.SUCCESS);
            simStateBadge.setText("THỦ CÔNG");
            simStateBadge.setForeground(UiTheme.TEXT_SECONDARY);
            simStateBadge.setBackground(UiTheme.BG_CANVAS);
        }
        styleSpeedBtn(speed1xBtn, speed == 1);
        styleSpeedBtn(speed2xBtn, speed == 2);
        styleSpeedBtn(speed5xBtn, speed == 5);
    }

    private void styleSpeedBtn(UiTheme.ActionButton btn, boolean active) {
        if (active) btn.setColors(UiTheme.TEXT_PRIMARY, UiTheme.TEXT_PRIMARY, Color.WHITE, UiTheme.TEXT_PRIMARY);
        else btn.setColors(UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT, UiTheme.TEXT_PRIMARY, UiTheme.BORDER_DEFAULT);
    }

    private void showFeedback(String message, Color color) {
        feedbackLabel.setText(message);
        feedbackLabel.setForeground(color);
    }

    // --------------------------------------------------------- Refresh & Observer

    public final void refreshAllUi() {
        clockLabel.setText(simClock.format());
        floorGridPanel.refreshAll(parkingService.getAllSpots());
        liveCanvasPanel.repaintCanvas();
        refreshStats();
        refreshHistoryTable();
        analyticsPanel.refreshAnalytics();
        operationsHubPanel.refreshAll();
    }

    private void refreshStats() {
        Stats st = parkingService.getStats();
        if (st == null) return;
        totalSpotsVal.setText(String.valueOf(st.getTotalSpots()));
        availableSpotsVal.setText(String.valueOf(st.getAvailableSpots()));
        occupiedSpotsVal.setText(st.getActiveVehiclesCount() + "/" + st.getOccupiedSpots() + "ô");

        double rate = st.getOccupancyRate();
        occupancySubVal.setText(String.format("%.1f%% lấp đầy", rate));
        int pct = Math.max(0, Math.min(100, (int) Math.round(rate)));
        occupancyBar.setValue(pct);
        occupancyBar.setForeground(pct >= 85 ? UiTheme.DANGER : (pct >= 60 ? UiTheme.WARNING : UiTheme.PRIMARY));

        revenueVal.setText(UiTheme.formatVnd(st.getTotalRevenue()));
        servedSubVal.setText(String.format("%d lượt · %.1f kWh EV", st.getServedCount(), st.getTotalEvKwh()));

        long openIncidents = parkingService.getRecentIncidents().stream().filter(i -> !i.isResolved()).count();
        incidentsVal.setText(String.valueOf(openIncidents));
        incidentsVal.setForeground(openIncidents > 0 ? UiTheme.DANGER : UiTheme.SUCCESS);

        rejectedVal.setText(st.getRejectedCount() + " (" + (st.getEstimatedLostRevenue() / 1000) + "k)");
    }

    private void refreshHistoryTable() {
        historyTableModel.setRowCount(0);
        String filter = historyFilterField != null ? historyFilterField.getText().trim().toUpperCase() : "";
        List<ParkingSession> history = parkingService.getHistorySessions(120);
        for (ParkingSession s : history) {
            if (!filter.isEmpty()) {
                boolean match = s.getLicensePlate().toUpperCase().contains(filter)
                        || s.getSpotId().toUpperCase().contains(filter)
                        || s.getCustomerType().getDisplayName().toUpperCase().contains(filter)
                        || s.getTicketCode().toUpperCase().contains(filter);
                if (!match) continue;
            }
            long duration = s.getDurationMinutes(s.getExitTime());
            String feeText = s.getFee() != null ? UiTheme.formatVnd(s.getFee()) : "0 ₫";
            String exitText = s.getExitTime() != null ? s.getExitTime().format(TABLE_TIME_FMT) : "";
            historyTableModel.addRow(new Object[]{
                    s.getLicensePlate(),
                    s.getCustomerType().getDisplayName(),
                    s.getSpotId(),
                    UiTheme.formatDuration(duration),
                    feeText,
                    exitText
            });
        }
    }

    private void appendLog(LocalDateTime time, String message, Color color) {
        String timeStr = (time != null ? time : simClock.getCurrentTime()).format(LOG_TIME_FMT);
        String line = "[" + timeStr + "] " + message + "\n";
        Style style = logPane.addStyle("logStyle", null);
        StyleConstants.setForeground(style, color);
        try {
            if (logDoc.getLength() > MAX_LOG_CHARS) {
                logDoc.remove(0, logDoc.getLength() - MAX_LOG_CHARS / 2);
            }
            logDoc.insertString(logDoc.getLength(), line, style);
            logPane.setCaretPosition(logDoc.getLength());
        } catch (BadLocationException ignored) {
        }
    }

    private void runOnEdt(Runnable task) {
        if (SwingUtilities.isEventDispatchThread()) task.run();
        else SwingUtilities.invokeLater(task);
    }

    @Override
    public void onVehicleParked(ParkingSpot spot, ParkingSession session) {
        runOnEdt(() -> {
            floorGridPanel.refreshSpot(spot);
            liveCanvasPanel.repaintCanvas();
            refreshStats();
            analyticsPanel.refreshAnalytics();
            appendLog(session.getEntryTime(),
                    String.format("VÀO [%s] %s (%s) -> Ô %s%s",
                            session.getCustomerType().name(),
                            session.getLicensePlate(),
                            SpotButton.formatVehicleLabel(session.getVehicleType()),
                            spot.getSpotId(),
                            session.isEvCardSwiped() ? " [Đang sạc EV]" : ""),
                    UiTheme.SUCCESS);
        });
    }

    @Override
    public void onVehicleLeft(ParkingSpot spot, ParkingSession session) {
        runOnEdt(() -> {
            floorGridPanel.refreshSpot(spot);
            liveCanvasPanel.repaintCanvas();
            refreshStats();
            refreshHistoryTable();
            analyticsPanel.refreshAnalytics();
            operationsHubPanel.refreshAll();
            long fee = session.getFee() != null ? session.getFee() : 0L;
            appendLog(session.getExitTime(),
                    String.format("RA  [%s] %s rời %s (%s) · Thu %s",
                            session.getCustomerType().name(),
                            session.getLicensePlate(),
                            spot.getSpotId(),
                            UiTheme.formatDuration(session.getDurationMinutes(session.getExitTime())),
                            UiTheme.formatVnd(fee)),
                    UiTheme.PRIMARY);
        });
    }

    @Override
    public void onLotFull(Vehicle rejectedVehicle) {
        runOnEdt(() -> {
            refreshStats();
            analyticsPanel.refreshAnalytics();
            appendLog(simClock.getCurrentTime(),
                    "TỪ CHỐI " + rejectedVehicle.getLicensePlate() + " — hết ô phù hợp hoặc chạm Quota cư dân!",
                    UiTheme.DANGER);
        });
    }

    @Override
    public void onIncidentReported(Incident incident) {
        runOnEdt(() -> {
            refreshStats();
            operationsHubPanel.refreshAll();
            Color col = incident.getSeverity() == Incident.Severity.CRITICAL ? UiTheme.DANGER : UiTheme.WARNING_HOVER;
            appendLog(incident.getTimestamp(),
                    "[!] [" + incident.getType() + "] " + incident.getDescription(), col);
        });
    }

    @Override
    public void onSpotStateChanged(ParkingSpot spot) {
        runOnEdt(() -> {
            floorGridPanel.refreshSpot(spot);
            liveCanvasPanel.repaintCanvas();
        });
    }

    @Override
    public void onReservationUpdated(Reservation reservation) {
        runOnEdt(() -> operationsHubPanel.refreshAll());
    }

    @Override
    public void onHardwareConfigChanged(HardwareConfiguration config) {
        runOnEdt(() -> {
            if (config.getBasePreset() != null) {
                syncingTierCombo = true;
                tierCombo.setSelectedItem(config.getBasePreset());
                syncingTierCombo = false;
            }
            if (hardwareConfigPanel != null) hardwareConfigPanel.syncFromService();
            liveCanvasPanel.repaintCanvas();
            analyticsPanel.refreshAnalytics();
            analyticsPanel.runRoiBenchmark();
        });
    }

    @Override
    public void onClockTick(LocalDateTime currentTime) {
        runOnEdt(() -> {
            clockLabel.setText(simClock.format());
            refreshStats();
            analyticsPanel.refreshAnalytics();
            floorGridPanel.refreshAll(parkingService.getAllSpots());
        });
    }

    private record VehicleOption(String label, SpotSize size, boolean electric) {
        @Override public String toString() { return label; }
    }

    private record StrategyOption(FeeStrategy strategy) {
        @Override public String toString() { return strategy.getStrategyName(); }
    }

    private record AllocOption(SpotAllocationStrategy strategy) {
        @Override public String toString() { return strategy.getStrategyName(); }
    }
}
