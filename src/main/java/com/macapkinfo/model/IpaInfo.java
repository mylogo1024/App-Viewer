package com.macapkinfo.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** 一个 iOS 应用包（.ipa）的完整分析结果。 */
public class IpaInfo {

    /** 文件信息（键值）。 */
    public final LinkedHashMap<String, String> file = new LinkedHashMap<String, String>();
    /** 应用信息（Bundle ID / 名称 / 版本等）。 */
    public final LinkedHashMap<String, String> app = new LinkedHashMap<String, String>();
    /** 构建、平台与设备信息。 */
    public final LinkedHashMap<String, String> build = new LinkedHashMap<String, String>();
    /** 签名与描述文件概览。 */
    public final LinkedHashMap<String, String> signing = new LinkedHashMap<String, String>();
    /** Entitlements（授权项）。 */
    public final LinkedHashMap<String, String> entitlement = new LinkedHashMap<String, String>();
    /** 应用配置（URL Scheme / 后台模式 / ATS 等）。 */
    public final LinkedHashMap<String, String> config = new LinkedHashMap<String, String>();

    /** 描述文件中的开发者证书。 */
    public final List<ApkInfo.Cert> certs = new ArrayList<ApkInfo.Cert>();
    /** 隐私权限说明：名称 / 键 / 敏感度 / 用途说明。 */
    public final List<String[]> privacy = new ArrayList<String[]>();
    /** Mach-O 可执行文件与框架：路径 / 类型 / 架构 / 最低 iOS / 加密 / 大小。 */
    public final List<String[]> macho = new ArrayList<String[]>();
    /** 内嵌框架与动态库：名称 / 类型 / 路径。 */
    public final List<String[]> bundles = new ArrayList<String[]>();
    /** App 扩展（PlugIns / Watch）：名称 / 类型 / 路径。 */
    public final List<String[]> extensions = new ArrayList<String[]>();
    /** ZIP 条目清单。 */
    public final List<ApkInfo.FileEntry> entries = new ArrayList<ApkInfo.FileEntry>();
    public final List<String> notes = new ArrayList<String>();
    public final List<String> warnings = new ArrayList<String>();

    public byte[] icon;
    public String iconPath;
    public String analyzedPath;
    public String appDir = "";
    public String executable = "";
    public String bundleId = "";
    /** 原始 IPA 文件的 MD5（小写十六进制）。 */
    public String fileMd5 = "";
    public long elapsedMs;

    public String appName() {
        String s = app.get("应用名称");
        if (s == null || s.length() == 0 || "—".equals(s)) {
            s = app.get("Bundle ID");
        }
        return s == null || s.length() == 0 ? "未知应用" : s;
    }

    public ApkInfo.Cert primaryCert() {
        return certs.isEmpty() ? null : certs.get(0);
    }

    public String certSummary() {
        ApkInfo.Cert c = primaryCert();
        return c == null ? "无" : c.sha1Pretty();
    }
}
