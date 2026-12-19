package com.parking.ui;

import com.parking.factory.VehicleFactory;
import com.parking.model.AuditLogEntry;
import com.parking.model.BlacklistEntry;
import com.parking.model.CustomerType;
import com.parking.model.Incident;
import com.parking.model.Reservation;
import com.parking.model.Subscription;
import com.parking.model.Vehicle;
import com.parking.service.ParkingService;
import com.parking.service.SimClock;

import javax.swing.BorderFactory;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Trung tâm Quản trị Nghiệp vụ:
 * 1. Cư dân & VIP (Vé tháng 2FA + Vehicle Lock + Hóa đơn điện EV)
 * 2. Đặt chỗ trước (Pre-Booking & Auto-Expire No-Show)
 * 3. Trung tâm Sự cố (Incident Center) & Danh sách đen (Blacklist)
 * 4. Nhật ký Kiểm toán (AuditLog chống thất thoát nội bộ)
 */
public class OperationsHubPanel extends UiTheme.RoundedPanel {
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("HH:mm dd/MM/yy");

    private final JFrame owner;
    private final ParkingService parkingService;
    private final SimulationController simController;
    private final SimClock simClock;
    private final Runnable onDataChanged;
    private final Runnable onSwitchToCanvas;

    private DefaultTableModel subModel;
    private JTable subTable;
    private DefaultTableModel resModel;
    private JTable resTable;
    private DefaultTableModel incModel;
    private JTable incTable;
    private DefaultTableModel blModel;
    private JTable blTable;
    private DefaultTableModel auditModel;

    public OperationsHubPanel(JFrame owner,
                              ParkingService parkingService,
                              SimulationController simController,
                              SimClock simClock,
                              Runnable onDataChanged,
                              Runnable onSwitchToCanvas) {
        super(12, UiTheme.BG_SURFACE, UiTheme.BORDER_DEFAULT);
        this.owner = owner;
        this.parkingService = parkingService;
        this.simController = simController;
        this.simClock = simClock;
        this.onDataChanged = onDataChanged;
        this.onSwitchToCanvas = onSwitchToCanvas;

        setLayout(new BorderLayout(0, 6));
        setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));

        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(UiTheme.FONT_BODY_BOLD);
        tabs.addTab("Cư dân & VIP (2FA)", buildSubscriptionsTab());
        tabs.addTab("Đặt chỗ trước", buildReservationsTab());
        tabs.addTab("Sự cố & Blacklist", buildIncidentsAndBlacklistTab());
        tabs.addTab("Audit Log", buildAuditTab());

        add(tabs, BorderLayout.CENTER);
        refreshAll();
    }

    private JPanel buildSubscriptionsTab() {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(8, 4, 4, 4));

        String[] cols = {"ID", "Căn hộ", "Chủ xe", "Mã thẻ 2FA", "Biển số", "Loại", "Gói", "Ô VIP", "Hạn đến", "EV ghi sổ", "Vehicle Lock"};
        subModel = readOnlyModel(cols);
        subTable = styledTable(subModel);
        p.add(new JScrollPane(subTable), BorderLayout.CENTER);

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        bar.setOpaque(false);

        UiTheme.ActionButton driveInBtn = new UiTheme.ActionButton(
                "Cho xe chọn vào làn 2FA", UiTheme.SUCCESS, UiTheme.SUCCESS_HOVER, Color.WHITE, UiTheme.SUCCESS);
        driveInBtn.addActionListener(e -> {
            Subscription sub = getSelectedSubscription();
            if (sub == null) return;
            if (parkingService.findSessionForQuery(sub.getLicensePlate()) != null) {
                JOptionPane.showMessageDialog(owner, "Xe " + sub.getLicensePlate() + " hiện đang ở trong bãi rồi!",
                        "Xe đang đỗ", JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            Vehicle v = VehicleFactory.createVehicle(sub.getVehicleType(), sub.getLicensePlate());
            simController.spawnEnteringVehicle(v, sub.getCustomerType(), sub.getCardId(), null, true, false);
            if (onSwitchToCanvas != null) onSwitchToCanvas.run();
        });

        UiTheme.ActionButton lockBtn = new UiTheme.ActionButton(
                "Bật/Tắt Vehicle Lock", UiTheme.WARNING_SOFT, UiTheme.BORDER_LIGHT, UiTheme.WARNING_HOVER, UiTheme.WARNING);
        lockBtn.addActionListener(e -> {
            Subscription sub = getSelectedSubscription();
            if (sub == null) return;
            try {
                parkingService.toggleSubscriptionVehicleLock(sub.getSubId(), !sub.isVehicleLocked(), simClock.getCurrentTime());
                notifyRefresh();
            } catch (SecurityException ex) {
                JOptionPane.showMessageDialog(owner, ex.getMessage()
                        + "\nVui lòng chuyển sang quyền Quản trị viên (Admin) trên thanh tiêu đề!",
                        "Thiếu quyền ADMIN", JOptionPane.WARNING_MESSAGE);
            }
        });

        UiTheme.ActionButton renewBtn = new UiTheme.ActionButton(
                "Gia hạn +30 ngày", UiTheme.PRIMARY_SOFT, UiTheme.BORDER_LIGHT, UiTheme.PRIMARY, UiTheme.PRIMARY);
        renewBtn.addActionListener(e -> {
            Subscription sub = getSelectedSubscription();
            if (sub == null) return;
            parkingService.renewSubscription(sub.getSubId(), 30, simClock.getCurrentTime());
            notifyRefresh();
        });

        UiTheme.ActionButton addBtn = new UiTheme.ActionButton(
                "+ Đăng ký Cư dân mới", UiTheme.PRIMARY, UiTheme.PRIMARY_HOVER, Color.WHITE, UiTheme.PRIMARY);
        addBtn.addActionListener(e -> showAddSubscriptionDialog());

        bar.add(driveInBtn);
        bar.add(lockBtn);
        bar.add(renewBtn);
        bar.add(addBtn);
        p.add(bar, BorderLayout.SOUTH);
        return p;
    }

    private JPanel buildReservationsTab() {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(8, 4, 4, 4));

        JPanel form = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        form.setOpaque(false);
        JTextField plateTf = new JTextField(10);
        UiTheme.styleTextField(plateTf);
        plateTf.setText("30K-246.80");
        JComboBox<String> holdCombo = new JComboBox<>(new String[]{"20 phút", "30 phút", "60 phút"});
        UiTheme.styleComboBox(holdCombo);

        UiTheme.ActionButton bookBtn = new UiTheme.ActionButton(
                "+ Đặt chỗ (Ô F1-17..20)", UiTheme.PRIMARY, UiTheme.PRIMARY_HOVER, Color.WHITE, UiTheme.PRIMARY);
        bookBtn.addActionListener(e -> {
            String plate = plateTf.getText().trim();
            if (plate.isEmpty()) return;
            int mins = holdCombo.getSelectedIndex() == 0 ? 20 : (holdCombo.getSelectedIndex() == 1 ? 30 : 60);
            try {
                Reservation r = parkingService.createReservation(plate, "CAR", false, simClock.getCurrentTime(), mins);
                JOptionPane.showMessageDialog(owner, "Đặt chỗ thành công! Mã: " + r.getBookingCode()
                        + " tại ô " + r.getSpotId() + " (Cọc 20,000 ₫).", "Đặt chỗ trước", JOptionPane.INFORMATION_MESSAGE);
                plateTf.setText(VehicleFactory.randomLicensePlate(com.parking.model.SpotSize.MEDIUM));
                notifyRefresh();
            } catch (RuntimeException ex) {
                JOptionPane.showMessageDialog(owner, ex.getMessage(), "Không thể đặt chỗ", JOptionPane.ERROR_MESSAGE);
            }
        });

        UiTheme.ActionButton arriveBtn = new UiTheme.ActionButton(
                "Cho xe đặt chỗ vào hạ khóa", UiTheme.SUCCESS, UiTheme.SUCCESS_HOVER, Color.WHITE, UiTheme.SUCCESS);
        arriveBtn.addActionListener(e -> {
            int row = resTable.getSelectedRow();
            if (row < 0) {
                JOptionPane.showMessageDialog(owner, "Vui lòng chọn 1 đơn đặt chỗ đang giữ chỗ trong bảng.", "Chưa chọn", JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            long resId = Long.parseLong(String.valueOf(resModel.getValueAt(row, 0)));
            Reservation chosen = parkingService.getAllReservations().stream()
                    .filter(r -> r.getReservationId() == resId).findFirst().orElse(null);
            if (chosen == null || !chosen.isActive()) {
                JOptionPane.showMessageDialog(owner, "Đơn đặt chỗ này không còn hiệu lực (đã nhận chỗ hoặc quá hạn No-show)!",
                        "Đơn không khả dụng", JOptionPane.WARNING_MESSAGE);
                return;
            }
            Vehicle v = VehicleFactory.createVehicle(chosen.getVehicleType(), chosen.getLicensePlate());
            simController.spawnEnteringVehicle(v, CustomerType.PRE_BOOKING, chosen.getBookingCode(), chosen.getBookingCode(), false, false);
            if (onSwitchToCanvas != null) onSwitchToCanvas.run();
        });

        form.add(new JLabel("Biển số đặt trước:"));
        form.add(plateTf);
        form.add(new JLabel("Giữ chỗ:"));
        form.add(holdCombo);
        form.add(bookBtn);
        form.add(arriveBtn);
        p.add(form, BorderLayout.NORTH);

        String[] cols = {"ID", "Mã Booking", "Biển số", "Ô giữ chỗ", "Tiền cọc", "Hết hạn lúc", "Trạng thái"};
        resModel = readOnlyModel(cols);
        resTable = styledTable(resModel);
        p.add(new JScrollPane(resTable), BorderLayout.CENTER);
        return p;
    }

    private JPanel buildIncidentsAndBlacklistTab() {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(8, 4, 4, 4));

        // Trên: Trung tâm Sự cố
        JPanel incPanel = new JPanel(new BorderLayout(0, 4));
        incPanel.setOpaque(false);
        JPanel incHeader = new JPanel(new BorderLayout());
        incHeader.setOpaque(false);
        JLabel incTitle = new JLabel("Trung tâm Sự cố & Vi phạm (Vehicle Lock, Đỗ sai, EV ICEing, Anti-Passback, No-Show)");
        incTitle.setFont(UiTheme.FONT_BODY_BOLD);
        incHeader.add(incTitle, BorderLayout.WEST);

        UiTheme.ActionButton resolveBtn = new UiTheme.ActionButton(
                "✓ Đánh dấu đã xử lý", UiTheme.SUCCESS, UiTheme.SUCCESS_HOVER, Color.WHITE, UiTheme.SUCCESS);
        resolveBtn.setMargin(new java.awt.Insets(3, 8, 3, 8));
        resolveBtn.addActionListener(e -> {
            int row = incTable.getSelectedRow();
            if (row < 0) return;
            long id = Long.parseLong(String.valueOf(incModel.getValueAt(row, 0)));
            parkingService.resolveIncident(id, "Đã xác minh bởi " + parkingService.getCurrentOperatorRole().name(), simClock.getCurrentTime());
            notifyRefresh();
        });
        incHeader.add(resolveBtn, BorderLayout.EAST);
        incPanel.add(incHeader, BorderLayout.NORTH);

        incModel = readOnlyModel(new String[]{"ID", "Thời gian", "Loại sự cố", "Mức độ", "Vị trí", "Biển số", "Mô tả", "Trạng thái"});
        incTable = styledTable(incModel);
        incPanel.add(new JScrollPane(incTable), BorderLayout.CENTER);

        // Dưới: Blacklist
        JPanel blPanel = new JPanel(new BorderLayout(0, 4));
        blPanel.setOpaque(false);
        JPanel blBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        blBar.setOpaque(false);
        JTextField blPlate = new JTextField(10);
        UiTheme.styleTextField(blPlate);
        JTextField blReason = new JTextField(16);
        UiTheme.styleTextField(blReason);
        blReason.setText("Nợ phí / Vi phạm quy định");

        UiTheme.ActionButton addBlBtn = new UiTheme.ActionButton(
                "+ Chặn Blacklist", UiTheme.DANGER, UiTheme.DANGER_HOVER, Color.WHITE, UiTheme.DANGER);
        addBlBtn.setMargin(new java.awt.Insets(3, 8, 3, 8));
        addBlBtn.addActionListener(e -> {
            if (blPlate.getText().isBlank()) return;
            try {
                parkingService.addToBlacklist(blPlate.getText(), blReason.getText(), simClock.getCurrentTime());
                blPlate.setText("");
                notifyRefresh();
            } catch (RuntimeException ex) {
                JOptionPane.showMessageDialog(owner, ex.getMessage(), "Biển số không hợp lệ", JOptionPane.ERROR_MESSAGE);
            }
        });

        UiTheme.ActionButton rmBlBtn = new UiTheme.ActionButton(
                "Gỡ Blacklist", UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT, UiTheme.TEXT_PRIMARY, UiTheme.BORDER_DEFAULT);
        rmBlBtn.setMargin(new java.awt.Insets(3, 8, 3, 8));
        rmBlBtn.addActionListener(e -> {
            int row = blTable.getSelectedRow();
            if (row < 0) return;
            parkingService.removeFromBlacklist(String.valueOf(blModel.getValueAt(row, 0)), simClock.getCurrentTime());
            notifyRefresh();
        });

        blBar.add(new JLabel("Blacklist — Biển số:"));
        blBar.add(blPlate);
        blBar.add(new JLabel("Lý do:"));
        blBar.add(blReason);
        blBar.add(addBlBtn);
        blBar.add(rmBlBtn);

        blModel = readOnlyModel(new String[]{"Biển số", "Lý do chặn cổng", "Ngày thêm"});
        blTable = styledTable(blModel);
        JScrollPane blScroll = new JScrollPane(blTable);
        blScroll.setPreferredSize(new java.awt.Dimension(600, 105));
        blPanel.add(blBar, BorderLayout.NORTH);
        blPanel.add(blScroll, BorderLayout.CENTER);

        p.add(incPanel, BorderLayout.CENTER);
        p.add(blPanel, BorderLayout.SOUTH);
        return p;
    }

    private JPanel buildAuditTab() {
        JPanel p = new JPanel(new BorderLayout(0, 6));
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(8, 4, 4, 4));
        JLabel note = new JLabel("Nhật ký Kiểm toán bất biến (Mọi thao tác Mở khóa cưỡng bức, Bảo trì, ECO, Vé tháng, Xử lý sự cố)");
        note.setFont(UiTheme.FONT_CAPTION);
        note.setForeground(UiTheme.TEXT_SECONDARY);
        p.add(note, BorderLayout.NORTH);

        auditModel = readOnlyModel(new String[]{"ID", "Thời gian", "Vai trò", "Hành động", "Đối tượng", "Lý do / Chi tiết"});
        p.add(new JScrollPane(styledTable(auditModel)), BorderLayout.CENTER);
        return p;
    }

    private void showAddSubscriptionDialog() {
        JTextField apt = new JTextField("D-1001");
        JTextField holder = new JTextField("Nguyễn Văn An");
        JTextField card = new JTextField("RES-D1001");
        JTextField plate = new JTextField(VehicleFactory.randomLicensePlate(com.parking.model.SpotSize.MEDIUM));
        JComboBox<String> vType = new JComboBox<>(new String[]{"CAR", "ELECTRIC_CAR", "MOTORCYCLE", "ELECTRIC_MOTORCYCLE"});
        Object[] msg = {"Mã căn hộ:", apt, "Tên chủ xe:", holder, "Mã thẻ 2FA / eTag:", card, "Biển số:", plate, "Loại xe:", vType};
        int opt = JOptionPane.showConfirmDialog(owner, msg, "Đăng ký Vé tháng Cư dân mới", JOptionPane.OK_CANCEL_OPTION);
        if (opt == JOptionPane.OK_OPTION && !plate.getText().isBlank()) {
            String vt = String.valueOf(vType.getSelectedItem());
            boolean ev = vt.startsWith("ELECTRIC_");
            long fee = vt.contains("MOTORCYCLE") ? 120_000L : 1_400_000L;
            try {
                parkingService.addSubscription(apt.getText(), holder.getText(), card.getText(), plate.getText(),
                        vt, ev, CustomerType.RESIDENT, 1, fee, simClock.getCurrentTime().plusDays(30),
                        null, simClock.getCurrentTime());
                notifyRefresh();
            } catch (RuntimeException ex) {
                JOptionPane.showMessageDialog(owner, ex.getMessage(), "Lỗi đăng ký", JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private Subscription getSelectedSubscription() {
        int row = subTable.getSelectedRow();
        if (row < 0) {
            JOptionPane.showMessageDialog(owner, "Vui lòng chọn 1 dòng Cư dân/VIP trong bảng.", "Chưa chọn", JOptionPane.INFORMATION_MESSAGE);
            return null;
        }
        long id = Long.parseLong(String.valueOf(subModel.getValueAt(row, 0)));
        return parkingService.getAllSubscriptions().stream().filter(s -> s.getSubId() == id).findFirst().orElse(null);
    }

    public void refreshAll() {
        String selSubKey = getSelectedRowKey(subTable, subModel);
        subModel.setRowCount(0);
        for (Subscription s : parkingService.getAllSubscriptions()) {
            boolean valid = s.isValidAt(simClock.getCurrentTime());
            subModel.addRow(new Object[]{
                    s.getSubId(), s.getApartmentCode(), s.getHolderName(), s.getCardId(), s.getLicensePlate(),
                    SpotButton.formatVehicleLabel(s.getVehicleType()),
                    s.getCustomerType().getDisplayName() + (valid ? "" : " (HẾT HẠN)"),
                    s.getAssignedSpotId() != null ? s.getAssignedSpotId() : "Linh hoạt",
                    s.getValidUntil().format(FMT),
                    UiTheme.formatVnd(s.getMonthlyEvBillVnd()),
                    s.isVehicleLocked() ? "[LOCK] ĐANG KHÓA" : "Mở"
            });
        }
        restoreSelectedRowByKey(subTable, subModel, selSubKey);

        String selResKey = getSelectedRowKey(resTable, resModel);
        resModel.setRowCount(0);
        for (Reservation r : parkingService.getAllReservations()) {
            resModel.addRow(new Object[]{
                    r.getReservationId(), r.getBookingCode(), r.getLicensePlate(), r.getSpotId(),
                    UiTheme.formatVnd(r.getDepositFee()), r.getExpiresAt().format(FMT), r.getStatus().getDisplayName()
            });
        }
        restoreSelectedRowByKey(resTable, resModel, selResKey);

        String selIncKey = getSelectedRowKey(incTable, incModel);
        incModel.setRowCount(0);
        List<Incident> incs = parkingService.getRecentIncidents();
        for (Incident i : incs) {
            incModel.addRow(new Object[]{
                    i.getIncidentId(), i.getTimestamp().format(FMT), i.getType(), i.getSeverity().getDisplayName(),
                    i.getSpotId(), i.getLicensePlate(), i.getDescription(), i.isResolved() ? "Đã xử lý" : "[!] Chưa xử lý"
            });
        }
        restoreSelectedRowByKey(incTable, incModel, selIncKey);

        String selBlKey = getSelectedRowKey(blTable, blModel);
        blModel.setRowCount(0);
        for (BlacklistEntry b : parkingService.getBlacklist()) {
            blModel.addRow(new Object[]{b.getLicensePlate(), b.getReason(), b.getCreatedAt().format(FMT)});
        }
        restoreSelectedRowByKey(blTable, blModel, selBlKey);

        auditModel.setRowCount(0);
        for (AuditLogEntry a : parkingService.getRecentAuditLogs()) {
            auditModel.addRow(new Object[]{
                    a.getLogId(), a.getTimestamp().format(FMT), a.getRole().name(), a.getAction(), a.getTarget(), a.getReason()
            });
        }
    }

    private String getSelectedRowKey(JTable table, DefaultTableModel model) {
        if (table == null || model == null) return null;
        int row = table.getSelectedRow();
        if (row < 0 || row >= model.getRowCount()) return null;
        Object val = model.getValueAt(row, 0);
        return val != null ? String.valueOf(val) : null;
    }

    private void restoreSelectedRowByKey(JTable table, DefaultTableModel model, String key) {
        if (table == null || model == null || key == null) return;
        for (int r = 0; r < model.getRowCount(); r++) {
            if (key.equals(String.valueOf(model.getValueAt(r, 0)))) {
                table.setRowSelectionInterval(r, r);
                return;
            }
        }
    }

    private void notifyRefresh() {
        refreshAll();
        if (onDataChanged != null) onDataChanged.run();
    }

    private static DefaultTableModel readOnlyModel(String[] cols) {
        return new DefaultTableModel(cols, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
    }

    private static JTable styledTable(DefaultTableModel model) {
        JTable t = new JTable(model);
        t.setFont(UiTheme.FONT_CAPTION);
        t.setRowHeight(23);
        t.getTableHeader().setFont(UiTheme.FONT_CAPTION);
        t.setFillsViewportHeight(true);
        return t;
    }
}
