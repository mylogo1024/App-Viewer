package com.macapkinfo.parse;

import com.macapkinfo.util.Binary;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 解析 resources.arsc，用于把 AndroidManifest.xml 中的 @0x7f... 引用还原为字符串。 */
public final class ArscParser {

    private static final int RES_TABLE_TYPE = 0x0002;
    private static final int RES_STRING_POOL_TYPE = 0x0001;
    private static final int RES_TABLE_PACKAGE_TYPE = 0x0200;
    private static final int RES_TABLE_TYPE_TYPE = 0x0201;
    private static final int RES_TABLE_TYPE_SPEC_TYPE = 0x0202;

    private static final int FLAG_COMPLEX = 0x0001;

    private final Map<Integer, String> defaults = new HashMap<Integer, String>();
    private final Map<Integer, String> fallbacks = new HashMap<Integer, String>();
    private final Map<Integer, Integer> references = new HashMap<Integer, Integer>();
    private final Map<Integer, String> keys = new HashMap<Integer, String>();
    private final Map<Integer, String> typeNames = new HashMap<Integer, String>();
    /** 同一资源在全部配置（密度 / SDK）下的候选值，用于挑选最高分辨率图标。 */
    private final Map<Integer, List<Value>> candidates = new HashMap<Integer, List<Value>>();

    /** 资源值及其配置限定符。density 为 0 表示未限定，0xFFFE 为 nodpi，0xFFFF 为 anydpi。 */
    public static final class Value {
        public final String value;
        public final int density;
        public final int sdk;

        public Value(String value, int density, int sdk) {
            this.value = value;
            this.density = density;
            this.sdk = sdk;
        }
    }

    public int packageCount;
    public int typeChunkCount;
    public int resolvedEntryCount;
    public int globalStringCount;
    public final List<String> packageNames = new ArrayList<String>();

    private ArscParser() {
    }

    public static ArscParser parse(byte[] b) throws IOException {
        if (b.length < 12 || Binary.u16(b, 0) != RES_TABLE_TYPE) {
            throw new IOException("不是合法的 resources.arsc");
        }
        ArscParser p = new ArscParser();
        int headerSize = Binary.u16(b, 2);
        int size = Binary.u32(b, 4);
        int limit = Math.min(b.length, size < 12 ? b.length : size);
        int pos = Math.max(8, headerSize);
        Binary.StringPool global = null;
        if (pos + 8 <= limit && Binary.u16(b, pos) == RES_STRING_POOL_TYPE) {
            global = Binary.stringPool(b, pos);
            p.globalStringCount = global.size();
            pos += Binary.u32(b, pos + 4);
        }
        while (pos + 8 <= limit) {
            int type = Binary.u16(b, pos);
            int chunkSize = Binary.u32(b, pos + 4);
            if (chunkSize < 8 || pos + chunkSize > limit) {
                break;
            }
            if (type == RES_TABLE_PACKAGE_TYPE) {
                p.parsePackage(b, pos, Binary.u16(b, pos + 2), chunkSize, global);
            }
            pos += chunkSize;
        }
        return p;
    }

    private void parsePackage(byte[] b, int off, int headerSize, int chunkSize, Binary.StringPool global) {
        int end = off + chunkSize;
        if (off + 288 > b.length) {
            return;
        }
        int pkgId = Binary.u32(b, off + 8) & 0xFF;
        int typeStrings = Binary.u32(b, off + 268);
        int keyStrings = Binary.u32(b, off + 276);
        Binary.StringPool typePool = null;
        Binary.StringPool keyPool = null;
        try {
            if (typeStrings > 0 && off + typeStrings + 8 < end) {
                typePool = Binary.stringPool(b, off + typeStrings);
            }
            if (keyStrings > 0 && off + keyStrings + 8 < end) {
                keyPool = Binary.stringPool(b, off + keyStrings);
            }
        } catch (IOException ignored) {
            // 资源表局部损坏时继续解析其余部分
        }
        packageCount++;
        StringBuilder pkgName = new StringBuilder();
        for (int i = 0; i < 128; i++) {
            char c = (char) Binary.u16(b, off + 12 + i * 2);
            if (c == 0) {
                break;
            }
            pkgName.append(c);
        }
        packageNames.add(pkgName.toString());

        int p = off + headerSize;
        while (p + 8 <= end) {
            int type = Binary.u16(b, p);
            int cs = Binary.u32(b, p + 4);
            if (cs < 8 || p + cs > end) {
                break;
            }
            if (type == RES_TABLE_TYPE_TYPE) {
                parseType(b, p, Binary.u16(b, p + 2), cs, pkgId, global, keyPool, typePool);
            }
            p += cs;
        }
    }

    private void parseType(byte[] b, int off, int headerSize, int chunkSize, int pkgId,
                           Binary.StringPool global, Binary.StringPool keyPool, Binary.StringPool typePool) {
        int end = off + chunkSize;
        if (off + 24 > b.length || headerSize < 20) {
            return;
        }
        int typeId = Binary.u8(b, off + 8);
        int res0 = Binary.u8(b, off + 9);
        int entryCount = Binary.u32(b, off + 12);
        int entriesStart = Binary.u32(b, off + 16);
        int configSize = Binary.u32(b, off + 20);
        int cfgOff = off + 20;
        int density = 0;
        int sdk = 0;
        if (configSize >= 16 && cfgOff + 16 <= b.length) {
            density = Binary.u16(b, cfgOff + 14);
            if (configSize >= 26 && cfgOff + 26 <= b.length) {
                sdk = Binary.u16(b, cfgOff + 24);
            }
        }
        typeChunkCount++;
        if (typePool != null && !typeNames.containsKey(Integer.valueOf(typeId))) {
            String tn = typePool.get(typeId - 1);
            if (tn.length() > 0) {
                typeNames.put(Integer.valueOf(typeId), tn);
            }
        }
        boolean defaultConfig = true;
        int cfgEnd = off + 20 + Math.min(configSize, Math.max(0, chunkSize - 20));
        if (configSize > 4 && cfgEnd <= end) {
            for (int i = off + 24; i < cfgEnd; i++) {
                if (b[i] != 0) {
                    defaultConfig = false;
                    break;
                }
            }
        }
        int offsetsBase = off + headerSize;
        int entryBase = off + entriesStart;
        if (entryBase < off || entryBase > end || entriesStart < headerSize) {
            entryBase = offsetsBase + entryCount * 4;
        }
        boolean sparse = (res0 & 0x01) != 0;
        boolean offset16 = (res0 & 0x02) != 0;
        int step = sparse ? 4 : (offset16 ? 2 : 4);
        if (entryCount < 0 || entryCount > 200000) {
            return;
        }
        for (int i = 0; i < entryCount; i++) {
            int op = offsetsBase + i * step;
            if (op + step > end || op + step > b.length) {
                break;
            }
            int idx;
            long rel;
            if (sparse) {
                idx = Binary.u16(b, op);
                rel = (long) Binary.u16(b, op + 2) * 4;
            } else if (offset16) {
                idx = i;
                rel = (long) Binary.u16(b, op) * 4;
            } else {
                idx = i;
                rel = Binary.unsigned(Binary.u32(b, op));
            }
            // 只有 0xFFFFFFFF 表示空条目；偏移 0 是合法的（第一个资源条目）。
            if (rel == 0xFFFFFFFFL || entryBase + rel + 8 > end || entryBase + rel + 8 > b.length) {
                continue;
            }
            int e = (int) (entryBase + rel);
            int eSize = Binary.u16(b, e);
            int eFlags = Binary.u16(b, e + 2);
            int keyIdx = Binary.u32(b, e + 4);
            int resId = (pkgId << 24) | (typeId << 16) | (idx & 0xFFFF);
            if (keyPool != null && !keys.containsKey(Integer.valueOf(resId))) {
                keys.put(Integer.valueOf(resId), keyPool.get(keyIdx));
            }
            if ((eFlags & FLAG_COMPLEX) != 0 || eSize < 8) {
                continue;
            }
            int v = e + eSize;
            if (v + 8 > end || v + 8 > b.length) {
                continue;
            }
            int vType = Binary.u8(b, v + 3);
            int vData = Binary.u32(b, v + 4);
            String value = null;
            switch (vType) {
                case 0x03: // TYPE_STRING
                    value = global == null ? null : global.get(vData);
                    break;
                case 0x01: // TYPE_REFERENCE
                    references.put(Integer.valueOf(resId), Integer.valueOf(vData));
                    value = "@0x" + Binary.hex(vData);
                    break;
                case 0x1c: // TYPE_INT_COLOR_ARGB8
                    value = colorString(vData, true);
                    break;
                case 0x1d: // TYPE_INT_COLOR_RGB8
                    value = colorString(vData, false);
                    break;
                case 0x1e: // TYPE_INT_COLOR_ARGB4
                    value = colorString(vData, true);
                    break;
                case 0x1f: // TYPE_INT_COLOR_RGB4
                    value = colorString(vData, false);
                    break;
                case 0x10:
                    value = Integer.toString(vData);
                    break;
                case 0x11:
                    value = "0x" + Integer.toHexString(vData);
                    break;
                case 0x12:
                    value = vData != 0 ? "true" : "false";
                    break;
                default:
                    break;
            }
            if (value != null) {
                if (defaultConfig) {
                    defaults.put(Integer.valueOf(resId), value);
                } else if (!fallbacks.containsKey(Integer.valueOf(resId))) {
                    fallbacks.put(Integer.valueOf(resId), value);
                }
                if (vType == 0x03 || vType == 0x1c || vType == 0x1d
                        || vType == 0x1e || vType == 0x1f) {
                    addCandidate(resId, value, density, sdk);
                }
                resolvedEntryCount++;
            }
        }
    }

    /** 解析资源引用，若为引用则跟随跳转（最多 6 层）。返回 null 表示无法还原。 */
    public String resolve(int resId) {
        int cur = resId;
        for (int depth = 0; depth < 6; depth++) {
            Integer ref = references.get(Integer.valueOf(cur));
            // 别名资源（如 @drawable/b 引用 @drawable/c）自身也可能有字符串值，
            // 只有当它没有任何候选值时才沿引用链继续。
            if (ref != null && !hasCandidate(cur)) {
                cur = ref.intValue();
                continue;
            }
            String s = defaults.get(Integer.valueOf(cur));
            if (s == null) {
                s = fallbacks.get(Integer.valueOf(cur));
            }
            return s;
        }
        return null;
    }

    /**
     * 返回同一资源在全部配置下的候选值（跟随引用跳转），供图标按密度择优。
     * 调用方需自行按 density 排序；列表可能为空但不会返回 null。
     */
    public List<Value> candidates(int resId) {
        int cur = resId;
        for (int depth = 0; depth < 6; depth++) {
            Integer ref = references.get(Integer.valueOf(cur));
            if (ref != null && !hasCandidate(cur)) {
                cur = ref.intValue();
                continue;
            }
            List<Value> list = candidates.get(Integer.valueOf(cur));
            if (list != null && !list.isEmpty()) {
                return new ArrayList<Value>(list);
            }
            String s = defaults.get(Integer.valueOf(cur));
            if (s == null) {
                s = fallbacks.get(Integer.valueOf(cur));
            }
            List<Value> one = new ArrayList<Value>(1);
            if (s != null) {
                one.add(new Value(s, 0, 0));
            }
            return one;
        }
        return new ArrayList<Value>(0);
    }

    private boolean hasCandidate(int resId) {
        List<Value> list = candidates.get(Integer.valueOf(resId));
        return list != null && !list.isEmpty();
    }

    private void addCandidate(int resId, String value, int density, int sdk) {
        List<Value> list = candidates.get(Integer.valueOf(resId));
        if (list == null) {
            list = new ArrayList<Value>(4);
            candidates.put(Integer.valueOf(resId), list);
        }
        for (Value v : list) {
            if (v.value.equals(value) && v.density == density && v.sdk == sdk) {
                return;
            }
        }
        list.add(new Value(value, density, sdk));
    }

    private static String colorString(int argb, boolean withAlpha) {
        if (withAlpha) {
            return String.format(Locale.ROOT, "#%08X", Integer.valueOf(argb));
        }
        return String.format(Locale.ROOT, "#%06X", Integer.valueOf(argb & 0xFFFFFF));
    }

    public String keyOf(int resId) {
        String k = keys.get(Integer.valueOf(resId));
        return k == null ? "" : k;
    }

    /** 按资源名（如 app_name / ic_launcher）查找其字符串值，用于标签与图标兜底。 */
    public String valueByKey(String key) {
        if (key == null || key.length() == 0) {
            return null;
        }
        for (Map.Entry<Integer, String> e : keys.entrySet()) {
            if (key.equalsIgnoreCase(e.getValue())) {
                String v = resolve(e.getKey().intValue());
                if (v != null && v.length() > 0 && !v.startsWith("@0x")) {
                    return v;
                }
            }
        }
        return null;
    }

    public String typeNameOf(int resId) {
        int typeId = (resId >> 16) & 0xFF;
        String n = typeNames.get(Integer.valueOf(typeId));
        if (n == null) {
            return "";
        }
        String key = keyOf(resId);
        return key.length() > 0 ? n + "/" + key : n;
    }

    public String stats() {
        return "包 " + packageCount + " 个, 类型块 " + typeChunkCount
                + " 个, 资源条目 " + resolvedEntryCount + " 条, 全局字符串 " + globalStringCount + " 条";
    }
}
