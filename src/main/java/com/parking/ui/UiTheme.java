package com.parking.ui;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.UIManager;
import javax.swing.border.Border;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.text.NumberFormat;
import java.util.Locale;

/**
 * Hệ thống token giao diện (màu sắc, font chữ, component cơ sở) theo phong cách Light Operational Console.
 */
public final class UiTheme {
    // Nền & bề mặt
    public static final Color BG_CANVAS = new Color(0xF1, 0xF5, 0xF9);
    public static final Color BG_SURFACE = Color.WHITE;
    public static final Color BG_SUBTLE = new Color(0xF8, 0xFA, 0xFC);
    public static final Color BORDER_DEFAULT = new Color(0xCB, 0xD5, 0xE1);
    public static final Color BORDER_LIGHT = new Color(0xE2, 0xE8, 0xF0);

    // Chữ
    public static final Color TEXT_PRIMARY = new Color(0x0F, 0x17, 0x2A);
    public static final Color TEXT_SECONDARY = new Color(0x47, 0x55, 0x69);
    public static final Color TEXT_MUTED = new Color(0x64, 0x74, 0x8B);

    // Trạng thái ô trống (Available)
    public static final Color SPOT_FREE_BG = new Color(0xEC, 0xFD, 0xF5);
    public static final Color SPOT_FREE_HOVER = new Color(0xD1, 0xFA, 0xE5);
    public static final Color SPOT_FREE_BORDER = new Color(0x10, 0xB9, 0x81);
    public static final Color SPOT_FREE_TEXT = new Color(0x06, 0x5F, 0x46);

    // Trạng thái có xe (Occupied)
    public static final Color SPOT_OCC_BG = new Color(0xFE, 0xF2, 0xF2);
    public static final Color SPOT_OCC_HOVER = new Color(0xFE, 0xE2, 0xE2);
    public static final Color SPOT_OCC_BORDER = new Color(0xEF, 0x44, 0x44);
    public static final Color SPOT_OCC_ACCENT = new Color(0xDC, 0x26, 0x26);
    public static final Color SPOT_OCC_TEXT = new Color(0x7F, 0x1D, 0x1D);

    // Màu hành động & nhấn
    public static final Color PRIMARY = new Color(0x1D, 0x4E, 0xD8);
    public static final Color PRIMARY_HOVER = new Color(0x1E, 0x40, 0xAF);
    public static final Color PRIMARY_SOFT = new Color(0xEF, 0xF6, 0xFF);

    public static final Color SUCCESS = new Color(0x05, 0x96, 0x69);
    public static final Color SUCCESS_HOVER = new Color(0x04, 0x78, 0x57);

    public static final Color WARNING = new Color(0xD9, 0x77, 0x06);
    public static final Color WARNING_HOVER = new Color(0xB4, 0x53, 0x09);
    public static final Color WARNING_SOFT = new Color(0xFF, 0xFB, 0xEB);

    public static final Color DANGER = new Color(0xDC, 0x26, 0x26);
    public static final Color DANGER_HOVER = new Color(0xB9, 0x1C, 0x1C);

    // Font chữ (hỗ trợ tiếng Việt UTF-8 đầy đủ trên Windows)
    public static final String UI_FONT_NAME = "Segoe UI";
    public static final String NUMERIC_FONT_NAME = "Bahnschrift";

    public static final Font FONT_TITLE = new Font(UI_FONT_NAME, Font.BOLD, 18);
    public static final Font FONT_SUBTITLE = new Font(UI_FONT_NAME, Font.PLAIN, 12);
    public static final Font FONT_SECTION = new Font(UI_FONT_NAME, Font.BOLD, 13);
    public static final Font FONT_BODY = new Font(UI_FONT_NAME, Font.PLAIN, 12);
    public static final Font FONT_BODY_BOLD = new Font(UI_FONT_NAME, Font.BOLD, 12);
    public static final Font FONT_CAPTION = new Font(UI_FONT_NAME, Font.PLAIN, 11);

    public static final Font FONT_KPI_VALUE = new Font(NUMERIC_FONT_NAME, Font.BOLD, 22);
    public static final Font FONT_CLOCK = new Font(NUMERIC_FONT_NAME, Font.BOLD, 15);
    public static final Font FONT_PLATE = new Font(NUMERIC_FONT_NAME, Font.BOLD, 13);
    public static final Font FONT_LOG = new Font(UI_FONT_NAME, Font.PLAIN, 12);

    private static final NumberFormat VND_FORMAT = NumberFormat.getIntegerInstance(Locale.US);

    private UiTheme() {
    }

    public static void installSystemLookAndFeel() {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            // Giữ LookAndFeel mặc định nếu không nạp được System L&F
        }
        UIManager.put("TabbedPane.contentOpaque", Boolean.FALSE);
        UIManager.put("ToolTip.background", TEXT_PRIMARY);
        UIManager.put("ToolTip.foreground", Color.WHITE);
        UIManager.put("ToolTip.border", BorderFactory.createEmptyBorder(5, 8, 5, 8));
        UIManager.put("ToolTip.font", FONT_CAPTION);
    }

    public static String formatVnd(long amount) {
        return VND_FORMAT.format(amount) + " ₫";
    }

    public static String formatDuration(long minutes) {
        if (minutes < 60) {
            return minutes + " phút";
        }
        long hours = minutes / 60;
        long rem = minutes % 60;
        return rem == 0 ? hours + " giờ" : hours + "g " + rem + "p";
    }

    public static void styleTextField(JTextField field) {
        field.setFont(FONT_BODY_BOLD);
        field.setForeground(TEXT_PRIMARY);
        field.setBackground(BG_SURFACE);
        field.setCaretColor(PRIMARY);
        Border outer = BorderFactory.createLineBorder(BORDER_DEFAULT, 1);
        Border inner = BorderFactory.createEmptyBorder(6, 9, 6, 9);
        field.setBorder(BorderFactory.createCompoundBorder(outer, inner));
    }

    public static <T> void styleComboBox(JComboBox<T> comboBox) {
        comboBox.setFont(FONT_BODY);
        comboBox.setForeground(TEXT_PRIMARY);
        comboBox.setBackground(BG_SURFACE);
    }

    /**
     * Panel nền bo góc nhẹ kèm viền 1px sắc nét.
     */
    public static class RoundedPanel extends JPanel {
        private final int radius;
        private Color fillColor;
        private Color borderColor;

        public RoundedPanel(int radius, Color fillColor, Color borderColor) {
            this.radius = radius;
            this.fillColor = fillColor;
            this.borderColor = borderColor;
            setOpaque(false);
        }

        public void setFillColor(Color fillColor) {
            this.fillColor = fillColor;
            repaint();
        }

        public void setBorderColor(Color borderColor) {
            this.borderColor = borderColor;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            if (fillColor != null) {
                g2.setColor(fillColor);
                g2.fillRoundRect(0, 0, w - 1, h - 1, radius, radius);
            }
            if (borderColor != null) {
                g2.setColor(borderColor);
                g2.drawRoundRect(0, 0, w - 1, h - 1, radius, radius);
            }
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /**
     * Nút bấm phẳng đồng bộ bo góc với hiệu ứng hover rõ ràng.
     */
    public static class ActionButton extends JButton {
        private Color normalBg;
        private Color hoverBg;
        private Color normalFg;
        private Color borderCol;
        private boolean hovered;
        private final int radius;

        public ActionButton(String text, Color bg, Color hoverBg, Color fg, Color borderCol) {
            super(text);
            this.normalBg = bg;
            this.hoverBg = hoverBg;
            this.normalFg = fg;
            this.borderCol = borderCol;
            this.radius = 8;

            setFont(FONT_BODY_BOLD);
            setForeground(fg);
            setFocusPainted(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setOpaque(false);
            setMargin(new Insets(7, 12, 7, 12));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    if (isEnabled()) {
                        hovered = true;
                        repaint();
                    }
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hovered = false;
                    repaint();
                }
            });
        }

        public void setColors(Color bg, Color hoverBg, Color fg, Color borderCol) {
            this.normalBg = bg;
            this.hoverBg = hoverBg;
            this.normalFg = fg;
            this.borderCol = borderCol;
            setForeground(fg);
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            Color fill = !isEnabled()
                    ? BORDER_LIGHT
                    : (getModel().isPressed() ? hoverBg.darker() : (hovered ? hoverBg : normalBg));
            g2.setColor(fill);
            g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, radius, radius);

            if (borderCol != null) {
                g2.setColor(isEnabled() ? borderCol : BORDER_DEFAULT);
                g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, radius, radius);
            }
            g2.dispose();
            super.paintComponent(g);
        }
    }
}
