package com.macapkinfo.model;

import com.macapkinfo.util.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 文本报告 / JSON 报告 / 剪贴板摘要。 */
public final class Report {

    private Report() {
    }

    private static final String LINE = "================================================================================";

    public static String toText(ApkInfo i) {
        StringBuilder s = new StringBuilder();
        s.append(LINE).append('\n');
        s.append("  App Viewer - APK / 类 APK 包信息报告\n");
        s.append(LINE).append('\n');
        s.append("生成时间: ").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date())).append('\n');
        s.append("分析文件: ").append(nullToEmpty(i.analyzedPath)).append('\n');
        if (i.containerPath != null) {
            s.append("外层容器: ").append(i.containerPath).append('\n');
        }
        s.append("分析耗时: ").append(i.elapsedMs).append(" ms\n\n");

        section(s, "一、文件信息", i.file);
        section(s, "二、应用与包信息", i.app);
        section(s, "三、签名方案总览", null);
        table(s, new String[]{"方案", "状态", "最低 Android 版本", "证据 / 说明"}, i.schemeRows);

        section(s, "四、证书与指纹", null);
        for (ApkInfo.Signer signer : i.signing.signers) {
            s.append("  [").append(signer.scheme).append("] 签名者, SDK 范围: ").append(signer.sdkRange())
                    .append(", 来源: ").append(signer.source).append('\n');
            int n = 1;
            for (ApkInfo.Cert c : signer.certs) {
                s.append("  证书 #").append(n++).append('\n');
                kvLine(s, "    Subject", c.subject);
                kvLine(s, "    Issuer", c.issuer);
                kvLine(s, "    序列号", c.serial);
                kvLine(s, "    有效期", c.notBefore + " ~ " + c.notAfter);
                kvLine(s, "    签名算法", c.sigAlg);
                kvLine(s, "    公钥", c.pubKey);
                kvLine(s, "    证书 MD5", c.md5Pretty());
                kvLine(s, "    证书 SHA-1", c.sha1Pretty());
                kvLine(s, "    证书 SHA-256", c.sha256Pretty());
            }
            if (signer.certs.isEmpty()) {
                s.append("    (未解析出证书)\n");
            }
        }
        if (i.signing.signers.isEmpty()) {
            s.append("  未检测到任何签名证书。\n");
        }
        section(s, "签名块 / META-INF 细节", null);
        for (String d : i.signing.details) {
            s.append("  - ").append(d).append('\n');
        }

        section(s, "ZIP 对齐 (zipalign)", null);
        kvLine(s, "  4 字节对齐", i.zipAlign.fourByteText);
        kvLine(s, "  STORED .so 页对齐", i.zipAlign.soPageText);        for (String issue : i.zipAlign.issues) {
            s.append("    - ").append(issue).append('\n');
        }

        section(s, "加固检测（是否使用了加固 / 加固方式）", null);
        kvLine(s, "  是否加固", i.packing.status);
        kvLine(s, "  加固方式", i.packing.methodText());
        kvLine(s, "  检测结论", i.packing.summary);
        for (String[] r : i.packing.rows) {
            s.append("  - [").append(r[2]).append("] ").append(r[0]).append(" · ").append(r[1])
                    .append(" | ").append(r[3]).append(" | ").append(r[4]).append('\n');
        }

        section(s, "五、权限清单 (" + i.permissions.size() + ")", null);
        List<String[]> permRows = new ArrayList<String[]>();
        for (ApkInfo.Permission p : i.permissions) {
            permRows.add(p.row());
        }
        table(s, new String[]{"权限", "类型", "风险", "保护级别", "说明", "maxSdk", "来源"}, permRows);

        section(s, "六、组件清单 (" + i.components.size() + ")", null);
        List<String[]> compRows = new ArrayList<String[]>();
        for (ApkInfo.Component c : i.components) {
            compRows.add(c.row());
        }
        table(s, new String[]{"类型", "名称", "导出", "权限", "Intent-Filter", "其他", "提示"}, compRows);

        section(s, "七、原生库与架构", i.abi);
        List<String[]> libRows = new ArrayList<String[]>();
        for (ApkInfo.NativeLib l : i.nativeLibs) {
            libRows.add(l.row());
        }
        table(s, new String[]{"路径", "ABI", "文件名", "大小", "ELF", "机器架构", "压缩方式", "校验", "16 KB 页对齐"}, libRows);

        section(s, "八、安装来源与追踪信息 (" + i.findings.size() + ")", null);
        s.append("  说明: 安装器包名(installer package name)由设备安装时记录，APK 文件本身不包含；\n");
        s.append("        此处仅列出 APK 内可静态提取的渠道标记、来源印章、归因/统计 SDK 与打包特征。\n\n");
        List<String[]> findRows = new ArrayList<String[]>();
        for (ApkInfo.Finding f : i.findings) {
            findRows.add(f.row());
        }
        table(s, new String[]{"类别", "标识", "值 / 证据", "位置", "说明"}, findRows);

        section(s, "九、构建与运行环境", i.build);
        section(s, "十、设备特性声明", i.features);
        section(s, "十一、清单 meta-data", i.metaData);

        if (!i.packageEntries.isEmpty()) {
            section(s, "十二、容器内的 APK 列表", null);
            for (String e : i.packageEntries) {
                s.append("  - ").append(e).append('\n');
            }
        }

        if (!i.notes.isEmpty() || !i.warnings.isEmpty()) {
            section(s, "提示与风险", null);
            for (String w : i.warnings) {
                s.append("  [!] ").append(w).append('\n');
            }
            for (String n : i.notes) {
                s.append("  - ").append(n).append('\n');
            }
        }
        s.append('\n').append(LINE).append('\n');
        return s.toString();
    }

    private static void section(StringBuilder s, String title, Map<String, String> kv) {
        s.append('\n').append(title).append('\n');
        s.append("--------------------------------------------------------------------------------\n");
        if (kv != null) {
            for (Map.Entry<String, String> e : kv.entrySet()) {
                kvLine(s, "  " + e.getKey(), e.getValue());
            }
        }
    }

    private static void kvLine(StringBuilder s, String k, String v) {
        s.append(k);
        int pad = Math.max(1, 26 - displayWidth(k));
        for (int i = 0; i < pad; i++) {
            s.append(' ');
        }
        s.append(": ").append(nullToEmpty(v)).append('\n');
    }

    /** 终端显示宽度：ASCII 记 1 列，中文等宽字符记 2 列。 */
    private static int displayWidth(String s) {
        int w = 0;
        for (int i = 0; i < s.length(); i++) {
            w += s.charAt(i) < 0x80 ? 1 : 2;
        }
        return w;
    }

    private static void table(StringBuilder s, String[] headers, List<String[]> rows) {
        if (rows.isEmpty()) {
            s.append("  (无)\n");
            return;
        }
        s.append("  ").append(join(" | ", headers)).append('\n');
        for (String[] r : rows) {
            s.append("  ").append(join(" | ", r)).append('\n');
        }
    }

    private static String join(String sep, String[] parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                sb.append(sep);
            }
            sb.append(parts[i] == null ? "" : parts[i].replace("\n", " ").replace("\r", " "));
        }
        return sb.toString();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    /** 适合复制到剪贴板的精简摘要（与 APK Helper 的"获取 apk 信息"类似）。 */
    public static String toSummary(ApkInfo i) {
        StringBuilder sb = new StringBuilder();
        sb.append("包名: ").append(get(i.app, "包名")).append('\n');
        sb.append("名称: ").append(get(i.app, "应用名称")).append('\n');
        sb.append("版本名: ").append(get(i.app, "版本名")).append('\n');
        sb.append("内部版本号: ").append(get(i.app, "内部版本号(versionCode)")).append('\n');
        sb.append("证书 MD5: ").append(i.primary().cert == null ? "无" : i.primary().cert.md5Pretty()).append('\n');
        sb.append("证书 SHA-1: ").append(i.primary().cert == null ? "无" : i.primary().cert.sha1Pretty()).append('\n');
        sb.append("证书 SHA-256: ").append(i.primary().cert == null ? "无" : i.primary().cert.sha256Pretty()).append('\n');
        sb.append("签名方案: ").append(i.schemeSummary()).append('\n');
        sb.append("Min SDK: ").append(get(i.app, "Min SDK")).append('\n');
        sb.append("Target SDK: ").append(get(i.app, "Target SDK")).append('\n');
        sb.append("权限数: ").append(i.permissions.size()).append('\n');
        sb.append("组件数: ").append(i.components.size()).append('\n');
        sb.append("文件名: ").append(get(i.file, "文件名")).append('\n');
        sb.append("文件 MD5: ").append(get(i.file, "文件 MD5")).append('\n');
        sb.append("签名 MD5: ").append(get(i.file, "签名 MD5")).append('\n');
        sb.append("签名方式: ").append(get(i.file, "签名方式")).append('\n');
        sb.append("是否加固: ").append(i.packing.status).append('\n');
        sb.append("加固方式: ").append(i.packing.methodText()).append('\n');
        sb.append("zipalign: ").append(i.zipAlign.summary).append('\n');
        sb.append("16 KB 页对齐: ").append(get(i.abi, "16 KB 页对齐")).append('\n');
        sb.append("大小: ").append(get(i.file, "文件大小")).append('\n');
        return sb.toString();
    }

    private static String get(Map<String, String> m, String key) {
        String v = m.get(key);
        return v == null ? "" : v;
    }

    public static String toJson(ApkInfo i) {
        return Json.write(toJsonObject(i));
    }

    public static LinkedHashMap<String, Object> toJsonObject(ApkInfo i) {
        LinkedHashMap<String, Object> root = Json.obj();
        root.put("generatedAt", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date()));
        root.put("analyzedPath", i.analyzedPath);
        root.put("containerPath", i.containerPath);
        root.put("elapsedMs", Long.valueOf(i.elapsedMs));
        root.put("fileMd5", i.fileMd5);
        root.put("iconPath", i.iconPath);
        root.put("iconBytes", Integer.valueOf(i.icon == null ? 0 : i.icon.length));
        root.put("file", new LinkedHashMap<String, String>(i.file));
        root.put("app", new LinkedHashMap<String, String>(i.app));
        root.put("build", new LinkedHashMap<String, String>(i.build));
        root.put("abi", new LinkedHashMap<String, String>(i.abi));
        root.put("usesFeatures", new LinkedHashMap<String, String>(i.features));
        root.put("manifestMetaData", new LinkedHashMap<String, String>(i.metaData));

        LinkedHashMap<String, Object> sign = Json.obj();
        sign.put("summary", i.schemeSummary());
        sign.put("v1", Boolean.valueOf(i.signing.v1));
        sign.put("v2", Boolean.valueOf(i.signing.v2));
        sign.put("v3", Boolean.valueOf(i.signing.v3));
        sign.put("v31", Boolean.valueOf(i.signing.v31));
        sign.put("v4", Boolean.valueOf(i.signing.v4));
        sign.put("v4Evidence", i.signing.v4Evidence);
        sign.put("signingBlockOffset", Long.valueOf(i.signing.signingBlockOffset));
        sign.put("centralDirectoryOffset", Long.valueOf(i.signing.centralDirOffset));
        sign.put("blockIds", new ArrayList<String>(i.signing.blockIds));
        sign.put("metaInf", new ArrayList<String>(i.signing.metaInf));
        sign.put("details", new ArrayList<String>(i.signing.details));
        List<Object> signers = new ArrayList<Object>();
        for (ApkInfo.Signer s : i.signing.signers) {
            LinkedHashMap<String, Object> so = Json.obj();
            so.put("scheme", s.scheme);
            so.put("source", s.source);
            so.put("minSdk", Integer.valueOf(s.minSdk));
            so.put("maxSdk", Integer.valueOf(s.maxSdk));
            List<Object> certs = new ArrayList<Object>();
            for (ApkInfo.Cert c : s.certs) {
                LinkedHashMap<String, Object> co = Json.obj();
                co.put("subject", c.subject);
                co.put("issuer", c.issuer);
                co.put("serial", c.serial);
                co.put("notBefore", c.notBefore);
                co.put("notAfter", c.notAfter);
                co.put("signatureAlgorithm", c.sigAlg);
                co.put("publicKey", c.pubKey);
                co.put("version", c.version);
                co.put("md5", c.md5);
                co.put("sha1", c.sha1);
                co.put("sha256", c.sha256);
                co.put("source", c.source);
                certs.add(co);
            }
            so.put("certificates", certs);
            signers.add(so);
        }
        sign.put("signers", signers);
        sign.put("schemes", rows("scheme", new String[]{"方案", "状态", "最低 Android 版本", "证据/说明"}, i.schemeRows));
        root.put("signing", sign);

        root.put("permissions", rows("permission",
                new String[]{"name", "kind", "risk", "protection", "description", "maxSdk", "source"},
                toRows(i.permissions)));
        root.put("components", rows("component",
                new String[]{"type", "name", "exported", "permission", "intentFilter", "extra", "risk"},
                toRows(i.components)));
        root.put("nativeLibraries", rows("nativeLibrary",
                new String[]{"path", "abi", "name", "size", "elfClass", "machine", "method", "match",
                        "pageAlign16k"},
                toRows(i.nativeLibs)));
        root.put("architecture", new LinkedHashMap<String, String>(i.abi));

        LinkedHashMap<String, Object> za = Json.obj();
        za.put("checked", Boolean.valueOf(i.zipAlign.parsed));
        za.put("fourByteAligned", Boolean.valueOf(i.zipAlign.aligned()));
        za.put("fourByteText", i.zipAlign.fourByteText);
        za.put("soPage16k", Boolean.valueOf(i.zipAlign.soPage16k));
        za.put("soPageText", i.zipAlign.soPageText);
        za.put("storedEntries", Integer.valueOf(i.zipAlign.storedCount));
        za.put("misalignedEntries", Integer.valueOf(i.zipAlign.misalignedCount));
        za.put("storedSo", Integer.valueOf(i.zipAlign.storedSoCount));
        za.put("soPage16kCount", Integer.valueOf(i.zipAlign.soPage16kCount));
        za.put("issues", new ArrayList<String>(i.zipAlign.issues));
        root.put("zipAlign", za);

        LinkedHashMap<String, Object> pk = Json.obj();
        pk.put("used", Boolean.valueOf(i.packing.detected));
        pk.put("status", i.packing.status);
        pk.put("method", i.packing.methodText());
        pk.put("summary", i.packing.summary);
        pk.put("evidence", rows("packing",
                new String[]{"vendor", "method", "confidence", "evidence", "location"},
                i.packing.rows));
        root.put("packing", pk);

        root.put("sourceAndTracking", rows("finding",
                new String[]{"category", "key", "value", "location", "comment"},
                toRows(i.findings)));
        root.put("fileEntries", rows("fileEntry",
                new String[]{"name", "size", "sizeBytes", "compressedSize", "method", "crc", "directory"},
                toRows(i.entries)));
        root.put("containerApks", new ArrayList<String>(i.packageEntries));
        root.put("notes", new ArrayList<String>(i.notes));
        root.put("warnings", new ArrayList<String>(i.warnings));
        return root;
    }

    private static List<String[]> toRows(List<?> objects) {
        List<String[]> out = new ArrayList<String[]>();
        for (Object o : objects) {
            if (o instanceof ApkInfo.Permission) {
                out.add(((ApkInfo.Permission) o).row());
            } else if (o instanceof ApkInfo.Component) {
                out.add(((ApkInfo.Component) o).row());
            } else if (o instanceof ApkInfo.NativeLib) {
                out.add(((ApkInfo.NativeLib) o).row());
            } else if (o instanceof ApkInfo.Finding) {
                out.add(((ApkInfo.Finding) o).row());
            } else if (o instanceof ApkInfo.FileEntry) {
                out.add(((ApkInfo.FileEntry) o).row());
            }
        }
        return out;
    }

    private static List<Object> rows(String tag, String[] keys, List<String[]> data) {
        List<Object> list = new ArrayList<Object>();
        for (String[] r : data) {
            LinkedHashMap<String, Object> m = Json.obj();
            for (int k = 0; k < keys.length; k++) {
                m.put(keys[k], k < r.length ? r[k] : "");
            }
            list.add(m);
        }
        return list;
    }

    // ------------------------------------------------------------------ iOS
    public static String toText(IpaInfo i) {
        StringBuilder s = new StringBuilder();
        s.append(LINE).append('\n');
        s.append("  App Viewer - iOS 应用包 (IPA) 信息报告\n");
        s.append(LINE).append('\n');
        s.append("生成时间: ").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date())).append('\n');
        s.append("分析文件: ").append(nullToEmpty(i.analyzedPath)).append('\n');
        s.append("分析耗时: ").append(i.elapsedMs).append(" ms\n\n");

        section(s, "一、文件信息", i.file);
        section(s, "二、应用信息", i.app);
        section(s, "三、签名与描述文件", i.signing);

        section(s, "四、证书 (" + i.certs.size() + ")", null);
        int n = 1;
        for (ApkInfo.Cert c : i.certs) {
            s.append("  证书 #").append(n++).append('\n');
            kvLine(s, "    Subject", c.subject);
            kvLine(s, "    Issuer", c.issuer);
            kvLine(s, "    序列号", c.serial);
            kvLine(s, "    有效期", c.notBefore + " ~ " + c.notAfter);
            kvLine(s, "    签名算法", c.sigAlg);
            kvLine(s, "    公钥", c.pubKey);
            kvLine(s, "    SHA-1", c.sha1Pretty());
            kvLine(s, "    SHA-256", c.sha256Pretty());
        }
        if (i.certs.isEmpty()) {
            s.append("  (未从描述文件中解析出证书)\n");
        }

        section(s, "五、Entitlements（授权项）", i.entitlement);

        section(s, "六、隐私权限说明 (" + i.privacy.size() + ")", null);
        table(s, new String[]{"权限", "Info.plist 键", "敏感度", "用途说明"}, i.privacy);

        section(s, "七、Mach-O 与可执行文件", null);
        table(s, new String[]{"路径", "类型", "架构", "最低 iOS", "加密", "大小"}, i.macho);
        table(s, new String[]{"名称", "类型", "路径"}, i.bundles);
        if (!i.extensions.isEmpty()) {
            table(s, new String[]{"扩展", "类型", "Bundle ID", "路径"}, i.extensions);
        }

        section(s, "八、应用配置", i.config);
        section(s, "九、构建与设备", i.build);

        if (!i.notes.isEmpty() || !i.warnings.isEmpty()) {
            section(s, "提示与风险", null);
            for (String w : i.warnings) {
                s.append("  [!] ").append(w).append('\n');
            }
            for (String note : i.notes) {
                s.append("  - ").append(note).append('\n');
            }
        }
        s.append('\n').append(LINE).append('\n');
        return s.toString();
    }

    public static String toSummary(IpaInfo i) {
        StringBuilder sb = new StringBuilder();
        sb.append("Bundle ID: ").append(get(i.app, "Bundle ID")).append('\n');
        sb.append("名称: ").append(get(i.app, "应用名称")).append('\n');
        sb.append("版本名: ").append(get(i.app, "版本名")).append('\n');
        sb.append("构建号: ").append(get(i.app, "构建号")).append('\n');
        sb.append("最低 iOS: ").append(get(i.app, "最低 iOS")).append('\n');
        sb.append("Team ID: ").append(get(i.signing, "Team ID")).append('\n');
        sb.append("描述文件: ").append(get(i.signing, "描述文件类型")).append('\n');
        sb.append("过期时间: ").append(get(i.signing, "过期时间")).append('\n');
        sb.append("证书 SHA-1: ").append(i.primaryCert() == null ? "无" : i.primaryCert().sha1Pretty()).append('\n');
        sb.append("隐私权限数: ").append(i.privacy.size()).append('\n');
        sb.append("文件名: ").append(get(i.file, "文件名")).append('\n');
        sb.append("文件 MD5: ").append(get(i.file, "文件 MD5")).append('\n');
        sb.append("大小: ").append(get(i.file, "文件大小")).append('\n');
        return sb.toString();
    }

    public static String toJson(IpaInfo i) {
        return Json.write(toJsonObject(i));
    }

    public static LinkedHashMap<String, Object> toJsonObject(IpaInfo i) {
        LinkedHashMap<String, Object> root = Json.obj();
        root.put("platform", "ios");
        root.put("generatedAt", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date()));
        root.put("analyzedPath", i.analyzedPath);
        root.put("elapsedMs", Long.valueOf(i.elapsedMs));
        root.put("fileMd5", i.fileMd5);
        root.put("iconPath", i.iconPath);
        root.put("iconBytes", Integer.valueOf(i.icon == null ? 0 : i.icon.length));
        root.put("file", new LinkedHashMap<String, String>(i.file));
        root.put("app", new LinkedHashMap<String, String>(i.app));
        root.put("build", new LinkedHashMap<String, String>(i.build));
        root.put("signing", new LinkedHashMap<String, String>(i.signing));
        root.put("entitlements", new LinkedHashMap<String, String>(i.entitlement));
        root.put("config", new LinkedHashMap<String, String>(i.config));

        List<Object> certs = new ArrayList<Object>();
        for (ApkInfo.Cert c : i.certs) {
            LinkedHashMap<String, Object> co = Json.obj();
            co.put("subject", c.subject);
            co.put("issuer", c.issuer);
            co.put("serial", c.serial);
            co.put("notBefore", c.notBefore);
            co.put("notAfter", c.notAfter);
            co.put("signatureAlgorithm", c.sigAlg);
            co.put("publicKey", c.pubKey);
            co.put("sha1", c.sha1);
            co.put("sha256", c.sha256);
            co.put("source", c.source);
            certs.add(co);
        }
        root.put("certificates", certs);

        root.put("privacy", rows("privacy", new String[]{"name", "key", "risk", "description"}, i.privacy));
        root.put("machO", rows("binary", new String[]{"path", "kind", "arch", "minOs", "encrypted", "size"}, i.macho));
        root.put("bundles", rows("bundle", new String[]{"name", "kind", "path"}, i.bundles));
        root.put("extensions", rows("extension", new String[]{"name", "kind", "bundleId", "path"}, i.extensions));
        root.put("fileEntries", rows("fileEntry",
                new String[]{"name", "size", "sizeBytes", "compressedSize", "method", "crc", "directory"},
                toRows(i.entries)));
        root.put("notes", new ArrayList<String>(i.notes));
        root.put("warnings", new ArrayList<String>(i.warnings));
        return root;
    }
}
