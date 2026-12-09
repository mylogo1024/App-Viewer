package com.macapkinfo.parse;

import com.macapkinfo.util.Binary;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 定位并解析 ZIP Central Directory 之前的 APK Signing Block。 */
public final class SigningBlock {

    public static final long V2 = 0x7109871aL;
    public static final long V3 = 0xf05368c0L;
    public static final long V31 = 0x1b93ad61L;
    public static final long VERITY_PADDING = 0x42726577L;
    public static final long SOURCE_STAMP = 0x6bff3a3fL;
    public static final long SOURCE_STAMP_V2 = 0x559f8b02L;
    public static final long DEPENDENCY_INFO = 0x504b4453L;
    public static final long STRIPPING_PROTECTION_ATTR = 0xbeeff00dL;
    public static final long PROOF_OF_ROTATION_ATTR = 0x3ba06f8cL;

    private static final long EOCD_SIGNATURE = 0x06054b50L;
    private static final long ZIP64_LOCATOR = 0x07064b50L;
    private static final long ZIP64_EOCD = 0x06064b50L;
    private static final String MAGIC = "APK Sig Block 42";

    private SigningBlock() {
    }

    public static final class Pair {
        public final long id;
        public final byte[] value;

        Pair(long id, byte[] value) {
            this.id = id;
            this.value = value;
        }
    }

    public static final class Result {
        public boolean present;
        public String message = "";
        public long blockOffset = -1;
        public long centralDirOffset = -1;
        public final List<Pair> pairs = new ArrayList<Pair>();

        public boolean has(long id) {
            return value(id) != null;
        }

        public byte[] value(long id) {
            for (Pair p : pairs) {
                if (p.id == id) {
                    return p.value;
                }
            }
            return null;
        }

        public List<Long> ids() {
            List<Long> out = new ArrayList<Long>();
            for (Pair p : pairs) {
                out.add(Long.valueOf(p.id));
            }
            return out;
        }
    }

    public static Result read(File file) throws IOException {
        Result r = new Result();
        RandomAccessFile raf = new RandomAccessFile(file, "r");
        try {
            long len = raf.length();
            if (len < 22) {
                r.message = "文件过小，不是有效的 ZIP/APK";
                return r;
            }
            int tailLen = (int) Math.min(len, 65535L + 22L);
            byte[] tail = new byte[tailLen];
            raf.seek(len - tailLen);
            raf.readFully(tail);

            int eocd = -1;
            for (int i = tailLen - 22; i >= 0; i--) {
                if (Binary.u32(tail, i) == EOCD_SIGNATURE && i + 22 + Binary.u16(tail, i + 20) == tailLen) {
                    eocd = i;
                    break;
                }
            }
            if (eocd < 0) {
                r.message = "未找到 ZIP End Of Central Directory（文件可能已损坏或不是 APK）";
                return r;
            }
            long eocdPos = (len - tailLen) + eocd;
            long cdOffset = Binary.unsigned(Binary.u32(tail, eocd + 16));
            long cdSize = Binary.unsigned(Binary.u32(tail, eocd + 12));
            int cdCount = Binary.u16(tail, eocd + 10);
            long cdEnd = eocdPos;
            if (cdOffset == 0xFFFFFFFFL || cdSize == 0xFFFFFFFFL || cdCount == 0xFFFF) {
                int loc = eocd - 20;
                if (loc >= 0 && Binary.u32(tail, loc) == ZIP64_LOCATOR) {
                    long z64 = Binary.u64(tail, loc + 8);
                    if (z64 >= 0 && z64 + 56 <= len) {
                        byte[] z = new byte[56];
                        raf.seek(z64);
                        raf.readFully(z);
                        if (Binary.u32(z, 0) == ZIP64_EOCD) {
                            cdOffset = Binary.u64(z, 48);
                            cdSize = Binary.u64(z, 40);
                            cdEnd = z64;
                        }
                    }
                }
            }
            // 有些签名工具（如 jarsigner）写入的 ENDOFF 是过期值；
            // 与 java.util.zip.ZipFile 一致，用「EOCD 位置 - 中央目录大小」定位并校验魔数。
            long actual = cdOffset;
            long computed = cdEnd - cdSize;
            if (computed >= 0 && computed + 4 <= len) {
                byte[] sig = new byte[4];
                raf.seek(computed);
                raf.readFully(sig);
                if (Binary.u32(sig, 0) == 0x02014b50L) {
                    actual = computed;
                }
            }
            r.centralDirOffset = actual;
            if (actual < 24 || actual > len) {
                r.message = "Central Directory 偏移非法: " + actual;
                return r;
            }

            byte[] footer = new byte[24];
            raf.seek(actual - 24);
            raf.readFully(footer);
            if (!Binary.magic(footer, 8, MAGIC)) {
                r.message = "无 APK Signing Block（仅有 JAR/v1 签名或未签名）";
                return r;
            }
            long size = Binary.u64(footer, 0);
            if (size < 24 || size > 64L * 1024 * 1024 || actual - size - 8 < 0) {
                r.message = "APK Signing Block 长度异常: " + size;
                return r;
            }
            long blockStart = actual - size - 8;
            int blockLen = (int) (size + 8);
            byte[] block = new byte[blockLen];
            raf.seek(blockStart);
            raf.readFully(block);
            if (Binary.u64(block, 0) != size || !Binary.magic(block, blockLen - 16, MAGIC)) {
                r.message = "APK Signing Block 头尾校验不一致";
                return r;
            }
            r.present = true;
            r.blockOffset = blockStart;
            r.message = "已找到 APK Signing Block";

            int end = blockLen - 24;
            int pos = 8;
            while (pos + 12 <= end) {
                long pairLen = Binary.u64(block, pos);
                if (pairLen < 4 || pairLen > end - pos - 8) {
                    break;
                }
                long id = Binary.unsigned(Binary.u32(block, pos + 8));
                int valueLen = (int) (pairLen - 4);
                byte[] value = Arrays.copyOfRange(block, pos + 12, pos + 12 + valueLen);
                r.pairs.add(new Pair(id, value));
                pos += 8 + (int) pairLen;
            }
            return r;
        } finally {
            raf.close();
        }
    }

    public static String nameOf(long id) {
        if (id == V2) {
            return "APK 签名方案 v2";
        }
        if (id == V3) {
            return "APK 签名方案 v3";
        }
        if (id == V31) {
            return "APK 签名方案 v3.1";
        }
        if (id == VERITY_PADDING) {
            return "verity 填充块 (对齐)";
        }
        if (id == SOURCE_STAMP || id == SOURCE_STAMP_V2) {
            return "来源印章 Source Stamp (分发来源证明)";
        }
        if (id == DEPENDENCY_INFO) {
            return "SDK 依赖信息块 (Google Play)";
        }
        return "扩展块 ID 0x" + Long.toHexString(id);
    }

    public static boolean isStamp(long id) {
        return id == SOURCE_STAMP || id == SOURCE_STAMP_V2;
    }
}
