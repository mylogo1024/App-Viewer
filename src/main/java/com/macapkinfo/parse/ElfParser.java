package com.macapkinfo.parse;

import com.macapkinfo.util.Binary;

import java.util.Locale;

/** 读取 .so 的 ELF 头，判断位数与 CPU 架构。 */
public final class ElfParser {

    private ElfParser() {
    }

    /** @return {ELF 类别, 机器架构, 文件类型, 字节序} */
    public static String[] describe(byte[] b) {
        if (b == null || b.length < 20 || b[0] != 0x7f || b[1] != 'E' || b[2] != 'L' || b[3] != 'F') {
            return new String[]{"非 ELF", "未知", "未知", "—"};
        }
        int cls = Binary.u8(b, 4);
        int endian = Binary.u8(b, 5);
        int type = Binary.u16(b, 16);
        int machine = Binary.u16(b, 18);
        String clsStr = cls == 1 ? "ELF32" : (cls == 2 ? "ELF64" : "ELF?" + cls);
        String endianStr = endian == 1 ? "小端" : (endian == 2 ? "大端" : "未知");
        String typeStr = type == 3 ? "共享库 (ET_DYN)" : (type == 2 ? "可执行文件" : "类型 " + type);
        return new String[]{clsStr, machineName(machine), typeStr, endianStr};
    }

    public static String machineName(int m) {
        switch (m) {
            case 3:
                return "x86 (IA-32)";
            case 62:
                return "x86_64";
            case 40:
                return "ARM (ARMv7 / 32-bit)";
            case 183:
                return "AArch64 (ARM64)";
            case 8:
                return "MIPS";
            case 9:
                return "MIPS RS3 Little Endian";
            case 243:
                return "RISC-V";
            case 0:
                return "未指定";
            default:
                return "未知 (e_machine=" + m + ")";
        }
    }

    /** 目录 ABI 与 ELF 头是否吻合。 */
    public static String matchAbi(String abi, String elfClass, String machine) {
        if (machine.startsWith("未知") || machine.startsWith("未指定")) {
            return "无法判断";
        }
        String a = abi.toLowerCase(Locale.ROOT);
        boolean is64 = elfClass.contains("64");
        boolean arm64 = machine.startsWith("AArch64");
        boolean arm32 = machine.startsWith("ARM (");
        boolean x64 = machine.startsWith("x86_64");
        boolean x86 = machine.startsWith("x86 (");
        boolean ok;
        if (a.equals("arm64-v8a")) {
            ok = arm64 && is64;
        } else if (a.equals("armeabi-v7a") || a.equals("armeabi")) {
            ok = arm32 && !is64;
        } else if (a.equals("x86_64")) {
            ok = x64 && is64;
        } else if (a.equals("x86")) {
            ok = x86 && !is64;
        } else if (a.equals("mips64")) {
            ok = machine.startsWith("MIPS") && is64;
        } else if (a.equals("mips")) {
            ok = machine.startsWith("MIPS") && !is64;
        } else {
            return "未知 ABI";
        }
        return ok ? "匹配" : "不匹配（可能被替换或加固）";
    }

    public static String bitsOf(String elfClass) {
        if (elfClass.contains("64")) {
            return "64 位";
        }
        if (elfClass.contains("32")) {
            return "32 位";
        }
        return "未知";
    }

    /** Android 15+ 的 16 KB 页面大小要求：64 位 .so 所有 PT_LOAD 段 p_align ≥ 16384。 */
    public static final long PAGE_16K = 16384L;

    public static final class LoadAlign {
        public int loadCount;
        public long minAlign = -1;
        public long maxAlign = -1;

        public boolean detected() {
            return loadCount > 0 && minAlign > 0;
        }

        /** 是否满足 16 KB 页对齐（p_align ≥ 16384）。 */
        public boolean supports16k() {
            return detected() && minAlign >= PAGE_16K;
        }

        public String alignText() {
            if (!detected()) {
                return "未检测";
            }
            if (minAlign == maxAlign) {
                return humanAlign(minAlign);
            }
            return humanAlign(minAlign) + " ~ " + humanAlign(maxAlign);
        }

        public String verdict() {
            if (!detected()) {
                return "未检测";
            }
            return supports16k()
                    ? "支持 16 KB 页对齐 (p_align=" + humanAlign(minAlign) + ")"
                    : "不支持 16 KB 页对齐 (p_align=" + humanAlign(minAlign) + ")";
        }

        /** 表格用简短结论，避免列宽被长文本撑爆。 */
        public String shortVerdict() {
            if (!detected()) {
                return "未检测";
            }
            return (supports16k() ? "支持 · 0x" : "不支持 · 0x") + Long.toHexString(minAlign);
        }

        private static String humanAlign(long v) {
            if (v >= 1024 * 1024 && v % (1024 * 1024) == 0) {
                return (v / (1024 * 1024)) + " MB";
            }
            if (v >= 1024 && v % 1024 == 0) {
                return (v / 1024) + " KB (0x" + Long.toHexString(v) + ")";
            }
            return v + " 字节";
        }
    }

    /**
     * 解析 ELF 程序头，统计 PT_LOAD 段的 p_align。
     * 需要至少覆盖程序头表的字节；分析器通常读取 64 KB 头部即可。
     */
    public static LoadAlign loadAlign(byte[] b) {
        LoadAlign r = new LoadAlign();
        if (b == null || b.length < 52 || b[0] != 0x7f || b[1] != 'E' || b[2] != 'L' || b[3] != 'F') {
            return r;
        }
        boolean is64 = b[4] == 2;
        boolean le = b[5] != 2;
        long phoff;
        int phentsize;
        int phnum;
        if (is64) {
            if (b.length < 64) {
                return r;
            }
            phoff = u64(b, 32, le);
            phentsize = u16(b, 54, le);
            phnum = u16(b, 56, le);
        } else {
            phoff = u32(b, 28, le);
            phentsize = u16(b, 42, le);
            phnum = u16(b, 44, le);
        }
        int need = is64 ? 56 : 32;
        if (phentsize < need || phnum <= 0 || phnum > 512 || phoff <= 0 || phoff > b.length) {
            return r;
        }
        for (int i = 0; i < phnum; i++) {
            long off = phoff + (long) i * phentsize;
            if (off + need > b.length) {
                break;
            }
            int p = (int) off;
            long type = u32(b, p, le);
            if (type != 1) {
                continue;
            }
            long align = is64 ? u64(b, p + 48, le) : u32(b, p + 28, le);
            r.loadCount++;
            if (r.minAlign < 0 || align < r.minAlign) {
                r.minAlign = align;
            }
            if (align > r.maxAlign) {
                r.maxAlign = align;
            }
        }
        return r;
    }

    private static int u16(byte[] b, int p, boolean le) {
        int b0 = b[p] & 0xFF;
        int b1 = b[p + 1] & 0xFF;
        return le ? (b0 | (b1 << 8)) : ((b0 << 8) | b1);
    }

    private static long u32(byte[] b, int p, boolean le) {
        int b0 = b[p] & 0xFF;
        int b1 = b[p + 1] & 0xFF;
        int b2 = b[p + 2] & 0xFF;
        int b3 = b[p + 3] & 0xFF;
        long v = le ? (b0 | (b1 << 8) | (b2 << 16) | (b3 << 24))
                : ((b0 << 24) | (b1 << 16) | (b2 << 8) | b3);
        return v & 0xFFFFFFFFL;
    }

    private static long u64(byte[] b, int p, boolean le) {
        long lo = u32(b, le ? p : p + 4, le);
        long hi = u32(b, le ? p + 4 : p, le);
        return le ? (lo | (hi << 32)) : ((lo << 32) | hi);
    }
}
