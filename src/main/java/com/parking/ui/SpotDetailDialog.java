package com.parking.ui;

import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.Vehicle;
import com.parking.service.FeeStrategy;

import javax.swing.BorderFactory;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Hộp thoại hiển thị chi tiết phiên gửi xe khi người dùng bấm vào một ô đang có xe,
 * cho phép xem cước tạm tính theo giờ ảo SimClock và thực hiện Check-out ngay.
 */
public class SpotDetailDialog extends JDialog {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss - dd/MM/yyyy");

    public SpotDetailDialog(
            JFrame owner,
            ParkingSpot spot,
            ParkingSession session,
            LocalDateTime currentTime,
            FeeStrategy feeStrategy,
            Runnable onConfirmCheckOut) {
        super(owner, "Chi tiết ô đỗ " + spot.getSpotId(), true);
        setLayout(new BorderLayout(0, 14));
        getContentPane().setBackground(UiTheme.BG_SURFACE);

        JPanel root = new JPanel(new BorderLayout(0, 14));
        root.setBackground(UiTheme.BG_SURFACE);
        root.setBorder(BorderFactory.createEmptyBorder(18, 20, 16, 20));

        // Tiêu đề + biểu tượng loại xe
        Vehicle vehicle = spot.getCurrentVehicle();
        JPanel header = new JPanel(new BorderLayout(10, 0));
        header.setOpaque(false);
        JLabel title = new JLabel(
                "Ô " + spot.getSpotId() + " · Tầng " + spot.getFloor(),
                UiIcons.vehicleIcon(vehicle != null ? vehicle.requiredSize() : spot.getSize(), 20, UiTheme.SPOT_OCC_ACCENT),
                JLabel.LEFT);
        title.setFont(UiTheme.FONT_TITLE);
        title.setForeground(UiTheme.TEXT_PRIMARY);
        header.add(title, BorderLayout.WEST);

        JLabel statusBadge = new JLabel("ĐANG CÓ XE");
        statusBadge.setFont(UiTheme.FONT_CAPTION);
        statusBadge.setForeground(UiTheme.SPOT_OCC_ACCENT);
        header.add(statusBadge, BorderLayout.EAST);
        root.add(header, BorderLayout.NORTH);

        // Lưới thông tin chi tiết
        UiTheme.RoundedPanel detailsCard = new UiTheme.RoundedPanel(10, UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT);
        detailsCard.setLayout(new GridLayout(0, 2, 12, 10));
        detailsCard.setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));

        long durationMin = session.getDurationMinutes(currentTime);
        long estimatedFee = 0L;
        if (vehicle != null && feeStrategy != null && !currentTime.isBefore(session.getEntryTime())) {
            estimatedFee = feeStrategy.calculateFee(session.getEntryTime(), currentTime, vehicle.requiredSize());
        }

        addInfoRow(detailsCard, "Mã phiên gửi:", "#" + session.getSessionId());
        addInfoRow(detailsCard, "Biển kiểm soát:", session.getLicensePlate());
        addInfoRow(detailsCard, "Loại phương tiện:", SpotButton.formatVehicleLabel(session.getVehicleType()));
        addInfoRow(detailsCard, "Kích cỡ ô:", spot.getSize().getDisplayName());
        addInfoRow(detailsCard, "Giờ vào bãi (ảo):", session.getEntryTime().format(TIME_FMT));
        addInfoRow(detailsCard, "Thời gian đã đỗ:", UiTheme.formatDuration(durationMin));
        addInfoRow(detailsCard, "Chiến lược phí:", feeStrategy != null ? feeStrategy.getStrategyName() : "Mặc định");
        addInfoRow(detailsCard, "Cước tạm tính:", UiTheme.formatVnd(estimatedFee));

        root.add(detailsCard, BorderLayout.CENTER);

        // Nút hành động
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        actions.setOpaque(false);

        UiTheme.ActionButton closeBtn = new UiTheme.ActionButton(
                "Đóng", UiTheme.BG_SURFACE, UiTheme.BG_CANVAS, UiTheme.TEXT_PRIMARY, UiTheme.BORDER_DEFAULT);
        closeBtn.addActionListener(e -> dispose());

        UiTheme.ActionButton checkoutBtn = new UiTheme.ActionButton(
                "Trả xe & Thu phí (" + UiTheme.formatVnd(estimatedFee) + ")",
                UiTheme.DANGER, UiTheme.DANGER_HOVER, java.awt.Color.WHITE, UiTheme.DANGER);
        checkoutBtn.setMargin(new java.awt.Insets(8, 16, 8, 16));
        checkoutBtn.addActionListener(e -> {
            dispose();
            if (onConfirmCheckOut != null) {
                onConfirmCheckOut.run();
            }
        });

        actions.add(closeBtn);
        actions.add(checkoutBtn);
        root.add(actions, BorderLayout.SOUTH);

        setContentPane(root);
        pack();
        setMinimumSize(new java.awt.Dimension(440, 320));
        setLocationRelativeTo(owner);
    }

    private void addInfoRow(JPanel panel, String labelText, String valueText) {
        JLabel label = new JLabel(labelText);
        label.setFont(UiTheme.FONT_BODY);
        label.setForeground(UiTheme.TEXT_SECONDARY);

        JLabel value = new JLabel(valueText);
        value.setFont(UiTheme.FONT_BODY_BOLD);
        value.setForeground(UiTheme.TEXT_PRIMARY);

        panel.add(label);
        panel.add(value);
    }
}
