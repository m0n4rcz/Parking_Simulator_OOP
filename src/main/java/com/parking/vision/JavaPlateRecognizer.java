package com.parking.vision;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Bộ nhận diện biển số xe Việt Nam thuần Java 17 (không phụ thuộc thư viện ngoài):
 * 1) Định vị và cắt vùng biển số (hỗ trợ nền trắng dân sự, nền vàng kinh doanh, nền xanh công vụ).
 * 2) Phóng to nội suy bicubic nếu ảnh cắt nhỏ, nhị phân hóa Otsu + xóa khung viền dính biên.
 * 3) Hiệu chỉnh hình học 2 bước: xoay phẳng (rotation deskew) & khử nghiêng xiên (projection-profile deslant).
 * 4) Phân tách ký tự bằng thành phần liên thông + lọc nhiễu theo hàng (loại đinh ốc, dấu chấm, dấu gạch, viền).
 * 5) So khớp mẫu đa phông nén ngang chuẩn hóa 16x24 bằng NCC + phân biệt cấu trúc + ngữ pháp biển số VN.
 */
public class JavaPlateRecognizer implements PlateOcrEngine {

    private static final int TPL_W = 16;
    private static final int TPL_H = 24;
    private static final int MIN_CROP_HEIGHT = 140;
    private static final String CHARSET = "0123456789ABCDEFGHKLMNPSTUVXYZ";
    private static final int MAX_WORK_WIDTH = 900;

    private record GlyphTemplate(char ch, double[] vec) {}
    private record Box(int x0, int y0, int x1, int y1, int area) {
        int width() { return x1 - x0 + 1; }
        int height() { return y1 - y0 + 1; }
        double cy() { return (y0 + y1) / 2.0; }
        double cx() { return (x0 + x1) / 2.0; }
    }
    private record MatchScore(char ch, double score) {}
    private record LocatedPlate(BufferedImage crop, String colorName, boolean lightTextOnDark) {}
    private record RasterizedGlyph(double[] vec, double[][] cells) {}

    private final List<GlyphTemplate> templates;

    public JavaPlateRecognizer() {
        this.templates = buildTemplates();
    }

    @Override
    public String getEngineName() {
        return "Java Image Processing (Otsu + CC + NCC)";
    }

    @Override
    public RecognitionResult recognize(BufferedImage rawImage) {
        long t0 = System.nanoTime();
        if (rawImage == null || rawImage.getWidth() < 40 || rawImage.getHeight() < 20) {
            return RecognitionResult.failure(getEngineName(), elapsedMs(t0), "Ảnh không hợp lệ hoặc quá nhỏ.");
        }

        BufferedImage work = scaleDownIfNeeded(rawImage, MAX_WORK_WIDTH);
        LocatedPlate located = locatePlateRegion(work);
        if (located == null) {
            return RecognitionResult.failure(getEngineName(), elapsedMs(t0),
                    "Không tìm thấy vùng biển số rõ ràng trong ảnh.");
        }

        BufferedImage crop = upscaleCropIfSmall(located.crop(), MIN_CROP_HEIGHT);
        boolean lightText = located.lightTextOnDark();
        Color bgFill = estimateBackgroundColor(crop, lightText);

        boolean[][] binary = binarizeAndClean(crop, lightText);
        if (binary == null) {
            return RecognitionResult.failure(getEngineName(), elapsedMs(t0),
                    "Độ tương phản vùng biển số không đủ để tách ký tự.");
        }

        int cw = crop.getWidth();
        int ch = crop.getHeight();
        List<Box> glyphs = findCharacterBoxes(binary, cw, ch);

        // Bước hiệu chỉnh 1: Xoay phẳng (Rotation Deskew) dựa trên đường cơ sở các dòng ký tự
        if (glyphs.size() >= 4) {
            double theta = estimateDominantRowAngle(glyphs, ch);
            if (Math.abs(theta) > Math.toRadians(1.2) && Math.abs(theta) < Math.toRadians(18.0)) {
                BufferedImage rotated = rotateCrop(crop, -theta, bgFill);
                boolean[][] rotBin = binarizeAndClean(rotated, lightText);
                if (rotBin != null) {
                    List<Box> rotGlyphs = findCharacterBoxes(rotBin, rotated.getWidth(), rotated.getHeight());
                    if (rotGlyphs.size() >= Math.min(glyphs.size(), 5)) {
                        crop = rotated;
                        binary = rotBin;
                        cw = crop.getWidth();
                        ch = crop.getHeight();
                        glyphs = rotGlyphs;
                    }
                }
            }
        }

        // Bước hiệu chỉnh 2: Khử nghiêng xiên ngang (Horizontal Shear Deslant) bằng phương sai chiếu dọc
        if (glyphs.size() >= 4) {
            double bestShear = estimateHorizontalShear(binary, cw, ch);
            if (Math.abs(bestShear) >= 0.05) {
                BufferedImage deslanted = shearCrop(crop, -bestShear, bgFill);
                boolean[][] dsBin = binarizeAndClean(deslanted, lightText);
                if (dsBin != null) {
                    List<Box> dsGlyphs = findCharacterBoxes(dsBin, deslanted.getWidth(), deslanted.getHeight());
                    if (dsGlyphs.size() >= Math.min(glyphs.size(), 5)) {
                        crop = deslanted;
                        binary = dsBin;
                        cw = crop.getWidth();
                        ch = crop.getHeight();
                        glyphs = dsGlyphs;
                    }
                }
            }
        }

        if (glyphs.size() < 5) {
            return RecognitionResult.failure(getEngineName(), elapsedMs(t0),
                    "Chỉ tách được " + glyphs.size() + " ký tự — ảnh mờ hoặc bị che khuất.");
        }

        // Phân tách 1 dòng vs 2 dòng theo phân bố tọa độ dọc (cy)
        double minCy = glyphs.stream().mapToDouble(Box::cy).min().orElse(0);
        double maxCy = glyphs.stream().mapToDouble(Box::cy).max().orElse(0);
        double medianH = medianHeight(glyphs);
        boolean twoLines = (maxCy - minCy) > Math.max(medianH * 0.72, ch * 0.24);

        List<Box> topRow = new ArrayList<>();
        List<Box> bottomRow = new ArrayList<>();
        if (twoLines) {
            double splitY = (minCy + maxCy) / 2.0;
            for (Box b : glyphs) {
                if (b.cy() < splitY) topRow.add(b);
                else bottomRow.add(b);
            }
            if (topRow.isEmpty() || bottomRow.isEmpty()) {
                twoLines = false;
                topRow.clear();
                bottomRow.clear();
            } else {
                topRow = pruneRowOutliers(topRow, cw, ch, 4);
                bottomRow = pruneRowOutliers(bottomRow, cw, ch, 5);
                topRow.sort(Comparator.comparingInt(b -> b.x0));
                bottomRow.sort(Comparator.comparingInt(b -> b.x0));
            }
        }
        if (!twoLines) {
            topRow = pruneRowOutliers(new ArrayList<>(glyphs), cw, ch, 9);
            topRow.sort(Comparator.comparingInt(b -> b.x0));
        }

        StringBuilder rawTop = new StringBuilder();
        double scoreSum = 0.0;
        int scoreCount = 0;

        for (int i = 0; i < topRow.size(); i++) {
            MatchScore m = matchBox(binary, topRow.get(i), expectedKindForTop(twoLines, i, topRow.size()));
            rawTop.append(m.ch());
            scoreSum += m.score();
            scoreCount++;
        }

        StringBuilder rawBottom = new StringBuilder();
        if (twoLines) {
            for (int i = 0; i < bottomRow.size(); i++) {
                MatchScore m = matchBox(binary, bottomRow.get(i), CharKind.DIGIT);
                rawBottom.append(m.ch());
                scoreSum += m.score();
                scoreCount++;
            }
        }

        String formatted = formatVietnamesePlate(rawTop.toString(), rawBottom.toString(), twoLines);
        double avgNcc = scoreCount == 0 ? 0.0 : scoreSum / scoreCount;
        double confidencePct = Math.round(Math.max(0.0, Math.min(99.5, (avgNcc + 0.15) * 90.0)) * 10.0) / 10.0;

        String cropUrl = toPngDataUrl(crop);
        String binUrl = toPngDataUrl(binaryToImage(binary, cw, ch));

        int totalAlphaNum = formatted.replaceAll("[^A-Z0-9]", "").length();
        if (totalAlphaNum < 6 || confidencePct < 38.0) {
            return new RecognitionResult(
                    false, formatted, confidencePct,
                    twoLines ? "2 dòng" : "1 dòng", located.colorName(),
                    cropUrl, binUrl, elapsedMs(t0), getEngineName(),
                    "Độ tin cậy thấp (" + confidencePct + "%), vui lòng kiểm tra hoặc nhập biển số thủ công."
            );
        }

        return new RecognitionResult(
                true,
                formatted,
                confidencePct,
                twoLines ? "Biển 2 dòng" : "Biển 1 dòng",
                located.colorName(),
                cropUrl,
                binUrl,
                elapsedMs(t0),
                getEngineName(),
                "Đã tách và nhận diện " + scoreCount + " ký tự (" + located.colorName() + ")."
        );
    }

    // --------------------------------------------------- Preprocessing & Rectification

    private boolean[][] binarizeAndClean(BufferedImage crop, boolean lightTextOnDark) {
        int cw = crop.getWidth();
        int ch = crop.getHeight();
        int[][] gray = toGrayscale(crop);
        int thresh = computeOtsuThreshold(gray, cw, ch);

        boolean[][] binary = new boolean[ch][cw];
        int fgCount = 0;
        for (int y = 0; y < ch; y++) {
            for (int x = 0; x < cw; x++) {
                boolean fg = lightTextOnDark ? gray[y][x] > thresh : gray[y][x] < thresh;
                binary[y][x] = fg;
                if (fg) fgCount++;
            }
        }
        double fgRatio = (double) fgCount / (cw * ch);
        if (fgRatio < 0.02 || fgRatio > 0.72) {
            return null;
        }
        clearBorderConnectedFrames(binary, cw, ch);
        return binary;
    }

    private BufferedImage upscaleCropIfSmall(BufferedImage crop, int minHeight) {
        if (crop.getHeight() >= minHeight) return crop;
        double scale = (double) minHeight / Math.max(1, crop.getHeight());
        int nw = Math.max(1, (int) Math.round(crop.getWidth() * scale));
        int nh = minHeight;
        BufferedImage dst = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(crop, 0, 0, nw, nh, null);
        g.dispose();
        return dst;
    }

    private Color estimateBackgroundColor(BufferedImage crop, boolean lightTextOnDark) {
        int w = crop.getWidth(), h = crop.getHeight();
        int[] rs = new int[w * h];
        int[] gs = new int[w * h];
        int[] bs = new int[w * h];
        int idx = 0;
        for (int y = 0; y < h; y += 2) {
            for (int x = 0; x < w; x += 2) {
                int rgb = crop.getRGB(x, y);
                rs[idx] = (rgb >> 16) & 0xff;
                gs[idx] = (rgb >> 8) & 0xff;
                bs[idx] = rgb & 0xff;
                idx++;
            }
        }
        if (idx == 0) return lightTextOnDark ? new Color(25, 75, 165) : Color.WHITE;
        Arrays.sort(rs, 0, idx);
        Arrays.sort(gs, 0, idx);
        Arrays.sort(bs, 0, idx);
        int q = lightTextOnDark ? (int) (idx * 0.35) : (int) (idx * 0.78);
        q = Math.max(0, Math.min(idx - 1, q));
        return new Color(rs[q], gs[q], bs[q]);
    }

    private double estimateDominantRowAngle(List<Box> glyphs, int ch) {
        double minCy = glyphs.stream().mapToDouble(Box::cy).min().orElse(0);
        double maxCy = glyphs.stream().mapToDouble(Box::cy).max().orElse(0);
        double medH = medianHeight(glyphs);
        boolean twoLines = (maxCy - minCy) > Math.max(medH * 0.72, ch * 0.24);

        List<List<Box>> rows = new ArrayList<>();
        if (twoLines) {
            double splitY = (minCy + maxCy) / 2.0;
            List<Box> top = new ArrayList<>();
            List<Box> bot = new ArrayList<>();
            for (Box b : glyphs) {
                if (b.cy() < splitY) top.add(b);
                else bot.add(b);
            }
            if (top.size() >= 2) rows.add(top);
            if (bot.size() >= 2) rows.add(bot);
        } else {
            rows.add(glyphs);
        }

        double sumNum = 0.0;
        double sumDen = 0.0;
        for (List<Box> row : rows) {
            if (row.size() < 2) continue;
            // Loại tạm phần tử lệch quá cao để hồi quy góc dòng không bị nhiễu bởi viền
            double rMedH = medianHeight(row);
            List<Box> clean = row.stream().filter(b -> b.height() <= rMedH * 1.25 && b.height() >= rMedH * 0.75).toList();
            if (clean.size() < 2) clean = row;
            double meanX = clean.stream().mapToDouble(Box::cx).average().orElse(0);
            double meanY = clean.stream().mapToDouble(Box::cy).average().orElse(0);
            for (Box b : clean) {
                double dx = b.cx() - meanX;
                double dy = b.cy() - meanY;
                sumNum += dx * dy;
                sumDen += dx * dx;
            }
        }
        if (sumDen < 1e-3) return 0.0;
        return Math.atan2(sumNum, sumDen);
    }

    private BufferedImage rotateCrop(BufferedImage src, double angleRad, Color bgFill) {
        int w = src.getWidth();
        int h = src.getHeight();
        double cos = Math.abs(Math.cos(angleRad));
        double sin = Math.abs(Math.sin(angleRad));
        int nw = (int) Math.ceil(w * cos + h * sin * 0.25);
        int nh = (int) Math.ceil(h * cos + w * sin * 0.25);
        nw = Math.max(w, nw);
        nh = Math.max(h, nh);

        BufferedImage dst = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        g.setColor(bgFill);
        g.fillRect(0, 0, nw, nh);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        AffineTransform at = new AffineTransform();
        at.translate(nw / 2.0, nh / 2.0);
        at.rotate(angleRad);
        at.translate(-w / 2.0, -h / 2.0);
        g.drawImage(src, at, null);
        g.dispose();
        return dst;
    }

    private double estimateHorizontalShear(boolean[][] bin, int w, int h) {
        int mx = Math.max(2, (int) Math.round(w * 0.05));
        int my = Math.max(2, (int) Math.round(h * 0.05));
        int pad = (int) Math.ceil(h * 0.35);
        int projW = w + pad * 2;
        int[] colCount = new int[projW];
        double cy = h / 2.0;

        List<Integer> fxs = new ArrayList<>();
        List<Integer> fys = new ArrayList<>();
        for (int y = my; y < h - my; y++) {
            for (int x = mx; x < w - mx; x++) {
                if (bin[y][x]) {
                    fxs.add(x);
                    fys.add(y);
                }
            }
        }
        if (fxs.size() < 30) return 0.0;

        double zeroScore = shearProjectionScore(fxs, fys, cy, pad, colCount, 0.0);
        double bestSh = 0.0;
        double bestObj = zeroScore;

        for (int step = -10; step <= 10; step++) {
            double sh = step * 0.03;
            double rawScore = shearProjectionScore(fxs, fys, cy, pad, colCount, sh);
            // Điều chuẩn nhẹ để biển số thẳng tự nhiên giữ nguyên sh = 0
            double obj = rawScore - 0.02 * sh * sh * zeroScore;
            if (obj > bestObj) {
                bestObj = obj;
                bestSh = sh;
            }
        }
        return bestSh;
    }

    private double shearProjectionScore(List<Integer> fxs, List<Integer> fys, double cy, int pad, int[] colCount, double sh) {
        Arrays.fill(colCount, 0);
        int n = fxs.size();
        int maxCol = colCount.length - 1;
        for (int i = 0; i < n; i++) {
            int xp = (int) Math.round(fxs.get(i) - sh * (fys.get(i) - cy)) + pad;
            if (xp >= 0 && xp <= maxCol) {
                colCount[xp]++;
            }
        }
        double sumSq = 0.0;
        for (int c : colCount) {
            sumSq += (double) c * c;
        }
        return sumSq;
    }

    private BufferedImage shearCrop(BufferedImage src, double shearX, Color bgFill) {
        int w = src.getWidth();
        int h = src.getHeight();
        int extra = (int) Math.ceil(Math.abs(shearX) * h * 0.55);
        int nw = w + extra * 2;
        BufferedImage dst = new BufferedImage(nw, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        g.setColor(bgFill);
        g.fillRect(0, 0, nw, h);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        // x' = x + shearX * (y - h/2)
        AffineTransform at = new AffineTransform();
        at.translate(nw / 2.0, h / 2.0);
        at.shear(shearX, 0.0);
        at.translate(-w / 2.0, -h / 2.0);
        g.drawImage(src, at, null);
        g.dispose();
        return dst;
    }

    // --------------------------------------------------- Plate Localization

    private LocatedPlate locatePlateRegion(BufferedImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        boolean[][] isPlateLight = new boolean[h][w];
        boolean[][] isPlateYellow = new boolean[h][w];
        boolean[][] isPlateBlue = new boolean[h][w];

        int lightCnt = 0, yellowCnt = 0, blueCnt = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = img.getRGB(x, y);
                int r = (rgb >> 16) & 0xff;
                int g = (rgb >> 8) & 0xff;
                int b = rgb & 0xff;
                int maxC = Math.max(r, Math.max(g, b));
                int minC = Math.min(r, Math.min(g, b));
                int sat = maxC - minC;

                if (r > 185 && g > 185 && b > 175 && sat < 45) {
                    isPlateLight[y][x] = true;
                    lightCnt++;
                } else if (r > 165 && g > 135 && b < 115 && (r - b) > 65) {
                    isPlateYellow[y][x] = true;
                    yellowCnt++;
                } else if (b > 110 && (b - r) > 45 && (b - g) > 25 && maxC < 235) {
                    isPlateBlue[y][x] = true;
                    blueCnt++;
                }
            }
        }

        // Nếu ảnh đã là ảnh chụp cận vùng biển số sáng màu thì giữ luôn phần lớn ảnh
        double area = (double) w * h;
        double aspect = (double) w / h;
        if (aspect >= 1.1 && aspect <= 5.5 && (lightCnt / area > 0.45 || yellowCnt / area > 0.45 || blueCnt / area > 0.45)) {
            if (yellowCnt >= lightCnt && yellowCnt >= blueCnt) return new LocatedPlate(img, "Biển vàng", false);
            if (blueCnt > lightCnt) return new LocatedPlate(img, "Biển xanh", true);
            return new LocatedPlate(img, "Biển trắng", false);
        }

        Box bestWhite = findBestPlateBlob(isPlateLight, w, h);
        Box bestYellow = findBestPlateBlob(isPlateYellow, w, h);
        Box bestBlue = findBestPlateBlob(isPlateBlue, w, h);

        Box chosen = null;
        String colorName = "Biển trắng";
        boolean lightText = false;
        int bestScore = 0;

        if (bestWhite != null) {
            int s = scorePlateCandidate(bestWhite, img);
            if (s > bestScore) { bestScore = s; chosen = bestWhite; colorName = "Biển trắng"; lightText = false; }
        }
        if (bestYellow != null) {
            int s = scorePlateCandidate(bestYellow, img);
            if (s > bestScore) { bestScore = s; chosen = bestYellow; colorName = "Biển vàng"; lightText = false; }
        }
        if (bestBlue != null) {
            int s = scorePlateCandidate(bestBlue, img);
            if (s > bestScore) { bestScore = s; chosen = bestBlue; colorName = "Biển xanh"; lightText = true; }
        }

        if (chosen == null) {
            return null;
        }
        int pad = Math.max(2, Math.min(8, chosen.height() / 22));
        int x0 = Math.max(0, chosen.x0 - pad);
        int y0 = Math.max(0, chosen.y0 - pad);
        int x1 = Math.min(w - 1, chosen.x1 + pad);
        int y1 = Math.min(h - 1, chosen.y1 + pad);
        return new LocatedPlate(img.getSubimage(x0, y0, x1 - x0 + 1, y1 - y0 + 1), colorName, lightText);
    }

    private Box findBestPlateBlob(boolean[][] mask, int w, int h) {
        boolean[][] vis = new boolean[h][w];
        Box best = null;
        double bestMetric = 0.0;
        Deque<int[]> q = new ArrayDeque<>();
        int[] dx = {1, -1, 0, 0};
        int[] dy = {0, 0, 1, -1};

        for (int y = 0; y < h; y += 2) {
            for (int x = 0; x < w; x += 2) {
                if (!mask[y][x] || vis[y][x]) continue;
                int minX = x, maxX = x, minY = y, maxY = y, area = 0;
                vis[y][x] = true;
                q.add(new int[]{x, y});
                while (!q.isEmpty()) {
                    int[] cur = q.poll();
                    area++;
                    int cx = cur[0], cy = cur[1];
                    if (cx < minX) minX = cx;
                    if (cx > maxX) maxX = cx;
                    if (cy < minY) minY = cy;
                    if (cy > maxY) maxY = cy;
                    for (int k = 0; k < 4; k++) {
                        int nx = cx + dx[k];
                        int ny = cy + dy[k];
                        if (nx >= 0 && nx < w && ny >= 0 && ny < h && mask[ny][nx] && !vis[ny][nx]) {
                            vis[ny][nx] = true;
                            q.add(new int[]{nx, ny});
                        }
                    }
                }
                int bw = maxX - minX + 1;
                int bh = maxY - minY + 1;
                if (bw < 65 || bh < 24 || bw > w * 0.96 || bh > h * 0.92) continue;
                double ratio = (double) bw / bh;
                if (ratio < 1.05 || ratio > 5.4) continue;
                double fill = (double) area / (bw * bh);
                if (fill < 0.36) continue;
                double metric = area * Math.min(1.0, fill / 0.65);
                if (metric > bestMetric) {
                    bestMetric = metric;
                    best = new Box(minX, minY, maxX, maxY, area);
                }
            }
        }
        return best;
    }

    private int scorePlateCandidate(Box b, BufferedImage img) {
        int transitions = 0;
        int yStart = b.y0 + b.height() / 5;
        int yEnd = b.y1 - b.height() / 5;
        for (int y = yStart; y <= yEnd; y += 3) {
            int prev = lum(img.getRGB(b.x0, y));
            for (int x = b.x0 + 2; x <= b.x1; x += 2) {
                int cur = lum(img.getRGB(x, y));
                if (Math.abs(cur - prev) > 75) transitions++;
                prev = cur;
            }
        }
        return transitions * 10 + Math.min(5000, b.area() / 20);
    }

    // --------------------------------------------------- Character Segmentation

    private void clearBorderConnectedFrames(boolean[][] bin, int w, int h) {
        // 1) Xóa các hàng/cột sát biên có mật độ foreground cao (viền khung ngang/dọc)
        int marginY = Math.max(2, h / 18);
        int marginX = Math.max(2, w / 28);
        for (int y = 0; y < marginY; y++) {
            clearIfSolidRow(bin, y, w, 0.55);
            clearIfSolidRow(bin, h - 1 - y, w, 0.55);
        }
        for (int x = 0; x < marginX; x++) {
            clearIfSolidCol(bin, x, h, 0.55);
            clearIfSolidCol(bin, w - 1 - x, h, 0.55);
        }

        // 2) Loang BFS từ các điểm foreground trong viền 2px ngoài cùng để loại khung nghiêng dính biên
        boolean[][] vis = new boolean[h][w];
        int[] dx = {1, -1, 0, 0, 1, 1, -1, -1};
        int[] dy = {0, 0, 1, -1, 1, -1, 1, -1};
        Deque<int[]> q = new ArrayDeque<>();
        List<int[]> comp = new ArrayList<>();

        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                boolean onOuter = (x <= 1 || x >= w - 2 || y <= 1 || y >= h - 2);
                if (!onOuter || !bin[y][x] || vis[y][x]) continue;

                comp.clear();
                int minX = x, maxX = x, minY = y, maxY = y;
                vis[y][x] = true;
                q.add(new int[]{x, y});
                while (!q.isEmpty()) {
                    int[] cur = q.poll();
                    comp.add(cur);
                    int cx = cur[0], cy = cur[1];
                    if (cx < minX) minX = cx;
                    if (cx > maxX) maxX = cx;
                    if (cy < minY) minY = cy;
                    if (cy > maxY) maxY = cy;
                    for (int k = 0; k < 8; k++) {
                        int nx = cx + dx[k];
                        int ny = cy + dy[k];
                        if (nx >= 0 && nx < w && ny >= 0 && ny < h && bin[ny][nx] && !vis[ny][nx]) {
                            vis[ny][nx] = true;
                            q.add(new int[]{nx, ny});
                        }
                    }
                }
                int bw = maxX - minX + 1;
                int bh = maxY - minY + 1;
                boolean spansFrame = (bw > w * 0.42) || (bh > h * 0.48);
                boolean inEdgeStrip = (maxX < w * 0.08) || (minX > w * 0.92)
                        || (maxY < h * 0.08) || (minY > h * 0.92);
                if (spansFrame || inEdgeStrip) {
                    for (int[] p : comp) {
                        bin[p[1]][p[0]] = false;
                    }
                }
            }
        }

        // 3) Luôn bỏ 1 pixel ngoài cùng
        for (int x = 0; x < w; x++) { bin[0][x] = false; bin[h - 1][x] = false; }
        for (int y = 0; y < h; y++) { bin[y][0] = false; bin[y][w - 1] = false; }
    }

    private void clearIfSolidRow(boolean[][] bin, int y, int w, double ratio) {
        int c = 0;
        for (int x = 0; x < w; x++) if (bin[y][x]) c++;
        if (c > w * ratio) for (int x = 0; x < w; x++) bin[y][x] = false;
    }

    private void clearIfSolidCol(boolean[][] bin, int x, int h, double ratio) {
        int c = 0;
        for (int y = 0; y < h; y++) if (bin[y][x]) c++;
        if (c > h * ratio) for (int y = 0; y < h; y++) bin[y][x] = false;
    }

    private List<Box> findCharacterBoxes(boolean[][] bin, int w, int h) {
        boolean[][] vis = new boolean[h][w];
        List<Box> raw = new ArrayList<>();
        Deque<int[]> q = new ArrayDeque<>();
        int[] dx = {1, -1, 0, 0};
        int[] dy = {0, 0, 1, -1};
        int minArea = Math.max(18, (int) Math.round(h * h * 0.004));

        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (!bin[y][x] || vis[y][x]) continue;
                int minX = x, maxX = x, minY = y, maxY = y, area = 0;
                vis[y][x] = true;
                q.add(new int[]{x, y});
                while (!q.isEmpty()) {
                    int[] cur = q.poll();
                    area++;
                    int cx = cur[0], cy = cur[1];
                    if (cx < minX) minX = cx;
                    if (cx > maxX) maxX = cx;
                    if (cy < minY) minY = cy;
                    if (cy > maxY) maxY = cy;
                    for (int k = 0; k < 4; k++) {
                        int nx = cx + dx[k];
                        int ny = cy + dy[k];
                        if (nx >= 0 && nx < w && ny >= 0 && ny < h && bin[ny][nx] && !vis[ny][nx]) {
                            vis[ny][nx] = true;
                            q.add(new int[]{nx, ny});
                        }
                    }
                }
                int bw = maxX - minX + 1;
                int bh = maxY - minY + 1;
                if (bh < h * 0.22 || bh > h * 0.88) continue;
                if (bw > w * 0.28 || bw < 3) continue;
                if (area < minArea) continue;
                double aspect = (double) bw / bh;
                if (aspect > 1.25) continue;
                if (minY <= 1 || maxY >= h - 2 || minX <= 1 || maxX >= w - 2) {
                    if (bh > h * 0.65 && bw > w * 0.14) continue;
                }
                raw.add(new Box(minX, minY, maxX, maxY, area));
            }
        }

        if (raw.isEmpty()) return raw;
        double medH = medianHeight(raw);
        List<Box> filtered = new ArrayList<>();
        for (Box b : raw) {
            if (b.height() >= medH * 0.62 && b.height() <= medH * 1.38) {
                filtered.add(b);
            }
        }
        return filtered;
    }

    private List<Box> pruneRowOutliers(List<Box> row, int w, int h, int maxAllowed) {
        if (row.size() <= 2) return row;
        double medH = medianHeight(row);
        double medW = medianWidth(row);
        double medCy = medianCy(row);

        List<Box> kept = new ArrayList<>();
        for (Box b : row) {
            if (b.height() < medH * 0.72 || b.height() > medH * 1.28) continue;
            if (Math.abs(b.cy() - medCy) > medH * 0.45) continue;
            boolean nearXEdge = (b.x0 <= w * 0.03) || (b.x1 >= w * 0.97);
            if (nearXEdge && (b.height() > medH * 1.15 || b.width() < medW * 0.50)) continue;
            kept.add(b);
        }
        if (kept.size() < 2) kept = new ArrayList<>(row);
        kept.sort(Comparator.comparingInt(b -> b.x0));

        // Cắt nhiễu ở mép trái/phải nếu vượt quá số ký tự tối đa hợp lệ của dòng
        while (kept.size() > maxAllowed) {
            double rMedH = medianHeight(kept);
            double rMedW = medianWidth(kept);
            double rMedCy = medianCy(kept);
            Box first = kept.get(0);
            Box last = kept.get(kept.size() - 1);
            double dFirst = outlierDeviation(first, rMedH, rMedW, rMedCy, w);
            double dLast = outlierDeviation(last, rMedH, rMedW, rMedCy, w);
            if (dFirst >= dLast) kept.remove(0);
            else kept.remove(kept.size() - 1);
        }
        return kept;
    }

    private double outlierDeviation(Box b, double medH, double medW, double medCy, int w) {
        double hDev = Math.abs(b.height() - medH) / Math.max(1.0, medH);
        double wDev = Math.abs(b.width() - medW) / Math.max(1.0, medW);
        double yDev = Math.abs(b.cy() - medCy) / Math.max(1.0, medH);
        double edgeBonus = (b.x0 <= w * 0.04 || b.x1 >= w * 0.96) ? 0.35 : 0.0;
        return hDev * 1.8 + yDev * 1.5 + wDev * 0.8 + edgeBonus;
    }

    private double medianHeight(List<Box> boxes) {
        List<Integer> hs = boxes.stream().map(Box::height).sorted().toList();
        return hs.get(hs.size() / 2);
    }

    private double medianWidth(List<Box> boxes) {
        List<Integer> ws = boxes.stream().map(Box::width).sorted().toList();
        return ws.get(ws.size() / 2);
    }

    private double medianCy(List<Box> boxes) {
        List<Double> ys = boxes.stream().map(Box::cy).sorted().toList();
        return ys.get(ys.size() / 2);
    }

    // --------------------------------------------------- Template Matching (NCC)

    private enum CharKind { DIGIT, LETTER, ANY }

    private CharKind expectedKindForTop(boolean twoLines, int index, int rowLen) {
        if (index == 0 || index == 1) return CharKind.DIGIT;
        if (index == 2) return CharKind.LETTER;
        if (twoLines && rowLen == 4 && index == 3) return CharKind.ANY;
        return CharKind.DIGIT;
    }

    private MatchScore matchBox(boolean[][] bin, Box b, CharKind kind) {
        RasterizedGlyph glyph = rasterizeGlyph(bin, b.x0, b.y0, b.x1, b.y1);
        double[] vec = glyph.vec();
        double[][] cells = glyph.cells();
        double aspect = (double) b.width() / Math.max(1, b.height());

        // Mật độ mực theo vùng cấu trúc để phân biệt các cặp dễ nhầm (C/0, 6/8, A/X, 1/0)
        double rightMid = regionMean(cells, 11, 15, 8, 15);
        double upperRight = regionMean(cells, 10, 15, 5, 10);
        double lowerLeft = regionMean(cells, 0, 5, 13, 18);
        double topMid = regionMean(cells, 5, 10, 0, 4);
        double botMid = regionMean(cells, 5, 10, 18, 23);

        char bestChar = '?';
        double bestScore = -1.0;

        for (GlyphTemplate tpl : templates) {
            char ch = tpl.ch();
            boolean isDigit = Character.isDigit(ch);
            if (kind == CharKind.DIGIT && !isDigit) continue;
            if (kind == CharKind.LETTER && isDigit) continue;

            double ncc = cosineNcc(vec, tpl.vec());

            // Hiệu chỉnh cấu trúc nhẹ
            if (rightMid < 0.16) {
                if (ch == 'C') ncc += 0.12;
                else if (ch == '0' || ch == '8' || ch == 'D') ncc -= 0.12;
            }
            if (upperRight < 0.18 && lowerLeft > 0.32) {
                if (ch == '6') ncc += 0.12;
                else if (ch == '8' || ch == '0') ncc -= 0.10;
            }
            if (topMid > 0.32 && botMid < 0.14) {
                if (ch == 'A') ncc += 0.10;
                else if (ch == 'X') ncc -= 0.12;
            }
            if (aspect < 0.36) {
                if (ch == '1' || ch == 'I') ncc += 0.08;
                else if (ch == '0' || ch == '8' || ch == '6' || ch == '9') ncc -= 0.10;
            }

            if (ncc > bestScore) {
                bestScore = ncc;
                bestChar = ch;
            }
        }
        return new MatchScore(bestChar, bestScore);
    }

    private static double regionMean(double[][] cells, int x0, int x1, int y0, int y1) {
        double sum = 0.0;
        int cnt = 0;
        for (int y = Math.max(0, y0); y <= Math.min(TPL_H - 1, y1); y++) {
            for (int x = Math.max(0, x0); x <= Math.min(TPL_W - 1, x1); x++) {
                sum += cells[y][x];
                cnt++;
            }
        }
        return cnt == 0 ? 0.0 : sum / cnt;
    }

    private String formatVietnamesePlate(String top, String bottom, boolean twoLines) {
        if (twoLines) {
            String left = top.trim();
            String right = bottom.trim();
            if (right.length() == 5) {
                return left + "-" + right.substring(0, 3) + "." + right.substring(3);
            }
            return left + "-" + right;
        }
        if (top.length() >= 8) {
            return top.substring(0, 3) + "-" + top.substring(3, 6) + "." + top.substring(6, Math.min(8, top.length()));
        }
        if (top.length() == 7) {
            return top.substring(0, 3) + "-" + top.substring(3);
        }
        return top;
    }

    private RasterizedGlyph rasterizeGlyph(boolean[][] bin, int x0, int y0, int x1, int y1) {
        int sw = x1 - x0 + 1;
        int sh = y1 - y0 + 1;
        double aspect = (double) sw / Math.max(1, sh);
        double[][] cells = new double[TPL_H][TPL_W];

        if (aspect < 0.34) {
            // Giữ tỷ lệ ở giữa cho ký tự rất hẹp ('1', 'I') để tránh kéo bẹt thành khối đặc
            double scale = Math.min((double) TPL_W / sw, (double) TPL_H / sh);
            int dw = Math.max(1, (int) Math.round(sw * scale));
            int dh = Math.max(1, (int) Math.round(sh * scale));
            int ox = (TPL_W - dw) / 2;
            int oy = (TPL_H - dh) / 2;
            for (int ty = 0; ty < dh; ty++) {
                double sy0 = y0 + (ty * (double) sh) / dh;
                double sy1 = y0 + ((ty + 1) * (double) sh) / dh;
                for (int tx = 0; tx < dw; tx++) {
                    double sx0 = x0 + (tx * (double) sw) / dw;
                    double sx1 = x0 + ((tx + 1) * (double) sw) / dw;
                    cells[oy + ty][ox + tx] = sampleAreaAverage(bin, sx0, sy0, sx1, sy1);
                }
            }
        } else {
            // Kéo khít toàn bộ lưới 16x24 bằng lấy mẫu trung bình diện tích (area-averaging)
            for (int ty = 0; ty < TPL_H; ty++) {
                double sy0 = y0 + (ty * (double) sh) / TPL_H;
                double sy1 = y0 + ((ty + 1) * (double) sh) / TPL_H;
                for (int tx = 0; tx < TPL_W; tx++) {
                    double sx0 = x0 + (tx * (double) sw) / TPL_W;
                    double sx1 = x0 + ((tx + 1) * (double) sw) / TPL_W;
                    cells[ty][tx] = sampleAreaAverage(bin, sx0, sy0, sx1, sy1);
                }
            }
        }

        double[] vec = new double[TPL_W * TPL_H];
        for (int ty = 0; ty < TPL_H; ty++) {
            for (int tx = 0; tx < TPL_W; tx++) {
                vec[ty * TPL_W + tx] = cells[ty][tx];
            }
        }
        return new RasterizedGlyph(normalizeZeroMean(vec), cells);
    }

    private static double sampleAreaAverage(boolean[][] bin, double sx0, double sy0, double sx1, double sy1) {
        int h = bin.length;
        int w = bin[0].length;
        int ix0 = Math.max(0, (int) Math.floor(sx0));
        int iy0 = Math.max(0, (int) Math.floor(sy0));
        int ix1 = Math.min(w - 1, Math.max(ix0, (int) Math.floor(sx1 - 1e-6)));
        int iy1 = Math.min(h - 1, Math.max(iy0, (int) Math.floor(sy1 - 1e-6)));

        double sum = 0.0;
        double weight = 0.0;
        for (int y = iy0; y <= iy1; y++) {
            double wy = Math.min(sy1, y + 1.0) - Math.max(sy0, y);
            if (wy <= 0) wy = 1.0;
            for (int x = ix0; x <= ix1; x++) {
                double wx = Math.min(sx1, x + 1.0) - Math.max(sx0, x);
                if (wx <= 0) wx = 1.0;
                double ww = wx * wy;
                sum += (bin[y][x] ? 1.0 : 0.0) * ww;
                weight += ww;
            }
        }
        return weight > 0 ? sum / weight : 0.0;
    }

    private List<GlyphTemplate> buildTemplates() {
        Set<String> available = new HashSet<>(Arrays.asList(
                GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
        LinkedHashSet<String> chosenFonts = new LinkedHashSet<>();
        for (String candidate : new String[]{"Nimbus Sans Narrow", "Liberation Sans", "Roboto", "DejaVu Sans", "SansSerif"}) {
            if ("SansSerif".equals(candidate) || available.contains(candidate)) {
                chosenFonts.add(candidate);
            }
        }
        double[] scaleXs = {0.68, 0.85, 1.0};
        List<GlyphTemplate> list = new ArrayList<>();

        for (String fontName : chosenFonts) {
            Font base = new Font(fontName, Font.BOLD, 44);
            for (double sx : scaleXs) {
                Font font = sx == 1.0 ? base : base.deriveFont(AffineTransform.getScaleInstance(sx, 1.0));
                for (int i = 0; i < CHARSET.length(); i++) {
                    char c = CHARSET.charAt(i);
                    list.add(new GlyphTemplate(c, renderGlyphVector(c, font)));
                }
            }
        }
        return list;
    }

    private double[] renderGlyphVector(char c, Font font) {
        int canvasW = 72, canvasH = 72;
        BufferedImage img = new BufferedImage(canvasW, canvasH, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, canvasW, canvasH);
        g.setColor(Color.BLACK);
        g.setFont(font);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        FontMetrics fm = g.getFontMetrics();
        String s = String.valueOf(c);
        int tx = (canvasW - fm.stringWidth(s)) / 2;
        int ty = (canvasH - fm.getHeight()) / 2 + fm.getAscent();
        g.drawString(s, tx, ty);
        g.dispose();

        boolean[][] bin = new boolean[canvasH][canvasW];
        int minX = canvasW, maxX = -1, minY = canvasH, maxY = -1;
        for (int y = 0; y < canvasH; y++) {
            for (int x = 0; x < canvasW; x++) {
                int v = img.getRGB(x, y) & 0xff;
                if (v < 128) {
                    bin[y][x] = true;
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        if (maxX < minX || maxY < minY) {
            return new double[TPL_W * TPL_H];
        }
        return rasterizeGlyph(bin, minX, minY, maxX, maxY).vec();
    }

    private static double[] normalizeZeroMean(double[] v) {
        double mean = 0.0;
        for (double x : v) mean += x;
        mean /= v.length;
        double norm = 0.0;
        for (int i = 0; i < v.length; i++) {
            v[i] -= mean;
            norm += v[i] * v[i];
        }
        norm = Math.sqrt(norm);
        if (norm > 1e-8) {
            for (int i = 0; i < v.length; i++) v[i] /= norm;
        }
        return v;
    }

    private static double cosineNcc(double[] a, double[] b) {
        double dot = 0.0;
        for (int i = 0; i < a.length; i++) dot += a[i] * b[i];
        return dot;
    }

    // --------------------------------------------------- Image Utilities

    private static BufferedImage scaleDownIfNeeded(BufferedImage src, int maxDim) {
        int maxSide = Math.max(src.getWidth(), src.getHeight());
        if (maxSide <= maxDim) return src;
        double scale = (double) maxDim / maxSide;
        int nw = Math.max(1, (int) Math.round(src.getWidth() * scale));
        int nh = Math.max(1, (int) Math.round(src.getHeight() * scale));
        BufferedImage dst = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, nw, nh, null);
        g.dispose();
        return dst;
    }

    private static int[][] toGrayscale(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight();
        int[][] g = new int[h][w];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) g[y][x] = lum(img.getRGB(x, y));
        }
        return g;
    }

    private static int lum(int rgb) {
        int r = (rgb >> 16) & 0xff;
        int g = (rgb >> 8) & 0xff;
        int b = rgb & 0xff;
        return (int) Math.round(0.299 * r + 0.587 * g + 0.114 * b);
    }

    private static int computeOtsuThreshold(int[][] gray, int w, int h) {
        int[] hist = new int[256];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) hist[gray[y][x]]++;
        }
        int total = w * h;
        double sum = 0;
        for (int t = 0; t < 256; t++) sum += t * hist[t];
        double sumB = 0;
        int wB = 0;
        double varMax = -1;
        int threshold = 128;
        for (int t = 0; t < 256; t++) {
            wB += hist[t];
            if (wB == 0) continue;
            int wF = total - wB;
            if (wF == 0) break;
            sumB += t * hist[t];
            double mB = sumB / wB;
            double mF = (sum - sumB) / wF;
            double varBetween = (double) wB * wF * (mB - mF) * (mB - mF);
            if (varBetween > varMax) {
                varMax = varBetween;
                threshold = t;
            }
        }
        return threshold;
    }

    private static BufferedImage binaryToImage(boolean[][] bin, int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                img.setRGB(x, y, bin[y][x] ? 0x000000 : 0xFFFFFF);
            }
        }
        return img;
    }

    private static String toPngDataUrl(BufferedImage img) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            ImageIO.write(img, "png", bos);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(bos.toByteArray());
        } catch (IOException e) {
            return "";
        }
    }

    private static long elapsedMs(long startNano) {
        return Math.max(1L, (System.nanoTime() - startNano) / 1_000_000L);
    }
}
