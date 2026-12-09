package com.macapkinfo.parse;

import com.macapkinfo.model.ApkInfo;
import com.macapkinfo.util.Digests;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 静态提取"安装来源 / 渠道 / 归因与追踪 / 加固壳"线索。 */
public final class SourceTracker {

    private static final Pattern CHANNEL_KEY = Pattern.compile(
            "(?i).*(channel|chan_|market|source|origin|referrer|attribution|install|store|"
                    + "umeng|jpush|getui|bugly|talkingdata|sensorsdata|appsflyer|adjust|oaid|"
                    + "vendor|渠道|来源|打包|分发).*");
    private static final Pattern CHANNEL_FILE = Pattern.compile(
            "(?i).*(channel|chan_|market|_source|installsrc|origin|apkhelper|umeng|mtj|"
                    + "wandoujia|yingyongbao|xiaomi|huawei|oppo|vivo|store|渠道|manifest\\.json).*");

    private static final String[][] SDK_SIGNATURES = {
            {"com/umeng/analytics", "友盟统计 Umeng"},
            {"com/umeng/commonsdk", "友盟 SDK"},
            {"cn/jpush", "极光推送 JPush"},
            {"com/igexin", "个推 Getui"},
            {"com/tencent/bugly", "腾讯 Bugly"},
            {"com/tencent/stat", "腾讯移动分析 MTA"},
            {"com/xiaomi/mipush", "小米推送"},
            {"com/huawei/hms/push", "华为推送 HMS"},
            {"com/heytap/msp", "OPPO 推送"},
            {"com/vivo/push", "vivo 推送"},
            {"com/meizu/cloud/push", "魅族推送"},
            {"com/baidu/mobstat", "百度移动统计"},
            {"com/talkingdata", "TalkingData"},
            {"com/sensorsdata", "神策数据 SensorsData"},
            {"com/appsflyer", "AppsFlyer 归因"},
            {"com/adjust/sdk", "Adjust 归因"},
            {"io/branch", "Branch 归因"},
            {"com/kochava", "Kochava 归因"},
            {"com/mixpanel", "Mixpanel 分析"},
            {"com/amplitude", "Amplitude 分析"},
            {"com/google/firebase/analytics", "Firebase Analytics"},
            {"com/google/android/gms/analytics", "Google Analytics"},
            {"com/facebook/appevents", "Facebook App Events"},
            {"com/google/android/gms/ads/identifier", "Google Advertising ID"},
            {"com/android/installreferrer", "Play Install Referrer"},
            {"com/google/android/finsky", "Google Play 服务引用"},
            {"com/bun/miitmdid", "移动智能终端补充设备标识 (OAID/MSA)"},
            {"com/bun/lib", "OAID SDK"},
            {"com/huawei/hms/ads/identifier", "华为 OAID / 广告标识"},
            {"com/zui/opendeviceidlibrary", "联想设备标识 SDK"},
            {"com/google/ads", "Google 广告 SDK"},
            {"com/applovin", "AppLovin 广告"},
            {"com/ironsource", "ironSource 广告"},
            {"com/bytedance", "字节跳动 / 穿山甲 SDK"},
            {"com/qq/e", "腾讯广点通"},
            {"com/ss/android", "字节跳动 SDK"},
            {"com/alibaba/analytics", "阿里云移动分析"},
            {"com/mob", "MobTech / ShareSDK"},
            {"com/ironsource/sdk", "ironSource SDK"}
    };

    private static final String[][] REFERRERS = {
            {"com.android.vending.INSTALL_REFERRER", "Google Play 安装引荐广播"},
            {"INSTALL_REFERRER", "安装引荐广播 (INSTALL_REFERRER)"},
            {"install_referrer", "安装引荐参数"},
            {"utm_source", "广告归因参数 utm_source"},
            {"referrer", "通用引荐参数"}
    };

    /** 特征串 / 加固厂商或标识 / 加固方式。 */
    private static final String[][] PACKERS = {
            {"libjiagu", "360 加固保", "DEX 加壳 / Native 壳"},
            {"libjiagu_a64", "360 加固保 (64位)", "DEX 加壳 / Native 壳"},
            {"libshell", "腾讯乐固 / 腾讯云加固", "DEX 加壳 / 动态加载"},
            {"libshella", "腾讯乐固 / 腾讯云加固", "DEX 加壳 / 动态加载"},
            {"libSecShell", "腾讯乐固 / 腾讯云加固", "DEX 加壳 / Native 壳"},
            {"libDexHelper", "梆梆安全加固", "DEX 加壳 / 动态加载"},
            {"libsecexe", "梆梆安全加固", "DEX 加壳 / Native 壳"},
            {"libsecmain", "爱加密 / 梆梆加固", "DEX 加壳 / Native 壳"},
            {"libprotectClass", "360 加固", "DEX 加壳"},
            {"libtup", "腾讯御安全 / 加固", "DEX 加壳 / Native 壳"},
            {"libexec", "通用加固壳", "Native 壳 / 动态加载"},
            {"libmobisec", "阿里聚安全加固", "DEX 加壳 / Native 壳"},
            {"libbangcle", "梆梆加固", "DEX 加壳 / Native 壳"},
            {"libchaosvmp", "ChaosVM", "虚拟化保护 (VMP)"},
            {"libnmmp", "网易易盾加固", "DEX 加壳 / Native 壳"},
            {"libnesec", "网易易盾加固", "DEX 加壳 / Native 壳"},
            {"libddog", "数盟加固", "DEX 加壳 / Native 壳"},
            {"libkdpdata", "顶象加固", "DEX 加壳 / 数据保护"},
            {"libapkprotect", "通用加固壳", "DEX 加壳"},
            {"libbaiduprotect", "百度加固", "DEX 加壳 / Native 壳"},
            {"libtobEmbedEncrypt", "嵌入式加密壳", "SO 加密 / 嵌入保护"},
            {"com/qihoo/util", "360 加固保", "DEX 壳特征"},
            {"com/tencent/StubShell", "腾讯乐固 / 腾讯云加固", "DEX 加壳 / 动态加载"},
            {"com/stub/StubApp", "加固壳 StubApp", "DEX 加壳 / Stub 入口"},
            {"com/ijiami", "爱加密", "DEX 加壳"},
            {"com/bangcle", "梆梆加固", "DEX 加壳"},
            {"com/secneo", "SecNeo 加固", "DEX 加壳 / Native 壳"},
            {"com/netease/nis", "网易易盾加固", "DEX 加壳 / 动态加载"}
    };

    private SourceTracker() {
    }

    public static void scan(ApkInfo info, File apk, ZipFile zip, SigningBlock.Result block) {
        scanSigningBlock(info, block);
        scanMetaData(info);
        scanMetaInf(info, zip);
        scanAssets(info, zip);
        scanCode(info, zip);
        scanV4(info);

        info.findings.add(0, new ApkInfo.Finding("说明", "安装器包名 (installer package)",
                "APK 静态文件不包含", "设备安装时由系统记录",
                "installerPackageName / 安装来源属于设备侧状态；此处只列出 APK 自身写入的渠道、来源印章与归因信息。"));
        info.build.put("来源/追踪线索", info.findings.size() + " 条");
    }

    // --------------------------------------------------------- signing block
    private static void scanSigningBlock(ApkInfo info, SigningBlock.Result block) {
        if (block == null || !block.present) {
            return;
        }
        for (Long l : block.ids()) {
            long id = l.longValue();
            if (SigningBlock.isStamp(id)) {
                info.findings.add(new ApkInfo.Finding("来源印章", SigningBlock.nameOf(id),
                        "块大小 " + Digests.humanSize(guessSize(block, id)) + ", ID 0x" + Long.toHexString(id),
                        "APK Signing Block",
                        "Source Stamp 是应用商店（通常为 Google Play）对分发来源的额外签名证明，可用于判断是否为商店原版包。"));
            } else if (id == SigningBlock.DEPENDENCY_INFO) {
                info.findings.add(new ApkInfo.Finding("分发元数据", "SDK 依赖信息块",
                        "0x504b4453", "APK Signing Block",
                        "Google Play 写入的 SDK 依赖元数据，通常表明该包经过 Play 分发/上传流程。"));
            } else if (id == SigningBlock.V2 || id == SigningBlock.V3 || id == SigningBlock.V31) {
                // 已在签名页展示
            } else if (id == SigningBlock.VERITY_PADDING) {
                // 对齐填充，不作为来源信息
            } else {
                info.findings.add(new ApkInfo.Finding("签名块扩展", "0x" + Long.toHexString(id),
                        SigningBlock.nameOf(id), "APK Signing Block", "非标准或第三方写入的扩展块"));
            }
        }
    }

    private static long guessSize(SigningBlock.Result block, long id) {
        for (SigningBlock.Pair p : block.pairs) {
            if (p.id == id) {
                return p.value.length;
            }
        }
        return 0;
    }

    private static void scanV4(ApkInfo info) {
        if (info.signing.v4) {
            info.findings.add(new ApkInfo.Finding("分发来源", "v4 外部签名 (.idsig)",
                    info.signing.v4Evidence, "APK 同级目录",
                    "v4 基于 fs-verity，签名数据存放在 APK 外部的 .idsig 文件中，常用于增量/流式安装。"));
        }
    }

    // ------------------------------------------------------------- meta-data
    private static void scanMetaData(ApkInfo info) {
        for (Map.Entry<String, String> e : info.metaData.entrySet()) {
            if (CHANNEL_KEY.matcher(e.getKey()).matches()) {
                info.findings.add(new ApkInfo.Finding("清单渠道/追踪键", e.getKey(),
                        trim(e.getValue(), 240), "AndroidManifest.xml <meta-data>",
                        "开发者或渠道打包工具在清单中写入的渠道号/追踪配置。"));
            }
        }
        if (info.metaData.containsKey("com.google.android.gms.ads.APPLICATION_ID")) {
            info.findings.add(new ApkInfo.Finding("广告/归因标识", "AdMob APPLICATION_ID",
                    info.metaData.get("com.google.android.gms.ads.APPLICATION_ID"),
                    "AndroidManifest.xml <meta-data>", "Google 广告 SDK 应用标识"));
        }
    }

    // --------------------------------------------------------------- META-INF
    private static void scanMetaInf(ApkInfo info, ZipFile zip) {
        for (String name : info.signing.metaInf) {
            String lower = name.toLowerCase(Locale.ROOT);
            ZipEntry e = zip.getEntry(name);
            if (e == null || lower.endsWith(".rsa") || lower.endsWith(".dsa") || lower.endsWith(".ec")) {
                continue;
            }
            boolean channel = CHANNEL_FILE.matcher(name.substring(name.indexOf('/') + 1)).matches()
                    && !lower.endsWith(".sf") && !lower.endsWith("manifest.mf");
            if (channel) {
                String preview = "";
                if (e.getSize() > 0 && e.getSize() < 64 * 1024) {
                    preview = printable(readSmall(zip, e, 64 * 1024), 200);
                }
                info.findings.add(new ApkInfo.Finding("渠道标记文件", name,
                        preview.length() > 0 ? preview : "(空文件，文件名即渠道号)",
                        "META-INF/", "常见的多渠道打包方式：新增空文件或写入渠道号，不破坏 v1 签名。"));
            }
            if (lower.endsWith("manifest.mf") || lower.endsWith(".sf")) {
                byte[] data = readSmall(zip, e, 256 * 1024);
                String text = new String(data, java.nio.charset.Charset.forName("UTF-8"));
                String[] lines = text.split("\\r?\\n");
                for (String line : lines) {
                    if (line.regionMatches(true, 0, "Created-By:", 0, 11)
                            || line.regionMatches(true, 0, "Build-Jdk:", 0, 10)
                            || line.regionMatches(true, 0, "Built-By:", 0, 9)
                            || line.regionMatches(true, 0, "Implementation-Vendor:", 0, 22)
                            || line.regionMatches(true, 0, "Signature-Version:", 0, 18)) {
                        int idx = line.indexOf(':');
                        String key = idx > 0 ? line.substring(0, idx).trim() : "Manifest";
                        String value = idx > 0 ? line.substring(idx + 1).trim() : line;
                        info.findings.add(new ApkInfo.Finding("构建/签名环境", key, trim(value, 200), name,
                                "JAR 清单头，常可看出构建工具与签名工具版本。"));
                    }
                }
            }
        }
    }

    // ----------------------------------------------------------------- assets
    private static void scanAssets(ApkInfo info, ZipFile zip) {
        int count = 0;
        java.util.Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements() && count < 40) {
            ZipEntry e = en.nextElement();
            String n = e.getName();
            if (e.isDirectory() || !n.toLowerCase(Locale.ROOT).startsWith("assets/")) {
                continue;
            }
            String base = n.substring(n.lastIndexOf('/') + 1);
            if (!CHANNEL_FILE.matcher(base).matches() && !base.toLowerCase(Locale.ROOT).endsWith("channel.ini")
                    && !base.toLowerCase(Locale.ROOT).endsWith("channel.json")
                    && !base.toLowerCase(Locale.ROOT).endsWith("channel.properties")) {
                continue;
            }
            if (e.getSize() > 256 * 1024) {
                continue;
            }
            count++;
            info.findings.add(new ApkInfo.Finding("assets 渠道/配置", n,
                    printable(readSmall(zip, e, 256 * 1024), 220), "assets/",
                    "应用内置的渠道或分发配置文件。"));
        }
    }

    // ------------------------------------------------------------- DEX / SDK
    private static List<byte[]> collectBlobs(ZipFile zip) {
        List<byte[]> blobs = new ArrayList<byte[]>();
        long total = 0;
        int dexCount = 0;
        java.util.Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            String n = e.getName();
            String lower = n.toLowerCase(Locale.ROOT);
            if (e.isDirectory()) {
                continue;
            }
            boolean dex = lower.matches("classes[0-9]*\\.dex") && dexCount < 4;
            boolean manifest = n.equals("AndroidManifest.xml");
            boolean arsc = n.equals("resources.arsc");
            boolean assetText = lower.startsWith("assets/") && e.getSize() < 256 * 1024
                    && (lower.endsWith(".json") || lower.endsWith(".xml") || lower.endsWith(".properties")
                    || lower.endsWith(".ini") || lower.endsWith(".txt") || lower.endsWith(".cfg"));
            if (!(dex || manifest || arsc || assetText)) {
                continue;
            }
            int max = dex ? 24 * 1024 * 1024 : (arsc ? 16 * 1024 * 1024 : 4 * 1024 * 1024);
            if (e.getSize() > max || total + Math.min(e.getSize(), max) > 64L * 1024 * 1024) {
                continue;
            }
            byte[] data = readSmall(zip, e, max);
            if (data.length == 0) {
                continue;
            }
            blobs.add(data);
            total += data.length;
            if (dex) {
                dexCount++;
            }
        }
        return blobs;
    }

    /** 单遍扫描 DEX / 资源 / assets 字节流，同时匹配 SDK、加固壳与归因关键字。 */
    private static void scanCode(ApkInfo info, ZipFile zip) {
        PatternSet set = new PatternSet();
        int sdkStart = set.size();
        for (String[] sig : SDK_SIGNATURES) {
            set.add(sig[0]);
            set.add(sig[0].replace('/', '.'));
        }
        int packerStart = set.size();
        for (String[] p : PACKERS) {
            set.add(p[0]);
        }
        int referrerStart = set.size();
        for (String[] r : REFERRERS) {
            set.add(r[0]);
        }
        for (byte[] blob : collectBlobs(zip)) {
            set.scan(blob);
        }

        for (int i = 0; i < SDK_SIGNATURES.length; i++) {
            int base = sdkStart + i * 2;
            if (set.hit(base) || set.hit(base + 1)) {
                info.findings.add(new ApkInfo.Finding("第三方统计/归因/推送 SDK", SDK_SIGNATURES[i][1],
                        SDK_SIGNATURES[i][0], "classes*.dex / 资源 / assets",
                        "疑似集成痕迹（静态字符串匹配，可能来自未使用的代码）"));
            }
        }

        LinkedHashMap<String, String[]> packerFound = new LinkedHashMap<String, String[]>();
        boolean hasDex = false;
        boolean aab = false;
        java.util.Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            String n = e.getName();
            String lower = n.toLowerCase(Locale.ROOT);
            if (e.isDirectory()) {
                continue;
            }
            if (lower.matches("classes[0-9]*\\.dex")) {
                hasDex = true;
            }
            if (n.equals("BundleConfig.pb") || lower.equals("bundleconfig.pb")
                    || lower.startsWith("base/manifest/")) {
                aab = true;
            }
            for (String[] p : PACKERS) {
                if (lower.contains(p[0].toLowerCase(Locale.ROOT))) {
                    putPacker(packerFound, p[1], p[2], "高", "ZIP 条目 " + n,
                            n.startsWith("lib/") ? "lib/" : "ZIP 条目");
                }
            }
        }
        for (int i = 0; i < PACKERS.length; i++) {
            if (set.hit(packerStart + i)) {
                putPacker(packerFound, PACKERS[i][1], PACKERS[i][2], "中",
                        "字符串 " + PACKERS[i][0], "classes*.dex / 资源 / assets");
            }
        }
        if (!hasDex && !aab) {
            putPacker(packerFound, "未识别（结构性疑似）", "DEX 缺失 / 动态加载", "低",
                    "未发现 classes*.dex，代码可能位于加密资源中由壳动态加载", "ZIP 条目");
        }

        boolean highConfidence = false;
        for (String[] r : packerFound.values()) {
            info.packing.add(r[0], r[1], r[2], r[3], r[4]);
            info.findings.add(new ApkInfo.Finding("加固 / 壳特征", r[0] + " · " + r[1],
                    r[3] + " [" + r[2] + "置信度]", r[4],
                    "加固壳会替换原始 DEX，可能隐藏真实代码与安装来源信息。"));
            if ("高".equals(r[2]) || "中".equals(r[2])) {
                highConfidence = true;
            }
        }
        info.packing.finish(highConfidence);
        info.build.put("加固检测", info.packing.summary);
        if (info.packing.detected) {
            info.notes.add("加固检测: " + info.packing.summary
                    + "，静态分析结果可能不包含原始 DEX 中的类与字符串");
        }

        for (int i = 0; i < REFERRERS.length; i++) {
            if (set.hit(referrerStart + i)) {
                info.findings.add(new ApkInfo.Finding("安装引荐 / 归因参数", REFERRERS[i][1], REFERRERS[i][0],
                        "classes*.dex / AndroidManifest.xml", "用于追踪用户从哪个广告/商店点击进入安装。"));
            }
        }
    }

    private static void putPacker(Map<String, String[]> found, String vendor, String way,
                                  String confidence, String evidence, String location) {
        String key = vendor + "|" + way;
        String[] old = found.get(key);
        if (old == null) {
            found.put(key, new String[]{vendor, way, confidence, evidence, location});
            return;
        }
        int oldRank = confidenceRank(old[2]);
        int newRank = confidenceRank(confidence);
        if (newRank > oldRank) {
            found.put(key, new String[]{vendor, way, confidence, evidence, location});
        } else if (newRank == oldRank && !old[3].contains(evidence)) {
            old[3] = old[3] + "; " + evidence;
        }
    }

    private static int confidenceRank(String confidence) {
        if ("高".equals(confidence)) {
            return 4;
        }
        if ("中".equals(confidence)) {
            return 3;
        }
        if ("低".equals(confidence)) {
            return 2;
        }
        return 1;
    }

    /**
     * 多模式字节匹配器：按前两个字节分桶，扫描一遍数据即可找出全部关键字。
     * 相比把几十 MB 的 DEX 拼成一个大字符串再逐条 contains，速度提升非常明显。
     */
    private static final class PatternSet {
        private final List<String> needles = new ArrayList<String>();
        private final List<Pat> patterns = new ArrayList<Pat>();
        @SuppressWarnings("unchecked")
        private final List<Pat>[] buckets = new List[65536];
        private boolean[] hit = new boolean[0];
        private boolean prepared;

        int size() {
            return needles.size();
        }

        void add(String text) {
            String lower = text.toLowerCase(Locale.ROOT);
            if (lower.length() < 2) {
                return;
            }
            byte[] bytes = lower.getBytes(java.nio.charset.Charset.forName("ISO-8859-1"));
            patterns.add(new Pat(bytes, patterns.size()));
            needles.add(lower);
        }

        boolean hit(int index) {
            return index >= 0 && index < hit.length && hit[index];
        }

        private void prepare() {
            if (prepared) {
                return;
            }
            prepared = true;
            hit = new boolean[patterns.size()];
            for (Pat p : patterns) {
                int key = ((p.bytes[0] & 0xFF) << 8) | (p.bytes[1] & 0xFF);
                List<Pat> list = buckets[key];
                if (list == null) {
                    list = new ArrayList<Pat>(2);
                    buckets[key] = list;
                }
                list.add(p);
            }
        }

        void scan(byte[] data) {
            prepare();
            int n = data.length;
            for (int i = 0; i + 1 < n; i++) {
                int key = (lower(data[i]) << 8) | lower(data[i + 1]);
                List<Pat> list = buckets[key];
                if (list == null) {
                    continue;
                }
                for (int k = 0; k < list.size(); k++) {
                    Pat p = list.get(k);
                    if (hit[p.index]) {
                        continue;
                    }
                    byte[] pat = p.bytes;
                    if (i + pat.length > n) {
                        continue;
                    }
                    int j = 2;
                    while (j < pat.length && lower(data[i + j]) == pat[j]) {
                        j++;
                    }
                    if (j == pat.length) {
                        hit[p.index] = true;
                    }
                }
            }
        }

        private static int lower(byte b) {
            int v = b & 0xFF;
            return v >= 'A' && v <= 'Z' ? v + 32 : v;
        }
    }

    private static final class Pat {
        final byte[] bytes;
        final int index;

        Pat(byte[] bytes, int index) {
            this.bytes = bytes;
            this.index = index;
        }
    }

    // ----------------------------------------------------------------- utils
    static byte[] readSmall(ZipFile zip, ZipEntry e, int max) {
        InputStream in = null;
        try {
            in = zip.getInputStream(e);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            int written = 0;
            while ((n = in.read(buf)) > 0 && written < max) {
                int take = Math.min(n, max - written);
                out.write(buf, 0, take);
                written += take;
            }
            return out.toByteArray();
        } catch (Exception ex) {
            return new byte[0];
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static String printable(byte[] b, int limit) {
        if (b.length == 0) {
            return "";
        }
        String text = new String(b, java.nio.charset.Charset.forName("UTF-8"));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length() && sb.length() < limit; i++) {
            char c = text.charAt(i);
            if (Character.isISOControl(c)) {
                sb.append(' ');
            } else {
                sb.append(c);
            }
        }
        return sb.toString().trim();
    }

    private static String trim(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() > max ? s.substring(0, max) + "..." : s;
    }
}
