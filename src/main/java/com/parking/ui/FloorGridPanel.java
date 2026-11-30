package com.parking.ui;

import com.parking.model.ParkingSpot;
import com.parking.model.SpotSize;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Hiển thị bản đồ 60 ô đỗ xe chia theo 3 Tab tầng (Tầng 1 Xe máy, Tầng 2 Ô tô, Tầng 3 Xe tải).
 */
public class FloorGridPanel extends UiTheme.RoundedPanel {
    private final JTabbedPane tabbedPane;
    private final Map<String, SpotButton> buttonsById = new LinkedHashMap<>();
    private final Map<Integer, JLabel> floorSummaryLabels = new HashMap<>();
    private final Map<Integer, List<SpotButton>> buttonsByFloor = new HashMap<>();

    public FloorGridPanel(List<ParkingSpot> spots, Consumer<ParkingSpot> onSpotClicked) {
        super(12, UiTheme.BG_SURFACE, UiTheme.BORDER_DEFAULT);
        setLayout(new BorderLayout(0, 10));
        setBorder(BorderFactory.createEmptyBorder(14, 14, 12, 14));

        // Tiêu đề khu vực lưới
        JPanel headerRow = new JPanel(new BorderLayout());
        headerRow.setOpaque(false);

        JLabel title = new JLabel("Sơ đồ bãi đỗ xe theo tầng");
        title.setFont(UiTheme.FONT_SECTION);
        title.setForeground(UiTheme.TEXT_PRIMARY);
        headerRow.add(title, BorderLayout.WEST);

        JLabel hint = new JLabel("Ô ĐỎ: xem & trả xe · Ô XANH: chọn nhanh");
        hint.setFont(UiTheme.FONT_CAPTION);
        hint.setForeground(UiTheme.TEXT_SECONDARY);
        hint.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
        headerRow.add(hint, BorderLayout.EAST);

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

        if (groupedByFloor.isEmpty()) {
            groupedByFloor.put(1, new ArrayList<>());
            groupedByFloor.put(2, new ArrayList<>());
            groupedByFloor.put(3, new ArrayList<>());
        }

        for (Map.Entry<Integer, List<ParkingSpot>> entry : groupedByFloor.entrySet()) {
            int floor = entry.getKey();
            List<ParkingSpot> floorSpots = entry.getValue();
            JPanel tabPanel = buildFloorTab(floor, floorSpots, onSpotClicked);
            tabbedPane.addTab(getFloorTabTitle(floor), tabPanel);
        }

        add(tabbedPane, BorderLayout.CENTER);
        add(buildLegendBar(), BorderLayout.SOUTH);
        updateAllFloorSummaries();
    }

    private JPanel buildFloorTab(int floor, List<ParkingSpot> floorSpots, Consumer<ParkingSpot> onSpotClicked) {
        JPanel container = new JPanel(new BorderLayout(0, 10));
        container.setBackground(UiTheme.BG_SUBTLE);
        container.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JLabel summaryLabel = new JLabel();
        summaryLabel.setFont(UiTheme.FONT_BODY_BOLD);
        summaryLabel.setForeground(UiTheme.TEXT_SECONDARY);
        floorSummaryLabels.put(floor, summaryLabel);

        JPanel topInfo = new JPanel(new BorderLayout());
        topInfo.setOpaque(false);
        topInfo.add(summaryLabel, BorderLayout.WEST);
        container.add(topInfo, BorderLayout.NORTH);

        JPanel grid = new JPanel(new GridLayout(0, 5, 10, 10));
        grid.setOpaque(false);

        List<SpotButton> floorButtons = new ArrayList<>();
        for (ParkingSpot spot : floorSpots) {
            SpotButton btn = new SpotButton(spot);
            btn.addActionListener(e -> {
                if (onSpotClicked != null) {
                    onSpotClicked.accept(btn.getSpot());
                }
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
        JPanel legend = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 2));
        legend.setOpaque(false);

        JLabel freeLegend = new JLabel("Ô trống", UiIcons.dotIcon(10, UiTheme.SPOT_FREE_BORDER), JLabel.LEFT);
        freeLegend.setFont(UiTheme.FONT_CAPTION);
        freeLegend.setForeground(UiTheme.TEXT_SECONDARY);
        freeLegend.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 4));

        JLabel occLegend = new JLabel("Đang có xe", UiIcons.dotIcon(10, UiTheme.SPOT_OCC_BORDER), JLabel.LEFT);
        occLegend.setFont(UiTheme.FONT_CAPTION);
        occLegend.setForeground(UiTheme.TEXT_SECONDARY);
        occLegend.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 4));

        JLabel motoLegend = new JLabel("Xe máy", UiIcons.vehicleIcon(SpotSize.SMALL, 14, UiTheme.TEXT_SECONDARY), JLabel.LEFT);
        motoLegend.setFont(UiTheme.FONT_CAPTION);
        motoLegend.setForeground(UiTheme.TEXT_SECONDARY);

        JLabel carLegend = new JLabel("Ô tô", UiIcons.vehicleIcon(SpotSize.MEDIUM, 14, UiTheme.TEXT_SECONDARY), JLabel.LEFT);
        carLegend.setFont(UiTheme.FONT_CAPTION);
        carLegend.setForeground(UiTheme.TEXT_SECONDARY);

        JLabel truckLegend = new JLabel("Xe tải", UiIcons.vehicleIcon(SpotSize.LARGE, 14, UiTheme.TEXT_SECONDARY), JLabel.LEFT);
        truckLegend.setFont(UiTheme.FONT_CAPTION);
        truckLegend.setForeground(UiTheme.TEXT_SECONDARY);

        legend.add(freeLegend);
        legend.add(occLegend);
        legend.add(Box.createHorizontalStrut(8));
        legend.add(motoLegend);
        legend.add(carLegend);
        legend.add(truckLegend);
        return legend;
    }

    public void refreshSpot(ParkingSpot spot) {
        if (spot == null) {
            return;
        }
        SpotButton btn = buttonsById.get(spot.getSpotId());
        if (btn != null) {
            btn.updateSpot(spot);
            updateFloorSummary(spot.getFloor());
        }
    }

    public void refreshAll(List<ParkingSpot> spots) {
        if (spots == null) {
            return;
        }
        for (ParkingSpot spot : spots) {
            SpotButton btn = buttonsById.get(spot.getSpotId());
            if (btn != null) {
                btn.updateSpot(spot);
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
        if (buttons == null || label == null) {
            return;
        }
        int total = buttons.size();
        int occupied = 0;
        for (SpotButton btn : buttons) {
            if (btn.getSpot() != null && btn.getSpot().isOccupied()) {
                occupied++;
            }
        }
        int free = total - occupied;
        String sizeNote = switch (floor) {
            case 1 -> "Cỡ SMALL (ưu tiên Xe máy)";
            case 2 -> "Cỡ MEDIUM (Ô tô con & Xe máy tràn tầng)";
            case 3 -> "Cỡ LARGE (Xe tải & xe tràn tầng)";
            default -> "Khu vực đỗ";
        };
        label.setText(String.format("Tầng %d — Còn trống %d/%d ô  |  Đang đỗ: %d  |  %s",
                floor, free, total, occupied, sizeNote));

        for (int i = 0; i < tabbedPane.getTabCount(); i++) {
            if (tabbedPane.getTitleAt(i).startsWith("Tầng " + floor)) {
                tabbedPane.setTitleAt(i, getFloorTabTitle(floor) + String.format(" (%d/%d)", free, total));
                break;
            }
        }
    }

    private String getFloorTabTitle(int floor) {
        return switch (floor) {
            case 1 -> "Tầng 1 · Xe máy";
            case 2 -> "Tầng 2 · Ô tô";
            case 3 -> "Tầng 3 · Xe tải";
            default -> "Tầng " + floor;
        };
    }
}
