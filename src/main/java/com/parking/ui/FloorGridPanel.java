package com.parking.ui;

import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.SpotStatus;
import com.parking.service.ParkingService;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Hiển thị bản đồ 60 ô đỗ xe chia theo 3 tầng phức hợp kèm Tìm xe nhanh (Find My Car)
 * với tự động chuyển tầng (focusFloor) & highlight ô.
 */
public class FloorGridPanel extends UiTheme.RoundedPanel {
    private final ParkingService parkingService;
    private final JTabbedPane tabbedPane;
    private final Map<String, SpotButton> buttonsById = new LinkedHashMap<>();
    private final Map<Integer, JLabel> floorSummaryLabels = new HashMap<>();
    private final Map<Integer, List<SpotButton>> buttonsByFloor = new HashMap<>();
    private final JTextField searchField;
    private final JLabel searchResultLabel;
    private String currentHighlightedSpotId;

    public FloorGridPanel(ParkingService parkingService, List<ParkingSpot> spots, Consumer<ParkingSpot> onSpotClicked) {
        super(12, UiTheme.BG_SURFACE, UiTheme.BORDER_DEFAULT);
        this.parkingService = parkingService;
        setLayout(new BorderLayout(0, 8));
        setBorder(BorderFactory.createEmptyBorder(12, 14, 10, 14));

        // Thanh tiêu đề + Tìm kiếm xe nhanh (Find My Car)
        JPanel headerRow = new JPanel(new BorderLayout(10, 4));
        headerRow.setOpaque(false);

        JLabel title = new JLabel("Sơ đồ 60 ô đỗ theo 3 Tầng Phức hợp");
        title.setFont(UiTheme.FONT_SECTION);
        title.setForeground(UiTheme.TEXT_PRIMARY);
        headerRow.add(title, BorderLayout.WEST);

        JPanel searchGroup = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        searchGroup.setOpaque(false);
        searchField = new JTextField(14);
        UiTheme.styleTextField(searchField);
        searchField.setToolTipText("Tìm xe theo biển số, mã vé hoặc mã ô (VD: 30A-888.88, F2-16)");
        searchField.addActionListener(e -> performFindMyCar());

        UiTheme.ActionButton findBtn = new UiTheme.ActionButton(
                "Tìm xe", UiTheme.PRIMARY, UiTheme.PRIMARY_HOVER, Color.WHITE, UiTheme.PRIMARY);
        findBtn.setMargin(new java.awt.Insets(5, 10, 5, 10));
        findBtn.addActionListener(e -> performFindMyCar());

        searchResultLabel = new JLabel("");
        searchResultLabel.setFont(UiTheme.FONT_CAPTION);
        searchResultLabel.setForeground(UiTheme.TEXT_SECONDARY);

        searchGroup.add(searchResultLabel);
        searchGroup.add(searchField);
        searchGroup.add(findBtn);
        headerRow.add(searchGroup, BorderLayout.EAST);

        add(headerRow, BorderLayout.NORTH);

        tabbedPane = new JTabbedPane();
        tabbedPane.setFont(UiTheme.FONT_BODY_BOLD);
        tabbedPane.setForeground(UiTheme.TEXT_PRIMARY);

        Map<Integer, List<ParkingSpot>> groupedByFloor = new LinkedHashMap<>();
        if (spots != null) {
            for (ParkingSpot spot : spots) {
                groupedByFloor.computeIfAbsent(spot.getFloor(), k -> new ArrayList<>()).add(spot);
            }
        }
        for (int f = 1; f <= 3; f++) {
            groupedByFloor.putIfAbsent(f, new ArrayList<>());
        }

        for (Map.Entry<Integer, List<ParkingSpot>> entry : groupedByFloor.entrySet()) {
            int floor = entry.getKey();
            JPanel tabPanel = buildFloorTab(floor, entry.getValue(), onSpotClicked);
            tabbedPane.addTab(getFloorTabTitle(floor), tabPanel);
        }

        add(tabbedPane, BorderLayout.CENTER);
        add(buildLegendBar(), BorderLayout.SOUTH);
        updateAllFloorSummaries();
    }

    private void performFindMyCar() {
        String query = searchField.getText().trim();
        clearHighlight();
        if (query.isEmpty()) {
            searchResultLabel.setText("");
            return;
        }
        ParkingSession sess = parkingService.findSessionForQuery(query);
        if (sess != null) {
            highlightAndFocus(sess.getSpotId());
            searchResultLabel.setForeground(UiTheme.SUCCESS);
            searchResultLabel.setText("Tìm thấy " + sess.getLicensePlate() + " tại " + sess.getSpotId());
            return;
        }
        parkingService.findSpotById(query).ifPresentOrElse(spot -> {
            highlightAndFocus(spot.getSpotId());
            searchResultLabel.setForeground(UiTheme.PRIMARY);
            searchResultLabel.setText("Ô " + spot.getSpotId() + " (" + spot.getStatus().getDisplayName() + ")");
        }, () -> {
            searchResultLabel.setForeground(UiTheme.DANGER);
            searchResultLabel.setText("Không tìm thấy \"" + query + "\"");
        });
    }

    public void highlightAndFocus(String spotId) {
        clearHighlight();
        if (spotId == null) return;
        SpotButton btn = buttonsById.get(spotId.trim().toUpperCase());
        if (btn != null && btn.getSpot() != null) {
            currentHighlightedSpotId = btn.getSpot().getSpotId();
            btn.setHighlighted(true);
            focusFloor(btn.getSpot().getFloor());
            btn.scrollRectToVisible(btn.getBounds());
        }
    }

    public void clearHighlight() {
        if (currentHighlightedSpotId != null) {
            SpotButton prev = buttonsById.get(currentHighlightedSpotId);
            if (prev != null) prev.setHighlighted(false);
            currentHighlightedSpotId = null;
        }
    }

    private JPanel buildFloorTab(int floor, List<ParkingSpot> floorSpots, Consumer<ParkingSpot> onSpotClicked) {
        JPanel container = new JPanel(new BorderLayout(0, 8));
        container.setBackground(UiTheme.BG_SUBTLE);
        container.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JLabel summaryLabel = new JLabel();
        summaryLabel.setFont(UiTheme.FONT_BODY_BOLD);
        summaryLabel.setForeground(UiTheme.TEXT_SECONDARY);
        floorSummaryLabels.put(floor, summaryLabel);

        container.add(summaryLabel, BorderLayout.NORTH);

        JPanel grid = new JPanel(new GridLayout(0, 5, 10, 10));
        grid.setOpaque(false);

        List<SpotButton> floorButtons = new ArrayList<>();
        for (ParkingSpot spot : floorSpots) {
            SpotButton btn = new SpotButton(spot);
            btn.addActionListener(e -> {
                if (onSpotClicked != null) onSpotClicked.accept(btn.getSpot());
            });
            buttonsById.put(spot.getSpotId(), btn);
            floorButtons.add(btn);
            grid.add(btn);
        }
        buttonsByFloor.put(floor, floorButtons);

        JPanel gridWrapper = new JPanel(new BorderLayout());
        gridWrapper.setOpaque(false);
        gridWrapper.add(grid, BorderLayout.NORTH);

        JScrollPane scrollPane = new JScrollPane(gridWrapper);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        scrollPane.getViewport().setBackground(UiTheme.BG_SUBTLE);
        scrollPane.setOpaque(false);
        scrollPane.getVerticalScrollBar().setUnitIncrement(16);

        container.add(scrollPane, BorderLayout.CENTER);
        return container;
    }

    private JPanel buildLegendBar() {
        JPanel legend = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 2));
        legend.setOpaque(false);
        legend.add(makeLegendDot("Trống", UiTheme.SPOT_FREE_BORDER));
        legend.add(makeLegendDot("Có xe", UiTheme.SPOT_OCC_BORDER));
        legend.add(makeLegendDot("Sạc EV", new Color(0x06, 0xB6, 0xD4)));
        legend.add(makeLegendDot("VIP Khóa gập", new Color(0x7C, 0x3A, 0xED)));
        legend.add(makeLegendDot("Đặt trước", new Color(0xF5, 0x9E, 0x0B)));
        legend.add(makeLegendDot("Vi phạm", new Color(0xB9, 0x1C, 0x1C)));
        legend.add(makeLegendDot("Bảo trì", new Color(0x64, 0x74, 0x8B)));
        legend.add(makeLegendDot("ECO Off", new Color(0x38, 0xBD, 0xF8)));
        legend.add(Box.createHorizontalStrut(4));
        return legend;
    }

    private JLabel makeLegendDot(String label, Color color) {
        JLabel l = new JLabel(label, UiIcons.dotIcon(10, color), JLabel.LEFT);
        l.setFont(UiTheme.FONT_CAPTION);
        l.setForeground(UiTheme.TEXT_SECONDARY);
        return l;
    }

    public void refreshSpot(ParkingSpot spot) {
        if (spot == null) return;
        SpotButton btn = buttonsById.get(spot.getSpotId());
        if (btn != null) {
            List<ParkingSession> sessList = parkingService.getActiveSessionsBySpotId(spot.getSpotId());
            btn.updateSpot(spot, sessList);
            updateFloorSummary(spot.getFloor());
        }
    }

    public void refreshAll(List<ParkingSpot> spots) {
        if (spots == null) return;
        for (ParkingSpot spot : spots) {
            SpotButton btn = buttonsById.get(spot.getSpotId());
            if (btn != null) {
                List<ParkingSession> sessList = parkingService.getActiveSessionsBySpotId(spot.getSpotId());
                btn.updateSpot(spot, sessList);
            }
        }
        updateAllFloorSummaries();
    }

    public void focusFloor(int floor) {
        for (int i = 0; i < tabbedPane.getTabCount(); i++) {
            if (tabbedPane.getTitleAt(i).startsWith("Tầng " + floor)) {
                tabbedPane.setSelectedIndex(i);
                return;
            }
        }
    }

    private void updateAllFloorSummaries() {
        for (Integer floor : buttonsByFloor.keySet()) {
            updateFloorSummary(floor);
        }
    }

    private void updateFloorSummary(int floor) {
        List<SpotButton> buttons = buttonsByFloor.get(floor);
        JLabel label = floorSummaryLabels.get(floor);
        if (buttons == null || label == null) return;
        int total = buttons.size();
        int occupied = 0;
        int available = 0;
        for (SpotButton btn : buttons) {
            ParkingSpot s = btn.getSpot();
            if (s == null) continue;
            if (s.isOccupied()) occupied++;
            else if (s.getStatus() == SpotStatus.AVAILABLE) available++;
        }
        String note = switch (floor) {
            case 1 -> "Camera PGS · 12 Xe máy, 4 EV Xe máy, 4 Ô tô Đặt trước (Khóa gập)";
            case 2 -> "Ram dốc + Quota · 15 Ô tô Hỗn hợp (3 xe máy/ô), 5 VIP (Khóa gập), 5 EV Ô tô";
            case 3 -> "Ram dốc · 10 Xe lớn (LARGE), 5 Cư dân riêng" + (parkingService.isFloor3EcoMode() ? " · [ECO ON]" : "");
            default -> "";
        };
        label.setText(String.format("Tầng %d — Trống %d/%d  |  Đang đỗ: %d  |  %s", floor, available, total, occupied, note));

        for (int i = 0; i < tabbedPane.getTabCount(); i++) {
            if (tabbedPane.getTitleAt(i).startsWith("Tầng " + floor)) {
                tabbedPane.setTitleAt(i, getFloorTabTitle(floor) + String.format(" (%d/%d)", available, total));
                break;
            }
        }
    }

    private String getFloorTabTitle(int floor) {
        return switch (floor) {
            case 1 -> "Tầng 1 · Vãng lai / EV / Đặt trước";
            case 2 -> "Tầng 2 · Ô tô / Cư dân / VIP / EV";
            case 3 -> "Tầng 3 · Xe lớn / Cư dân / ECO";
            default -> "Tầng " + floor;
        };
    }
}
