package com.parking.ui;

import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.SpotSize;
import com.parking.model.SpotStatus;
import com.parking.model.SpotZoneType;
import com.parking.model.Vehicle;

import javax.swing.Icon;
import javax.swing.JButton;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * Nút đại diện cho một ô đỗ xe trên lưới 60 ô (kế thừa JButton).
 * Hiển thị đầy đủ: Trạng thái (Trống / Có xe / Đặt trước / Bảo trì / Vi phạm / ECO),
 * Phân khu (EV ⚡ / VIP / ĐẶT / CƯ DÂN / HỖN HỢP), Đa sức chứa (3 xe máy/ô), Vehicle Lock và Highlight tìm kiếm.
 */
public class SpotButton extends JButton {
    private ParkingSpot spot;
    private ParkingSession primarySession;
    private boolean anySessionLocked;
    private boolean anySessionPaidOnFoot;
    private boolean hovered;
    private boolean highlighted;

    public SpotButton(ParkingSpot spot) {
        this.spot = spot;
        setPreferredSize(new Dimension(128, 88));
        setMinimumSize(new Dimension(108, 78));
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

        updateSpot(spot, java.util.List.of());
    }

    public ParkingSpot getSpot() {
        return spot;
    }

    public void setHighlighted(boolean highlighted) {
        this.highlighted = highlighted;
        repaint();
    }

    public void updateSpot(ParkingSpot spot) {
        updateSpot(spot, this.primarySession);
    }

    public void updateSpot(ParkingSpot spot, ParkingSession session) {
        updateSpot(spot, session != null ? java.util.List.of(session) : java.util.List.of());
    }

    public void updateSpot(ParkingSpot spot, java.util.List<ParkingSession> sessions) {
        this.spot = spot;
        boolean hasSessions = spot != null && spot.isOccupied() && sessions != null && !sessions.isEmpty();
        this.primarySession = hasSessions ? sessions.get(0) : null;
        this.anySessionLocked = hasSessions && sessions.stream().anyMatch(ParkingSession::isVehicleLocked);
        this.anySessionPaidOnFoot = hasSessions && sessions.stream().anyMatch(s -> s.getPaidAt() != null);
        if (spot == null) return;

        String zoneName = spot.getZoneType().getDisplayName();
        if (spot.isOccupied() && spot.getCurrentVehicle() != null) {
            Vehicle v = spot.getCurrentVehicle();
            String extra = "";
            if (spot.getParkedCount() > 1) extra += " [Multi-slot: " + spot.getParkedCount() + "/3 xe máy]";
            if (this.anySessionLocked) extra += " [VEHICLE LOCK]";
            if (this.primarySession != null && this.primarySession.isEvCardSwiped()) {
                extra += String.format(" [Sạc EV %.0f%%]", this.primarySession.getEvCurrentBatteryPct());
            }
            if (spot.getStatus() == SpotStatus.VIOLATION) extra += " [VI PHẠM: " + spot.getViolationNote() + "]";
            setToolTipText(String.format("%s (Tầng %d · %s) — %s (%s)%s. Bấm để thao tác.",
                    spot.getSpotId(), spot.getFloor(), zoneName,
                    v.getLicensePlate(), formatVehicleLabel(v.getVehicleType()), extra));
        } else if (spot.getStatus() == SpotStatus.RESERVED) {
            setToolTipText(String.format("%s (%s) — ĐÃ ĐẶT TRƯỚC cho %s (Khóa gập đang nâng).",
                    spot.getSpotId(), zoneName, spot.getReservedForPlate()));
        } else {
            setToolTipText(String.format("%s (Tầng %d · %s) — %s. Bấm để Check-in chỉ định hoặc Bảo trì.",
                    spot.getSpotId(), spot.getFloor(), zoneName, spot.getStatus().getDisplayName()));
        }
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        if (spot == null) return;
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        int w = getWidth();
        int h = getHeight();
        SpotStatus st = spot.getStatus();

        Color bg;
        Color border;
        Color primaryInk;
        Color accentStrip;

        switch (st) {
            case VIOLATION -> {
                bg = new Color(0xFE, 0xE2, 0xE2);
                border = new Color(0xB9, 0x1C, 0x1C);
                primaryInk = new Color(0x7F, 0x1D, 0x1D);
                accentStrip = new Color(0xDC, 0x26, 0x26);
            }
            case OCCUPIED -> {
                boolean isEvCharging = primarySession != null && primarySession.isEvCardSwiped() && spot.hasEvCharger();
                bg = isEvCharging ? new Color(0xE0, 0xF2, 0xFE) : (hovered ? UiTheme.SPOT_OCC_HOVER : UiTheme.SPOT_OCC_BG);
                border = isEvCharging ? new Color(0x02, 0x84, 0xC7) : UiTheme.SPOT_OCC_BORDER;
                primaryInk = isEvCharging ? new Color(0x07, 0x59, 0x85) : UiTheme.SPOT_OCC_TEXT;
                accentStrip = isEvCharging ? new Color(0x02, 0x84, 0xC7) : UiTheme.SPOT_OCC_ACCENT;
            }
            case RESERVED -> {
                bg = new Color(0xFF, 0xFB, 0xEB);
                border = new Color(0xD9, 0x77, 0x06);
                primaryInk = new Color(0x92, 0x40, 0x0E);
                accentStrip = new Color(0xF5, 0x9E, 0x0B);
            }
            case MAINTENANCE -> {
                bg = new Color(0xE2, 0xE8, 0xF0);
                border = new Color(0x64, 0x74, 0x8B);
                primaryInk = new Color(0x33, 0x41, 0x55);
                accentStrip = new Color(0x64, 0x74, 0x8B);
            }
            case ECO_SHUTDOWN -> {
                bg = new Color(0xE0, 0xF2, 0xFE);
                border = new Color(0x38, 0xBD, 0xF8);
                primaryInk = new Color(0x03, 0x69, 0xA1);
                accentStrip = new Color(0x0E, 0xA5, 0xE9);
            }
            case AVAILABLE -> {
                if (spot.getZoneType() == SpotZoneType.VIP_DEDICATED) {
                    bg = hovered ? new Color(0xED, 0xE9, 0xFE) : new Color(0xF5, 0xF3, 0xFF);
                    border = new Color(0x7C, 0x3A, 0xED);
                    primaryInk = new Color(0x5B, 0x21, 0xB6);
                    accentStrip = new Color(0x7C, 0x3A, 0xED);
                } else if (spot.getZoneType() == SpotZoneType.EV_CHARGING) {
                    bg = hovered ? new Color(0xCF, 0xFA, 0xFE) : new Color(0xEC, 0xFE, 0xFF);
                    border = new Color(0x08, 0x91, 0xB2);
                    primaryInk = new Color(0x15, 0x5E, 0x75);
                    accentStrip = new Color(0x06, 0xB6, 0xD4);
                } else if (spot.getZoneType() == SpotZoneType.RESERVED_BAY) {
                    bg = hovered ? new Color(0xFE, 0xF3, 0xC7) : new Color(0xFF, 0xFB, 0xEB);
                    border = new Color(0xD9, 0x77, 0x06);
                    primaryInk = new Color(0x92, 0x40, 0x0E);
                    accentStrip = new Color(0xF5, 0x9E, 0x0B);
                } else {
                    bg = hovered ? UiTheme.SPOT_FREE_HOVER : UiTheme.SPOT_FREE_BG;
                    border = UiTheme.SPOT_FREE_BORDER;
                    primaryInk = UiTheme.SPOT_FREE_TEXT;
                    accentStrip = UiTheme.SPOT_FREE_BORDER;
                }
            }
            default -> {
                bg = UiTheme.SPOT_FREE_BG;
                border = UiTheme.SPOT_FREE_BORDER;
                primaryInk = UiTheme.SPOT_FREE_TEXT;
                accentStrip = UiTheme.SPOT_FREE_BORDER;
            }
        }

        // Nền thẻ bo góc
        g2.setColor(bg);
        g2.fillRoundRect(1, 1, w - 3, h - 3, 10, 10);

        // Thanh trạng thái trên đỉnh
        g2.setColor(accentStrip);
        g2.fillRoundRect(8, 3, w - 17, 3, 2, 2);

        // Viền (nổi bật vàng/xanh đậm nếu đang highlight tìm kiếm)
        g2.setColor(highlighted ? UiTheme.PRIMARY : (hasFocus() ? UiTheme.PRIMARY : border));
        g2.setStroke(new BasicStroke(highlighted ? 3.0f : (hovered || hasFocus() ? 1.8f : 1.2f)));
        g2.drawRoundRect(1, 1, w - 3, h - 3, 10, 10);

        // Hàng trên: Mã ô đỗ + Nhãn khu / Icon xe
        g2.setFont(UiTheme.FONT_BODY_BOLD);
        g2.setColor(primaryInk);
        g2.drawString(spot.getSpotId(), 8, 22);

        String badge = switch (spot.getZoneType()) {
            case EV_CHARGING -> "EV";
            case VIP_DEDICATED -> "VIP";
            case RESERVED_BAY -> "ĐẶT";
            case RESIDENT_ONLY -> "CD";
            case MIXED_QUOTA -> "MIX";
            default -> "";
        };
        if (!badge.isEmpty()) {
            g2.setFont(new Font(UiTheme.UI_FONT_NAME, Font.BOLD, 9));
            FontMetrics fmB = g2.getFontMetrics();
            g2.setColor(accentStrip);
            g2.drawString(badge, w - fmB.stringWidth(badge) - 24, 21);
        }

        Vehicle v = spot.getCurrentVehicle();
        SpotSize iconSize = (spot.isOccupied() && v != null) ? v.requiredSize() : spot.getSize();
        Icon icon = UiIcons.vehicleIcon(iconSize, 14, primaryInk);
        icon.paintIcon(this, g2, w - 21, 10);

        if (spot.isOccupied() && v != null) {
            g2.setFont(UiTheme.FONT_PLATE);
            String plate = spot.getParkedCount() > 1
                    ? spot.getParkedCount() + "/3 XE MÁY"
                    : v.getLicensePlate();
            FontMetrics fmPlate = g2.getFontMetrics();
            g2.setColor(primaryInk);
            g2.drawString(plate, Math.max(6, (w - fmPlate.stringWidth(plate)) / 2), h / 2 + 6);

            String bottomText = formatVehicleLabel(v.getVehicleType());
            Color bottomColor = accentStrip;
            if (st == SpotStatus.VIOLATION) {
                String vn = spot.getViolationNote();
                bottomText = "EV_SPOT_VIOLATION".equals(vn) ? "[!] SAI Ô EV"
                        : ("RESERVED_VIOLATION".equals(vn) ? "[!] CƯỚP ĐẶT CHỖ" : "[!] VI PHẠM");
                bottomColor = UiTheme.DANGER;
            } else if (anySessionLocked) {
                bottomText = "[LOCK] CHỐNG TRỘM";
                bottomColor = UiTheme.WARNING_HOVER;
            } else if (primarySession != null && primarySession.isEvCardSwiped() && spot.hasEvCharger()) {
                int pct = (int) Math.round(primarySession.getEvCurrentBatteryPct());
                bottomText = pct >= 100 ? "[EV] ĐẦY 100% IDLE" : ("[EV] SẠC " + pct + "%");
                bottomColor = pct >= 100 ? UiTheme.WARNING_HOVER : new Color(0x02, 0x84, 0xC7);
            } else if (anySessionPaidOnFoot) {
                bottomText = "[OK] PAY-ON-FOOT";
                bottomColor = UiTheme.SUCCESS;
            } else if (primarySession != null) {
                bottomText = switch (primarySession.getCustomerType()) {
                    case RESIDENT -> "CƯ DÂN";
                    case VIP -> "VIP 24/7";
                    case PRE_BOOKING -> "ĐẶT TRƯỚC";
                    case TRANSIENT -> formatVehicleLabel(v.getVehicleType());
                };
            }

            g2.setFont(new Font(UiTheme.UI_FONT_NAME, Font.BOLD, 10));
            FontMetrics fmType = g2.getFontMetrics();
            g2.setColor(bottomColor);
            g2.drawString(bottomText, Math.max(4, (w - fmType.stringWidth(bottomText)) / 2), h - 10);
        } else if (st == SpotStatus.RESERVED) {
            g2.setFont(UiTheme.FONT_BODY_BOLD);
            String t = "ĐẶT TRƯỚC";
            FontMetrics fm = g2.getFontMetrics();
            g2.setColor(primaryInk);
            g2.drawString(t, (w - fm.stringWidth(t)) / 2, h / 2 + 4);

            g2.setFont(new Font(UiTheme.NUMERIC_FONT_NAME, Font.BOLD, 10));
            String p = spot.getReservedForPlate() != null ? spot.getReservedForPlate() : "KHÓA GẬP";
            FontMetrics fm2 = g2.getFontMetrics();
            g2.setColor(accentStrip);
            g2.drawString(p, Math.max(4, (w - fm2.stringWidth(p)) / 2), h - 10);
        } else if (st == SpotStatus.MAINTENANCE) {
            drawCenteredStatus(g2, w, h, "BẢO TRÌ", "TẠM KHÓA", primaryInk, accentStrip);
        } else if (st == SpotStatus.ECO_SHUTDOWN) {
            drawCenteredStatus(g2, w, h, "ECO OFF", "TIẾT KIỆM ĐIỆN", primaryInk, accentStrip);
        } else {
            String sub = spot.hasFloorLock() && spot.isFloorLockRaised()
                    ? (spot.getDedicatedPlate() != null ? "VIP: " + spot.getDedicatedPlate() : "KHÓA GẬP")
                    : spot.getSize().name();
            drawCenteredStatus(g2, w, h, "TRỐNG", sub, primaryInk, accentStrip);
        }

        g2.dispose();
    }

    private void drawCenteredStatus(Graphics2D g2, int w, int h, String main, String sub, Color mainCol, Color subCol) {
        g2.setFont(UiTheme.FONT_BODY_BOLD);
        FontMetrics fm = g2.getFontMetrics();
        g2.setColor(mainCol);
        g2.drawString(main, Math.max(4, (w - fm.stringWidth(main)) / 2), h / 2 + 5);

        g2.setFont(new Font(UiTheme.UI_FONT_NAME, Font.BOLD, 10));
        FontMetrics fm2 = g2.getFontMetrics();
        g2.setColor(subCol);
        g2.drawString(sub, Math.max(4, (w - fm2.stringWidth(sub)) / 2), h - 10);
    }

    public static String formatVehicleLabel(String vehicleType) {
        if (vehicleType == null) return "XE";
        return switch (vehicleType.trim().toUpperCase()) {
            case "MOTORCYCLE" -> "XE MÁY";
            case "ELECTRIC_MOTORCYCLE" -> "XE MÁY ĐIỆN";
            case "CAR" -> "Ô TÔ";
            case "ELECTRIC_CAR" -> "Ô TÔ ĐIỆN";
            case "TRUCK" -> "XE TẢI";
            default -> vehicleType;
        };
    }
}
