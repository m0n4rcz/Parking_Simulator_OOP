package com.parking.vision;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Kiểm thử Nhận diện Biển số thuần Java (Otsu + CC + NCC)")
class LicensePlateRecognizerTest {

    private final JavaPlateRecognizer recognizer = new JavaPlateRecognizer();

    @Test
    @DisplayName("Nhận diện chính xác cả 4 mẫu biển số VN: ô tô trắng, xe điện, xe máy 2 dòng, xe tải vàng")
    void recognizesAllFourVietnameseSamplePlates() {
        for (String kind : new String[]{"car", "ev", "moto", "truck"}) {
            SamplePlateGenerator.SamplePlate sample = SamplePlateGenerator.generate(kind);
            PlateOcrEngine.RecognitionResult res = recognizer.recognize(sample.image());
            System.out.println("VISION [" + kind + "] expected=" + sample.expectedPlate()
                    + " got=" + res.plate() + " ok=" + res.recognized()
                    + " conf=" + res.confidencePct() + "% time=" + res.elapsedMs() + "ms note=" + res.note());
            assertTrue(res.recognized(), "Phải nhận diện được mẫu " + kind + " (" + res.note() + ")");
            assertEquals(sample.expectedPlate(), res.plate(), "Biển số nhận diện sai cho mẫu " + kind);
            assertTrue(res.confidencePct() >= 55.0, "Độ tin cậy phải >= 55% cho mẫu " + kind + ": " + res.confidencePct());
            assertTrue(res.croppedPlateDataUrl().startsWith("data:image/png;base64,"));
        }
    }

    @Test
    @DisplayName("Ảnh không có biển số trả về recognized=false, không bịa biển số")
    void rejectsBlankImageWithoutPlate() {
        BufferedImage blank = new BufferedImage(320, 200, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = blank.createGraphics();
        g.setColor(new Color(80, 95, 115));
        g.fillRect(0, 0, 320, 200);
        g.dispose();

        PlateOcrEngine.RecognitionResult res = recognizer.recognize(blank);
        assertFalse(res.recognized());
        assertEquals("", res.plate());
    }

    @Test
    @DisplayName("Nhận diện chính xác biển số xe máy 2 dòng bị nghiêng, xiên và dùng phông hẹp (29-AC / 886.88)")
    void recognizesTiltedShearedCondensedMotorbikePlate() {
        // Vẽ biển số 2 dòng nén ngang kích thước nhỏ trong khung cảnh rộng có góc nghiêng +4° và xiên -10°
        BufferedImage plate = new BufferedImage(92, 64, BufferedImage.TYPE_INT_RGB);
        Graphics2D gp = plate.createGraphics();
        gp.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        gp.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        gp.setColor(new Color(238, 240, 242));
        gp.fillRoundRect(0, 0, 92, 64, 8, 8);
        gp.setColor(new Color(24, 26, 30));
        gp.drawRoundRect(2, 2, 87, 59, 6, 6);

        Font base = new Font("Nimbus Sans Narrow", Font.BOLD, 28);
        if (!"Nimbus Sans Narrow".equalsIgnoreCase(base.getFamily())) {
            base = new Font("SansSerif", Font.BOLD, 28).deriveFont(AffineTransform.getScaleInstance(0.68, 1.0));
        }
        gp.setFont(base);
        FontMetrics fm = gp.getFontMetrics();
        String top = "29-AC";
        String bot = "886.88";
        gp.drawString(top, (92 - fm.stringWidth(top)) / 2, 27);
        gp.drawString(bot, (92 - fm.stringWidth(bot)) / 2, 54);
        gp.dispose();

        BufferedImage scene = new BufferedImage(420, 420, BufferedImage.TYPE_INT_RGB);
        Graphics2D gs = scene.createGraphics();
        gs.setColor(new Color(92, 96, 100));
        gs.fillRect(0, 0, 420, 420);
        gs.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        AffineTransform at = new AffineTransform();
        at.translate(115, 215);
        at.rotate(Math.toRadians(4.0));
        at.shear(-0.14, 0.0);
        gs.drawImage(plate, at, null);
        gs.dispose();

        PlateOcrEngine.RecognitionResult res = recognizer.recognize(scene);
        System.out.println("VISION [tilted-29AC] got=" + res.plate() + " ok=" + res.recognized()
                + " conf=" + res.confidencePct() + "% time=" + res.elapsedMs() + "ms note=" + res.note());
        assertTrue(res.recognized(), "Phải nhận diện được biển số xe máy nghiêng/xiên (" + res.note() + ")");
        assertEquals("29AC-886.88", res.plate(), "Phải đọc đúng biển số 29AC-886.88");
        assertTrue(res.confidencePct() >= 60.0, "Độ tin cậy phải >= 60%: " + res.confidencePct());
    }
}
