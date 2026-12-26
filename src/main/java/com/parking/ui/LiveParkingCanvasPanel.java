package com.parking.ui;

import com.parking.model.CustomerType;
import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.SpotSize;
import com.parking.model.SpotStatus;
import com.parking.service.ParkingService;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.AffineTransform;
import java.util.List;
import java.util.function.Consumer;

/**
 * Màn hình Mô phỏng Digital Twin 2D trực quan (30 FPS):
 * Không dùng emoji SMP dễ vỡ chữ trên Java2D; bố cục gọn vừa laptop; không đè chữ trong ô;
 * tự động chuyển tầng khi bấm nút Demo và hiển thị chỉ dẫn ram dốc khi xe sang tầng khác.
 */
public class LiveParkingCanvasPanel extends UiTheme.RoundedPanel {
    private final ParkingService parkingService;
    private final SimulationController simController;
    private final Consumer<ParkingSpot> onSpotClicked;

    private int activeFloor = 1;
    private final UiTheme.ActionButton f1Btn;
    private final UiTheme.ActionButton f2Btn;
    private final UiTheme.ActionButton f3Btn;
    private final JLabel laneConfigBadge;
    private final JLabel telemetryLabel;
    private final CanvasSurface surface;

    public LiveParkingCanvasPanel(ParkingService parkingService,
                                  SimulationController simController,
                                  Consumer<ParkingSpot> onSpotClicked) {
        super(12, UiTheme.BG_SURFACE, UiTheme.BORDER_DEFAULT);
        this.parkingService = parkingService;
        this.simController = simController;
        this.onSpotClicked = onSpotClicked;

        this.simController.setOnAutoFocusFloor(this::focusFloor);

        setLayout(new BorderLayout(0, 6));
        setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));

        // Hàng 1: Chọn tầng gọn (không tràn bề rộng!) + badge làn đảo chiều
        JPanel topBar = new JPanel(new BorderLayout(6, 0));
        topBar.setOpaque(false);

        JPanel floorSwitcher = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        floorSwitcher.setOpaque(false);
        JLabel title = new JLabel("Digital Twin 2D:");
        title.setFont(UiTheme.FONT_BODY_BOLD);
        title.setForeground(UiTheme.TEXT_PRIMARY);
        floorSwitcher.add(title);

        f1Btn = createFloorBtn(1, "Tầng 1 (Vãng lai/EV)");
        f2Btn = createFloorBtn(2, "Tầng 2 (Ô tô/VIP/EV)");
        f3Btn = createFloorBtn(3, "Tầng 3 (Xe lớn/ECO)");
        floorSwitcher.add(f1Btn);
        floorSwitcher.add(f2Btn);
        floorSwitcher.add(f3Btn);

        laneConfigBadge = new JLabel(simController.getLaneConfigurationLabel());
        laneConfigBadge.setFont(UiTheme.FONT_CAPTION);
        laneConfigBadge.setForeground(UiTheme.PRIMARY);
        laneConfigBadge.setOpaque(true);
        laneConfigBadge.setBackground(UiTheme.PRIMARY_SOFT);
        laneConfigBadge.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));

        topBar.add(floorSwitcher, BorderLayout.WEST);
        topBar.add(laneConfigBadge, BorderLayout.EAST);

        // Hàng 2: 5 nút Demo nhanh không dùng emoji SMP gây lỗi font □
        JPanel demoStrip = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        demoStrip.setOpaque(false);
        JLabel demoLbl = new JLabel("Kịch bản nhanh:");
        demoLbl.setFont(UiTheme.FONT_CAPTION);
        demoLbl.setForeground(UiTheme.TEXT_SECONDARY);
        demoStrip.add(demoLbl);

        demoStrip.add(createDemoBtn("[2FA] Cư dân", new Color(0x0F, 0x76, 0x6E), simController::triggerDemoResident2FaAndLock));
        demoStrip.add(createDemoBtn("[EV] Sạc điện", new Color(0x02, 0x84, 0xC7), simController::triggerDemoEvCharging));
        demoStrip.add(createDemoBtn("[VIP] Khóa gập", new Color(0x7C, 0x3A, 0xED), simController::triggerDemoVipOrPreBooking));
        demoStrip.add(createDemoBtn("[!] Xe đỗ sai", UiTheme.WARNING_HOVER, simController::triggerDemoRogueViolation));
        demoStrip.add(createDemoBtn("[LOCK] Chống trộm", UiTheme.DANGER, simController::triggerDemoVehicleLockTheftBlock));

        JPanel northWrap = new JPanel(new BorderLayout(0, 5));
        northWrap.setOpaque(false);
        northWrap.add(topBar, BorderLayout.NORTH);
        northWrap.add(demoStrip, BorderLayout.SOUTH);
        add(northWrap, BorderLayout.NORTH);

        surface = new CanvasSurface();
        add(surface, BorderLayout.CENTER);

        telemetryLabel = new JLabel(simController.getLastHardwareTelemetry());
        telemetryLabel.setFont(UiTheme.FONT_CAPTION);
        telemetryLabel.setForeground(UiTheme.TEXT_SECONDARY);
        telemetryLabel.setOpaque(true);
        telemetryLabel.setBackground(UiTheme.BG_SUBTLE);
        telemetryLabel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(UiTheme.BORDER_LIGHT, 1),
                BorderFactory.createEmptyBorder(5, 8, 5, 8)));
        add(telemetryLabel, BorderLayout.SOUTH);

        updateFloorBtnStyles();
    }

    private UiTheme.ActionButton createFloorBtn(int floor, String label) {
        UiTheme.ActionButton btn = new UiTheme.ActionButton(
                label, UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT, UiTheme.TEXT_PRIMARY, UiTheme.BORDER_DEFAULT);
        btn.setFont(UiTheme.FONT_CAPTION);
        btn.setMargin(new java.awt.Insets(3, 7, 3, 7));
        btn.addActionListener(e -> {
            this.activeFloor = floor;
            updateFloorBtnStyles();
            repaintCanvas();
        });
        return btn;
    }

    private UiTheme.ActionButton createDemoBtn(String label, Color accent, Runnable action) {
        UiTheme.ActionButton btn = new UiTheme.ActionButton(
                label, UiTheme.BG_SUBTLE, UiTheme.PRIMARY_SOFT, accent, UiTheme.BORDER_DEFAULT);
        btn.setFont(UiTheme.FONT_CAPTION);
        btn.setMargin(new java.awt.Insets(3, 7, 3, 7));
        btn.addActionListener(e -> {
            action.run();
            repaintCanvas();
        });
        return btn;
    }

    private void updateFloorBtnStyles() {
        styleFloorBtn(f1Btn, activeFloor == 1);
        styleFloorBtn(f2Btn, activeFloor == 2);
        styleFloorBtn(f3Btn, activeFloor == 3);
    }

    private void styleFloorBtn(UiTheme.ActionButton btn, boolean active) {
        if (active) {
            btn.setColors(UiTheme.PRIMARY, UiTheme.PRIMARY_HOVER, Color.WHITE, UiTheme.PRIMARY);
        } else {
            btn.setColors(UiTheme.BG_SUBTLE, UiTheme.BORDER_LIGHT, UiTheme.TEXT_PRIMARY, UiTheme.BORDER_DEFAULT);
        }
    }

    public void focusFloor(int floor) {
        if (floor >= 1 && floor <= 3) {
            this.activeFloor = floor;
            updateFloorBtnStyles();
            repaintCanvas();
        }
    }

    public void repaintCanvas() {
        laneConfigBadge.setText(simController.getLaneConfigurationLabel()
                + " | Chờ Vào: " + simController.getEntryQueueCount()
                + " · Ra: " + simController.getExitQueueCount());
        telemetryLabel.setText(simController.getLastHardwareTelemetry());
        surface.repaint();
    }

    private class CanvasSurface extends JPanel {
        CanvasSurface() {
            setBackground(new Color(0x0F, 0x17, 0x2A));
            setPreferredSize(new Dimension(700, 410));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (onSpotClicked == null || getWidth() <= 0 || getHeight() <= 0) return;
                    double scaleX = getWidth() / SimulationController.CANVAS_W;
                    double scaleY = getHeight() / SimulationController.CANVAS_H;
                    double cx = e.getX() / scaleX;
                    double cy = e.getY() / scaleY;
                    List<ParkingSpot> floorSpots = parkingService.getAllSpots().stream()
                            .filter(s -> s.getFloor() == activeFloor).toList();
                    for (int i = 0; i < floorSpots.size(); i++) {
                        int row = i / 5;
                        int col = i % 5;
                        double x = 305.0 + col * 88.0;
                        double y = 102.0 + row * 74.0;
                        // Hitbox khớp 100% với khung (x, y, 80, 64)
                        if (cx >= x && cx <= x + 80.0 && cy >= y && cy <= y + 64.0) {
                            onSpotClicked.accept(floorSpots.get(i));
                            return;
                        }
                    }
                }
            });
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            double sx = getWidth() / SimulationController.CANVAS_W;
            double sy = getHeight() / SimulationController.CANVAS_H;
            g2.scale(sx, sy);

            drawRoadAndStructure(g2);
            drawGatesAndHardware(g2);
            drawFloorBays(g2);
            drawRampLedBoard(g2);
            drawMovingVehicles(g2);

            g2.dispose();
        }

        private void drawRoadAndStructure(Graphics2D g2) {
            g2.setColor(new Color(0x1E, 0x29, 0x3B));
            g2.fillRoundRect(8, 8, 984, 504, 16, 16);

            // Làn đường vào (trái) & làn đường ra (phải)
            g2.setColor(new Color(0x33, 0x41, 0x55));
            g2.fillRect(10, 125, 250, 62);
            g2.fillRect(10, 315, 250, 62);
            g2.fillRect(748, 125, 242, 62);
            g2.fillRect(748, 315, 242, 62);

            // Trục đường lưu thông bên trong hầm (lối ram dốc & đường đi)
            g2.fillRect(212, 70, 52, 415);
            g2.fillRect(748, 70, 48, 415);

            g2.setColor(new Color(0x94, 0xA3, 0xB8, 120));
            g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{10f, 8f}, 0f));
            g2.drawLine(15, 156, 212, 156);
            g2.drawLine(15, 346, 212, 346);
            g2.drawLine(796, 156, 985, 156);
            g2.drawLine(796, 346, 985, 346);

            // Khu trung tâm chứa ô đỗ
            g2.setStroke(new BasicStroke(1.5f));
            g2.setColor(new Color(0x0F, 0x17, 0x2A));
            g2.fillRoundRect(285, 66, 462, 422, 12, 12);
            g2.setColor(new Color(0x47, 0x55, 0x69));
            g2.drawRoundRect(285, 66, 462, 422, 12, 12);

            // Cổng ram dốc chỉ hướng tầng
            g2.setColor(new Color(0x1E, 0x3A, 0x8A));
            g2.fillRoundRect(214, 72, 48, 22, 5, 5);
            g2.setColor(new Color(0x93, 0xC5, 0xFD));
            g2.setFont(new Font(UiTheme.UI_FONT_NAME, Font.BOLD, 8));
            g2.drawString("RAM F1-3", 218, 86);

            g2.setFont(new Font(UiTheme.UI_FONT_NAME, Font.BOLD, 11));
            g2.setColor(new Color(0x93, 0xC5, 0xFD));
            g2.drawString("CỔNG VÀO (LPR · 2FA)", 24, 32);
            g2.drawString("CỔNG RA (THU PHÍ · LOCK)", 760, 32);

            String floorHeading = switch (activeFloor) {
                case 1 -> "TẦNG 1 · VÃNG LAI, EV & ĐẶT CHỖ (Camera PGS)";
                case 2 -> "TẦNG 2 · Ô TÔ HỖN HỢP, VIP KHÓA GẬP & SẠC EV";
                default -> "TẦNG 3 · XE LỚN, CƯ DÂN" + (parkingService.isFloor3EcoMode() ? " [ECO ĐANG BẬT]" : "");
            };
            g2.setColor(parkingService.isFloor3EcoMode() && activeFloor == 3 ? new Color(0x38, 0xBD, 0xF8) : Color.WHITE);
            g2.drawString(floorHeading, 295, 32);
        }

        private void drawGatesAndHardware(Graphics2D g2) {
            var hw = parkingService.getHardwareConfig();
            int lpr = hw.getQuantity(com.parking.model.HardwareDeviceType.LPR_CAMERA);
            int rfid = hw.getQuantity(com.parking.model.HardwareDeviceType.RFID_UHF_READER);
            int fastB = hw.getQuantity(com.parking.model.HardwareDeviceType.HIGH_SPEED_BARRIER);
            int pof = hw.getQuantity(com.parking.model.HardwareDeviceType.PAY_ON_FOOT_KIOSK);

            String entry1Sub = (lpr > 0 ? "LPR AI" : "Vé tay") + (fastB >= 1 ? " · 1.5s" : " · 6s");
            String entry2Sub = (rfid > 0 ? "UHF 2FA" : "Thẻ tay") + (lpr >= 2 ? " + LPR" : "");
            String exit1Sub = (pof > 0 ? "PoF" : "Thu tay") + (lpr >= 3 ? " + LPR" : "");

            // Trụ đọc gọn (rộng 108px, kết thúc tại x=176 — không đè lên barie 186 hay đường 212!)
            drawGateKiosk(g2, 68, 88, "LÀN 1: VÃNG LAI", entry1Sub,
                    simController.getEntryGuestScanFlash() > 0, new Color(0x38, 0xBD, 0xF8));
            drawBarrierArm(g2, 186, 126, 58, simController.getEntryGuestBarrier(), false);

            drawGateKiosk(g2, 68, 278, "LÀN 2: CƯ DÂN/VIP", entry2Sub,
                    simController.getEntryResScanFlash() > 0, new Color(0x34, 0xD3, 0x99));
            drawBarrierArm(g2, 186, 316, 58, simController.getEntryResBarrier(), false);

            drawGateKiosk(g2, 804, 88, "CỔNG RA 1", exit1Sub,
                    simController.getExitScanFlash() > 0, new Color(0x60, 0xA5, 0xFA));
            drawBarrierArm(g2, 874, 126, 58, simController.getExit1Barrier(), false);

            boolean lockAlarm = simController.getExitLockAlarmFlash() > 0;
            drawGateKiosk(g2, 804, 278, "CỔNG RA 2", lockAlarm ? "[!] LOCK CHẶN!" : "2FA + Vehicle Lock",
                    lockAlarm || simController.getExitScanFlash() > 0,
                    lockAlarm ? new Color(0xEF, 0x44, 0x44) : new Color(0xA7, 0x8B, 0xFA));
            drawBarrierArm(g2, 874, 316, 58, simController.getExit2Barrier(), lockAlarm);
        }

        private void drawGateKiosk(Graphics2D g2, int x, int y, String title, String sub, boolean flashing, Color accent) {
            g2.setColor(flashing ? accent : new Color(0x1E, 0x29, 0x3B));
            g2.fillRoundRect(x, y, 108, 30, 8, 8);
            g2.setColor(accent);
            g2.setStroke(new BasicStroke(1.4f));
            g2.drawRoundRect(x, y, 108, 30, 8, 8);

            g2.setFont(new Font(UiTheme.UI_FONT_NAME, Font.BOLD, 9));
            g2.setColor(flashing ? Color.BLACK : Color.WHITE);
            g2.drawString(title, x + 6, y + 12);
            g2.setFont(new Font(UiTheme.UI_FONT_NAME, Font.PLAIN, 8));
            g2.setColor(flashing ? Color.BLACK : accent);
            g2.drawString(sub, x + 6, y + 24);

            if (flashing) {
                g2.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 145));
                g2.setStroke(new BasicStroke(2f));
                g2.drawOval(x + 48, y + 48, 22, 22);
                g2.drawOval(x + 40, y + 40, 38, 38);
            }
        }

        private void drawBarrierArm(Graphics2D g2, int pivotX, int pivotY, int length, double openRatio, boolean alarm) {
            g2.setColor(alarm ? new Color(0xEF, 0x44, 0x44) : new Color(0xF5, 0x9E, 0x0B));
            g2.fillRoundRect(pivotX - 6, pivotY - 6, 12, 12, 4, 4);

            AffineTransform old = g2.getTransform();
            g2.translate(pivotX, pivotY);
            g2.rotate(-openRatio * (Math.PI / 2.2));
            g2.setStroke(new BasicStroke(5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.setColor(alarm ? new Color(0xEF, 0x44, 0x44) : Color.WHITE);
            g2.drawLine(0, 0, 0, length);
            g2.setColor(new Color(0xEF, 0x44, 0x44));
            g2.setStroke(new BasicStroke(5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{8f, 8f}, 0f));
            g2.drawLine(0, 6, 0, length);
            g2.setTransform(old);
        }

        private void drawRampLedBoard(Graphics2D g2) {
            int fOcc = parkingService.countOccupiedOnFloor(activeFloor);
            int fTot = parkingService.countTotalOnFloor(activeFloor);
            int avail = (int) parkingService.getAllSpots().stream()
                    .filter(s -> s.getFloor() == activeFloor && s.getStatus() == SpotStatus.AVAILABLE && !s.isOccupied())
                    .count();

            boolean pulse = (activeFloor == 2 && simController.getRampFloor2Pulse() > 0)
                    || (activeFloor == 3 && simController.getRampFloor3Pulse() > 0);
            boolean entering = activeFloor == 2 ? simController.isRampFloor2Entering() : simController.isRampFloor3Entering();

            g2.setColor(pulse ? new Color(0x06, 0x4E, 0x3B) : new Color(0x02, 0x06, 0x17));
            g2.fillRoundRect(295, 42, 442, 20, 6, 6);
            g2.setColor(pulse ? new Color(0x10, 0xB9, 0x81) : new Color(0x33, 0x41, 0x55));
            g2.drawRoundRect(295, 42, 442, 20, 6, 6);

            g2.setFont(new Font(UiTheme.NUMERIC_FONT_NAME, Font.BOLD, 10));
            int rampCount = parkingService.getHardwareConfig().getQuantity(com.parking.model.HardwareDeviceType.RAMP_ZONE_SENSOR);
            int pgsCount = parkingService.getHardwareConfig().getQuantity(com.parking.model.HardwareDeviceType.PGS_SPOT_CAMERA);
            boolean hasFloorGuidance = rampCount >= activeFloor || pgsCount >= 20 * activeFloor;
            g2.setColor(!hasFloorGuidance ? new Color(0xFB, 0xBF, 0x24)
                    : (avail == 0 ? new Color(0xF8, 0x71, 0x71) : new Color(0x34, 0xD3, 0x99)));
            String ledText = hasFloorGuidance
                    ? String.format("LED TẦNG %d: TRỐNG %d/%d  |  ĐANG ĐỖ: %d  |  QUOTA CD F2: %d",
                            activeFloor, avail, fTot, fOcc, parkingService.getResidentQuotaHold())
                    : String.format("TẦNG %d: [CHƯA LẮP CẢM BIẾN RAM] · ĐẾM TAY: %d/%d Ô",
                            activeFloor, avail, fTot);
            if (pulse && hasFloorGuidance) {
                ledText += entering ? "  |  [RAM +1]" : "  |  [RAM -1]";
            }
            g2.drawString(ledText, 304, 56);
        }

        private void drawFloorBays(Graphics2D g2) {
            List<ParkingSpot> spots = parkingService.getAllSpots().stream()
                    .filter(s -> s.getFloor() == activeFloor).toList();

            for (int i = 0; i < spots.size(); i++) {
                ParkingSpot spot = spots.get(i);
                int row = i / 5;
                int col = i % 5;
                int x = 305 + col * 88;
                int y = 102 + row * 74;
                int w = 80;
                int h = 64;

                Color fill = getSpotFillColor(spot);
                Color border = getSpotBorderColor(spot);

                g2.setColor(fill);
                g2.fillRoundRect(x, y, w, h, 8, 8);
                g2.setColor(border);
                g2.setStroke(new BasicStroke(spot.getStatus() == SpotStatus.VIOLATION ? 2.2f : 1.3f));
                g2.drawRoundRect(x, y, w, h, 8, 8);

                // Mã ô (trái) & Nhãn khu ngắn gọn (phải) -> KHÔNG BAO GIỜ chồng chữ!
                g2.setFont(new Font(UiTheme.UI_FONT_NAME, Font.BOLD, 9));
                g2.setColor(Color.WHITE);
                g2.drawString(spot.getSpotId(), x + 5, y + 13);

                // Đèn LED PGS trên trần (chỉ hiển thị khi ô có lắp Camera PGS!)
                if (spot.hasPgsCamera()) {
                    Color ledColor = switch (spot.getStatus()) {
                        case OCCUPIED, VIOLATION -> new Color(0xEF, 0x44, 0x44);
                        case RESERVED -> new Color(0xF5, 0x9E, 0x0B);
                        case AVAILABLE -> new Color(0x22, 0xC5, 0x5E);
                        default -> new Color(0x94, 0xA3, 0xB8);
                    };
                    g2.setColor(ledColor);
                    g2.fillOval(x + w / 2 - 3, y + 4, 6, 6);
                }

                String zoneTag = spot.hasEvCharger()
                        ? (spot.isEvFastDcCharger() ? "DC" : "EV")
                        : switch (spot.getZoneType()) {
                            case EV_CHARGING -> "EV";
                            case VIP_DEDICATED -> "VIP";
                            case RESERVED_BAY -> "ĐẶT";
                            case RESIDENT_ONLY -> "CD";
                            case MIXED_QUOTA -> "MIX";
                            default -> spot.getSize().name().substring(0, 1);
                        };
                g2.setFont(new Font(UiTheme.UI_FONT_NAME, Font.BOLD, 8));
                g2.setColor(spot.isEvFastDcCharger() ? new Color(0x22, 0xD3, 0xEE) : border.brighter());
                FontMetrics fmTag = g2.getFontMetrics();
                g2.drawString(zoneTag, x + w - fmTag.stringWidth(zoneTag) - 5, y + 13);

                if (spot.hasFloorLock() && spot.isFloorLockRaised() && !spot.isOccupied()) {
                    g2.setColor(new Color(0xFB, 0xBF, 0x24));
                    g2.fillRoundRect(x + 22, y + 34, 36, 6, 3, 3);
                    g2.setFont(new Font(UiTheme.UI_FONT_NAME, Font.BOLD, 8));
                    String lk = spot.getStatus() == SpotStatus.RESERVED ? "KHÓA ĐẶT" : "KHÓA VIP";
                    FontMetrics fml = g2.getFontMetrics();
                    g2.drawString(lk, x + (w - fml.stringWidth(lk)) / 2, y + 53);
                } else if (spot.getStatus() == SpotStatus.MAINTENANCE) {
                    drawBayCenter(g2, x, y, w, "BẢO TRÌ", new Color(0x94, 0xA3, 0xB8));
                } else if (spot.getStatus() == SpotStatus.ECO_SHUTDOWN) {
                    drawBayCenter(g2, x, y, w, "ECO OFF", new Color(0x38, 0xBD, 0xF8));
                } else if (spot.isOccupied()) {
                    List<ParkingSession> spotSessions = parkingService.getActiveSessionsBySpotId(spot.getSpotId());
                    ParkingSession sess = spotSessions.isEmpty() ? null : spotSessions.get(0);
                    boolean ev = spotSessions.stream().anyMatch(ParkingSession::isElectric);
                    boolean locked = spotSessions.stream().anyMatch(ParkingSession::isVehicleLocked);
                    boolean anyPaid = spotSessions.stream().anyMatch(s -> s.getPaidAt() != null);
                    g2.setColor(ev ? new Color(0x0E, 0xA5, 0xE9)
                            : (spot.getStatus() == SpotStatus.VIOLATION ? new Color(0xDC, 0x26, 0x26)
                            : new Color(0xEF, 0x44, 0x44)));
                    g2.fillRoundRect(x + 5, y + 20, w - 10, 22, 6, 6);

                    String plate = spot.getCurrentVehicle() != null ? spot.getCurrentVehicle().getLicensePlate() : "";
                    if (spot.getParkedCount() > 1) {
                        plate = spot.getParkedCount() + "/3 XE MÁY";
                    }
                    // Co font nhẹ nếu biển số dài > 10 ký tự để luôn nằm gọn trong xe
                    int fontSize = plate.length() >= 11 ? 8 : 9;
                    g2.setFont(new Font(UiTheme.NUMERIC_FONT_NAME, Font.BOLD, fontSize));
                    g2.setColor(Color.WHITE);
                    FontMetrics fm = g2.getFontMetrics();
                    g2.drawString(plate, x + Math.max(6, (w - fm.stringWidth(plate)) / 2), y + 34);

                    if (sess != null && sess.isEvCardSwiped() && spot.hasEvCharger()) {
                        int pct = (int) Math.round(sess.getEvCurrentBatteryPct());
                        g2.setColor(new Color(0x1E, 0x29, 0x3B));
                        g2.fillRect(x + 8, y + 48, w - 16, 8);
                        g2.setColor(pct >= 100 ? new Color(0xFB, 0xBF, 0x24) : new Color(0x22, 0xC5, 0x5E));
                        g2.fillRect(x + 8, y + 48, (int) ((w - 16) * (pct / 100.0)), 8);
                        g2.setColor(Color.WHITE);
                        g2.setFont(new Font(UiTheme.UI_FONT_NAME, Font.BOLD, 8));
                        String pTxt = pct >= 100 ? "ĐẦY 100%" : ("SẠC " + pct + "%");
                        FontMetrics fmp = g2.getFontMetrics();
                        g2.drawString(pTxt, x + (w - fmp.stringWidth(pTxt)) / 2, y + 55);
                    } else if (locked) {
                        drawBayFooter(g2, x, y + 56, w, "[LOCKED]", new Color(0xFB, 0xBF, 0x24));
                    } else if (anyPaid) {
                        drawBayFooter(g2, x, y + 56, w, "ĐÃ TRẢ TIỀN", new Color(0x34, 0xD3, 0x99));
                    } else if (spot.getStatus() == SpotStatus.VIOLATION) {
                        drawBayFooter(g2, x, y + 56, w, "[!] VI PHẠM", new Color(0xFC, 0xA5, 0xA5));
                    }
                } else if (spot.hasEvCharger()) {
                    drawBayCenter(g2, x, y, w, "TRỐNG", new Color(0x6E, 0xE7, 0xB7));
                    drawBayFooter(g2, x, y + 55, w,
                            spot.isEvFastDcCharger() ? "DC 60kW" : "AC 22kW",
                            spot.isEvFastDcCharger() ? new Color(0x22, 0xD3, 0xEE) : new Color(0x67, 0xE8, 0xF9));
                } else {
                    drawBayCenter(g2, x, y, w, "TRỐNG", new Color(0x6E, 0xE7, 0xB7));
                }
            }
        }

        private void drawBayCenter(Graphics2D g2, int x, int y, int w, String text, Color col) {
            g2.setColor(col);
            g2.setFont(new Font(UiTheme.UI_FONT_NAME, Font.BOLD, 9));
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(text, x + (w - fm.stringWidth(text)) / 2, y + 39);
        }

        private void drawBayFooter(Graphics2D g2, int x, int baselineY, int w, String text, Color col) {
            g2.setColor(col);
            g2.setFont(new Font(UiTheme.UI_FONT_NAME, Font.BOLD, 8));
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(text, x + Math.max(2, (w - fm.stringWidth(text)) / 2), baselineY);
        }

        private Color getSpotFillColor(ParkingSpot spot) {
            return switch (spot.getStatus()) {
                case VIOLATION -> new Color(0x7F, 0x1D, 0x1D);
                case OCCUPIED -> new Color(0x3B, 0x1D, 0x2A);
                case RESERVED -> new Color(0x45, 0x2B, 0x0B);
                case MAINTENANCE -> new Color(0x33, 0x41, 0x55);
                case ECO_SHUTDOWN -> new Color(0x0C, 0x2D, 0x48);
                case AVAILABLE -> switch (spot.getZoneType()) {
                    case EV_CHARGING -> new Color(0x08, 0x33, 0x44);
                    case VIP_DEDICATED -> new Color(0x2E, 0x10, 0x65);
                    case RESERVED_BAY -> new Color(0x3B, 0x26, 0x0A);
                    default -> new Color(0x06, 0x3B, 0x2E);
                };
            };
        }

        private Color getSpotBorderColor(ParkingSpot spot) {
            return switch (spot.getStatus()) {
                case VIOLATION -> new Color(0xEF, 0x44, 0x44);
                case OCCUPIED -> new Color(0xF8, 0x71, 0x71);
                case RESERVED -> new Color(0xF5, 0x9E, 0x0B);
                case MAINTENANCE -> new Color(0x94, 0xA3, 0xB8);
                case ECO_SHUTDOWN -> new Color(0x38, 0xBD, 0xF8);
                case AVAILABLE -> switch (spot.getZoneType()) {
                    case EV_CHARGING -> new Color(0x06, 0xB6, 0xD4);
                    case VIP_DEDICATED -> new Color(0xA8, 0x55, 0xF7);
                    case RESERVED_BAY -> new Color(0xFB, 0xBF, 0x24);
                    default -> new Color(0x10, 0xB9, 0x81);
                };
            };
        }

        private void drawMovingVehicles(Graphics2D g2) {
            java.util.Set<Integer> drawnRampTargets = new java.util.LinkedHashSet<>();
            for (SimVehicleEntity e : simController.getActiveEntities()) {
                boolean inGateZone = e.getX() < 262 || e.getX() > 745;
                if (!inGateZone && e.getTargetFloor() != activeFloor) {
                    // Vẽ chỉ báo xe đang qua ram dốc sang tầng khác (xếp chồng theo tầng để không bao giờ đè nhau!)
                    if (e.getPhase() == SimVehicleEntity.Phase.DRIVING_TO_SPOT
                            && drawnRampTargets.add(e.getTargetFloor())) {
                        int badgeY = 96 + (drawnRampTargets.size() - 1) * 19;
                        g2.setColor(new Color(0x0E, 0xA5, 0xE9, 220));
                        g2.fillRoundRect(204, badgeY, 72, 16, 6, 6);
                        g2.setColor(Color.WHITE);
                        g2.setFont(new Font(UiTheme.UI_FONT_NAME, Font.BOLD, 8));
                        g2.drawString("-> TẦNG " + e.getTargetFloor(), 214, badgeY + 11);
                    }
                    continue;
                }

                int x = (int) Math.round(e.getX());
                int y = (int) Math.round(e.getY());
                int w = e.getSize() == SpotSize.SMALL ? 28 : (e.getSize() == SpotSize.LARGE ? 46 : 38);
                int h = e.getSize() == SpotSize.SMALL ? 14 : (e.getSize() == SpotSize.LARGE ? 24 : 20);

                Color body = e.getVehicle().isElectric() ? new Color(0x06, 0xB6, 0xD4)
                        : (e.getCustomerType() == CustomerType.VIP ? new Color(0xA8, 0x55, 0xF7)
                        : (e.getCustomerType() == CustomerType.RESIDENT ? new Color(0x10, 0xB9, 0x81)
                        : (e.getCustomerType() == CustomerType.PRE_BOOKING ? new Color(0xF5, 0x9E, 0x0B)
                        : (e.getSize() == SpotSize.LARGE ? new Color(0xFB, 0x92, 0x3C) : new Color(0x3B, 0x82, 0xF6)))));

                AffineTransform old = g2.getTransform();
                g2.translate(x, y);
                g2.rotate(e.getAngleRad());

                g2.setColor(body);
                g2.fillRoundRect(-w / 2, -h / 2, w, h, 7, 7);
                g2.setColor(new Color(0xE2, 0xE8, 0xF0, 210));
                g2.fillRoundRect(w / 6, -h / 2 + 3, w / 5, h - 6, 3, 3);
                g2.setColor(new Color(0xFE, 0xF0, 0x8A));
                g2.fillOval(w / 2 - 4, -h / 2 + 2, 4, 4);
                g2.fillOval(w / 2 - 4, h / 2 - 6, 4, 4);
                g2.setColor(Color.WHITE);
                g2.setStroke(new BasicStroke(1.2f));
                g2.drawRoundRect(-w / 2, -h / 2, w, h, 7, 7);
                g2.setTransform(old);

                // Bong bóng hành động đặt phía dưới xe nếu ở gần Kiosk để không che trụ đọc!
                String bubble = e.getActionBubble() != null ? e.getActionBubble() : e.getVehicle().getLicensePlate();
                g2.setFont(new Font(UiTheme.UI_FONT_NAME, Font.BOLD, 9));
                FontMetrics fm = g2.getFontMetrics();
                int bw = fm.stringWidth(bubble) + 10;
                int bx = Math.max(10, Math.min((int) SimulationController.CANVAS_W - bw - 10, x - bw / 2));
                boolean placeBelow = (y >= 135 && y <= 175 && (x < 210 || x > 790))
                        || (y >= 325 && y <= 365 && (x < 210 || x > 790));
                int by = placeBelow ? (y + h / 2 + 6) : (y - h / 2 - 20);

                g2.setColor(e.isBubbleAlert() ? new Color(0xDC, 0x26, 0x26, 235) : new Color(0x0F, 0x17, 0x2A, 230));
                g2.fillRoundRect(bx, by, bw, 16, 6, 6);
                g2.setColor(e.isBubbleAlert() ? new Color(0xFC, 0xA5, 0xA5) : body);
                g2.drawRoundRect(bx, by, bw, 16, 6, 6);
                g2.setColor(Color.WHITE);
                g2.drawString(bubble, bx + 5, by + 11);
            }
        }
    }
}
