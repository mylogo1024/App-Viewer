package com.macapkinfo.util;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

/** 图片解码：优先使用 ImageIO，WebP 等格式在 macOS 上回退到系统 sips。 */
public final class Images {

    private Images() {
    }

    public static BufferedImage decode(byte[] data) {
        if (data == null || data.length == 0) {
            return null;
        }
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(data));
            if (img != null) {
                return img;
            }
        } catch (Exception ignored) {
        }
        if (isWebp(data)) {
            return decodeWithSips(data);
        }
        return null;
    }

    public static boolean isWebp(byte[] d) {
        return d != null && d.length > 16
                && d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F'
                && d[8] == 'W' && d[9] == 'E' && d[10] == 'B' && d[11] == 'P';
    }

    /** macOS 自带 sips 可解码 WebP；其它平台没有该命令时静默失败，由调用方回退到占位图。 */
    private static BufferedImage decodeWithSips(byte[] data) {
        File in = null;
        File out = null;
        try {
            in = File.createTempFile("appviewer-img-", ".webp");
            out = File.createTempFile("appviewer-img-", ".png");
            Files.write(in.toPath(), data);
            ProcessBuilder pb = new ProcessBuilder("sips", "-s", "format", "png",
                    in.getAbsolutePath(), "--out", out.getAbsolutePath());
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            InputStream es = proc.getInputStream();
            byte[] buf = new byte[512];
            while (es.read(buf) >= 0) {
                // 丢弃 sips 输出
            }
            es.close();
            if (!proc.waitFor(15, TimeUnit.SECONDS)) {
                proc.destroyForcibly();
                return null;
            }
            if (proc.exitValue() != 0 || out.length() == 0) {
                return null;
            }
            return ImageIO.read(out);
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (in != null) {
                in.delete();
            }
            if (out != null) {
                out.delete();
            }
        }
    }
}
