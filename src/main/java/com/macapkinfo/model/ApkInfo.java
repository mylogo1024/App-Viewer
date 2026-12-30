package com.macapkinfo.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** 一个 APK（或类 APK 包）的完整分析结果。 */
public class ApkInfo {

    /** 文件信息（键值）。 */
    public final LinkedHashMap<String, String> file = new LinkedHashMap<String, String>();
    /** 应用 / 包信息（键值）。 */
    public final LinkedHashMap<String, String> app = new LinkedHashMap<String, String>();
    /** 构建与运行环境信息（键值）。 */
    public final LinkedHashMap<String, String> build = new LinkedHashMap<String, String>();
    /** 原生库架构概览（键值）。 */
    public final LinkedHashMap<String, String> abi = new LinkedHashMap<String, String>();
    /** uses-feature 声明。 */
    public final LinkedHashMap<String, String> features = new LinkedHashMap<String, String>();
    /** AndroidManifest 中的 meta-data（用于渠道/追踪识别）。 */
    public final LinkedHashMap<String, String> metaData = new LinkedHashMap<String, String>();

    public final Signing signing = new Signing();
    public final ZipAlignInfo zipAlign = new ZipAlignInfo();
    public final PackingInfo packing = new PackingInfo();
    public final List<Permission> permissions = new ArrayList<Permission>();
    public final List<Component> components = new ArrayList<Component>();
    public final List<NativeLib> nativeLibs = new ArrayList<NativeLib>();
    public final List<Finding> findings = new ArrayList<Finding>();
    public final List<FileEntry> entries = new ArrayList<FileEntry>();
    public final List<String> packageEntries = new ArrayList<String>();
    public final List<String> notes = new ArrayList<String>();
    public final List<String> warnings = new ArrayList<String>();
    /** 签名方案总览表：方案 / 状态 / 最低 Android 版本 / 证据或说明。 */
    public final List<String[]> schemeRows = new ArrayList<String[]>();

    public byte[] icon;
    public String iconPath;
    public String analyzedPath;
    public String containerPath;
    public int iconResId;
    public String iconKey = "";
    public String labelKey = "";
    /** 原始 APK 文件的 MD5（小写十六进制，区别于签名证书 MD5）。 */
    public String fileMd5 = "";
    public long elapsedMs;

    public String appName() {
        String s = app.get("应用名称");
        if (s == null || s.length() == 0 || "—".equals(s)) {
            s = app.get("包名");
        }
        return s == null ? "未知应用" : s;
    }

    public PrimaryFingerprint primary() {
        for (Signer s : signing.signers) {
            if (!s.certs.isEmpty()) {
                return new PrimaryFingerprint(s.certs.get(0), s.scheme);
            }
        }
        return new PrimaryFingerprint(null, "无");
    }

    public String schemeSummary() {
        StringBuilder sb = new StringBuilder();
        if (signing.v1) {
            sb.append("v1 ");
        }
        if (signing.v2) {
            sb.append("v2 ");
        }
        if (signing.v3) {
            sb.append("v3 ");
        }
        if (signing.v31) {
            sb.append("v3.1 ");
        }
        if (signing.v4) {
            sb.append("v4 ");
        }
        return sb.length() == 0 ? "未检测到签名" : sb.toString().trim().replace(" ", " + ");
    }

    public static final class PrimaryFingerprint {
        public final Cert cert;
        public final String scheme;

        public PrimaryFingerprint(Cert cert, String scheme) {
            this.cert = cert;
            this.scheme = scheme;
        }
    }

    public static final class Signing {
        public boolean v1;
        public boolean v2;
        public boolean v3;
        public boolean v31;
        public boolean v4;
        public String v4Evidence = "";
        public final List<Signer> signers = new ArrayList<Signer>();
        public final List<String> blockIds = new ArrayList<String>();
        public final List<String> metaInf = new ArrayList<String>();
        public final List<String> details = new ArrayList<String>();
        public long signingBlockOffset = -1;
        public long centralDirOffset = -1;
    }

    public static final class Signer {
        public String scheme = "";
        public String source = "";
        public int minSdk = -1;
        public int maxSdk = -1;
        public final List<Cert> certs = new ArrayList<Cert>();

        public String sdkRange() {
            if (minSdk < 0) {
                return "全部";
            }
            if (maxSdk < 0 || maxSdk >= Integer.MAX_VALUE) {
                return "API " + minSdk + " 及以上";
            }
            return "API " + minSdk + " ~ " + maxSdk;
        }
    }

    public static final class Cert {
        public String subject = "";
        public String issuer = "";
        public String serial = "";
        public String notBefore = "";
        public String notAfter = "";
        public String sigAlg = "";
        public String pubKey = "";
        public String version = "";
        public String md5 = "";
        public String sha1 = "";
        public String sha256 = "";
        public String source = "";

        public String md5Pretty() {
            return com.macapkinfo.util.Digests.pretty(md5);
        }

        public String sha1Pretty() {
            return com.macapkinfo.util.Digests.pretty(sha1);
        }

        public String sha256Pretty() {
            return com.macapkinfo.util.Digests.pretty(sha256);
        }
    }

    public static final class Permission {
        public String name = "";
        public String kind = "";
        public String protection = "";
        public String risk = "";
        public String description = "";
        public String maxSdk = "";
        public String source = "";

        public String[] row() {
            return new String[]{name, kind, risk, protection, description, maxSdk, source};
        }
    }

    public static final class Component {
        public String type = "";
        public String name = "";
        public String exported = "";
        public String permission = "";
        public String intentFilter = "";
        public String extra = "";
        public String risk = "";

        public String[] row() {
            return new String[]{type, name, exported, permission, intentFilter, extra, risk};
        }
    }

    public static final class NativeLib {
        public String path = "";
        public String abi = "";
        public String name = "";
        public long size;
        public long compressedSize;
        public String method = "";
        public String elfClass = "";
        public String machine = "";
        public String match = "";
        /** PT_LOAD 段 p_align 检测结果：支持 / 不支持 16 KB 页对齐。 */
        public String pageAlign = "未检测";
        public long pageAlignBytes;
        public boolean page16k;

        public String[] row() {
            return new String[]{path, abi, name,
                    com.macapkinfo.util.Digests.humanSize(size), elfClass, machine, method, match,
                    pageAlign};
        }
    }

    /** zipalign / 页对齐检测结果。 */
    public static final class ZipAlignInfo {
        public boolean parsed;
        public boolean fourByteAligned;
        public boolean hasStoredSo;
        public boolean soPage16k;
        public int storedCount;
        public int misalignedCount;
        public int storedSoCount;
        public int soPage16kCount;
        public String fourByteText = "未检测";
        public String soPageText = "未检测";
        public String summary = "未检测";
        public final List<String> issues = new ArrayList<String>();

        public boolean aligned() {
            return parsed && fourByteAligned;
        }
    }

    /** 加固 / 壳检测结论与证据。 */
    public static final class PackingInfo {
        public boolean detected;
        public String status = "未检测";
        public String method = "未发现已知加固特征";
        public String summary = "未检测";
        /** 每行：厂商/标识、加固方式、置信度、证据、位置。 */
        public final List<String[]> rows = new ArrayList<String[]>();

        public void add(String vendor, String way, String confidence, String evidence, String location) {
            for (String[] r : rows) {
                if (r[0].equals(vendor) && r[1].equals(way)) {
                    if (!r[3].contains(evidence)) {
                        r[3] = r[3] + "; " + evidence;
                    }
                    return;
                }
            }
            rows.add(new String[]{vendor, way, confidence, evidence, location});
        }

        public String methodText() {
            if (rows.isEmpty()) {
                return method;
            }
            StringBuilder sb = new StringBuilder();
            for (String[] r : rows) {
                if (sb.length() > 0) {
                    sb.append(" + ");
                }
                sb.append(r[0]).append(" (").append(r[1]).append(')');
            }
            return sb.toString();
        }

        public void finish(boolean highConfidence) {
            if (rows.isEmpty()) {
                detected = false;
                status = "否";
                method = "未发现已知加固特征";
                summary = "否（未发现已知加固特征）";
                return;
            }
            detected = true;
            status = highConfidence ? "是" : "疑似";
            method = methodText();
            summary = status + "（" + method + "）";
        }
    }

    /** 安装来源 / 渠道 / 追踪线索。 */
    public static final class Finding {
        public String category = "";
        public String key = "";
        public String value = "";
        public String location = "";
        public String comment = "";

        public Finding(String category, String key, String value, String location, String comment) {
            this.category = category;
            this.key = key;
            this.value = value;
            this.location = location;
            this.comment = comment;
        }

        public String[] row() {
            return new String[]{category, key, value, location, comment};
        }
    }

    public static final class FileEntry {
        public String name = "";
        public long size;
        public long compressedSize;
        public String method = "";
        public String crc = "";
        public boolean directory;

        public String[] row() {
            return new String[]{name,
                    com.macapkinfo.util.Digests.humanSize(size),
                    String.valueOf(size),
                    com.macapkinfo.util.Digests.humanSize(compressedSize),
                    method, crc, directory ? "是" : "否"};
        }
    }
}
