package com.macapkinfo.util;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 小端字节读取与 Android 二进制资源（ResStringPool）解析。 */
public final class Binary {

    private Binary() {
    }

    public static int u8(byte[] b, int p) {
        return b[p] & 0xFF;
    }

    public static int u16(byte[] b, int p) {
        return (b[p] & 0xFF) | ((b[p + 1] & 0xFF) << 8);
    }

    public static int u32(byte[] b, int p) {
        return (b[p] & 0xFF) | ((b[p + 1] & 0xFF) << 8)
                | ((b[p + 2] & 0xFF) << 16) | ((b[p + 3] & 0xFF) << 24);
    }

    public static long u64(byte[] b, int p) {
        return (u32(b, p) & 0xFFFFFFFFL) | ((u32(b, p + 4) & 0xFFFFFFFFL) << 32);
    }

    public static long unsigned(int v) {
        return v & 0xFFFFFFFFL;
    }

    public static String ascii(byte[] b, int p, int len) {
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append((char) (b[p + i] & 0xFF));
        }
        return sb.toString();
    }

    public static boolean magic(byte[] b, int p, String s) {
        if (p < 0 || p + s.length() > b.length) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (b[p + i] != (byte) s.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    public static String hex(int v) {
        return String.format("%08x", v);
    }

    public static String hexLong(long v) {
        return String.format("%016x", v);
    }

    public static void check(byte[] b, int p, int len, int limit) throws IOException {
        if (p < 0 || len < 0 || p > limit || (long) p + len > limit || (long) p + len > b.length) {
            throw new IOException("二进制数据越界: offset=" + p + ", len=" + len + ", limit=" + limit);
        }
    }

    /** Android ResStringPool chunk。 */
    public static final class StringPool {
        public final List<String> strings;
        public final boolean utf8;

        public StringPool(List<String> strings, boolean utf8) {
            this.strings = strings;
            this.utf8 = utf8;
        }

        public String get(int index) {
            if (index < 0 || index >= strings.size()) {
                return "";
            }
            return strings.get(index);
        }

        public int size() {
            return strings.size();
        }
    }

    public static StringPool stringPool(byte[] b, int off) throws IOException {
        int type = u16(b, off);
        if (type != 0x0001) {
            throw new IOException("期望字符串池 chunk(0x0001)，实际 0x" + Integer.toHexString(type));
        }
        int headerSize = u16(b, off + 2);
        int chunkSize = u32(b, off + 4);
        int stringCount = u32(b, off + 8);
        int flags = u32(b, off + 16);
        int stringsStart = u32(b, off + 20);
        boolean utf8 = (flags & 0x00000100) != 0;
        int offsetsBase = off + headerSize;
        int dataBase = off + stringsStart;
        int end = off + chunkSize;
        if (chunkSize < headerSize || end > b.length || end < off) {
            throw new IOException("字符串池 chunk 长度非法: " + chunkSize);
        }
        if (stringCount < 0 || stringCount > 1000000) {
            throw new IOException("字符串池条目数非法: " + stringCount);
        }
        check(b, offsetsBase, stringCount * 4, end);
        List<String> list = new ArrayList<String>(stringCount);
        for (int i = 0; i < stringCount; i++) {
            int rel = u32(b, offsetsBase + i * 4);
            int p = dataBase + rel;
            if (p < dataBase || p >= end || p >= b.length) {
                list.add("");
            } else {
                list.add(readPoolString(b, p, utf8, end));
            }
        }
        return new StringPool(list, utf8);
    }

    public static String readPoolString(byte[] b, int p, boolean utf8, int limit) {
        try {
            if (p < 0 || p >= b.length || p >= limit) {
                return "";
            }
            if (utf8) {
                int[] l1 = length8(b, p, limit);
                int p2 = p + l1[1];
                int[] l2 = length8(b, p2, limit);
                int start = p2 + l2[1];
                int len = l2[0];
                int max = Math.min(b.length, limit) - start;
                if (max <= 0) {
                    return "";
                }
                return new String(b, start, Math.min(len, max), "UTF-8");
            }
            int[] l = length16(b, p, limit);
            int start = p + l[1];
            int len = l[0] * 2;
            int max = Math.min(b.length, limit) - start;
            if (max <= 0) {
                return "";
            }
            len = Math.min(len, max) & ~1;
            return new String(b, start, Math.max(0, len), "UTF-16LE");
        } catch (Exception e) {
            return "";
        }
    }

    /** 返回 {值, 占用字节数}，UTF-8 字符串长度：高位为 1 时使用两个字节。 */
    private static int[] length8(byte[] b, int p, int limit) {
        if (p + 1 >= b.length || p + 1 >= limit) {
            return new int[]{0, 1};
        }
        int v = u8(b, p);
        if ((v & 0x80) != 0) {
            return new int[]{((v & 0x7F) << 8) | u8(b, p + 1), 2};
        }
        return new int[]{v, 1};
    }

    /** 返回 {值, 占用字节数}，UTF-16 字符串长度：高位为 1 时使用两个 uint16。 */
    private static int[] length16(byte[] b, int p, int limit) {
        if (p + 2 >= b.length || p + 2 >= limit) {
            return new int[]{0, 2};
        }
        int v = u16(b, p);
        if ((v & 0x8000) != 0) {
            return new int[]{((v & 0x7FFF) << 16) | u16(b, p + 2), 4};
        }
        return new int[]{v, 2};
    }
}
