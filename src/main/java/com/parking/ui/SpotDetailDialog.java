package com.parking.ui;

import com.parking.factory.VehicleFactory;
import com.parking.model.HardwareDeviceType;
import com.parking.model.OperatorRole;
import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.PaymentMethod;
import com.parking.model.Receipt;
import com.parking.model.SpotSize;
import com.parking.model.SpotStatus;
import com.parking.model.Subscription;
import com.parking.model.Vehicle;
import com.parking.service.BillingCalculator;
import com.parking.service.ParkingService;
import com.parking.service.SimClock;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Hộp thoại điều khiển chuyên sâu cho một ô đỗ:
 * - Hỗ trợ chuyển động mượt giữa nhiều xe máy trong cùng 1 ô Multi-slot (cập nhật động toàn bộ thông tin & nút)
 * - Cho phép Check-in trực tiếp vào ô trống, Khóa bảo trì (tự khóa nếu đang ECO), Vehicle Lock, Sạc EV, Pay-on-Foot, Đổi ô & In Biên lai
 * - Bắt an toàn mọi ngoại lệ nếu mô phỏng tự check-out xe trong lúc dialog đang mở.
 */
public class SpotDetailDialog extends JDialog {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss - dd/MM/yyyy");

    private record SessionChoice(ParkingSession session) {
        @Override
        public String toString() {
            return session.getLicensePlate() + " (" + SpotButton.formatVehicleLabel(session.getVehicleType())
                    + " · " + session.getTicketCode() + ")";
        }
    }

    private final ParkingService parkingService;
    private final ParkingSpot spot;
    private final SimClock simClock;
    private final LocalDateTime fallbackTime;
    private final Runnable onChanged;

    private JComboBox<SessionChoice> sessionSelector;
    private JLabel ticketVal;
    private JLabel plateVal;
    private JLabel typeVal;
    private JLabel cardVal;
    private JLabel timeVal;
    private JLabel stateVal;
    private JLabel evVal;
    private JLabel pofVal;
    private JComboBox<PaymentMethod> paymentCombo;
    private JComboBox<String> voucherCombo;
    private JCheckBox lostTicketCheck;
    private JLabel feePreviewLabel;
    private UiTheme.ActionButton lockBtn;
    private UiTheme.ActionButton evBtn;
    private UiTheme.ActionButton pofBtn;

    public SpotDetailDialog(JFrame owner,
                            ParkingService parkingService,
                            ParkingSpot spot,
                            LocalDateTime currentTime,
                            Runnable onChanged) {
        this(owner, parkingService, spot, null, currentTime, onChanged);
    }

    public SpotDetailDialog(JFrame owner,
                            ParkingService parkingService,
                            ParkingSpot spot,
                            SimClock simClock,
                            Runnable onChanged) {
        this(owner, parkingService, spot, simClock, simClock.getCurrentTime(), onChanged);
    }

    private SpotDetailDialog(JFrame owner,
                             ParkingService parkingService,
                             ParkingSpot spot,
                             SimClock simClock,
                             LocalDateTime fallbackTime,
                             Runnable onChanged) {
        super(owner, "Chi tiết & Vận hành Ô " + spot.getSpotId(), true);
        this.parkingService = parkingService;
        this.spot = spot;
        this.simClock = simClock;
        this.fallbackTime = fallbackTime;
        this.onChanged = onChanged;

        getContentPane().setBackground(UiTheme.BG_SURFACE);
        List<ParkingSession> sessions = parkingService.getActiveSessionsBySpotId(spot.getSpotId());
        if (sessions.isEmpty()) {
            buildEmptySpotUi(owner);
        } else {
            buildOccupiedSpotUi(owner, sessions);
        }
        pack();
        setMinimumSize(new Dimension(560, sessions.isEmpty() ? 420 : 510));
        setLocationRelativeTo(owner);
    }

    private LocalDateTime now() {
        return simClock != null ? simClock.getCurrentTime() : fallbackTime;
    }

    private String formatSpotHardwareSummary(ParkingSpot s) {
        StringBuilder sb = new StringBuilder();
        if (s.hasEvCharger()) {
            sb.append(s.isEvFastDcCharger() ? "Trụ sạc nhanh DC 60kW" : "Trụ sạc EV AC 22kW");
        }
        if (s.hasFloorLock()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("Khóa gập (").append(s.isFloorLockRaised() ? "Đang dựng" : "Đã hạ").append(")");
        }
        if (s.hasPgsCamera()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("Camera PGS LED");
        }
        return sb.length() == 0 ? "Chỉ cảm biến Ram dốc / Không lắp thiết bị ô" : sb.toString();
    }

    private long estimateSpotDeviceCost(boolean ev, boolean dc, boolean lock, boolean pgs) {
        var cfg = parkingService.getHardwareConfig();
        long total = 0L;
        if (ev) total += cfg.getUnitCapex(dc ? HardwareDeviceType.EV_CHARGER_DC_FAST : HardwareDeviceType.EV_CHARGER_AC);
        if (lock) total += cfg.getUnitCapex(HardwareDeviceType.SMART_FLOOR_LOCK);
        if (pgs) total += cfg.getUnitCapex(HardwareDeviceType.PGS_SPOT_CAMERA);
        return total;
    }

    private void buildEmptySpotUi(JFrame owner) {
        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(UiTheme.BG_SURFACE);
        root.setBorder(BorderFactory.createEmptyBorder(16, 18, 14, 18));

        JLabel title = new JLabel("Ô " + spot.getSpotId() + " · Tầng " + spot.getFloor()
                + " (" + spot.getZoneType().getDisplayName() + ")");
        title.setFont(UiTheme.FONT_TITLE);
        title.setForeground(UiTheme.TEXT_PRIMARY);
        root.add(title, BorderLayout.NORTH);

        UiTheme.RoundedPanel card = new UiTheme.RoundedPanel(10, UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT);
        card.setLayout(new GridLayout(0, 2, 10, 8));
        card.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
        addInfoRow(card, "Trạng thái:", spot.getStatus().getDisplayName());
        addInfoRow(card, "Kích cỡ ô:", spot.getSize().getDisplayName());
        addInfoRow(card, "Thiết bị tại ô:", formatSpotHardwareSummary(spot));
        if (spot.getDedicatedPlate() != null) {
            addInfoRow(card, "Chủ sở hữu VIP:", spot.getDedicatedPlate());
        }
        if (spot.getReservedForPlate() != null) {
            addInfoRow(card, "Đang giữ chỗ cho:", spot.getReservedForPlate());
        }

        // Khối lắp/gỡ thiết bị trực tiếp tại ô (tính năng B2B Configurator)
        UiTheme.RoundedPanel hwCard = new UiTheme.RoundedPanel(10, UiTheme.BG_SUBTLE, UiTheme.BORDER_DEFAULT);
        hwCard.setLayout(new BorderLayout(0, 6));
        hwCard.setBorder(BorderFactory.createEmptyBorder(10, 14, 10, 14));
        JLabel hwTitle = new JLabel("Lắp / Gỡ thiết bị tại ô " + spot.getSpotId() + " (Đồng bộ SQLite & BOM)");
        hwTitle.setFont(UiTheme.FONT_BODY_BOLD);
        hwTitle.setForeground(UiTheme.PRIMARY);
        hwCard.add(hwTitle, BorderLayout.NORTH);

        JPanel checks = new JPanel(new GridLayout(2, 2, 8, 4));
        checks.setOpaque(false);
        JCheckBox evChk = new JCheckBox("Trụ sạc EV (AC 22kW)", spot.hasEvCharger());
        JCheckBox dcChk = new JCheckBox("Sạc nhanh DC 60kW", spot.isEvFastDcCharger());
        JCheckBox lockChk = new JCheckBox("Khóa gập mặt đất", spot.hasFloorLock());
        JCheckBox pgsChk = new JCheckBox("Camera PGS + LED", spot.hasPgsCamera());
        for (JCheckBox cb : new JCheckBox[]{evChk, dcChk, lockChk, pgsChk}) {
            cb.setOpaque(false);
            cb.setFont(UiTheme.FONT_CAPTION);
        }
        boolean allowDc = spot.getSize() != SpotSize.SMALL;
        dcChk.setEnabled(allowDc && evChk.isSelected());
        if (!allowDc) {
            dcChk.setToolTipText("Sạc nhanh DC 60kW chỉ lắp cho ô Ô tô/Xe lớn (MEDIUM/LARGE)");
        }
        evChk.addActionListener(e -> {
            if (!evChk.isSelected()) dcChk.setSelected(false);
            dcChk.setEnabled(allowDc && evChk.isSelected());
        });
        checks.add(evChk);
        checks.add(dcChk);
        checks.add(lockChk);
        checks.add(pgsChk);
        hwCard.add(checks, BorderLayout.CENTER);

        JPanel hwFooter = new JPanel(new BorderLayout(8, 0));
        hwFooter.setOpaque(false);
        JLabel capexDiffLbl = new JLabel("Thay đổi chi phí ô: 0 ₫");
        capexDiffLbl.setFont(UiTheme.FONT_CAPTION);
        capexDiffLbl.setForeground(UiTheme.TEXT_SECONDARY);
        long oldCost = estimateSpotDeviceCost(spot.hasEvCharger(), spot.isEvFastDcCharger(), spot.hasFloorLock(), spot.hasPgsCamera());
        Runnable updateDiff = () -> {
            long nextCost = estimateSpotDeviceCost(evChk.isSelected(), dcChk.isSelected(), lockChk.isSelected(), pgsChk.isSelected());
            long diff = nextCost - oldCost;
            capexDiffLbl.setText(String.format("Chênh lệch CAPEX ô: %s%s", diff > 0 ? "+" : "", UiTheme.formatVnd(diff)));
            capexDiffLbl.setForeground(diff > 0 ? UiTheme.WARNING_HOVER : (diff < 0 ? UiTheme.SUCCESS : UiTheme.TEXT_SECONDARY));
        };
        evChk.addActionListener(e -> updateDiff.run());
        dcChk.addActionListener(e -> updateDiff.run());
        lockChk.addActionListener(e -> updateDiff.run());
        pgsChk.addActionListener(e -> updateDiff.run());

        UiTheme.ActionButton saveHwBtn = new UiTheme.ActionButton(
                "Lưu thiết bị ô", UiTheme.PRIMARY, UiTheme.PRIMARY_HOVER, Color.WHITE, UiTheme.PRIMARY);
        saveHwBtn.setMargin(new java.awt.Insets(4, 10, 4, 10));
        saveHwBtn.addActionListener(e -> {
            try {
                parkingService.configureSpotHardware(
                        spot.getSpotId(),
                        evChk.isSelected(),
                        dcChk.isSelected(),
                        lockChk.isSelected(),
                        pgsChk.isSelected(),
                        now());
                if (onChanged != null) onChanged.run();
                JOptionPane.showMessageDialog(owner,
                        "Đã cập nhật thiết bị ô " + spot.getSpotId() + " và đồng bộ bảng BOM/ROI!",
                        "Thành công", JOptionPane.INFORMATION_MESSAGE);
                dispose();
            } catch (RuntimeException ex) {
                JOptionPane.showMessageDialog(owner, ex.getMessage(), "Không thể cập nhật thiết bị", JOptionPane.ERROR_MESSAGE);
            }
        });
        hwFooter.add(capexDiffLbl, BorderLayout.CENTER);
        hwFooter.add(saveHwBtn, BorderLayout.EAST);
        hwCard.add(hwFooter, BorderLayout.SOUTH);

        JPanel centerStack = new JPanel(new BorderLayout(0, 10));
        centerStack.setOpaque(false);
        centerStack.add(card, BorderLayout.NORTH);
        centerStack.add(hwCard, BorderLayout.CENTER);
        root.add(centerStack, BorderLayout.CENTER);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);

        if (spot.getStatus() == SpotStatus.AVAILABLE) {
            UiTheme.ActionButton directInBtn = new UiTheme.ActionButton(
                    "Check-in vào ô này", UiTheme.SUCCESS, UiTheme.SUCCESS_HOVER, Color.WHITE, UiTheme.SUCCESS);
            directInBtn.addActionListener(e -> handleDirectSpotCheckIn(owner));
            actions.add(directInBtn);
        }

        boolean isMaint = spot.getStatus() == SpotStatus.MAINTENANCE;
        boolean isEco = spot.getStatus() == SpotStatus.ECO_SHUTDOWN;
        UiTheme.ActionButton maintBtn = new UiTheme.ActionButton(
                isMaint ? "Mở lại ô (Hết bảo trì)" : "Khóa Bảo trì ô",
                UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT, UiTheme.TEXT_PRIMARY, UiTheme.BORDER_DEFAULT);
        if (isEco) {
            maintBtn.setEnabled(false);
            maintBtn.setToolTipText("Tầng 3 đang bật chế độ ECO — hãy tắt ECO trước khi chuyển trạng thái ô.");
        }
        maintBtn.addActionListener(e -> {
            try {
                parkingService.toggleSpotMaintenance(spot.getSpotId(), !isMaint, now(),
                        isMaint ? "Hoàn tất bảo trì" : "Khóa bảo trì cảm biến/vệ sinh");
                if (onChanged != null) onChanged.run();
                dispose();
            } catch (RuntimeException ex) {
                JOptionPane.showMessageDialog(owner, ex.getMessage(), "Lỗi", JOptionPane.ERROR_MESSAGE);
            }
        });

        UiTheme.ActionButton closeBtn = new UiTheme.ActionButton(
                "Đóng", UiTheme.PRIMARY, UiTheme.PRIMARY_HOVER, Color.WHITE, UiTheme.PRIMARY);
        closeBtn.addActionListener(e -> dispose());

        actions.add(maintBtn);
        actions.add(closeBtn);
        root.add(actions, BorderLayout.SOUTH);
        setContentPane(root);
    }

    private void handleDirectSpotCheckIn(JFrame owner) {
        String defaultPlate = spot.getDedicatedPlate() != null
                ? spot.getDedicatedPlate()
                : VehicleFactory.randomLicensePlate(spot.getSize(), spot.hasEvCharger());
        String defaultCard = "";
        boolean defaultEv = spot.hasEvCharger();
        if (spot.getDedicatedPlate() != null) {
            Subscription vipSub = parkingService.findSubscriptionByPlate(spot.getDedicatedPlate()).orElse(null);
            if (vipSub != null) {
                defaultCard = vipSub.getCardId();
                defaultEv = vipSub.isElectric();
            }
        }
        JTextField plateTf = new JTextField(defaultPlate);
        JTextField cardTf = new JTextField(defaultCard);
        JCheckBox evChk = new JCheckBox("Xe chạy điện (EV)", defaultEv);
        Object[] msg = {
                "Check-in trực tiếp vào ô " + spot.getSpotId() + " (" + spot.getSize().getDisplayName() + ")",
                "Biển số xe:", plateTf,
                "Mã thẻ 2FA / Booking (nếu là Cư dân/VIP/Đặt chỗ):", cardTf,
                evChk
        };
        int opt = JOptionPane.showConfirmDialog(owner, msg, "Check-in chỉ định ô " + spot.getSpotId(), JOptionPane.OK_CANCEL_OPTION);
        if (opt != JOptionPane.OK_OPTION || plateTf.getText().isBlank()) return;
        try {
            Vehicle v = VehicleFactory.createVehicle(spot.getSize(), plateTf.getText().trim(), evChk.isSelected());
            String code = cardTf.getText().trim();
            String booking = code.toUpperCase().startsWith("BK-") ? code : null;
            String card = (booking == null && !code.isEmpty()) ? code : null;
            ParkingService.CheckInOutcome out = parkingService.checkInDetailed(new ParkingService.CheckInRequest(
                    v, now(), card, booking, spot.getSpotId(), false, true));
            if (out.success()) {
                if (onChanged != null) onChanged.run();
                dispose();
            } else {
                JOptionPane.showMessageDialog(owner, out.message(), "Không thể Check-in", JOptionPane.WARNING_MESSAGE);
            }
        } catch (RuntimeException ex) {
            JOptionPane.showMessageDialog(owner, ex.getMessage(), "Lỗi nhập liệu", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void buildOccupiedSpotUi(JFrame owner, List<ParkingSession> sessions) {
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(UiTheme.BG_SURFACE);
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 12, 16));

        JPanel header = new JPanel(new BorderLayout(10, 6));
        header.setOpaque(false);
        JLabel title = new JLabel("Ô " + spot.getSpotId() + " · Tầng " + spot.getFloor()
                + " (" + spot.getZoneType().getDisplayName() + ")");
        title.setFont(UiTheme.FONT_TITLE);
        title.setForeground(UiTheme.TEXT_PRIMARY);
        header.add(title, BorderLayout.WEST);

        if (sessions.size() > 1) {
            SessionChoice[] choices = sessions.stream().map(SessionChoice::new).toArray(SessionChoice[]::new);
            sessionSelector = new JComboBox<>(choices);
            UiTheme.styleComboBox(sessionSelector);
            JPanel selWrap = new JPanel(new BorderLayout(8, 0));
            selWrap.setOpaque(false);
            JLabel selLbl = new JLabel("Ô Multi-slot (" + sessions.size() + "/3 xe máy) — Chọn xe:");
            selLbl.setFont(UiTheme.FONT_BODY_BOLD);
            selLbl.setForeground(UiTheme.PRIMARY);
            selWrap.add(selLbl, BorderLayout.WEST);
            selWrap.add(sessionSelector, BorderLayout.CENTER);
            header.add(selWrap, BorderLayout.SOUTH);
        }
        root.add(header, BorderLayout.NORTH);

        UiTheme.RoundedPanel detailsCard = new UiTheme.RoundedPanel(10, UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT);
        detailsCard.setLayout(new GridLayout(0, 2, 10, 6));
        detailsCard.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));

        ticketVal = addDynamicRow(detailsCard, "Mã vé / Phiên:");
        plateVal = addDynamicRow(detailsCard, "Biển kiểm soát:");
        typeVal = addDynamicRow(detailsCard, "Loại xe & Nhóm khách:");
        cardVal = addDynamicRow(detailsCard, "Thẻ 2FA / Đặt chỗ:");
        timeVal = addDynamicRow(detailsCard, "Giờ vào & Thời lượng:");
        stateVal = addDynamicRow(detailsCard, "Trạng thái phiên:");
        evVal = addDynamicRow(detailsCard, "Trạm sạc EV:");
        pofVal = addDynamicRow(detailsCard, "Pay-on-Foot:");

        paymentCombo = new JComboBox<>(PaymentMethod.values());
        UiTheme.styleComboBox(paymentCombo);

        voucherCombo = new JComboBox<>(new String[]{"Không áp Voucher", "MALL2H (Miễn 2h TTTM)", "CINEMA50 (Giảm 50%)", "QR15 (Ưu đãi QR -5k)"});
        UiTheme.styleComboBox(voucherCombo);

        lostTicketCheck = new JCheckBox("Khách báo Mất thẻ/vé (+phụ thu)");
        lostTicketCheck.setOpaque(false);
        lostTicketCheck.setFont(UiTheme.FONT_BODY);

        feePreviewLabel = new JLabel();
        feePreviewLabel.setFont(UiTheme.FONT_SECTION);
        feePreviewLabel.setForeground(UiTheme.PRIMARY);

        detailsCard.add(new JLabel("Phương thức TT:"));
        detailsCard.add(paymentCombo);
        detailsCard.add(new JLabel("Mã Voucher TTTM:"));
        detailsCard.add(voucherCombo);
        detailsCard.add(lostTicketCheck);
        detailsCard.add(feePreviewLabel);

        root.add(detailsCard, BorderLayout.CENTER);

        // Thanh hành động
        JPanel bottomWrap = new JPanel(new BorderLayout(0, 8));
        bottomWrap.setOpaque(false);

        JPanel opsRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        opsRow.setOpaque(false);

        lockBtn = new UiTheme.ActionButton(
                "Bật Vehicle Lock", UiTheme.WARNING_SOFT, UiTheme.BORDER_LIGHT, UiTheme.WARNING_HOVER, UiTheme.WARNING);
        lockBtn.addActionListener(e -> {
            try {
                ParkingSession cur = getSelectedSession(sessions);
                parkingService.toggleVehicleLock(cur.getLicensePlate(), !cur.isVehicleLocked(), now(),
                        cur.isVehicleLocked() ? "Admin xác minh mở khóa xe" : "Bật khóa chống trộm cổng ra");
                if (onChanged != null) onChanged.run();
                dispose();
            } catch (SecurityException ex) {
                JOptionPane.showMessageDialog(owner, ex.getMessage()
                        + "\nVui lòng chuyển sang quyền Quản trị viên (Admin) trên thanh tiêu đề!",
                        "Thiếu quyền ADMIN", JOptionPane.WARNING_MESSAGE);
            } catch (RuntimeException ex) {
                JOptionPane.showMessageDialog(owner, ex.getMessage(), "Thông báo", JOptionPane.WARNING_MESSAGE);
            }
        });
        opsRow.add(lockBtn);

        evBtn = new UiTheme.ActionButton(
                "Quẹt thẻ sạc EV", new Color(0xEC, 0xFE, 0xFF), UiTheme.PRIMARY_SOFT, new Color(0x08, 0x91, 0xB2), new Color(0x06, 0xB6, 0xD4));
        evBtn.addActionListener(e -> {
            try {
                parkingService.swipeEvChargingCard(spot.getSpotId(), now());
                if (onChanged != null) onChanged.run();
                dispose();
            } catch (RuntimeException ex) {
                JOptionPane.showMessageDialog(owner, ex.getMessage(), "Thông báo", JOptionPane.WARNING_MESSAGE);
            }
        });
        opsRow.add(evBtn);

        pofBtn = new UiTheme.ActionButton(
                "Pay-on-Foot (Chốt phí)", UiTheme.BG_SUBTLE, UiTheme.PRIMARY_SOFT, UiTheme.PRIMARY, UiTheme.BORDER_DEFAULT);
        pofBtn.addActionListener(e -> {
            try {
                ParkingSession cur = getSelectedSession(sessions);
                long frozen = parkingService.payOnFoot(cur.getLicensePlate(),
                        (PaymentMethod) paymentCombo.getSelectedItem(), parseVoucherCode(), now());
                JOptionPane.showMessageDialog(owner,
                        "Đã chốt & thanh toán Pay-on-Foot (" + UiTheme.formatVnd(frozen) + ") cho " + cur.getLicensePlate()
                                + ".\nKhách có 15 phút ân hạn ra cổng không phát sinh thêm giờ!",
                        "Pay-on-Foot", JOptionPane.INFORMATION_MESSAGE);
                if (onChanged != null) onChanged.run();
                dispose();
            } catch (RuntimeException ex) {
                JOptionPane.showMessageDialog(owner, ex.getMessage(), "Không thể thanh toán trước", JOptionPane.WARNING_MESSAGE);
            }
        });
        opsRow.add(pofBtn);

        UiTheme.ActionButton relocateBtn = new UiTheme.ActionButton(
                "Đổi ô đỗ", UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT, UiTheme.TEXT_PRIMARY, UiTheme.BORDER_DEFAULT);
        relocateBtn.addActionListener(e -> {
            ParkingSession cur = getSelectedSession(sessions);
            String targetId = JOptionPane.showInputDialog(owner, "Nhập mã ô trống cần chuyển xe " + cur.getLicensePlate() + " tới (VD: F2-05):");
            if (targetId != null && !targetId.isBlank()) {
                try {
                    parkingService.relocateVehicle(spot.getSpotId(), cur.getLicensePlate(), targetId.trim(), now(), "Nhân viên điều chuyển ô");
                    if (onChanged != null) onChanged.run();
                    dispose();
                } catch (RuntimeException ex) {
                    JOptionPane.showMessageDialog(owner, ex.getMessage(), "Không thể chuyển ô", JOptionPane.ERROR_MESSAGE);
                }
            }
        });
        opsRow.add(relocateBtn);

        JPanel mainActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        mainActions.setOpaque(false);

        UiTheme.ActionButton closeBtn = new UiTheme.ActionButton(
                "Đóng", UiTheme.BG_SURFACE, UiTheme.BG_CANVAS, UiTheme.TEXT_PRIMARY, UiTheme.BORDER_DEFAULT);
        closeBtn.addActionListener(e -> dispose());

        UiTheme.ActionButton checkoutBtn = new UiTheme.ActionButton(
                "Trả xe & Xuất Biên lai", UiTheme.DANGER, UiTheme.DANGER_HOVER, Color.WHITE, UiTheme.DANGER);
        checkoutBtn.addActionListener(e -> handleCheckOut(owner, getSelectedSession(sessions)));

        mainActions.add(closeBtn);
        mainActions.add(checkoutBtn);

        bottomWrap.add(opsRow, BorderLayout.NORTH);
        bottomWrap.add(mainActions, BorderLayout.SOUTH);
        root.add(bottomWrap, BorderLayout.SOUTH);
        setContentPane(root);

        // Nạp dữ liệu & gắn listener cập nhật động khi đổi xe trong ô Multi-slot!
        Runnable bindSessionUi = () -> bindSessionDetails(getSelectedSession(sessions));
        Runnable refreshPreview = () -> updateFeePreview(getSelectedSession(sessions));
        if (sessionSelector != null) {
            sessionSelector.addActionListener(e -> bindSessionUi.run());
        }
        voucherCombo.addActionListener(e -> refreshPreview.run());
        lostTicketCheck.addActionListener(e -> refreshPreview.run());
        paymentCombo.addActionListener(e -> refreshPreview.run());
        bindSessionUi.run();
    }

    private void bindSessionDetails(ParkingSession cur) {
        ticketVal.setText(cur.getTicketCode() + " (#" + cur.getSessionId() + ")");
        plateVal.setText(cur.getLicensePlate() + (cur.isVehicleLocked() ? "  [VEHICLE LOCK]" : ""));
        plateVal.setForeground(cur.isVehicleLocked() ? UiTheme.DANGER : UiTheme.TEXT_PRIMARY);
        typeVal.setText(SpotButton.formatVehicleLabel(cur.getVehicleType()) + " · " + cur.getCustomerType().getDisplayName());
        cardVal.setText(cur.getCardId() != null ? cur.getCardId() : "Vé vãng lai");
        timeVal.setText(cur.getEntryTime().format(TIME_FMT) + " (" + UiTheme.formatDuration(cur.getDurationMinutes(now())) + ")");
        stateVal.setText(cur.getState().getDisplayName()
                + (cur.getViolationType() != null ? " · " + cur.getViolationType() : ""));

        if (cur.isElectric() || spot.hasEvCharger()) {
            evVal.setText(cur.isEvCardSwiped()
                    ? String.format("Đang sạc · Pin %.0f%% · %.2f kWh · Idle %dp",
                    cur.getEvCurrentBatteryPct(), cur.getEvKwhDelivered(), cur.getEvIdleMinutes(now()))
                    : "Chưa quẹt thẻ trụ sạc EV");
        } else {
            evVal.setText("Không áp dụng");
        }

        pofVal.setText(cur.getPaidAt() != null
                ? "Đã chốt " + UiTheme.formatVnd(cur.getPayOnFootPaidAmount()) + " lúc " + cur.getPaidAt().format(TIME_FMT)
                : "Chưa thanh toán trước");

        paymentCombo.setSelectedItem(cur.getPaymentMethod());
        lostTicketCheck.setSelected(cur.isLostTicket());
        lockBtn.setText(cur.isVehicleLocked() ? "Mở Vehicle Lock (Admin)" : "Bật Vehicle Lock");
        evBtn.setVisible(cur.isElectric() && spot.hasEvCharger() && !cur.isEvCardSwiped());
        pofBtn.setVisible(cur.getPaidAt() == null);
        updateFeePreview(cur);
    }

    private void updateFeePreview(ParkingSession cur) {
        try {
            BillingCalculator.BillingResult res = parkingService.previewBill(
                    cur, now(), parseVoucherCode(), lostTicketCheck.isSelected(),
                    (PaymentMethod) paymentCombo.getSelectedItem());
            String extra = res.payOnFootDeducted() > 0 || res.depositDeducted() > 0
                    ? " (Tổng phiên " + UiTheme.formatVnd(res.totalSessionRevenue()) + ")"
                    : "";
            feePreviewLabel.setText("Thu tại cổng: " + UiTheme.formatVnd(res.totalPayable()) + extra
                    + (res.apartmentEvBill() > 0 ? " (+EV sổ " + UiTheme.formatVnd(res.apartmentEvBill()) + ")" : ""));
        } catch (RuntimeException ex) {
            feePreviewLabel.setText("Không tính được: " + ex.getMessage());
        }
    }

    private void handleCheckOut(JFrame owner, ParkingSession cur) {
        LocalDateTime exitNow = now();
        try {
            ParkingService.CheckOutOutcome out = parkingService.checkOutDetailed(new ParkingService.CheckOutRequest(
                    cur.getLicensePlate(), exitNow, null, parseVoucherCode(),
                    lostTicketCheck.isSelected(), (PaymentMethod) paymentCombo.getSelectedItem(),
                    false, parkingService.getCurrentOperatorRole(), null));

            if (out.blockedByVehicleLock()) {
                int choice = JOptionPane.showConfirmDialog(owner,
                        out.message() + "\n\nBạn có muốn thực hiện MỞ KHÓA CƯỠNG BỨC (chỉ ADMIN, ghi AuditLog)?",
                        "BÁO ĐỘNG VEHICLE LOCK", JOptionPane.YES_NO_OPTION, JOptionPane.ERROR_MESSAGE);
                if (choice == JOptionPane.YES_OPTION) {
                    if (parkingService.getCurrentOperatorRole() != OperatorRole.ADMIN) {
                        JOptionPane.showMessageDialog(owner,
                                "Vui lòng chuyển quyền sang Quản trị viên (Admin) trên thanh tiêu đề để mở cưỡng bức Vehicle Lock!",
                                "Thiếu quyền ADMIN", JOptionPane.WARNING_MESSAGE);
                        return;
                    }
                    String reason = JOptionPane.showInputDialog(owner, "Nhập lý do mở cưỡng bức (bắt buộc lưu AuditLog):", "Đã xác minh CCCD chủ xe");
                    if (reason == null || reason.isBlank()) return;
                    out = parkingService.checkOutDetailed(new ParkingService.CheckOutRequest(
                            cur.getLicensePlate(), now(), null, parseVoucherCode(),
                            lostTicketCheck.isSelected(), (PaymentMethod) paymentCombo.getSelectedItem(),
                            true, OperatorRole.ADMIN, reason));
                } else {
                    if (onChanged != null) onChanged.run();
                    return;
                }
            }

            if (out.success()) {
                dispose();
                if (onChanged != null) onChanged.run();
                if (out.receipt() != null) {
                    showReceiptDialog(owner, out.receipt());
                }
            } else {
                JOptionPane.showMessageDialog(owner, out.message(), "Không thể trả xe", JOptionPane.ERROR_MESSAGE);
            }
        } catch (RuntimeException ex) {
            JOptionPane.showMessageDialog(owner, ex.getMessage(), "Lỗi trả xe", JOptionPane.ERROR_MESSAGE);
        }
    }

    public static void showReceiptDialog(JFrame owner, Receipt receipt) {
        JTextArea area = new JTextArea(receipt.toFormattedText());
        area.setEditable(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        area.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        JScrollPane sp = new JScrollPane(area);
        sp.setPreferredSize(new Dimension(430, 320));
        JOptionPane.showMessageDialog(owner, sp, "Biên lai Thanh toán — " + receipt.getTicketCode(), JOptionPane.INFORMATION_MESSAGE);
    }

    private ParkingSession getSelectedSession(List<ParkingSession> sessions) {
        if (sessionSelector != null && sessionSelector.getSelectedItem() instanceof SessionChoice sc) {
            return sc.session();
        }
        return sessions.get(0);
    }

    private String parseVoucherCode() {
        if (voucherCombo == null) return "";
        int idx = voucherCombo.getSelectedIndex();
        return switch (idx) {
            case 1 -> "MALL2H";
            case 2 -> "CINEMA50";
            case 3 -> "QR15";
            default -> "";
        };
    }

    private JLabel addDynamicRow(JPanel panel, String labelText) {
        JLabel label = new JLabel(labelText);
        label.setFont(UiTheme.FONT_BODY);
        label.setForeground(UiTheme.TEXT_SECONDARY);
        JLabel value = new JLabel("-");
        value.setFont(UiTheme.FONT_BODY_BOLD);
        value.setForeground(UiTheme.TEXT_PRIMARY);
        panel.add(label);
        panel.add(value);
        return value;
    }

    private void addInfoRow(JPanel panel, String labelText, String valueText) {
        JLabel v = addDynamicRow(panel, labelText);
        v.setText(valueText);
    }
}
