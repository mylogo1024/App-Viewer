package com.macapkinfo.parse;

import com.macapkinfo.model.ApkInfo;
import com.macapkinfo.model.IpaInfo;
import com.macapkinfo.util.Digests;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.security.cert.X509Certificate;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** iOS 应用包（.ipa）分析：Info.plist、描述文件、证书、Entitlements、Mach-O 架构、图标与文件清单。 */
public final class IpaAnalyzer {

    public interface Progress {
        void on(String message, int percent);
    }

    private static final Progress NOOP = new Progress() {
        public void on(String message, int percent) {
        }
    };

    private static final int MAX_ENTRY_ROWS = 8000;
    private static final int MAX_MACHO_ROWS = 80;
    private static final int MACHO_HEAD_BYTES = 16 * 1024;
    private static final int MAX_PLIST_BYTES = 8 * 1024 * 1024;

    private static final String[] PRIVACY_KEYS = {
            "NSCameraUsageDescription", "NSMicrophoneUsageDescription",
            "NSPhotoLibraryUsageDescription", "NSPhotoLibraryAddUsageDescription",
            "NSLocationWhenInUseUsageDescription", "NSLocationAlwaysAndWhenInUseUsageDescription",
            "NSLocationAlwaysUsageDescription", "NSLocationTemporaryUsageDescriptionDictionary",
            "NSContactsUsageDescription", "NSCalendarsUsageDescription", "NSRemindersUsageDescription",
            "NSMotionUsageDescription", "NSHealthShareUsageDescription", "NSHealthUpdateUsageDescription",
            "NSBluetoothAlwaysUsageDescription", "NSBluetoothPeripheralUsageDescription",
            "NSSpeechRecognitionUsageDescription", "NSFaceIDUsageDescription",
            "NSLocalNetworkUsageDescription", "NSUserTrackingUsageDescription",
            "NSAppleMusicUsageDescription", "NSHomeKitUsageDescription",
            "NFCReaderUsageDescription", "NSVideoSubscriberAccountUsageDescription",
            "NSFocusStatusUsageDescription", "NSFileProviderPresenceUsageDescription"
    };

    private static final String[] PRIVACY_NAMES = {
            "相机", "麦克风",
            "相册读取", "相册写入",
            "定位（使用期间）", "定位（始终）",
            "定位（始终，旧键）", "定位（临时授权）",
            "通讯录", "日历", "提醒事项",
            "运动与健身", "健康数据读取", "健康数据写入",
            "蓝牙", "蓝牙外设",
            "语音识别", "Face ID",
            "本地网络", "广告追踪 (ATT)",
            "音乐库", "HomeKit",
            "NFC", "视频订阅账号",
            "专注状态", "文件提供者"
    };

    private static final String[] PRIVACY_RISK = {
            "高", "高",
            "中", "中",
            "高", "高",
            "高", "高",
            "高", "中", "中",
            "中", "高", "高",
            "高", "高",
            "高", "高",
            "中", "高",
            "中", "中",
            "中", "低",
            "低", "低"
    };

    private IpaAnalyzer() {
    }

    /** 是否应当按 iOS 应用包处理（按扩展名判断）。 */
    public static boolean isIpa(File f) {
        return f != null && f.getName().toLowerCase(Locale.ROOT).endsWith(".ipa");
    }

    public static IpaInfo analyze(File input) throws IOException {
        return analyze(input, NOOP);
    }

    public static IpaInfo analyze(File input, Progress progress) throws IOException {
        long start = System.currentTimeMillis();
        final Progress p = progress == null ? NOOP : progress;
        IpaInfo info = new IpaInfo();
        info.analyzedPath = input.getAbsolutePath();
        ZipFile zip;
        try {
            zip = new ZipFile(input);
        } catch (IOException e) {
            throw new IOException("无法作为 ZIP/IPA 打开: " + e.getMessage(), e);
        }
        try {
            p.on("定位 Payload/*.app", 8);
            String appDir = findAppDir(zip);
            if (appDir == null) {
                throw new IOException("不是有效的 iOS 应用包：未找到 Payload/*.app/Info.plist");
            }
            info.appDir = appDir;

            p.on("读取 ZIP 条目与文件清单", 20);
            collectEntries(zip, info);

            p.on("解析 Info.plist", 38);
            Map<String, Object> plist = readPlist(zip, appDir + "Info.plist");
            if (plist == null) {
                throw new IOException("无法解析 Info.plist（文件缺失或编码未知）");
            }
            fillAppInfo(info, plist);
            fillBuildInfo(info, plist, zip);

            p.on("解析应用图标", 52);
            resolveIcon(zip, info, plist);

            p.on("解析描述文件、证书与 Entitlements", 68);
            parseSigning(zip, info, plist);

            p.on("分析 Mach-O、框架与扩展", 82);
            parseBinaries(zip, info, plist);
            parseExtensions(zip, info);

            p.on("整理隐私权限与应用配置", 90);
            parsePrivacy(info, plist);
            parseConfig(info, plist, zip);

            finish(input, info);
            info.elapsedMs = System.currentTimeMillis() - start;
            info.file.put("分析耗时", info.elapsedMs + " ms");
            p.on("完成", 100);
            return info;
        } finally {
            try {
                zip.close();
            } catch (IOException ignored) {
                // 关闭失败忽略
            }
        }
    }

    // ------------------------------------------------------------- structure
    private static String findAppDir(ZipFile zip) {
        Enumeration<? extends ZipEntry> en = zip.entries();
        String best = null;
        while (en.hasMoreElements()) {
            String name = en.nextElement().getName();
            if (!name.startsWith("Payload/") || !name.endsWith("/Info.plist")) {
                continue;
            }
            String rel = name.substring("Payload/".length());
            int slash = rel.indexOf('/');
            if (slash <= 0 || !"Info.plist".equals(rel.substring(slash + 1))) {
                continue;
            }
            String dir = "Payload/" + rel.substring(0, slash + 1);
            if (best == null || dir.length() < best.length()) {
                best = dir;
            }
        }
        return best;
    }

    private static void collectEntries(ZipFile zip, IpaInfo info) {
        long uncompressed = 0;
        long compressed = 0;
        int count = 0;
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            count++;
            if (e.getSize() > 0) {
                uncompressed += e.getSize();
            }
            if (e.getCompressedSize() > 0) {
                compressed += e.getCompressedSize();
            }
            if (count <= MAX_ENTRY_ROWS) {
                ApkInfo.FileEntry fe = new ApkInfo.FileEntry();
                fe.name = e.getName();
                fe.size = e.getSize();
                fe.compressedSize = e.getCompressedSize();
                fe.method = e.getMethod() == ZipEntry.STORED ? "STORED (不压缩)" : "DEFLATED";
                long crc = e.getCrc();
                fe.crc = crc < 0 ? "" : String.format("%08x", crc);
                fe.directory = e.isDirectory();
                info.entries.add(fe);
            }
        }
        info.file.put("ZIP 条目数", String.valueOf(count)
                + (count > MAX_ENTRY_ROWS ? "（清单仅展示前 " + MAX_ENTRY_ROWS + " 条）" : ""));
        info.file.put("未压缩总大小", Digests.humanSize(uncompressed));
        info.file.put("压缩后总大小", Digests.humanSize(compressed));
        if (uncompressed > 0) {
            double ratio = 100.0 * (1.0 - (double) compressed / (double) uncompressed);
            info.file.put("整体压缩率", String.format(Locale.ROOT, "%.1f%%", Math.max(0, ratio)));
        }
    }

    private static Map<String, Object> readPlist(ZipFile zip, String path) {
        byte[] data = readEntry(zip, path, MAX_PLIST_BYTES);
        return data == null ? null : Plist.asDict(Plist.parse(data));
    }

    private static void fillAppInfo(IpaInfo info, Map<String, Object> pl) {
        String bundleId = Plist.str(pl, "CFBundleIdentifier");
        info.bundleId = bundleId;
        String display = firstNonEmpty(Plist.str(pl, "CFBundleDisplayName"),
                Plist.str(pl, "CFBundleName"), Plist.str(pl, "CFBundleExecutable"), bundleId);
        info.executable = Plist.str(pl, "CFBundleExecutable");

        info.app.put("Bundle ID", emptyDash(bundleId));
        info.app.put("应用名称", emptyDash(display));
        info.app.put("版本名", emptyDash(Plist.str(pl, "CFBundleShortVersionString")));
        info.app.put("构建号", emptyDash(Plist.str(pl, "CFBundleVersion")));
        info.app.put("可执行文件", emptyDash(info.executable));
        info.app.put("最低 iOS", emptyDash(Plist.str(pl, "MinimumOSVersion")));
        info.app.put("设备族", deviceFamilies(pl.get("UIDeviceFamily")));
        info.app.put("平台", joinList(pl.get("CFBundleSupportedPlatforms")));
        info.app.put("开发者区域", emptyDash(Plist.str(pl, "CFBundleDevelopmentRegion")));
        info.app.put("包类型", emptyDash(Plist.str(pl, "CFBundlePackageType")));
    }

    private static void fillBuildInfo(IpaInfo info, Map<String, Object> pl, ZipFile zip) {
        info.build.put("SDK", emptyDash(Plist.str(pl, "DTSDKName")));
        info.build.put("编译 Xcode", emptyDash(Plist.str(pl, "DTXcode")));
        info.build.put("Xcode 构建号", emptyDash(Plist.str(pl, "DTXcodeBuild")));
        info.build.put("平台名称", emptyDash(Plist.str(pl, "DTPlatformName")));
        info.build.put("最低 iOS", emptyDash(Plist.str(pl, "MinimumOSVersion")));
        info.build.put("设备要求", joinList(pl.get("UIRequiredDeviceCapabilities")));
        info.build.put("是否会话场景", pl.get("UIApplicationSceneManifest") != null ? "是" : "否");
        info.build.put("Swift 运行时", hasSwiftRuntime(zip, info.appDir) ? "内置 / 已包含" : "未发现");
        info.build.put("SC_Info 标记", hasEntryPrefix(zip, info.appDir + "SC_Info/")
                ? "有（App Store 下载包，通常已 FairPlay 加密）" : "无");
    }

    private static boolean hasEntryPrefix(ZipFile zip, String prefix) {
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            if (en.nextElement().getName().startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasSwiftRuntime(ZipFile zip, String appDir) {
        if (hasEntryPrefix(zip, "SwiftSupport/")) {
            return true;
        }
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            String n = en.nextElement().getName();
            if (n.startsWith(appDir) && n.contains("/Frameworks/libswift") && n.endsWith(".dylib")) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ icon
    private static void resolveIcon(ZipFile zip, IpaInfo info, Map<String, Object> pl) {
        String[] rootIcons = {"iTunesArtwork@3x", "iTunesArtwork@2x", "iTunesArtwork"};
        for (String name : rootIcons) {
            ZipEntry e = zip.getEntry(name);
            if (e != null && e.getSize() > 0) {
                byte[] data = readEntry(zip, name, 8 * 1024 * 1024);
                if (data != null && data.length > 0) {
                    info.icon = data;
                    info.iconPath = name;
                    return;
                }
            }
        }
        for (String base : iconNames(pl)) {
            String[] suffixes = {"@3x", "@2x", ""};
            for (String suffix : suffixes) {
                String path = info.appDir + base + suffix + ".png";
                ZipEntry e = zip.getEntry(path);
                if (e != null && e.getSize() > 0) {
                    byte[] data = readEntry(zip, path, 8 * 1024 * 1024);
                    if (data != null && data.length > 0) {
                        info.icon = data;
                        info.iconPath = path;
                        return;
                    }
                }
            }
        }
        // 兜底：扫描 app 根目录下体积最大的 AppIcon*.png
        ZipEntry best = null;
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            String n = e.getName();
            if (!n.startsWith(info.appDir) || e.isDirectory() || e.getSize() <= 0) {
                continue;
            }
            String rel = n.substring(info.appDir.length());
            if (rel.indexOf('/') >= 0) {
                continue;
            }
            String lower = rel.toLowerCase(Locale.ROOT);
            if (!lower.endsWith(".png") || lower.indexOf("appicon") < 0) {
                continue;
            }
            if (best == null || e.getSize() > best.getSize()) {
                best = e;
            }
        }
        if (best != null) {
            byte[] data = readEntry(zip, best.getName(), 8 * 1024 * 1024);
            if (data != null && data.length > 0) {
                info.icon = data;
                info.iconPath = best.getName();
            }
        }
    }

    private static List<String> iconNames(Map<String, Object> pl) {
        Set<String> out = new LinkedHashSet<String>();
        addStrings(out, pl.get("CFBundleIconFiles"));
        Map<String, Object> icons = Plist.asDict(pl.get("CFBundleIcons"));
        if (icons != null) {
            Map<String, Object> primary = Plist.asDict(icons.get("CFBundlePrimaryIcon"));
            if (primary != null) {
                addStrings(out, primary.get("CFBundleIconFiles"));
            }
        }
        return new ArrayList<String>(out);
    }

    private static void addStrings(Set<String> out, Object list) {
        List<Object> items = Plist.asList(list);
        if (items != null) {
            for (Object o : items) {
                if (o != null && String.valueOf(o).length() > 0) {
                    out.add(String.valueOf(o));
                }
            }
        }
    }

    // --------------------------------------------------------------- signing
    private static void parseSigning(ZipFile zip, IpaInfo info, Map<String, Object> plist) {
        boolean codeResources = zip.getEntry(info.appDir + "_CodeSignature/CodeResources") != null;
        byte[] profile = readEntry(zip, info.appDir + "embedded.mobileprovision", 4 * 1024 * 1024);
        info.signing.put("代码签名", codeResources ? "已签名（_CodeSignature/CodeResources）" : "未发现代码签名");
        info.signing.put("描述文件", profile == null ? "未内嵌" : "已内嵌 embedded.mobileprovision");

        if (profile == null) {
            info.signing.put("描述文件类型", "无（可能为 App Store 重打包或已脱壳包）");
            info.warnings.add("未找到 embedded.mobileprovision：无法校验企业/Ad Hoc/开发类型与过期时间；"
                    + "App Store 下载的包脱壳后通常会被移除。");
            if (!codeResources) {
                info.warnings.add("既没有代码签名也没有描述文件，无法直接安装到未越狱设备。");
            }
            return;
        }
        Map<String, Object> prof = Plist.asDict(Plist.parse(profile));
        if (prof == null) {
            info.signing.put("描述文件类型", "解析失败");
            info.notes.add("embedded.mobileprovision 解析失败（可能使用了非标准编码），仅能确认文件存在。");
            return;
        }

        String name = Plist.str(prof, "Name");
        String appIdName = Plist.str(prof, "AppIDName");
        String teamId = joinList(prof.get("TeamIdentifier"));
        String teamName = Plist.str(prof, "TeamName");
        Date created = asDate(prof.get("CreationDate"));
        Date expires = asDate(prof.get("ExpirationDate"));
        Map<String, Object> entitlements = Plist.asDict(prof.get("Entitlements"));
        boolean getTaskAllow = entitlements != null && Boolean.TRUE.equals(entitlements.get("get-task-allow"));
        List<Object> devices = Plist.asList(prof.get("ProvisionedDevices"));
        boolean allDevices = Boolean.TRUE.equals(prof.get("ProvisionsAllDevices"));

        String type;
        if (allDevices) {
            type = "企业分发 (Universal / In-House)";
        } else if (devices != null && !devices.isEmpty()) {
            type = getTaskAllow ? "开发 (Development)" : "Ad Hoc";
        } else {
            type = "App Store";
        }

        info.signing.put("描述文件名称", emptyDash(name));
        info.signing.put("描述文件类型", type);
        info.signing.put("App ID 名称", emptyDash(appIdName));
        info.signing.put("Team ID", emptyDash(teamId));
        info.signing.put("Team 名称", emptyDash(teamName));
        info.signing.put("创建时间", formatDate(created));
        info.signing.put("过期时间", formatDate(expires));
        info.signing.put("授权设备数", devices == null ? (allDevices ? "不限（企业）" : "不限（App Store）")
                : String.valueOf(devices.size()));
        info.signing.put("get-task-allow", getTaskAllow ? "true（可调试）" : "false");

        if (entitlements != null) {
            for (Map.Entry<String, Object> e : entitlements.entrySet()) {
                info.entitlement.put(e.getKey(), valueText(e.getValue()));
            }
        }

        List<Object> certs = Plist.asList(prof.get("DeveloperCertificates"));
        int n = 0;
        if (certs != null) {
            for (Object o : certs) {
                if (!(o instanceof byte[])) {
                    continue;
                }
                for (X509Certificate x : SignatureParser.certificates((byte[]) o)) {
                    info.certs.add(SignatureParser.toCert(x, "embedded.mobileprovision"));
                    n++;
                }
            }
        }
        info.signing.put("证书数量", String.valueOf(n));

        if (expires != null && expires.getTime() < System.currentTimeMillis()) {
            info.warnings.add("描述文件已于 " + formatDate(expires) + " 过期，签名失效。");
        }
        if (getTaskAllow) {
            info.notes.add("描述文件包含 get-task-allow=true，属于可调试的构建（非纯发布包）。");
        }
        if (allDevices) {
            info.notes.add("企业（In-House）分发描述文件，任何设备都可在信任证书后安装，常被用于第三方渠道分发，请核对来源。");
        }
        if ("App Store".equals(type)) {
            info.notes.add("App Store 描述文件不包含设备列表，包体通常带有 SC_Info 加密，静态反编译前需要先脱壳。");
        }
    }

    // -------------------------------------------------------------- binaries
    private static void parseBinaries(ZipFile zip, IpaInfo info, Map<String, Object> plist) {
        String exe = info.executable;
        if (exe == null || exe.length() == 0) {
            exe = plist == null ? "" : Plist.str(plist, "CFBundleExecutable");
        }
        List<String[]> bins = new ArrayList<String[]>();
        if (exe.length() > 0) {
            bins.add(new String[]{info.appDir + exe, "主程序"});
        }
        Set<String> frameworks = new LinkedHashSet<String>();
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            String name = e.getName();
            if (!name.startsWith(info.appDir) || e.isDirectory()) {
                continue;
            }
            String rel = name.substring(info.appDir.length());
            String[] parts = rel.split("/");
            if (parts.length == 2 && "Frameworks".equals(parts[0]) && parts[1].endsWith(".dylib")) {
                bins.add(new String[]{name, "动态库"});
                frameworks.add(parts[1]);
                continue;
            }
            if (parts.length != 3) {
                continue;
            }
            if ("Frameworks".equals(parts[0]) && parts[1].endsWith(".framework")) {
                String base = parts[1].substring(0, parts[1].length() - ".framework".length());
                if (base.equals(parts[2])) {
                    bins.add(new String[]{name, "内嵌框架"});
                    frameworks.add(base);
                }
            } else if ("PlugIns".equals(parts[0]) && parts[1].endsWith(".appex")
                    && parts[2].equals(parts[1].substring(0, parts[1].length() - ".appex".length()))) {
                bins.add(new String[]{name, "扩展"});
            }
        }
        for (String fw : frameworks) {
            String path = (fw.endsWith(".dylib") ? info.appDir + "Frameworks/" + fw : info.appDir + "Frameworks/" + fw + ".framework");
            info.bundles.add(new String[]{fw, fw.endsWith(".dylib") ? "动态库" : "框架", path});
        }

        int limit = Math.min(bins.size(), MAX_MACHO_ROWS);
        for (int i = 0; i < limit; i++) {
            String path = bins.get(i)[0];
            String kind = bins.get(i)[1];
            ZipEntry entry = zip.getEntry(path);
            if (entry == null || entry.getSize() <= 0) {
                continue;
            }
            byte[] head = readEntry(zip, entry, MACHO_HEAD_BYTES);
            MachO.Info mo = MachO.parse(head);
            String arch = mo.archText();
            info.macho.add(new String[]{
                    path.substring(info.appDir.length()),
                    kind,
                    arch.length() == 0 ? "非 Mach-O / 未知" : arch,
                    mo.minOs.length() == 0 ? "—" : mo.minOs,
                    mo.encrypted.length() == 0 ? "否" : mo.encrypted,
                    Digests.humanSize(entry.getSize())
            });
            if ("是".equals(mo.encrypted)) {
                info.warnings.add(kind + " " + path.substring(info.appDir.length())
                        + " 已 FairPlay 加密（cryptid=1），需脱壳后才能查看代码。");
            }
        }
        if (bins.size() > limit) {
            info.notes.add("共发现 " + bins.size() + " 个 Mach-O 文件，表格仅展示前 " + limit + " 个。");
        }
        if (bins.isEmpty()) {
            info.warnings.add("未找到主可执行文件（CFBundleExecutable 为空或文件缺失），包结构可能不完整。");
        }
    }

    private static void parseExtensions(ZipFile zip, IpaInfo info) {
        Map<String, String[]> found = new LinkedHashMap<String, String[]>();
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            String name = en.nextElement().getName();
            if (!name.startsWith(info.appDir) || !name.endsWith(".appex/Info.plist")) {
                continue;
            }
            String rel = name.substring(info.appDir.length());
            String[] parts = rel.split("/");
            if (parts.length != 3 || !"PlugIns".equals(parts[0])) {
                continue;
            }
            Map<String, Object> pl = readPlist(zip, name);
            String label = parts[1];
            String bundleId = pl == null ? "" : Plist.str(pl, "CFBundleIdentifier");
            String kind = "App 扩展";
            if (bundleId.contains(".widget")) {
                kind = "小组件";
            } else if (bundleId.contains(".share")) {
                kind = "分享扩展";
            } else if (bundleId.contains(".notification")) {
                kind = "通知扩展";
            } else if (bundleId.contains(".keyboard")) {
                kind = "键盘扩展";
            } else if (bundleId.contains(".watchkit")) {
                kind = "Watch 扩展";
            }
            found.put(rel, new String[]{label, kind, emptyDash(bundleId), rel});
        }
        info.extensions.addAll(found.values());
    }

    // ------------------------------------------------------- privacy/config
    private static void parsePrivacy(IpaInfo info, Map<String, Object> plist) {
        Map<String, String> known = new LinkedHashMap<String, String>();
        Map<String, String> risk = new LinkedHashMap<String, String>();
        for (int i = 0; i < PRIVACY_KEYS.length; i++) {
            known.put(PRIVACY_KEYS[i], PRIVACY_NAMES[i]);
            risk.put(PRIVACY_KEYS[i], PRIVACY_RISK[i]);
        }
        for (Map.Entry<String, Object> e : plist.entrySet()) {
            String key = e.getKey();
            if (!key.endsWith("UsageDescription")) {
                continue;
            }
            String name = known.get(key);
            if (name == null) {
                name = key.replace("NS", "").replace("UsageDescription", "");
            }
            String level = risk.get(key);
            if (level == null) {
                level = key.contains("Location") || key.contains("Tracking") ? "高" : "低";
            }
            info.privacy.add(new String[]{name, key, level, valueText(e.getValue())});
        }
        info.privacy.sort(new java.util.Comparator<String[]>() {
            public int compare(String[] a2, String[] b2) {
                int ra = "高".equals(a2[2]) ? 0 : ("中".equals(a2[2]) ? 1 : 2);
                int rb = "高".equals(b2[2]) ? 0 : ("中".equals(b2[2]) ? 1 : 2);
                return ra != rb ? ra - rb : a2[0].compareTo(b2[0]);
            }
        });
        if (info.privacy.isEmpty()) {
            info.notes.add("Info.plist 中没有声明任何 NS*UsageDescription（可能是不访问隐私数据的应用）。");
        }
    }

    private static void parseConfig(IpaInfo info, Map<String, Object> plist, ZipFile zip) {
        StringBuilder schemes = new StringBuilder();
        List<Object> urlTypes = Plist.asList(plist.get("CFBundleURLTypes"));
        if (urlTypes != null) {
            for (Object o : urlTypes) {
                Map<String, Object> d = Plist.asDict(o);
                if (d == null) {
                    continue;
                }
                List<Object> list = Plist.asList(d.get("CFBundleURLSchemes"));
                if (list == null) {
                    continue;
                }
                for (Object s : list) {
                    if (schemes.length() > 0) {
                        schemes.append(", ");
                    }
                    schemes.append(s);
                }
            }
        }
        info.config.put("URL Scheme", schemes.length() == 0 ? "无" : schemes.toString());
        info.config.put("查询白名单", joinList(plist.get("LSApplicationQueriesSchemes")));
        info.config.put("后台模式", joinList(plist.get("UIBackgroundModes")));

        Map<String, Object> ats = Plist.asDict(plist.get("NSAppTransportSecurity"));
        if (ats == null) {
            info.config.put("App Transport Security", "未声明（使用默认：仅 HTTPS）");
        } else {
            boolean arbitrary = Boolean.TRUE.equals(ats.get("NSAllowsArbitraryLoads"));
            boolean webContent = Boolean.TRUE.equals(ats.get("NSAllowsArbitraryLoadsInWebContent"));
            boolean localNetwork = Boolean.TRUE.equals(ats.get("NSAllowsLocalNetworking"));
            StringBuilder sb = new StringBuilder();
            sb.append(arbitrary ? "允许任意 HTTP 明文" : "默认 HTTPS");
            if (webContent) {
                sb.append("；WebView 允许明文");
            }
            if (localNetwork) {
                sb.append("；允许本地网络");
            }
            info.config.put("App Transport Security", sb.toString());
            if (arbitrary) {
                info.warnings.add("App Transport Security 允许任意明文 HTTP（NSAllowsArbitraryLoads=true）。");
            }
        }

        List<Object> docs = Plist.asList(plist.get("CFBundleDocumentTypes"));
        if (docs != null && !docs.isEmpty()) {
            StringBuilder types = new StringBuilder();
            for (Object o : docs) {
                Map<String, Object> d = Plist.asDict(o);
                if (d == null) {
                    continue;
                }
                String n = Plist.str(d, "CFBundleTypeName");
                if (n.length() > 0) {
                    if (types.length() > 0) {
                        types.append(", ");
                    }
                    types.append(n);
                }
            }
            info.config.put("支持打开的文档类型", types.length() == 0 ? "已声明" : types.toString());
        }
        info.config.put("出口合规加密", plist.get("ITSAppUsesNonExemptEncryption") == null ? "未声明"
                : String.valueOf(plist.get("ITSAppUsesNonExemptEncryption")));
        info.config.put("主界面故事板", emptyDash(Plist.str(plist, "UILaunchStoryboardName")));
        if (zip.getEntry(info.appDir + "Assets.car") != null) {
            info.config.put("资源目录", "Assets.car（图标多为编译后的资源包）");
        }
    }

    // ------------------------------------------------------------------- end
    private static void finish(File input, IpaInfo info) throws IOException {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        info.file.put("文件名", input.getName());
        info.file.put("完整路径", input.getAbsolutePath());
        info.file.put("文件大小", Digests.humanSize(input.length()) + " (" + input.length() + " 字节)");
        info.file.put("修改时间", fmt.format(new Date(input.lastModified())));
        info.fileMd5 = Digests.md5(input);
        info.file.put("文件 MD5", info.fileMd5);
        info.file.put("类型", "iOS 应用包 (.ipa)");
        info.file.put("主 App 目录", info.appDir);
        info.file.put("签名状态", info.signing.containsKey("代码签名") ? info.signing.get("代码签名") : "未知");
        info.file.put("描述文件", info.signing.containsKey("描述文件") ? info.signing.get("描述文件") : "未知");

        if (info.certSummary() != null && !"无".equals(info.certSummary())) {
            info.file.put("证书 SHA-1", info.certSummary());
        }
        info.notes.add("IPA 是 ZIP 结构：Payload/<App>.app 内含 Info.plist、主可执行文件与内嵌框架；"
                + "embedded.mobileprovision 决定安装类型（开发 / Ad Hoc / 企业 / App Store）。");
        if (info.iconPath == null && info.entries.size() > 0) {
            info.notes.add("未找到可用的 PNG 图标（新版应用常只保留 Assets.car），因此概览使用占位图标。");
        }
    }

    // ---------------------------------------------------------------- helpers
    static byte[] readEntry(ZipFile zip, String name, int maxBytes) {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null || entry.isDirectory()) {
            return null;
        }
        return readEntry(zip, entry, maxBytes);
    }

    static byte[] readEntry(ZipFile zip, ZipEntry entry, int maxBytes) {
        InputStream in = null;
        try {
            in = zip.getInputStream(entry);
            long size = entry.getSize();
            int want = (int) Math.min(size > 0 ? size : maxBytes, maxBytes);
            byte[] buf = new byte[want];
            int off = 0;
            while (off < want) {
                int n = in.read(buf, off, want - off);
                if (n < 0) {
                    break;
                }
                off += n;
            }
            if (off == want) {
                return buf;
            }
            byte[] out = new byte[off];
            System.arraycopy(buf, 0, out, 0, off);
            return out;
        } catch (IOException e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                    // 忽略
                }
            }
        }
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && v.trim().length() > 0) {
                return v;
            }
        }
        return "";
    }

    private static String emptyDash(String s) {
        return s == null || s.trim().length() == 0 ? "—" : s;
    }

    private static String joinList(Object list) {
        List<Object> items = Plist.asList(list);
        if (items == null) {
            return "—";
        }
        StringBuilder sb = new StringBuilder();
        for (Object o : items) {
            String s = valueText(o);
            if (s.length() == 0) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(s);
        }
        return sb.length() == 0 ? "—" : sb.toString();
    }

    private static String deviceFamilies(Object list) {
        List<Object> items = Plist.asList(list);
        if (items == null) {
            return "—";
        }
        StringBuilder sb = new StringBuilder();
        for (Object o : items) {
            int v = -1;
            try {
                v = Integer.parseInt(String.valueOf(o));
            } catch (Exception ignored) {
                // 忽略
            }
            String name;
            switch (v) {
                case 1:
                    name = "iPhone / iPod touch";
                    break;
                case 2:
                    name = "iPad";
                    break;
                case 3:
                    name = "Apple TV";
                    break;
                case 4:
                    name = "Apple Watch";
                    break;
                case 6:
                    name = "Apple Vision";
                    break;
                default:
                    name = String.valueOf(o);
            }
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(name);
        }
        return sb.length() == 0 ? "—" : sb.toString();
    }

    private static String valueText(Object o) {
        if (o == null) {
            return "";
        }
        if (o instanceof Boolean) {
            return String.valueOf(o);
        }
        if (o instanceof List) {
            List<Object> l = Plist.asList(o);
            StringBuilder sb = new StringBuilder();
            if (l != null) {
                for (Object i : l) {
                    if (sb.length() > 0) {
                        sb.append(", ");
                    }
                    sb.append(valueText(i));
                }
            }
            return sb.toString();
        }
        if (o instanceof Map) {
            return String.valueOf(o);
        }
        if (o instanceof byte[]) {
            return "(" + ((byte[]) o).length + " 字节)";
        }
        if (o instanceof Date) {
            return formatDate((Date) o);
        }
        return String.valueOf(o);
    }

    private static Date asDate(Object o) {
        return o instanceof Date ? (Date) o : null;
    }

    private static String formatDate(Date d) {
        if (d == null) {
            return "—";
        }
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(d) + " UTC";
    }
}
