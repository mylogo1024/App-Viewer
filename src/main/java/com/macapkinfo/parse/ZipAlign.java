package com.macapkinfo.parse;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/**
 * ZIP / APK 对齐检测（zipalign）。
 *
 * <p>zipalign 的核心保证：所有未压缩（STORED）条目的数据起始偏移按 4 字节对齐，
 * 使系统可直接 mmap 资源。Android 15+ 还要求以 STORED 存放的 64 位 .so
 * 按 16 KB 页对齐（zipalign -P 16 / AGP 8.5+ 默认）。</p>
 */
public final class ZipAlign {

    private static final int EOCD_SIG = 0x06054b50;
    private static final int ZIP64_LOCATOR_SIG = 0x07064b50;
    private static final int ZIP64_EOCD_SIG = 0x06064b50;
    private static final int CEN_SIG = 0x02014b50;
    private static final int LOC_SIG = 0x04034b50;

    public static final long PAGE_16K = 16384L;

    private ZipAlign() {
    }

    public static final class Result {
        public boolean parsed;
        public String message = "";
        public int entryCount;
        public int storedCount;
        public int misalignedCount;
        public int checkedAllCount;
        public int unalignedAllCount;
        public int storedSoCount;
        public int soPage16kCount;
        public int soPage4kCount;
        public final List<String> misaligned = new ArrayList<String>();
        public final List<String> unalignedSo = new ArrayList<String>();

        public boolean fourByteAligned() {
            return parsed && misalignedCount == 0;
        }

        /** .so 是否全部按 16 KB 页对齐；无 STORED .so 时返回 false。 */
        public boolean soPage16k() {
            return storedSoCount > 0 && soPage16kCount == storedSoCount;
        }

        public String fourByteText() {
            if (!parsed) {
                return "未检测（" + message + "）";
            }
            if (storedCount == 0) {
                return "不适用（无未压缩条目）";
            }
            if (misalignedCount == 0) {
                return "已 zipalign（4 字节对齐，检查 " + storedCount + " 个未压缩条目）";
            }
            return "未 zipalign（" + misalignedCount + " / " + storedCount + " 个未压缩条目未按 4 字节对齐）";
        }

        public String soPageText() {
            if (!parsed) {
                return "未检测";
            }
            if (storedSoCount == 0) {
                return "不适用（无 STORED 方式存放的 .so）";
            }
            if (soPage16kCount == storedSoCount) {
                return "已按 16 KB 页对齐（" + storedSoCount + " 个 .so）";
            }
            return "未按 16 KB 页对齐（" + (storedSoCount - soPage16kCount) + " / " + storedSoCount
                    + " 个 .so）";
        }

        public String summary() {
            if (!parsed) {
                return "未检测";
            }
            if (storedCount == 0) {
                return "不适用（无未压缩条目）";
            }
            StringBuilder sb = new StringBuilder();
            sb.append(misalignedCount == 0 ? "已对齐" : "未对齐");
            if (storedSoCount > 0) {
                sb.append(soPage16k() ? "，.so 16 KB 页对齐" : "，.so 未按 16 KB 页对齐");
            }
            return sb.toString();
        }
    }

    public static Result analyze(File file) {
        Result r = new Result();
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(file, "r");
            long len = raf.length();
            if (len < 22) {
                r.message = "文件过短";
                return r;
            }
            long eocd = findEocd(raf, len);
            if (eocd < 0) {
                r.message = "未找到 ZIP 中央目录结尾记录";
                return r;
            }
            byte[] e = read(raf, eocd, 22);
            int total16 = u16(e, 10);
            long cdOffset = u32(e, 16);
            long cdSize = u32(e, 12);
            long total = total16;
            if (total16 == 0xFFFF || cdOffset == 0xFFFFFFFFL || cdSize == 0xFFFFFFFFL) {
                long[] z = readZip64(raf, eocd);
                if (z != null) {
                    total = z[0];
                    cdOffset = z[1];
                }
            }
            // 某些工具写入的 ENDOFF 是过期值：若声明的偏移处不是中央目录，
            // 回退为「EOCD 位置 - 中央目录大小」并校验魔数（与 java.util.zip / SigningBlock 一致）。
            boolean cenOk = cdOffset > 0 && cdOffset + 4 <= len
                    && u32(read(raf, cdOffset, 4), 0) == CEN_SIG;
            if (!cenOk) {
                long computed = eocd - cdSize;
                if (cdSize > 0 && computed >= 0 && computed + 4 <= len
                        && u32(read(raf, computed, 4), 0) == CEN_SIG) {
                    cdOffset = computed;
                }
            }
            if (cdOffset <= 0 || cdOffset >= len) {
                r.message = "中央目录偏移非法";
                return r;
            }
            r.entryCount = (int) Math.min(total, 5000000L);
            long p = cdOffset;
            byte[] cen = new byte[46];
            byte[] loc = new byte[30];
            for (int i = 0; i < r.entryCount; i++) {
                if (p + 46 > len) {
                    break;
                }
                raf.seek(p);
                raf.readFully(cen);
                if (u32(cen, 0) != CEN_SIG) {
                    break;
                }
                int method = u16(cen, 10);
                long compSize = u32(cen, 20);
                long uncompSize = u32(cen, 24);
                int nameLen = u16(cen, 28);
                int extraLen = u16(cen, 30);
                int commentLen = u16(cen, 32);
                long localOffset = u32(cen, 42);
                // 先推进游标，保证单个条目读取失败也能继续扫描下一个。
                long next = p + 46L + nameLen + extraLen + commentLen;
                String name = "";
                try {
                    byte[] nameBytes = read(raf, p + 46, nameLen);
                    name = new String(nameBytes, Charset.forName("UTF-8"));
                    if ((uncompSize == 0xFFFFFFFFL || compSize == 0xFFFFFFFFL
                            || localOffset == 0xFFFFFFFFL) && extraLen > 0) {
                        byte[] extra = read(raf, p + 46 + nameLen, extraLen);
                        long[] z = zip64Extra(extra, uncompSize == 0xFFFFFFFFL,
                                compSize == 0xFFFFFFFFL, localOffset == 0xFFFFFFFFL);
                        if (z != null) {
                            if (uncompSize == 0xFFFFFFFFL) {
                                uncompSize = z[0];
                            }
                            if (compSize == 0xFFFFFFFFL) {
                                compSize = z[1];
                            }
                            if (localOffset == 0xFFFFFFFFL) {
                                localOffset = z[2];
                            }
                        }
                    }
                } catch (IOException ignored) {
                    // 该条目元数据损坏：跳过，不影响其余条目的检测
                }
                p = next;
                // localOffset == 0 是合法的（第一个本地文件头就在文件起始处）。
                if (localOffset < 0 || localOffset + 30 > len) {
                    continue;
                }
                try {
                    raf.seek(localOffset);
                    raf.readFully(loc);
                } catch (IOException ignored) {
                    continue;
                }
                if (u32(loc, 0) != LOC_SIG) {
                    continue;
                }
                int localNameLen = u16(loc, 26);
                int localExtraLen = u16(loc, 28);
                long dataOffset = localOffset + 30L + localNameLen + localExtraLen;
                boolean stored = method == 0;
                r.checkedAllCount++;
                if (dataOffset % 4 != 0) {
                    r.unalignedAllCount++;
                }
                if (!stored) {
                    continue;
                }
                r.storedCount++;
                if (dataOffset % 4 != 0) {
                    r.misalignedCount++;
                    if (r.misaligned.size() < 8) {
                        r.misaligned.add(name + " (偏移 " + dataOffset + ")");
                    }
                }
                if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".so")) {
                    r.storedSoCount++;
                    if (dataOffset % PAGE_16K == 0) {
                        r.soPage16kCount++;
                    }
                    if (dataOffset % 4096 == 0) {
                        r.soPage4kCount++;
                    }
                    if (dataOffset % PAGE_16K != 0 && r.unalignedSo.size() < 8) {
                        r.unalignedSo.add(name + " (偏移 " + dataOffset
                                + (dataOffset % 4096 == 0 ? "，仅 4 KB 对齐" : "") + ")");
                    }
                }
            }
            r.parsed = true;
            return r;
        } catch (IOException ex) {
            r.message = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            return r;
        } finally {
            if (raf != null) {
                try {
                    raf.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static long findEocd(RandomAccessFile raf, long len) throws IOException {
        long start = Math.max(0, len - 65557L);
        int span = (int) (len - start);
        byte[] tail = read(raf, start, span);
        for (int i = span - 22; i >= 0; i--) {
            // 校验「EOCD + 注释长度 == 文件末尾」，避免匹配到压缩数据里的伪魔数。
            if (u32(tail, i) == EOCD_SIG && i + 22 + u16(tail, i + 20) == span) {
                return start + i;
            }
        }
        return -1;
    }

    /** @return {totalEntries, cdOffset}，失败返回 null。 */
    private static long[] readZip64(RandomAccessFile raf, long eocd) throws IOException {
        if (eocd < 20) {
            return null;
        }
        byte[] loc = read(raf, eocd - 20, 20);
        if (u32(loc, 0) != ZIP64_LOCATOR_SIG) {
            return null;
        }
        long z64 = u64(loc, 8);
        if (z64 <= 0 || z64 + 56 > raf.length()) {
            return null;
        }
        byte[] z = read(raf, z64, 56);
        if (u32(z, 0) != ZIP64_EOCD_SIG) {
            return null;
        }
        return new long[]{u64(z, 32), u64(z, 48)};
    }

    /** 解析 ZIP64 扩展字段，返回 {uncompSize, compSize, localOffset}。 */
    private static long[] zip64Extra(byte[] extra, boolean hasUncomp, boolean hasComp, boolean hasOffset) {
        int p = 0;
        while (p + 4 <= extra.length) {
            int id = u16(extra, p);
            int size = u16(extra, p + 2);
            if (p + 4 + size > extra.length) {
                return null;
            }
            if (id == 0x0001) {
                long[] out = new long[3];
                int q = p + 4;
                if (hasUncomp && q + 8 <= p + 4 + size) {
                    out[0] = u64(extra, q);
                    q += 8;
                }
                if (hasComp && q + 8 <= p + 4 + size) {
                    out[1] = u64(extra, q);
                    q += 8;
                }
                if (hasOffset && q + 8 <= p + 4 + size) {
                    out[2] = u64(extra, q);
                }
                return out;
            }
            p += 4 + size;
        }
        return null;
    }

    private static byte[] read(RandomAccessFile raf, long pos, int len) throws IOException {
        if (len < 0 || pos < 0 || pos + len > raf.length()) {
            throw new IOException("读取越界 @" + pos + " +" + len);
        }
        byte[] b = new byte[len];
        raf.seek(pos);
        raf.readFully(b);
        return b;
    }

    private static int u16(byte[] b, int p) {
        return (b[p] & 0xFF) | ((b[p + 1] & 0xFF) << 8);
    }

    private static long u32(byte[] b, int p) {
        return ((long) (b[p] & 0xFF)) | ((long) (b[p + 1] & 0xFF) << 8)
                | ((long) (b[p + 2] & 0xFF) << 16) | ((long) (b[p + 3] & 0xFF) << 24);
    }

    private static long u64(byte[] b, int p) {
        return (u32(b, p) & 0xFFFFFFFFL) | ((u32(b, p + 4) & 0xFFFFFFFFL) << 32);
    }
}
