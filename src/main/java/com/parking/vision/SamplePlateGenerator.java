package com.parking.vision;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Random;

/**
 * Sinh ảnh PNG mẫu của xe + biển số Việt Nam (đặt trên cản xe có khung viền & đinh ốc)
 * để kiểm thử và chạy qua chính pipeline xử lý ảnh của {@link JavaPlateRecognizer}.
 */
public final class SamplePlateGenerator {

    public record SamplePlate(String kind, String expectedPlate, String vehicleSize, boolean electric, BufferedImage image) {
        public String toPngDataUrl() {
            try {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                ImageIO.write(image, "png", bos);
                return "data:image/png;base64," + Base64.getEncoder().encodeToString(bos.toByteArray());
            } catch (IOException e) {
                throw new IllegalStateException("Không thể mã hóa PNG mẫu", e);
            }
        }
    }

    private SamplePlateGenerator() {
    }

    public static SamplePlate generate(String kind) {
        String k = kind == null ? "car" : kind.trim().toLowerCase();
        return switch (k) {
            case "ev" -> new SamplePlate("ev", "30E-619.45", "MEDIUM", true,
                    renderPlateScene("30E-619.45", null, new Color(246, 248, 250), new Color(18, 24, 34), new Color(46, 62, 82), false));
            case "moto" -> new SamplePlate("moto", "29B1-604.82", "SMALL", false,
                    renderPlateScene("29B1", "604.82", new Color(246, 248, 250), new Color(18, 24, 34), new Color(56, 62, 72), true));
            case "truck" -> new SamplePlate("truck", "29D-382.16", "LARGE", false,
                    renderPlateScene("29D-382.16", null, new Color(244, 196, 48), new Color(20, 20, 20), new Color(52, 58, 66), false));
            default -> new SamplePlate("car", "30A-458.29", "MEDIUM", false,
                    renderPlateScene("30A-458.29", null, new Color(246, 248, 250), new Color(18, 24, 34), new Color(64, 72, 84), false));
        };
    }

    private static BufferedImage renderPlateScene(String topText,
                                                    String bottomText,
                                                    Color plateBg,
                                                    Color textColor,
                                                    Color bumperColor,
                                                    boolean twoLines) {
        int W = 640, H = 300;
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        // Nền cản xe có chuyển sắc nhẹ
        g.setPaint(new GradientPaint(0, 0, bumperColor.brighter(), 0, H, bumperColor.darker()));
        g.fillRect(0, 0, W, H);

        // Đường rãnh cản xe để giống khung ảnh thực tế
        g.setColor(new Color(0, 0, 0, 55));
        g.fillRect(0, 24, W, 8);
        g.fillRect(0, H - 30, W, 10);

        int pw = twoLines ? 290 : 450;
        int ph = twoLines ? 190 : 114;
        int px = (W - pw) / 2;
        int py = (H - ph) / 2;

        // Bóng đổ dưới khung biển số
        g.setColor(new Color(0, 0, 0, 90));
        g.fillRoundRect(px + 4, py + 6, pw, ph, 14, 14);

        // Viền đen ngoài
        g.setColor(new Color(22, 26, 32));
        g.fillRoundRect(px - 6, py - 6, pw + 12, ph + 12, 16, 16);

        // Nền biển số phản quang nhẹ
        g.setPaint(new GradientPaint(px, py, plateBg, px, py + ph, plateBg.darker().brighter()));
        g.fillRoundRect(px, py, pw, ph, 10, 10);

        // Đường viền bên trong biển
        g.setColor(new Color(32, 36, 42));
        g.setStroke(new BasicStroke(3f));
        g.drawRoundRect(px + 4, py + 4, pw - 8, ph - 8, 8, 8);

        // 2 đinh ốc ở góc trên
        g.setColor(new Color(140, 146, 156));
        g.fillOval(px + 18, py + 14, 8, 8);
        g.fillOval(px + pw - 26, py + 14, 8, 8);

        // Vẽ chữ biển số sắc nét
        g.setColor(textColor);
        if (twoLines) {
            Font fTop = new Font("SansSerif", Font.BOLD, 56);
            g.setFont(fTop);
            FontMetrics fmTop = g.getFontMetrics();
            int xTop = px + (pw - fmTop.stringWidth(topText)) / 2;
            g.drawString(topText, xTop, py + 78);

            Font fBot = new Font("SansSerif", Font.BOLD, 56);
            g.setFont(fBot);
            FontMetrics fmBot = g.getFontMetrics();
            int xBot = px + (pw - fmBot.stringWidth(bottomText)) / 2;
            g.drawString(bottomText, xBot, py + 152);
        } else {
            Font f = new Font("SansSerif", Font.BOLD, 58);
            g.setFont(f);
            FontMetrics fm = g.getFontMetrics();
            int tx = px + (pw - fm.stringWidth(topText)) / 2;
            int ty = py + (ph - fm.getHeight()) / 2 + fm.getAscent() + 2;
            g.drawString(topText, tx, ty);
        }

        // Nhiễu nhẹ thực tế
        Random rng = new Random(42L);
        for (int i = 0; i < 650; i++) {
            int nx = rng.nextInt(W);
            int ny = rng.nextInt(H);
            int rgb = img.getRGB(nx, ny);
            int delta = rng.nextInt(9) - 4;
            int r = Math.max(0, Math.min(255, ((rgb >> 16) & 0xff) + delta));
            int gr = Math.max(0, Math.min(255, ((rgb >> 8) & 0xff) + delta));
            int b = Math.max(0, Math.min(255, (rgb & 0xff) + delta));
            img.setRGB(nx, ny, (r << 16) | (gr << 8) | b);
        }

        g.dispose();
        return img;
    }
}
