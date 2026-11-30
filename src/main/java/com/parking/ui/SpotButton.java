package com.parking.ui;

import com.parking.model.ParkingSpot;
import com.parking.model.SpotSize;
import com.parking.model.Vehicle;

import javax.swing.Icon;
import javax.swing.JButton;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * Nút đại diện cho một ô đỗ xe trên lưới (kế thừa JButton).
 * Trạng thái trực quan: Xanh lá khi trống, Đỏ kèm biển số xe khi có xe đỗ.
 */
public class SpotButton extends JButton {
    private ParkingSpot spot;
    private boolean hovered;

    public SpotButton(ParkingSpot spot) {
        this.spot = spot;
        setPreferredSize(new Dimension(122, 82));
        setMinimumSize(new Dimension(104, 74));
        setFocusPainted(false);
        setContentAreaFilled(false);
        setBorderPainted(false);
        setOpaque(false);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                hovered = true;
                repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hovered = false;
                repaint();
            }
        });

        updateSpot(spot);
    }

    public ParkingSpot getSpot() {
        return spot;
    }

    public void updateSpot(ParkingSpot spot) {
        this.spot = spot;
        if (spot == null) {
            return;
        }
        if (spot.isOccupied() && spot.getCurrentVehicle() != null) {
            Vehicle v = spot.getCurrentVehicle();
            setToolTipText(String.format("%s (Tầng %d · %s) — ĐANG CÓ XE: %s (%s). Bấm để xem chi tiết / trả xe.",
                    spot.getSpotId(), spot.getFloor(), spot.getSize().name(),
                    v.getLicensePlate(), formatVehicleLabel(v.getVehicleType())));
        } else {
            setToolTipText(String.format("%s (Tầng %d · %s) — TRỐNG. Bấm để chọn cỡ xe này cho Check-in.",
                    spot.getSpotId(), spot.getFloor(), spot.getSize().getDisplayName()));
        }
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        if (spot == null) {
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        int w = getWidth();
        int h = getHeight();
        boolean occupied = spot.isOccupied();
        boolean pressed = getModel().isPressed();

        Color bg = occupied
                ? (pressed ? UiTheme.SPOT_OCC_BORDER : (hovered ? UiTheme.SPOT_OCC_HOVER : UiTheme.SPOT_OCC_BG))
                : (pressed ? UiTheme.SPOT_FREE_BORDER : (hovered ? UiTheme.SPOT_FREE_HOVER : UiTheme.SPOT_FREE_BG));
        Color border = occupied ? UiTheme.SPOT_OCC_BORDER : UiTheme.SPOT_FREE_BORDER;
        Color primaryInk = occupied ? UiTheme.SPOT_OCC_TEXT : UiTheme.SPOT_FREE_TEXT;
        Color accentStrip = occupied ? UiTheme.SPOT_OCC_ACCENT : UiTheme.SPOT_FREE_BORDER;

        // Nền thẻ bo góc
        g2.setColor(bg);
        g2.fillRoundRect(1, 1, w - 3, h - 3, 10, 10);

        // Thanh trạng thái mỏng trên đỉnh ô
        g2.setColor(accentStrip);
        g2.fillRoundRect(8, 3, w - 17, 3, 2, 2);

        // Viền (dày hơn nhẹ khi hover hoặc focus)
        g2.setColor(hasFocus() ? UiTheme.PRIMARY : border);
        g2.setStroke(new BasicStroke(hovered || hasFocus() ? 1.8f : 1.2f));
        g2.drawRoundRect(1, 1, w - 3, h - 3, 10, 10);

        // Hàng trên: Mã ô đỗ bên trái + icon cỡ xe/loại xe bên phải
        g2.setFont(UiTheme.FONT_BODY_BOLD);
        g2.setColor(primaryInk);
        g2.drawString(spot.getSpotId(), 10, 23);

        Vehicle v = spot.getCurrentVehicle();
        SpotSize iconSize = (occupied && v != null) ? v.requiredSize() : spot.getSize();
        Icon icon = UiIcons.vehicleIcon(iconSize, 15, primaryInk);
        icon.paintIcon(this, g2, w - 25, 11);

        if (occupied && v != null) {
            // Biển số xe chính giữa (Consolas đậm)
            g2.setFont(UiTheme.FONT_PLATE);
            FontMetrics fmPlate = g2.getFontMetrics();
            String plate = v.getLicensePlate();
            int plateWidth = fmPlate.stringWidth(plate);
            int plateX = Math.max(8, (w - plateWidth) / 2);
            g2.setColor(UiTheme.SPOT_OCC_TEXT);
            g2.drawString(plate, plateX, h / 2 + 8);

            // Loại phương tiện nhỏ ở dưới
            g2.setFont(UiTheme.FONT_CAPTION);
            String typeLabel = formatVehicleLabel(v.getVehicleType());
            FontMetrics fmType = g2.getFontMetrics();
            int typeX = Math.max(8, (w - fmType.stringWidth(typeLabel)) / 2);
            g2.setColor(UiTheme.SPOT_OCC_ACCENT);
            g2.drawString(typeLabel, typeX, h - 11);
        } else {
            // Trạng thái TRỐNG
            g2.setFont(UiTheme.FONT_BODY_BOLD);
            String emptyText = "TRỐNG";
            FontMetrics fm = g2.getFontMetrics();
            int tx = (w - fm.stringWidth(emptyText)) / 2;
            g2.setColor(UiTheme.SPOT_FREE_TEXT);
            g2.drawString(emptyText, tx, h / 2 + 8);

            g2.setFont(UiTheme.FONT_CAPTION);
            String sizeText = spot.getSize().name();
            FontMetrics fmSize = g2.getFontMetrics();
            int sx = (w - fmSize.stringWidth(sizeText)) / 2;
            g2.setColor(UiTheme.SUCCESS);
            g2.drawString(sizeText, sx, h - 11);
        }

        g2.dispose();
    }

    public static String formatVehicleLabel(String vehicleType) {
        if (vehicleType == null) {
            return "XE";
        }
        return switch (vehicleType.trim().toUpperCase()) {
            case "MOTORCYCLE" -> "XE MÁY";
            case "CAR" -> "Ô TÔ";
            case "TRUCK" -> "XE TẢI";
            default -> vehicleType;
        };
    }
}
