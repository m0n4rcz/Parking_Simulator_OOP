package com.parking.ui;

import com.parking.event.ParkingListener;
import com.parking.factory.VehicleFactory;
import com.parking.model.Car;
import com.parking.model.Motorcycle;
import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.SpotSize;
import com.parking.model.Truck;
import com.parking.model.Vehicle;
import com.parking.service.FeeStrategy;
import com.parking.service.FlatFee;
import com.parking.service.HourlyFee;
import com.parking.service.ParkingService;
import com.parking.service.SimClock;
import com.parking.service.Stats;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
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
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;

/**
 * Cửa sổ trung tâm (MainFrame) của hệ thống Quản lý & Mô phỏng Bãi đỗ xe Thông minh.
 * Triển khai ParkingListener (Observer Pattern) để cập nhật Dashboard, sơ đồ 60 ô và nhật ký theo thời gian thực.
 */
public class MainFrame extends JFrame implements ParkingListener {
    private static final DateTimeFormatter LOG_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final DateTimeFormatter TABLE_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm dd/MM");
    private static final int MAX_LOG_CHARS = 35_000;

    private final ParkingService parkingService;
    private final SimulationController simController;
    private final SimClock simClock;

    private final FeeStrategy hourlyStrategy = new HourlyFee();
    private final FeeStrategy flatStrategy = new FlatFee();

    // Header & Clock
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
    private JLabel rejectedVal;

    // Floor Grid
    private FloorGridPanel floorGridPanel;

    // Manual Controls
    private JTextField plateField;
    private JComboBox<VehicleOption> vehicleTypeCombo;
    private JTextField quickCheckoutField;
    private JLabel feedbackLabel;

    // Simulation & Fee Controls
    private UiTheme.ActionButton simToggleBtn;
    private UiTheme.ActionButton speed1xBtn;
    private UiTheme.ActionButton speed2xBtn;
    private UiTheme.ActionButton speed5xBtn;
    private JComboBox<StrategyOption> feeStrategyCombo;

    // Logs & History
    private JTextPane logPane;
    private StyledDocument logDoc;
    private DefaultTableModel historyTableModel;

    public MainFrame(ParkingService parkingService, SimulationController simController, SimClock simClock) {
        this.parkingService = Objects.requireNonNull(parkingService, "parkingService không được null");
        this.simController = Objects.requireNonNull(simController, "simController không được null");
        this.simClock = Objects.requireNonNull(simClock, "simClock không được null");

        setTitle("Smart Parking Simulator — Quản lý & Mô phỏng Bãi đỗ xe Đa tầng");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setMinimumSize(new Dimension(1120, 700));
        setPreferredSize(new Dimension(1320, 800));

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (simController.isRunning()) {
                    simController.pause();
                }
            }
        });

        initLayout();
        refreshAllUi();
        appendStartupLog();
        pack();
        setLocationRelativeTo(null);
    }

    private void appendStartupLog() {
        int total = parkingService.getAllSpots().size();
        int occupied = parkingService.getOccupiedSpots().size();
        appendLog(simClock.getCurrentTime(),
                String.format("Sẵn sàng: %d ô đỗ (%d xe từ SQLite).", total, occupied),
                UiTheme.TEXT_SECONDARY);
    }

    private void initLayout() {
        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(UiTheme.BG_CANVAS);
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 14, 16));

        // TOP: Header + KPI strip
        JPanel topArea = new JPanel(new BorderLayout(0, 12));
        topArea.setOpaque(false);
        topArea.add(buildHeaderBar(), BorderLayout.NORTH);
        topArea.add(buildKpiStrip(), BorderLayout.CENTER);
        root.add(topArea, BorderLayout.NORTH);

        // CENTER: Split Left (FloorGridPanel) + Right (Controls & Logs)
        floorGridPanel = new FloorGridPanel(parkingService.getAllSpots(), this::handleSpotClicked);
        JPanel rightColumn = buildRightColumn();
        rightColumn.setPreferredSize(new Dimension(430, 560));

        JSplitPane splitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, floorGridPanel, rightColumn);
        splitPane.setResizeWeight(0.65);
        splitPane.setDividerSize(10);
        splitPane.setBorder(BorderFactory.createEmptyBorder());
        splitPane.setOpaque(false);
        splitPane.setContinuousLayout(true);

        root.add(splitPane, BorderLayout.CENTER);
        setContentPane(root);
    }

    private JPanel buildHeaderBar() {
        UiTheme.RoundedPanel bar = new UiTheme.RoundedPanel(12, UiTheme.BG_SURFACE, UiTheme.BORDER_DEFAULT);
        bar.setLayout(new BorderLayout(12, 0));
        bar.setBorder(BorderFactory.createEmptyBorder(12, 16, 12, 16));

        JPanel titleGroup = new JPanel();
        titleGroup.setOpaque(false);
        titleGroup.setLayout(new BoxLayout(titleGroup, BoxLayout.Y_AXIS));

        JLabel title = new JLabel("Smart Parking Simulator");
        title.setFont(UiTheme.FONT_TITLE);
        title.setForeground(UiTheme.TEXT_PRIMARY);

        JLabel subtitle = new JLabel("Hệ thống Quản lý & Mô phỏng Bãi đỗ xe Thông minh · Kiến trúc 3 tầng OOP");
        subtitle.setFont(UiTheme.FONT_SUBTITLE);
        subtitle.setForeground(UiTheme.TEXT_SECONDARY);
        subtitle.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 12));

        titleGroup.add(title);
        titleGroup.add(Box.createVerticalStrut(2));
        titleGroup.add(subtitle);
        bar.add(titleGroup, BorderLayout.WEST);

        JPanel rightBadges = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        rightBadges.setOpaque(false);

        simStateBadge = new JLabel("CHẾ ĐỘ THỦ CÔNG");
        simStateBadge.setFont(UiTheme.FONT_CAPTION);
        simStateBadge.setForeground(UiTheme.TEXT_SECONDARY);
        simStateBadge.setOpaque(true);
        simStateBadge.setBackground(UiTheme.BG_CANVAS);
        simStateBadge.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(UiTheme.BORDER_DEFAULT, 1),
                BorderFactory.createEmptyBorder(6, 10, 6, 10)));

        UiTheme.RoundedPanel clockBox = new UiTheme.RoundedPanel(8, UiTheme.BG_SUBTLE, UiTheme.BORDER_DEFAULT);
        clockBox.setLayout(new FlowLayout(FlowLayout.CENTER, 8, 5));
        clockLabel = new JLabel(simClock.format(), UiIcons.clockIcon(15, UiTheme.PRIMARY), JLabel.LEFT);
        clockLabel.setFont(UiTheme.FONT_CLOCK);
        clockLabel.setForeground(UiTheme.TEXT_PRIMARY);
        clockBox.add(clockLabel);

        rightBadges.add(simStateBadge);
        rightBadges.add(clockBox);
        bar.add(rightBadges, BorderLayout.EAST);

        return bar;
    }

    private JPanel buildKpiStrip() {
        JPanel strip = new JPanel(new GridLayout(1, 5, 12, 0));
        strip.setOpaque(false);

        totalSpotsVal = new JLabel("0");
        availableSpotsVal = new JLabel("0");
        occupiedSpotsVal = new JLabel("0");
        occupancySubVal = new JLabel("0.0% lấp đầy");
        revenueVal = new JLabel("0 ₫");
        servedSubVal = new JLabel("0 lượt · TB 0 phút");
        rejectedVal = new JLabel("0");

        strip.add(buildSimpleKpiCard("TỔNG SỐ Ô", totalSpotsVal, UiTheme.TEXT_PRIMARY, new JLabel("3 tầng tiêu chuẩn")));

        JLabel availSub = new JLabel("Sẵn sàng tiếp nhận xe");
        strip.add(buildSimpleKpiCard("Ô CÒN TRỐNG", availableSpotsVal, UiTheme.SUCCESS, availSub));

        // Card Lấp đầy kèm progress bar
        UiTheme.RoundedPanel occCard = new UiTheme.RoundedPanel(10, UiTheme.BG_SURFACE, UiTheme.BORDER_DEFAULT);
        occCard.setLayout(new BorderLayout(0, 4));
        occCard.setBorder(BorderFactory.createEmptyBorder(10, 14, 10, 14));
        JLabel occTitle = new JLabel("ĐANG ĐỖ");
        occTitle.setFont(UiTheme.FONT_CAPTION);
        occTitle.setForeground(UiTheme.TEXT_SECONDARY);
        occupiedSpotsVal.setFont(UiTheme.FONT_KPI_VALUE);
        occupiedSpotsVal.setForeground(UiTheme.SPOT_OCC_ACCENT);

        JPanel occBottom = new JPanel(new BorderLayout(0, 4));
        occBottom.setOpaque(false);
        occupancySubVal.setFont(UiTheme.FONT_CAPTION);
        occupancySubVal.setForeground(UiTheme.TEXT_SECONDARY);
        occupancyBar = new JProgressBar(0, 100) {
            @Override
            protected void paintComponent(java.awt.Graphics g) {
                java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
                g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                int w = getWidth();
                int h = getHeight();
                g2.setColor(UiTheme.BORDER_LIGHT);
                g2.fillRoundRect(0, 0, w, h, h, h);
                int fillW = (int) Math.round((getValue() / 100.0) * w);
                if (fillW > 0) {
                    g2.setColor(getForeground());
                    g2.fillRoundRect(0, 0, Math.max(h, fillW), h, h, h);
                }
                g2.dispose();
            }
        };
        occupancyBar.setPreferredSize(new Dimension(100, 7));
        occupancyBar.setForeground(UiTheme.PRIMARY);
        occupancyBar.setOpaque(false);
        occupancyBar.setBorderPainted(false);
        occBottom.add(occupancySubVal, BorderLayout.NORTH);
        occBottom.add(occupancyBar, BorderLayout.SOUTH);

        occCard.add(occTitle, BorderLayout.NORTH);
        occCard.add(occupiedSpotsVal, BorderLayout.CENTER);
        occCard.add(occBottom, BorderLayout.SOUTH);
        strip.add(occCard);

        strip.add(buildSimpleKpiCard("DOANH THU", revenueVal, UiTheme.PRIMARY, servedSubVal));

        JLabel rejSub = new JLabel("Từ chối khi bãi đầy");
        strip.add(buildSimpleKpiCard("XE BỊ TỪ CHỐI", rejectedVal, UiTheme.TEXT_PRIMARY, rejSub));

        return strip;
    }

    private JPanel buildSimpleKpiCard(String titleText, JLabel valueLabel, Color valueColor, JLabel subLabel) {
        UiTheme.RoundedPanel card = new UiTheme.RoundedPanel(10, UiTheme.BG_SURFACE, UiTheme.BORDER_DEFAULT);
        card.setLayout(new BorderLayout(0, 4));
        card.setBorder(BorderFactory.createEmptyBorder(10, 14, 10, 14));

        JLabel title = new JLabel(titleText);
        title.setFont(UiTheme.FONT_CAPTION);
        title.setForeground(UiTheme.TEXT_SECONDARY);

        valueLabel.setFont(UiTheme.FONT_KPI_VALUE);
        valueLabel.setForeground(valueColor);

        subLabel.setFont(UiTheme.FONT_CAPTION);
        subLabel.setForeground(UiTheme.TEXT_SECONDARY);

        card.add(title, BorderLayout.NORTH);
        card.add(valueLabel, BorderLayout.CENTER);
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
        gbc.insets = new Insets(0, 0, 10, 0);
        column.add(buildManualPanel(), gbc);

        gbc.gridy = 1;
        gbc.insets = new Insets(0, 0, 10, 0);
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
        card.setLayout(new BorderLayout(0, 10));
        card.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));

        JLabel title = new JLabel("Vận hành Thủ công (Manual Mode)");
        title.setFont(UiTheme.FONT_SECTION);
        title.setForeground(UiTheme.TEXT_PRIMARY);
        card.add(title, BorderLayout.NORTH);

        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        GridBagConstraints g = new GridBagConstraints();
        g.insets = new Insets(4, 0, 4, 8);
        g.fill = GridBagConstraints.HORIZONTAL;

        // Hàng 1: Biển số + nút ngẫu nhiên
        g.gridx = 0;
        g.gridy = 0;
        g.weightx = 0;
        JLabel plateLbl = new JLabel("Biển số xe:");
        plateLbl.setFont(UiTheme.FONT_BODY);
        plateLbl.setForeground(UiTheme.TEXT_SECONDARY);
        form.add(plateLbl, g);

        g.gridx = 1;
        g.weightx = 1.0;
        plateField = new JTextField();
        UiTheme.styleTextField(plateField);
        plateField.setToolTipText("Ví dụ: 29B1-482.19 hoặc 30A-591.04");
        plateField.addActionListener(e -> handleManualCheckIn());
        form.add(plateField, g);

        g.gridx = 2;
        g.weightx = 0;
        g.insets = new Insets(4, 0, 4, 0);
        UiTheme.ActionButton randomPlateBtn = new UiTheme.ActionButton(
                "Ngẫu nhiên", UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT, UiTheme.TEXT_PRIMARY, UiTheme.BORDER_DEFAULT);
        randomPlateBtn.addActionListener(e -> fillRandomPlate());
        form.add(randomPlateBtn, g);

        // Hàng 2: Loại xe + nút Check-in
        g.gridx = 0;
        g.gridy = 1;
        g.insets = new Insets(4, 0, 4, 8);
        JLabel typeLbl = new JLabel("Loại xe:");
        typeLbl.setFont(UiTheme.FONT_BODY);
        typeLbl.setForeground(UiTheme.TEXT_SECONDARY);
        form.add(typeLbl, g);

        g.gridx = 1;
        g.weightx = 1.0;
        vehicleTypeCombo = new JComboBox<>(new VehicleOption[]{
                new VehicleOption("Xe máy (SMALL)", SpotSize.SMALL),
                new VehicleOption("Ô tô con (MEDIUM)", SpotSize.MEDIUM),
                new VehicleOption("Xe tải / Khách (LARGE)", SpotSize.LARGE)
        });
        UiTheme.styleComboBox(vehicleTypeCombo);
        form.add(vehicleTypeCombo, g);

        g.gridx = 2;
        g.weightx = 0;
        g.insets = new Insets(4, 0, 4, 0);
        UiTheme.ActionButton checkInBtn = new UiTheme.ActionButton(
                "Check-in vào bãi", UiTheme.PRIMARY, UiTheme.PRIMARY_HOVER, Color.WHITE, UiTheme.PRIMARY);
        checkInBtn.addActionListener(e -> handleManualCheckIn());
        form.add(checkInBtn, g);

        // Hàng 3: Check-out nhanh theo ô hoặc biển số
        g.gridx = 0;
        g.gridy = 2;
        g.insets = new Insets(6, 0, 2, 8);
        JLabel outLbl = new JLabel("Trả xe nhanh:");
        outLbl.setFont(UiTheme.FONT_BODY);
        outLbl.setForeground(UiTheme.TEXT_SECONDARY);
        form.add(outLbl, g);

        g.gridx = 1;
        g.weightx = 1.0;
        quickCheckoutField = new JTextField();
        UiTheme.styleTextField(quickCheckoutField);
        quickCheckoutField.setToolTipText("Nhập mã ô (VD: F1-01) hoặc biển số xe đang đỗ");
        quickCheckoutField.addActionListener(e -> handleQuickCheckOut());
        form.add(quickCheckoutField, g);

        g.gridx = 2;
        g.weightx = 0;
        g.insets = new Insets(6, 0, 2, 0);
        UiTheme.ActionButton checkOutBtn = new UiTheme.ActionButton(
                "Check-out", UiTheme.BG_SURFACE, UiTheme.SPOT_OCC_BG, UiTheme.DANGER, UiTheme.SPOT_OCC_BORDER);
        checkOutBtn.addActionListener(e -> handleQuickCheckOut());
        form.add(checkOutBtn, g);

        card.add(form, BorderLayout.CENTER);

        feedbackLabel = new JLabel("Sẵn sàng tiếp nhận thao tác Check-in / Check-out.");
        feedbackLabel.setFont(UiTheme.FONT_CAPTION);
        feedbackLabel.setForeground(UiTheme.TEXT_SECONDARY);
        feedbackLabel.setBorder(BorderFactory.createEmptyBorder(2, 2, 0, 2));
        card.add(feedbackLabel, BorderLayout.SOUTH);

        return card;
    }

    private JPanel buildSimulationPanel() {
        UiTheme.RoundedPanel card = new UiTheme.RoundedPanel(12, UiTheme.BG_SURFACE, UiTheme.BORDER_DEFAULT);
        card.setLayout(new BorderLayout(0, 10));
        card.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));

        JLabel title = new JLabel("Điều khiển Mô phỏng & Biểu phí");
        title.setFont(UiTheme.FONT_SECTION);
        title.setForeground(UiTheme.TEXT_PRIMARY);
        card.add(title, BorderLayout.NORTH);

        JPanel body = new JPanel(new GridBagLayout());
        body.setOpaque(false);
        GridBagConstraints g = new GridBagConstraints();
        g.fill = GridBagConstraints.HORIZONTAL;
        g.insets = new Insets(4, 0, 4, 8);

        // Nút Start/Pause + chọn tốc độ 1x/2x/5x
        g.gridx = 0;
        g.gridy = 0;
        g.weightx = 1.0;
        simToggleBtn = new UiTheme.ActionButton(
                "Bắt đầu mô phỏng", UiTheme.SUCCESS, UiTheme.SUCCESS_HOVER, Color.WHITE, UiTheme.SUCCESS);
        simToggleBtn.setIcon(UiIcons.playIcon(14, Color.WHITE));
        simToggleBtn.addActionListener(e -> toggleSimulation());
        body.add(simToggleBtn, g);

        g.gridx = 1;
        g.weightx = 0;
        g.insets = new Insets(4, 0, 4, 0);
        JPanel speedGroup = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        speedGroup.setOpaque(false);

        speed1xBtn = createSpeedButton(1);
        speed2xBtn = createSpeedButton(2);
        speed5xBtn = createSpeedButton(5);
        speedGroup.add(speed1xBtn);
        speedGroup.add(speed2xBtn);
        speedGroup.add(speed5xBtn);
        body.add(speedGroup, g);

        // Chiến lược tính phí (Strategy Pattern)
        g.gridx = 0;
        g.gridy = 1;
        g.gridwidth = 2;
        g.weightx = 1.0;
        g.insets = new Insets(6, 0, 2, 0);
        JPanel feeRow = new JPanel(new BorderLayout(8, 0));
        feeRow.setOpaque(false);

        JLabel feeLbl = new JLabel("Biểu phí (Strategy):");
        feeLbl.setFont(UiTheme.FONT_BODY);
        feeLbl.setForeground(UiTheme.TEXT_SECONDARY);

        feeStrategyCombo = new JComboBox<>(new StrategyOption[]{
                new StrategyOption(hourlyStrategy),
                new StrategyOption(flatStrategy)
        });
        UiTheme.styleComboBox(feeStrategyCombo);
        feeStrategyCombo.addActionListener(e -> handleStrategyChange());

        feeRow.add(feeLbl, BorderLayout.WEST);
        feeRow.add(feeStrategyCombo, BorderLayout.CENTER);
        body.add(feeRow, g);

        card.add(body, BorderLayout.CENTER);
        updateSimulationControlsState();
        return card;
    }

    private UiTheme.ActionButton createSpeedButton(int factor) {
        UiTheme.ActionButton btn = new UiTheme.ActionButton(
                factor + "x", UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT, UiTheme.TEXT_PRIMARY, UiTheme.BORDER_DEFAULT);
        btn.setMargin(new Insets(6, 10, 6, 10));
        btn.addActionListener(e -> {
            simController.setSpeed(factor);
            updateSimulationControlsState();
            appendLog(simClock.getCurrentTime(), "Đã chuyển tốc độ mô phỏng sang " + factor + "x.", UiTheme.PRIMARY);
        });
        return btn;
    }

    private JPanel buildActivityPanel() {
        UiTheme.RoundedPanel card = new UiTheme.RoundedPanel(12, UiTheme.BG_SURFACE, UiTheme.BORDER_DEFAULT);
        card.setLayout(new BorderLayout(0, 6));
        card.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));

        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(UiTheme.FONT_BODY_BOLD);

        // Tab 1: Nhật ký thời gian thực
        JPanel logTab = new JPanel(new BorderLayout(0, 6));
        logTab.setOpaque(false);
        logTab.setBorder(BorderFactory.createEmptyBorder(6, 4, 2, 4));
        logPane = new JTextPane();
        logPane.setEditable(false);
        logPane.setFont(new java.awt.Font(UiTheme.MONO_FONT_NAME, java.awt.Font.PLAIN, 11));
        logPane.setBackground(UiTheme.BG_SUBTLE);
        logPane.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        logDoc = logPane.getStyledDocument();

        JScrollPane logScroll = new JScrollPane(logPane);
        logScroll.setBorder(BorderFactory.createLineBorder(UiTheme.BORDER_LIGHT, 1));
        logTab.add(logScroll, BorderLayout.CENTER);

        JPanel logFooter = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 2));
        logFooter.setOpaque(false);
        UiTheme.ActionButton clearLogBtn = new UiTheme.ActionButton(
                "Xóa nhật ký", UiTheme.BG_SURFACE, UiTheme.BG_CANVAS, UiTheme.TEXT_SECONDARY, UiTheme.BORDER_DEFAULT);
        clearLogBtn.setMargin(new Insets(4, 10, 4, 10));
        clearLogBtn.addActionListener(e -> logPane.setText(""));
        logFooter.add(clearLogBtn);
        logTab.add(logFooter, BorderLayout.SOUTH);

        // Tab 2: Lịch sử phiên gửi xe đã hoàn thành (SQLite)
        String[] columns = {"Biển số", "Loại", "Ô", "Thời lượng", "Phí", "Giờ ra"};
        historyTableModel = new DefaultTableModel(columns, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        JTable historyTable = new JTable(historyTableModel);
        historyTable.setFont(UiTheme.FONT_CAPTION);
        historyTable.setRowHeight(24);
        historyTable.getTableHeader().setFont(UiTheme.FONT_CAPTION);
        historyTable.setFillsViewportHeight(true);

        JScrollPane tableScroll = new JScrollPane(historyTable);
        tableScroll.setBorder(BorderFactory.createLineBorder(UiTheme.BORDER_LIGHT, 1));

        tabs.addTab("Nhật ký thời gian thực", logTab);
        tabs.addTab("Lịch sử trả xe", tableScroll);

        card.add(tabs, BorderLayout.CENTER);
        return card;
    }

    // --------------------------------------------------------- User Actions

    private void fillRandomPlate() {
        VehicleOption selected = (VehicleOption) vehicleTypeCombo.getSelectedItem();
        SpotSize size = selected != null ? selected.size : SpotSize.MEDIUM;
        plateField.setText(VehicleFactory.randomLicensePlate(size));
        plateField.requestFocusInWindow();
    }

    private void handleManualCheckIn() {
        String rawPlate = plateField.getText().trim().toUpperCase();
        if (rawPlate.isEmpty()) {
            showFeedback("Vui lòng nhập biển số xe trước khi Check-in.", UiTheme.DANGER);
            plateField.requestFocusInWindow();
            return;
        }

        VehicleOption selected = (VehicleOption) vehicleTypeCombo.getSelectedItem();
        SpotSize size = selected != null ? selected.size : SpotSize.MEDIUM;
        Vehicle vehicle = switch (size) {
            case SMALL -> new Motorcycle(rawPlate);
            case LARGE -> new Truck(rawPlate);
            case MEDIUM -> new Car(rawPlate);
        };

        LocalDateTime entryTime = simClock.getCurrentTime();
        try {
            boolean ok = parkingService.checkIn(vehicle, entryTime);
            if (ok) {
                plateField.setText("");
                showFeedback("Đã nhận xe " + rawPlate + " vào bãi lúc " + entryTime.format(LOG_TIME_FMT) + ".", UiTheme.SUCCESS);
            } else {
                showFeedback("Bãi đã đầy — không còn ô trống phù hợp cho xe " + rawPlate + ".", UiTheme.DANGER);
            }
        } catch (IllegalStateException | IllegalArgumentException ex) {
            showFeedback(ex.getMessage(), UiTheme.DANGER);
        }
    }

    private void handleQuickCheckOut() {
        String query = quickCheckoutField.getText().trim().toUpperCase();
        if (query.isEmpty()) {
            showFeedback("Nhập mã ô (VD: F1-01) hoặc biển số xe cần trả.", UiTheme.DANGER);
            quickCheckoutField.requestFocusInWindow();
            return;
        }

        String targetSpotId = resolveSpotIdForCheckOut(query);
        if (targetSpotId == null) {
            showFeedback("Không tìm thấy xe hoặc ô đang đỗ khớp với \"" + query + "\".", UiTheme.DANGER);
            return;
        }

        try {
            ParkingSession closed = parkingService.checkOut(targetSpotId, simClock.getCurrentTime());
            quickCheckoutField.setText("");
            showFeedback(String.format("Đã trả xe %s tại ô %s — Cước: %s",
                    closed.getLicensePlate(), closed.getSpotId(),
                    UiTheme.formatVnd(closed.getFee() != null ? closed.getFee() : 0L)), UiTheme.PRIMARY);
        } catch (RuntimeException ex) {
            showFeedback(ex.getMessage(), UiTheme.DANGER);
        }
    }

    private String resolveSpotIdForCheckOut(String query) {
        for (ParkingSpot spot : parkingService.getOccupiedSpots()) {
            if (spot.getSpotId().equalsIgnoreCase(query)) {
                return spot.getSpotId();
            }
            if (spot.getCurrentVehicle() != null
                    && spot.getCurrentVehicle().getLicensePlate().equalsIgnoreCase(query)) {
                return spot.getSpotId();
            }
        }
        return null;
    }

    private void handleSpotClicked(ParkingSpot spot) {
        if (spot == null) {
            return;
        }
        if (spot.isOccupied()) {
            parkingService.getActiveSessionBySpotId(spot.getSpotId()).ifPresent(session -> {
                SpotDetailDialog dialog = new SpotDetailDialog(
                        this,
                        spot,
                        session,
                        simClock.getCurrentTime(),
                        parkingService.getFeeStrategy(),
                        () -> {
                            try {
                                ParkingSession closed = parkingService.checkOut(spot.getSpotId(), simClock.getCurrentTime());
                                showFeedback(String.format("Đã trả xe %s tại ô %s — Thu: %s",
                                        closed.getLicensePlate(), closed.getSpotId(),
                                        UiTheme.formatVnd(closed.getFee() != null ? closed.getFee() : 0L)), UiTheme.PRIMARY);
                            } catch (RuntimeException ex) {
                                showFeedback(ex.getMessage(), UiTheme.DANGER);
                            }
                        });
                dialog.setVisible(true);
            });
        } else {
            // Gợi ý nhanh loại xe tương ứng với ô trống được chọn
            for (int i = 0; i < vehicleTypeCombo.getItemCount(); i++) {
                if (vehicleTypeCombo.getItemAt(i).size == spot.getSize()) {
                    vehicleTypeCombo.setSelectedIndex(i);
                    break;
                }
            }
            showFeedback("Ô " + spot.getSpotId() + " (" + spot.getSize().getDisplayName()
                    + ") đang trống — nhập biển số để Check-in.", UiTheme.TEXT_SECONDARY);
            plateField.requestFocusInWindow();
        }
    }

    private void toggleSimulation() {
        if (simController.isRunning()) {
            simController.pause();
            appendLog(simClock.getCurrentTime(), "Đã tạm dừng mô phỏng tự động.", UiTheme.WARNING);
        } else {
            simController.start();
            appendLog(simClock.getCurrentTime(),
                    "Bắt đầu mô phỏng tự động (tốc độ " + simController.getSpeed() + "x).", UiTheme.SUCCESS);
        }
        updateSimulationControlsState();
    }

    private void handleStrategyChange() {
        StrategyOption option = (StrategyOption) feeStrategyCombo.getSelectedItem();
        if (option == null) {
            return;
        }
        parkingService.setFeeStrategy(option.strategy);
        appendLog(simClock.getCurrentTime(),
                "Đổi biểu phí: " + option.strategy.getStrategyName(), UiTheme.PRIMARY);
        showFeedback("Đang áp dụng: " + option.strategy.getStrategyName(), UiTheme.PRIMARY);
    }

    private void updateSimulationControlsState() {
        boolean running = simController.isRunning();
        int speed = simController.getSpeed();

        if (running) {
            simToggleBtn.setText("Tạm dừng mô phỏng");
            simToggleBtn.setIcon(UiIcons.pauseIcon(14, Color.WHITE));
            simToggleBtn.setColors(UiTheme.WARNING, UiTheme.WARNING_HOVER, Color.WHITE, UiTheme.WARNING);

            simStateBadge.setText("ĐANG MÔ PHỎNG · " + speed + "x");
            simStateBadge.setForeground(UiTheme.WARNING_HOVER);
            simStateBadge.setBackground(UiTheme.WARNING_SOFT);
        } else {
            simToggleBtn.setText("Bắt đầu mô phỏng");
            simToggleBtn.setIcon(UiIcons.playIcon(14, Color.WHITE));
            simToggleBtn.setColors(UiTheme.SUCCESS, UiTheme.SUCCESS_HOVER, Color.WHITE, UiTheme.SUCCESS);

            simStateBadge.setText("CHẾ ĐỘ THỦ CÔNG");
            simStateBadge.setForeground(UiTheme.TEXT_SECONDARY);
            simStateBadge.setBackground(UiTheme.BG_CANVAS);
        }

        styleSpeedButton(speed1xBtn, speed == 1);
        styleSpeedButton(speed2xBtn, speed == 2);
        styleSpeedButton(speed5xBtn, speed == 5);
    }

    private void styleSpeedButton(UiTheme.ActionButton btn, boolean active) {
        if (active) {
            btn.setColors(UiTheme.TEXT_PRIMARY, UiTheme.TEXT_PRIMARY, Color.WHITE, UiTheme.TEXT_PRIMARY);
        } else {
            btn.setColors(UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT, UiTheme.TEXT_PRIMARY, UiTheme.BORDER_DEFAULT);
        }
    }

    private void showFeedback(String message, Color color) {
        feedbackLabel.setText(message);
        feedbackLabel.setForeground(color);
    }

    // --------------------------------------------------------- Refresh & Observer

    public final void refreshAllUi() {
        clockLabel.setText(simClock.format());
        floorGridPanel.refreshAll(parkingService.getAllSpots());
        refreshStats();
        refreshHistoryTable();
    }

    private void refreshStats() {
        Stats stats = parkingService.getStats();
        if (stats == null) {
            return;
        }
        totalSpotsVal.setText(String.valueOf(stats.getTotalSpots()));
        availableSpotsVal.setText(String.valueOf(stats.getAvailableSpots()));
        occupiedSpotsVal.setText(String.valueOf(stats.getOccupiedSpots()));

        double rate = stats.getOccupancyRate();
        occupancySubVal.setText(String.format("%.1f%% lấp đầy", rate));
        int pct = (int) Math.round(rate);
        occupancyBar.setValue(Math.max(0, Math.min(100, pct)));
        occupancyBar.setForeground(pct >= 85 ? UiTheme.DANGER : (pct >= 60 ? UiTheme.WARNING : UiTheme.PRIMARY));

        revenueVal.setText(UiTheme.formatVnd(stats.getTotalRevenue()));
        servedSubVal.setText(String.format("%d lượt · TB %.0f phút",
                stats.getServedCount(), stats.getAverageDurationMinutes()));

        int rejected = stats.getRejectedCount();
        rejectedVal.setText(String.valueOf(rejected));
        rejectedVal.setForeground(rejected > 0 ? UiTheme.DANGER : UiTheme.TEXT_PRIMARY);
    }

    private void refreshHistoryTable() {
        historyTableModel.setRowCount(0);
        List<ParkingSession> history = parkingService.getHistorySessions(40);
        for (ParkingSession s : history) {
            long duration = s.getDurationMinutes(s.getExitTime());
            String feeText = s.getFee() != null ? UiTheme.formatVnd(s.getFee()) : "0 ₫";
            String exitText = s.getExitTime() != null ? s.getExitTime().format(TABLE_TIME_FMT) : "";
            historyTableModel.addRow(new Object[]{
                    s.getLicensePlate(),
                    SpotButton.formatVehicleLabel(s.getVehicleType()),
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
        if (SwingUtilities.isEventDispatchThread()) {
            task.run();
        } else {
            SwingUtilities.invokeLater(task);
        }
    }

    @Override
    public void onVehicleParked(ParkingSpot spot, ParkingSession session) {
        runOnEdt(() -> {
            floorGridPanel.refreshSpot(spot);
            refreshStats();
            appendLog(session.getEntryTime(),
                    String.format("XE VÀO  %s (%s) -> Ô %s",
                            session.getLicensePlate(),
                            SpotButton.formatVehicleLabel(session.getVehicleType()),
                            spot.getSpotId()),
                    UiTheme.SUCCESS);
        });
    }

    @Override
    public void onVehicleLeft(ParkingSpot spot, ParkingSession session) {
        runOnEdt(() -> {
            floorGridPanel.refreshSpot(spot);
            refreshStats();
            refreshHistoryTable();
            long fee = session.getFee() != null ? session.getFee() : 0L;
            long mins = session.getDurationMinutes(session.getExitTime());
            appendLog(session.getExitTime(),
                    String.format("XE RA   %s rời %s (%s) · Thu %s",
                            session.getLicensePlate(),
                            spot.getSpotId(),
                            UiTheme.formatDuration(mins),
                            UiTheme.formatVnd(fee)),
                    UiTheme.PRIMARY);
        });
    }

    @Override
    public void onLotFull(Vehicle rejectedVehicle) {
        runOnEdt(() -> {
            refreshStats();
            appendLog(simClock.getCurrentTime(),
                    String.format("BÃI ĐẦY Từ chối xe %s (%s) — hết ô cỡ %s+",
                            rejectedVehicle.getLicensePlate(),
                            SpotButton.formatVehicleLabel(rejectedVehicle.getVehicleType()),
                            rejectedVehicle.requiredSize().name()),
                    UiTheme.DANGER);
        });
    }

    @Override
    public void onClockTick(LocalDateTime currentTime) {
        runOnEdt(() -> {
            clockLabel.setText(simClock.format());
            refreshStats();
        });
    }

    private record VehicleOption(String label, SpotSize size) {
        @Override
        public String toString() {
            return label;
        }
    }

    private record StrategyOption(FeeStrategy strategy) {
        @Override
        public String toString() {
            return strategy.getStrategyName();
        }
    }
}
