package com.macapkinfo.parse;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 极简 Mach-O 头解析：只读取文件头与少量 load command，
 * 用于展示 iOS 可执行文件/动态库的架构、类型、最低系统版本与是否被加密（App Store 包）。
 */
public final class MachO {

    private static final int LC_VERSION_MIN_IPHONEOS = 0x25;
    private static final int LC_ENCRYPTION_INFO = 0x21;
    private static final int LC_ENCRYPTION_INFO_64 = 0x2C;
    private static final int LC_BUILD_VERSION = 0x32;

    private MachO() {
    }

    public static final class Info {
        public final List<String> archs = new ArrayList<String>();
        public String type = "";
        public String minOs = "";
        public String sdk = "";
        public String encrypted = "";
        public boolean fat;
        public String uuid = "";

        public String archText() {
            StringBuilder sb = new StringBuilder();
            for (String a : archs) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(a);
            }
            return sb.length() == 0 ? "" : sb.toString();
        }
    }

    /** @param head 文件开头若干字节（建议至少 16KB），不足也能尽量解析 */
    public static Info parse(byte[] head) {
        Info info = new Info();
        if (head == null || head.length < 28) {
            return info;
        }
        long magic = readU32(head, 0, false);
        if (magic == 0xBEBAFECAL) {
            // FAT_MAGIC，架构表按大端存放（最常见）
            info.fat = true;
            parseFat(head, info, true);
            return info;
        }
        if (magic == 0xCAFEBABEL) {
            // FAT_CIGAM，架构表按小端存放
            info.fat = true;
            parseFat(head, info, false);
            return info;
        }
        if (magic == 0xFEEDFACEL) {
            parseThin(head, 0, false, info, false);
        } else if (magic == 0xFEEDFACFL) {
            parseThin(head, 0, true, info, false);
        } else if (magic == 0xCEFAEDFEL) {
            parseThin(head, 0, false, info, true);
        } else if (magic == 0xCFFAEDFEL) {
            parseThin(head, 0, true, info, true);
        }
        return info;
    }

    private static void parseFat(byte[] d, Info info, boolean bigEndian) {
        long count = readU32(d, 4, bigEndian);
        if (count <= 0 || count > 32) {
            return;
        }
        int entry = 8;
        for (int i = 0; i < count && entry + 20 <= d.length; i++, entry += 20) {
            long cputype = readU32(d, entry, bigEndian);
            long subtype = readU32(d, entry + 4, bigEndian);
            long offset = readU32(d, entry + 8, bigEndian);
            info.archs.add(cpuName(cputype, subtype));
            if (i == 0 && offset > 0 && offset + 28 < d.length) {
                long m = readU32(d, (int) offset, false);
                if (m == 0xFEEDFACFL) {
                    parseThin(d, (int) offset, true, info, false);
                } else if (m == 0xFEEDFACEL) {
                    parseThin(d, (int) offset, false, info, false);
                } else if (m == 0xCFFAEDFEL) {
                    parseThin(d, (int) offset, true, info, true);
                } else if (m == 0xCEFAEDFEL) {
                    parseThin(d, (int) offset, false, info, true);
                }
            }
        }
        if (info.archs.isEmpty()) {
            info.archs.add("未知");
        }
    }

    private static void parseThin(byte[] d, int base, boolean is64, Info info) {
        parseThin(d, base, is64, info, false);
    }

    private static void parseThin(byte[] d, int base, boolean is64, Info info, boolean bigEndian) {
        if (base + 28 > d.length) {
            return;
        }
        long cputype = readU32(d, base + 4, bigEndian);
        long subtype = readU32(d, base + 8, bigEndian);
        long filetype = readU32(d, base + 12, bigEndian);
        long ncmds = readU32(d, base + 16, bigEndian);
        if (!info.fat) {
            info.archs.add(cpuName(cputype, subtype));
        }
        info.type = fileTypeName(filetype);
        int cmds = base + (is64 ? 32 : 28);
        int limit = Math.min(d.length, cmds + 4096 * 8);
        if (ncmds > 4096) {
            ncmds = 4096;
        }
        for (int i = 0; i < ncmds && cmds + 8 <= d.length && cmds < limit; i++) {
            long cmd = readU32(d, cmds, bigEndian);
            long size = readU32(d, cmds + 4, bigEndian);
            if (size < 8 || cmds + size > d.length) {
                break;
            }
            if (cmd == LC_VERSION_MIN_IPHONEOS) {
                long v = readU32(d, cmds + 8, bigEndian);
                info.minOs = version(v);
            } else if (cmd == LC_BUILD_VERSION) {
                if (cmds + 20 <= d.length) {
                    long minos = readU32(d, cmds + 12, bigEndian);
                    long sdk = readU32(d, cmds + 16, bigEndian);
                    info.minOs = version(minos);
                    info.sdk = version(sdk);
                }
            } else if (cmd == LC_ENCRYPTION_INFO || cmd == LC_ENCRYPTION_INFO_64) {
                // encryption_info_command: cmd(4) cmdsize(4) cryptoff(4) cryptsize(4) cryptid(4)
                if (cmds + 20 <= d.length) {
                    long cryptid = readU32(d, cmds + 16, bigEndian);
                    info.encrypted = cryptid == 0 ? "否" : "是";
                }
            }
            cmds += (int) size;
        }
    }

    private static String version(long v) {
        int major = (int) ((v >> 16) & 0xFFFF);
        int minor = (int) ((v >> 8) & 0xFF);
        int patch = (int) (v & 0xFF);
        if (major == 0) {
            return "";
        }
        return patch == 0 ? major + "." + minor : major + "." + minor + "." + patch;
    }

    private static String fileTypeName(long t) {
        switch ((int) t) {
            case 2:
                return "可执行文件";
            case 6:
                return "动态库 (.dylib)";
            case 7:
                return "动态链接器";
            case 8:
                return "Bundle";
            default:
                return "文件类型 " + t;
        }
    }

    private static String cpuName(long cputype, long subtype) {
        int sub = (int) (subtype & 0xFF);
        String name;
        if (cputype == 0x0100000CL) {
            name = sub == 2 ? "arm64e" : "arm64";
        } else if (cputype == 12L) {
            name = sub == 9 ? "armv7s" : "armv7";
        } else if (cputype == 0x01000007L) {
            name = "x86_64";
        } else if (cputype == 7L) {
            name = "i386";
        } else {
            name = "cpu 0x" + Long.toHexString(cputype);
        }
        return name.toLowerCase(Locale.ROOT);
    }

    private static long readU32(byte[] d, int off, boolean bigEndian) {
        if (off + 4 > d.length) {
            return 0;
        }
        long b0 = d[off] & 0xFFL;
        long b1 = d[off + 1] & 0xFFL;
        long b2 = d[off + 2] & 0xFFL;
        long b3 = d[off + 3] & 0xFFL;
        if (bigEndian) {
            return (b0 << 24) | (b1 << 16) | (b2 << 8) | b3;
        }
        return (b3 << 24) | (b2 << 16) | (b1 << 8) | b0;
    }
}
