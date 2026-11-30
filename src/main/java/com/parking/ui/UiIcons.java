package com.parking.ui;

import com.parking.model.SpotSize;
import javax.swing.Icon;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;

/**
 * Bộ biểu tượng vector vẽ trực tiếp bằng Graphics2D (sắc nét trên mọi độ phân giải DPI).
 */
public final class UiIcons {
    private UiIcons() {
    }

    public static Icon vehicleIcon(SpotSize size, int px, Color color) {
        return new Icon() {
            @Override
            public int getIconWidth() {
                return px;
            }

            @Override
            public int getIconHeight() {
                return px;
            }

            @Override
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.translate(x, y);
                g2.setColor(color);
                float scale = px / 16.0f;
                g2.scale(scale, scale);
                g2.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));

                if (size == SpotSize.SMALL) {
                    // Xe máy
                    g2.drawOval(2, 9, 4, 4);
                    g2.drawOval(10, 9, 4, 4);
                    g2.drawLine(4, 11, 7, 7);
                    g2.drawLine(7, 7, 11, 7);
                    g2.drawLine(10, 5, 12, 11);
                    g2.drawLine(9, 5, 12, 5);
                } else if (size == SpotSize.LARGE) {
                    // Xe tải
                    g2.drawRoundRect(1, 4, 9, 7, 1, 1);
                    Path2D cab = new Path2D.Float();
                    cab.moveTo(10, 6);
                    cab.lineTo(13.5, 6);
                    cab.lineTo(15, 8.5);
                    cab.lineTo(15, 11);
                    cab.lineTo(10, 11);
                    g2.draw(cab);
                    g2.fillOval(3, 11, 3, 3);
                    g2.fillOval(11, 11, 3, 3);
                } else {
                    // Ô tô con
                    Path2D body = new Path2D.Float();
                    body.moveTo(2, 11);
                    body.lineTo(2, 8.5);
                    body.lineTo(4, 8);
                    body.lineTo(5.5, 5);
                    body.lineTo(10.5, 5);
                    body.lineTo(12, 8);
                    body.lineTo(14, 8.5);
                    body.lineTo(14, 11);
                    body.closePath();
                    g2.draw(body);
                    g2.fillOval(3, 11, 3, 3);
                    g2.fillOval(10, 11, 3, 3);
                }
                g2.dispose();
            }
        };
    }

    public static Icon clockIcon(int px, Color color) {
        return new Icon() {
            @Override
            public int getIconWidth() {
                return px;
            }

            @Override
            public int getIconHeight() {
                return px;
            }

            @Override
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.translate(x, y);
                g2.setColor(color);
                float scale = px / 16.0f;
                g2.scale(scale, scale);
                g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.drawOval(2, 2, 12, 12);
                g2.drawLine(8, 5, 8, 8);
                g2.drawLine(8, 8, 10, 10);
                g2.dispose();
            }
        };
    }

    public static Icon playIcon(int px, Color color) {
        return new Icon() {
            @Override
            public int getIconWidth() {
                return px;
            }

            @Override
            public int getIconHeight() {
                return px;
            }

            @Override
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.translate(x, y);
                g2.setColor(color);
                float s = px / 16.0f;
                g2.scale(s, s);
                Path2D p = new Path2D.Float();
                p.moveTo(4, 3);
                p.lineTo(13, 8);
                p.lineTo(4, 13);
                p.closePath();
                g2.fill(p);
                g2.dispose();
            }
        };
    }

    public static Icon pauseIcon(int px, Color color) {
        return new Icon() {
            @Override
            public int getIconWidth() {
                return px;
            }

            @Override
            public int getIconHeight() {
                return px;
            }

            @Override
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.translate(x, y);
                g2.setColor(color);
                float s = px / 16.0f;
                g2.scale(s, s);
                g2.fillRoundRect(4, 3, 3, 10, 1, 1);
                g2.fillRoundRect(9, 3, 3, 10, 1, 1);
                g2.dispose();
            }
        };
    }

    public static Icon dotIcon(int px, Color color) {
        return new Icon() {
            @Override
            public int getIconWidth() {
                return px;
            }

            @Override
            public int getIconHeight() {
                return px;
            }

            @Override
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(color);
                g2.fillOval(x, y, px, px);
                g2.dispose();
            }
        };
    }
}
