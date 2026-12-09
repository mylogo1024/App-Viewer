package com.macapkinfo.parse;

import com.macapkinfo.model.ApkInfo;
import com.macapkinfo.util.Binary;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 把 AndroidManifest 的 XML 树转换成可读的包信息、权限清单、组件清单。 */
public final class ManifestExtractor {

    private ManifestExtractor() {
    }

    public static void extract(ApkInfo info, AxmlParser xml, ArscParser arsc) {
        AxmlParser.Node root = xml.root;
        if (root == null) {
            info.warnings.add("AndroidManifest.xml 中没有根元素");
            return;
        }
        String pkg = val(root, "package", arsc);
        info.app.put("包名", empty(pkg, "—"));
        info.app.put("应用名称", "—");
        put(info.app, "版本名", val(root, "versionName", arsc));
        put(info.app, "内部版本号(versionCode)", val(root, "versionCode", arsc));
        put(info.app, "内部版本号(major)", val(root, "versionCodeMajor", arsc));
        put(info.app, "Compile SDK", sdk(val(root, "compileSdkVersion", arsc)));
        put(info.app, "平台构建版本", sdk(val(root, "platformBuildVersionCode", arsc)));
        put(info.app, "平台构建版本名", val(root, "platformBuildVersionName", arsc));
        put(info.app, "安装位置", installLocation(val(root, "installLocation", arsc)));
        put(info.app, "共享用户 ID", val(root, "sharedUserId", arsc));
        put(info.app, "Split 名称", val(root, "split", arsc));
        put(info.app, "目标沙箱版本", val(root, "targetSandboxVersion", arsc));
        put(info.app, "是否特性分包", val(root, "isFeatureSplit", arsc));

        AxmlParser.Node usesSdk = first(root, "uses-sdk");
        if (usesSdk != null) {
            put(info.app, "Min SDK", sdk(val(usesSdk, "minSdkVersion", arsc)));
            put(info.app, "Target SDK", sdk(val(usesSdk, "targetSdkVersion", arsc)));
            put(info.app, "Max SDK", sdk(val(usesSdk, "maxSdkVersion", arsc)));
        }

        AxmlParser.Node app = first(root, "application");
        if (app != null) {
            String label = val(app, "label", arsc);
            if (label.length() == 0 || label.startsWith("@0x")) {
                String byKey = arsc == null ? null : arsc.valueByKey("app_name");
                if (byKey != null) {
                    label = byKey;
                    info.labelKey = "app_name";
                }
            }
            info.app.put("应用名称", empty(label, "—"));
            AxmlParser.Attr iconAttr = app.attr("icon");
            if (iconAttr != null && iconAttr.isReference()) {
                info.iconResId = iconAttr.data;
                info.iconKey = arsc == null ? "" : arsc.keyOf(iconAttr.data);
                put(info.build, "图标资源", arsc == null ? ("@0x" + Binary.hex(iconAttr.data))
                        : ("@" + arsc.typeNameOf(iconAttr.data) + " [0x" + Binary.hex(iconAttr.data) + "]"));
            }
            put(info.app, "应用类名", qualify(pkg, val(app, "name", arsc)));
            put(info.app, "默认进程", val(app, "process", arsc));
            put(info.app, "主题", val(app, "theme", arsc));
            put(info.app, "调试模式", val(app, "debuggable", arsc));
            put(info.app, "允许备份", val(app, "allowBackup", arsc));
            put(info.app, "明文流量", val(app, "usesCleartextTraffic", arsc));
            put(info.app, "提取原生库", val(app, "extractNativeLibs", arsc));
            put(info.app, "网络安全性配置", val(app, "networkSecurityConfig", arsc));
            put(info.app, "数据提取规则", val(app, "dataExtractionRules", arsc));
            put(info.app, "完全备份内容", val(app, "fullBackupContent", arsc));
            put(info.app, "应用级权限", val(app, "permission", arsc));
            put(info.app, "请求旧版外部存储", val(app, "requestLegacyExternalStorage", arsc));
            put(info.app, "大堆内存", val(app, "largeHeap", arsc));
            put(info.app, "仅测试包", val(app, "testOnly", arsc));
            put(info.app, "是否包含代码", val(app, "hasCode", arsc));

            if ("true".equals(val(app, "debuggable", arsc))) {
                info.warnings.add("android:debuggable=true，发布包不应开启调试");
            }
            if ("true".equals(val(app, "usesCleartextTraffic", arsc))) {
                info.notes.add("允许明文 HTTP 流量 (usesCleartextTraffic=true)");
            }
            if ("true".equals(val(app, "allowBackup", arsc))) {
                info.notes.add("allowBackup=true，应用数据可能通过备份被导出");
            }
        } else {
            info.app.put("应用名称", "—");
        }

        extractPermissions(info, root, arsc);
        extractComponents(info, root, pkg, arsc);
        extractFeatures(info, root, arsc);
        extractMetaData(info, root, arsc);
        extractMisc(info, root, arsc);
    }

    // ------------------------------------------------------------- permissions
    private static void extractPermissions(ApkInfo info, AxmlParser.Node root, ArscParser arsc) {
        for (AxmlParser.Node n : root.descendants("uses-permission")) {
            info.permissions.add(permission(n, "申请权限", "uses-permission", arsc));
        }
        for (AxmlParser.Node n : root.descendants("uses-permission-sdk-23")) {
            info.permissions.add(permission(n, "仅 API 23+ 申请", "uses-permission-sdk-23", arsc));
        }
        for (AxmlParser.Node n : root.descendants("permission")) {
            ApkInfo.Permission p = permission(n, "自定义权限声明", "permission", arsc);
            p.protection = val(n, "protectionLevel", arsc);
            p.risk = "自定义声明";
            p.description = empty(val(n, "description", arsc), empty(val(n, "label", arsc), "开发者自定义权限"));
            info.permissions.add(p);
        }
        for (AxmlParser.Node n : root.descendants("permission-group")) {
            ApkInfo.Permission p = new ApkInfo.Permission();
            p.name = val(n, "name", arsc);
            p.kind = "权限组";
            p.risk = "声明";
            p.description = val(n, "label", arsc);
            p.source = "permission-group";
            info.permissions.add(p);
        }
        for (AxmlParser.Node n : root.descendants("permission-tree")) {
            ApkInfo.Permission p = new ApkInfo.Permission();
            p.name = val(n, "name", arsc);
            p.kind = "权限树";
            p.risk = "声明";
            p.source = "permission-tree";
            info.permissions.add(p);
        }
        int dangerous = 0;
        int special = 0;
        for (ApkInfo.Permission p : info.permissions) {
            if (p.risk.equals("危险权限")) {
                dangerous++;
            } else if (p.risk.equals("特殊/高敏感") || p.risk.equals("系统/特权")) {
                special++;
            }
        }
        info.app.put("权限数量", String.valueOf(info.permissions.size())
                + "（危险 " + dangerous + "，高敏感/特权 " + special + "）");
        if (special > 0) {
            info.warnings.add("申请了 " + special + " 个高敏感/系统特权权限，请确认是否为官方包");
        }
    }

    private static ApkInfo.Permission permission(AxmlParser.Node n, String kind, String source, ArscParser arsc) {
        ApkInfo.Permission p = new ApkInfo.Permission();
        p.name = val(n, "name", arsc);
        p.kind = kind;
        p.source = source;
        p.maxSdk = val(n, "maxSdkVersion", arsc);
        p.risk = PermissionCatalog.risk(p.name);
        p.description = PermissionCatalog.describe(p.name);
        if (p.description.length() == 0) {
            p.description = "第三方或自定义权限";
        }
        return p;
    }

    // -------------------------------------------------------------- components
    private static void extractComponents(ApkInfo info, AxmlParser.Node root, String pkg, ArscParser arsc) {
        String[] tags = {"activity", "activity-alias", "service", "receiver", "provider"};
        for (String tag : tags) {
            for (AxmlParser.Node n : root.descendants(tag)) {
                ApkInfo.Component c = new ApkInfo.Component();
                c.type = typeName(tag);
                String name = val(n, "name", arsc);
                if (tag.equals("activity-alias")) {
                    name = empty(name, val(n, "targetActivity", arsc));
                }
                c.name = qualify(pkg, name);
                List<AxmlParser.Node> filters = n.children("intent-filter");
                String exported = val(n, "exported", arsc);
                if (exported.length() == 0) {
                    c.exported = filters.isEmpty() ? "默认 false" : "隐式 true (含 intent-filter，未显式声明)";
                } else {
                    c.exported = exported;
                }
                c.permission = val(n, "permission", arsc);
                c.intentFilter = filtersSummary(filters, arsc);
                c.extra = componentExtras(n, tag, arsc);
                boolean isExported = exported.equals("true") || c.exported.startsWith("隐式 true");
                if (isExported && c.permission.length() == 0) {
                    c.risk = "导出且无权限保护，建议核查";
                } else if (isExported) {
                    c.risk = "已导出（受权限保护）";
                } else {
                    c.risk = "";
                }
                if (c.intentFilter.contains("MAIN") && c.intentFilter.contains("LAUNCHER")) {
                    info.app.put("启动入口", c.name);
                }
                info.components.add(c);
            }
        }
        for (AxmlParser.Node n : root.descendants("instrumentation")) {
            ApkInfo.Component c = new ApkInfo.Component();
            c.type = "Instrumentation";
            c.name = qualify(pkg, val(n, "name", arsc));
            c.exported = "—";
            c.extra = "targetPackage=" + val(n, "targetPackage", arsc);
            info.components.add(c);
        }
        int exportedCount = 0;
        for (ApkInfo.Component c : info.components) {
            if (c.risk.startsWith("导出") || c.risk.startsWith("已导出")) {
                exportedCount++;
            }
        }
        info.app.put("组件数量", String.valueOf(info.components.size()) + "（导出/可导出 " + exportedCount + "）");
    }

    private static String componentExtras(AxmlParser.Node n, String tag, ArscParser arsc) {
        LinkedHashMap<String, String> kv = new LinkedHashMap<String, String>();
        add(kv, "enabled", val(n, "enabled", arsc));
        add(kv, "launchMode", val(n, "launchMode", arsc));
        add(kv, "process", val(n, "process", arsc));
        add(kv, "taskAffinity", val(n, "taskAffinity", arsc));
        add(kv, "screenOrientation", val(n, "screenOrientation", arsc));
        add(kv, "authorities", val(n, "authorities", arsc));
        add(kv, "grantUriPermissions", val(n, "grantUriPermissions", arsc));
        add(kv, "directBootAware", val(n, "directBootAware", arsc));
        add(kv, "isolatedProcess", val(n, "isolatedProcess", arsc));
        add(kv, "targetActivity", val(n, "targetActivity", arsc));
        add(kv, "readPermission", val(n, "readPermission", arsc));
        add(kv, "writePermission", val(n, "writePermission", arsc));
        add(kv, "exported 显式值", val(n, "exported", arsc));
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : kv.entrySet()) {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    private static String filtersSummary(List<AxmlParser.Node> filters, ArscParser arsc) {
        if (filters.isEmpty()) {
            return "—";
        }
        List<String> items = new ArrayList<String>();
        for (AxmlParser.Node f : filters) {
            for (AxmlParser.Node a : f.children("action")) {
                items.add("action:" + shortName(val(a, "name", arsc)));
            }
            for (AxmlParser.Node a : f.children("category")) {
                items.add("category:" + shortName(val(a, "name", arsc)));
            }
            for (AxmlParser.Node d : f.children("data")) {
                StringBuilder sb = new StringBuilder("data:");
                String scheme = val(d, "scheme", arsc);
                String host = val(d, "host", arsc);
                String mime = val(d, "mimeType", arsc);
                if (scheme.length() > 0) {
                    sb.append(scheme).append("://");
                }
                if (host.length() > 0) {
                    sb.append(host);
                }
                if (mime.length() > 0) {
                    sb.append(" (").append(mime).append(')');
                }
                items.add(sb.toString());
            }
            if (items.size() > 12) {
                items.add("...");
                break;
            }
        }
        return items.isEmpty() ? "空 intent-filter" : join(items);
    }

    private static String shortName(String s) {
        int i = s.lastIndexOf('.');
        return i >= 0 && i < s.length() - 1 ? s.substring(i + 1) : s;
    }

    // ---------------------------------------------------------------- features
    private static void extractFeatures(ApkInfo info, AxmlParser.Node root, ArscParser arsc) {
        for (AxmlParser.Node n : root.descendants("uses-feature")) {
            String name = val(n, "name", arsc);
            String gl = val(n, "glEsVersion", arsc);
            String key = name.length() > 0 ? name : ("OpenGL ES " + gl);
            String required = val(n, "required", arsc);
            info.features.put(key, "required=" + empty(required, "true (默认)") + (gl.length() > 0 ? ", glEsVersion=" + gl : ""));
        }
        for (AxmlParser.Node n : root.descendants("supports-screens")) {
            info.features.put("supports-screens", attrsInline(n, arsc));
        }
        for (AxmlParser.Node n : root.descendants("compatible-screens")) {
            info.features.put("compatible-screens", n.children("screen").size() + " 个屏幕配置");
        }
        for (AxmlParser.Node n : root.descendants("uses-configuration")) {
            info.features.put("uses-configuration", attrsInline(n, arsc));
        }
    }

    private static String attrsInline(AxmlParser.Node n, ArscParser arsc) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, AxmlParser.Attr> e : n.attrs.entrySet()) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(e.getKey()).append('=').append(val(n, e.getKey(), arsc));
        }
        return sb.toString();
    }

    // --------------------------------------------------------------- meta-data
    private static void extractMetaData(ApkInfo info, AxmlParser.Node root, ArscParser arsc) {
        for (AxmlParser.Node n : root.descendants("meta-data")) {
            String name = val(n, "name", arsc);
            if (name.length() == 0) {
                continue;
            }
            String value = val(n, "value", arsc);
            if (value.length() == 0) {
                value = val(n, "resource", arsc);
            }
            info.metaData.put(name, value);
        }
    }

    private static void extractMisc(ApkInfo info, AxmlParser.Node root, ArscParser arsc) {
        List<String> libs = new ArrayList<String>();
        for (AxmlParser.Node n : root.descendants("uses-library")) {
            libs.add(val(n, "name", arsc) + (val(n, "required", arsc).equals("false") ? " (可选)" : ""));
        }
        if (!libs.isEmpty()) {
            put(info.build, "uses-library", join(libs));
        }
        List<String> queries = new ArrayList<String>();
        for (AxmlParser.Node q : root.descendants("queries")) {
            for (AxmlParser.Node p : q.children("package")) {
                queries.add("package:" + val(p, "name", arsc));
            }
            for (AxmlParser.Node p : q.children("provider")) {
                queries.add("provider:" + val(p, "authorities", arsc));
            }
            for (AxmlParser.Node i : q.children("intent")) {
                queries.add("intent:" + filtersSummary(i.children("action"), arsc));
            }
        }
        if (!queries.isEmpty()) {
            put(info.build, "可见性声明 (queries)", join(queries));
        }
    }

    // ----------------------------------------------------------------- helpers
    private static AxmlParser.Node first(AxmlParser.Node root, String tag) {
        List<AxmlParser.Node> l = root.descendants(tag);
        return l.isEmpty() ? null : l.get(0);
    }

    private static String val(AxmlParser.Node n, String name, ArscParser arsc) {
        AxmlParser.Attr a = n.attr(name);
        if (a == null) {
            return "";
        }
        if (a.isReference() && arsc != null) {
            String resolved = arsc.resolve(a.data);
            String typeName = arsc.typeNameOf(a.data);
            if (resolved != null && resolved.length() > 0 && !resolved.startsWith("@0x")) {
                a.resolved = resolved;
                return resolved;
            }
            if (typeName.length() > 0) {
                a.resolved = "@" + typeName + " [0x" + Binary.hex(a.data) + "]";
                return a.resolved;
            }
            if (resolved != null && resolved.length() > 0) {
                a.resolved = resolved;
                return resolved;
            }
        }
        if (a.resolved.length() > 0) {
            return a.resolved;
        }
        return a.value == null ? "" : a.value;
    }

    private static String sdk(String raw) {
        return raw.length() == 0 ? "" : SdkCatalog.describe(raw);
    }

    private static String installLocation(String raw) {
        if ("0".equals(raw)) {
            return "0 (仅内部存储，默认)";
        }
        if ("1".equals(raw)) {
            return "1 (优先内部存储)";
        }
        if ("2".equals(raw)) {
            return "2 (优先外部存储)";
        }
        return raw;
    }

    private static String qualify(String pkg, String name) {
        if (name.length() == 0) {
            return "";
        }
        if (name.startsWith(".")) {
            return pkg + name;
        }
        return name;
    }

    private static String typeName(String tag) {
        if (tag.equals("activity")) {
            return "Activity";
        }
        if (tag.equals("activity-alias")) {
            return "Activity-Alias";
        }
        if (tag.equals("service")) {
            return "Service";
        }
        if (tag.equals("receiver")) {
            return "BroadcastReceiver";
        }
        if (tag.equals("provider")) {
            return "ContentProvider";
        }
        return tag;
    }

    private static void put(Map<String, String> map, String key, String value) {
        if (value != null && value.length() > 0) {
            map.put(key, value);
        }
    }

    private static void add(Map<String, String> map, String key, String value) {
        if (value != null && value.length() > 0) {
            map.put(key, value);
        }
    }

    private static String empty(String v, String fallback) {
        return v == null || v.length() == 0 ? fallback : v;
    }

    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(s);
        }
        return sb.toString();
    }
}
