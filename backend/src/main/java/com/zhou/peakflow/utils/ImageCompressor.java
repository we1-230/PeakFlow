package com.zhou.peakflow.utils;

import lombok.extern.slf4j.Slf4j;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;

@Slf4j
public final class ImageCompressor {
    public static final int MAX_EDGE_AVATAR = 400;

    public static final int MAX_EDGE_GENERAL = 1600;

    private static final float JPEG_QUALITY = 0.82f;

    private static final long SKIP_BELOW_BYTES = 80 * 1024;

    private ImageCompressor() {
    }

    public static final class Result {
        public final byte[] bytes;
        public final String extension;
        public final boolean changed;
        public final int width;
        public final int height;

        Result(byte[] bytes, String extension, boolean changed, int width, int height) {
            this.bytes = bytes;
            this.extension = extension;
            this.changed = changed;
            this.width = width;
            this.height = height;
        }
    }

    public static Result compress(byte[] rawBytes, String extension, int maxEdge) {
        if (rawBytes == null || rawBytes.length == 0) {
            return new Result(rawBytes, extension, false, 0, 0);
        }
        String ext = extension == null ? "" : extension.toLowerCase();

        if (!".jpg".equals(ext) && !".jpeg".equals(ext) && !".png".equals(ext)) {
            log.debug("【图片压缩】跳过不支持的格式 ext={} size={}", ext, rawBytes.length);
            return new Result(rawBytes, ext, false, 0, 0);
        }

        try {
            BufferedImage src = readImage(rawBytes);
            if (src == null) {
                log.warn("【图片压缩】ImageIO 无法解码，回落原图 ext={} size={}", ext, rawBytes.length);
                return new Result(rawBytes, ext, false, 0, 0);
            }

            int w = src.getWidth();
            int h = src.getHeight();
            int longEdge = Math.max(w, h);

            boolean needResize = longEdge > maxEdge;

            if (!needResize && rawBytes.length <= SKIP_BELOW_BYTES) {
                return new Result(rawBytes, ext, false, w, h);
            }

            BufferedImage target = needResize ? scale(src, maxEdge) : src;
            boolean hasAlpha = target.getColorModel().hasAlpha();

            String outExt = hasAlpha ? ".png" : ".jpg";
            byte[] out = hasAlpha ? writePng(target) : writeJpeg(target, JPEG_QUALITY);

            if (out == null || out.length == 0) {
                log.warn("【图片压缩】重编码结果为空，回落原图");
                return new Result(rawBytes, ext, false, w, h);
            }

            if (out.length >= rawBytes.length) {
                log.debug("【图片压缩】压缩后未变小（{} → {}），保留原图", rawBytes.length, out.length);
                return new Result(rawBytes, ext, false, w, h);
            }

            log.info("【图片压缩】{}x{} → {}x{}，{} → {} bytes（省 {}%）",
                    w, h, target.getWidth(), target.getHeight(),
                    rawBytes.length, out.length,
                    Math.round((1 - (double) out.length / rawBytes.length) * 100));
            return new Result(out, outExt, true, target.getWidth(), target.getHeight());
        } catch (Exception e) {
            log.warn("【图片压缩】处理异常，回落原图：{}", e.getMessage());
            return new Result(rawBytes, ext, false, 0, 0);
        }
    }

    private static BufferedImage readImage(byte[] bytes) {
        try (InputStream in = new ByteArrayInputStream(bytes)) {
            return ImageIO.read(in);
        } catch (IOException e) {
            return null;
        }
    }

    private static BufferedImage scale(BufferedImage src, int maxEdge) {
        int w = src.getWidth();
        int h = src.getHeight();
        double ratio = (double) maxEdge / Math.max(w, h);
        int newW = Math.max(1, (int) Math.round(w * ratio));
        int newH = Math.max(1, (int) Math.round(h * ratio));

        int type = src.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        BufferedImage dst = new BufferedImage(newW, newH, type);
        Graphics2D g = dst.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.drawImage(src, 0, 0, newW, newH, null);
        } finally {
            g.dispose();
        }
        return dst;
    }

    private static byte[] writeJpeg(BufferedImage img, float quality) throws IOException {
        BufferedImage rgb = img;
        if (img.getColorModel().hasAlpha()) {
            rgb = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = rgb.createGraphics();
            try {
                g.drawImage(img, 0, 0, java.awt.Color.WHITE, null);
            } finally {
                g.dispose();
            }
        }

        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        if (!writers.hasNext()) {
            ByteArrayOutputStream fallback = new ByteArrayOutputStream();
            ImageIO.write(rgb, "jpeg", fallback);
            return fallback.toByteArray();
        }

        ImageWriter writer = writers.next();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(bos)) {
            writer.setOutput(ios);
            ImageWriteParam param = writer.getDefaultWriteParam();
            if (param.canWriteCompressed()) {
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(quality);
            }
            writer.write(null, new IIOImage(rgb, null, null), param);
        } finally {
            writer.dispose();
        }
        return bos.toByteArray();
    }

    private static byte[] writePng(BufferedImage img) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", bos);
        return bos.toByteArray();
    }
}
