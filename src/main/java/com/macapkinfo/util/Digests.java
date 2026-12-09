package com.macapkinfo.util;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** 文件与证书的摘要计算。 */
public final class Digests {

    private Digests() {
    }

    public static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    public static String pretty(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 3);
        for (int i = 0; i < data.length; i++) {
            if (i > 0) {
                sb.append(':');
            }
            int v = data[i] & 0xFF;
            sb.append(Character.forDigit((v >> 4) & 0xF, 16));
            sb.append(Character.forDigit(v & 0xF, 16));
        }
        return sb.toString().toUpperCase(java.util.Locale.ROOT);
    }

    public static String pretty(String compactHex) {
        if (compactHex == null || compactHex.length() == 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < compactHex.length(); i += 2) {
            if (i > 0) {
                sb.append(':');
            }
            sb.append(compactHex.substring(i, Math.min(i + 2, compactHex.length())).toUpperCase(java.util.Locale.ROOT));
        }
        return sb.toString();
    }

    public static String of(byte[] data, String algorithm) {
        try {
            return hex(MessageDigest.getInstance(algorithm).digest(data));
        } catch (NoSuchAlgorithmException e) {
            return "不支持 " + algorithm;
        }
    }

    public static String md5(byte[] data) {
        return of(data, "MD5");
    }

    public static String sha1(byte[] data) {
        return of(data, "SHA-1");
    }

    public static String sha256(byte[] data) {
        return of(data, "SHA-256");
    }

    public static String humanSize(long bytes) {
        if (bytes < 0) {
            return "未知";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        String[] units = {"KB", "MB", "GB", "TB"};
        double v = bytes;
        int idx = -1;
        while (v >= 1024 && idx < units.length - 1) {
            v /= 1024;
            idx++;
        }
        return String.format(java.util.Locale.ROOT, "%.2f %s", v, units[idx]);
    }
}
