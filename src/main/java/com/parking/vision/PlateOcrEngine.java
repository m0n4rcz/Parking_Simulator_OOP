package com.parking.vision;

import java.awt.image.BufferedImage;

/**
 * Strategy Pattern #4: Hợp đồng nhận diện biển số xe từ ảnh cổng vào.
 * Hiện thực mặc định chạy thuần Java 17 ({@link JavaPlateRecognizer}),
 * có thể thay thế bằng engine AI/ONNX bên ngoài mà không sửa tầng điều phối.
 */
public interface PlateOcrEngine {

    record RecognitionResult(
            boolean recognized,
            String plate,
            double confidencePct,
            String plateStyle,
            String plateColor,
            String croppedPlateDataUrl,
            String binaryPreviewDataUrl,
            long elapsedMs,
            String engineName,
            String note
    ) {
        public static RecognitionResult failure(String engineName, long elapsedMs, String note) {
            return new RecognitionResult(false, "", 0.0, "", "", "", "", elapsedMs, engineName, note);
        }
    }

    RecognitionResult recognize(BufferedImage image);

    String getEngineName();
}
