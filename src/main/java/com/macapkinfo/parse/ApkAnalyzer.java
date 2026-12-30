package com.macapkinfo.parse;

import com.macapkinfo.model.ApkInfo;
import com.macapkinfo.util.Digests;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 分析总流程：容器识别 → 文件哈希 → 清单 → 架构 → 签名 → 来源追踪 → 图标。 */
public final class ApkAnalyzer {

    public interface Progress {
        void on(String message, int percent);
    }

    private static final Progress NOOP = new Progress() {
        public void on(String message, int percent) {
        }
    };

    private ApkAnalyzer() {
    }

    public static ApkInfo analyze(File input) throws IOException {
        return analyze(input, NOOP);
    }

    public static ApkInfo analyze(File input, Progress progress) throws IOException {
        long start = System.currentTimeMillis();
        final Progress p = progress == null ? NOOP : progress;
        ApkInfo info = new ApkInfo();
        List<File> temps = new ArrayList<File>();
        File target = null;
        ZipFile zip = null;
        try {
            p.on("检查文件与容器格式", 5);
            target = resolveTarget(input, info, temps, p);
            fillFileInfo(input, target, info, p);

            p.on("读取 ZIP 条目与文件清单", 15);
            zip = new ZipFile(target);
            collectEntries(info, zip, p);

            p.on("解析 AndroidManifest.xml 与 resources.arsc", 35);
            ArscParser arsc = parseManifest(info, zip, p);

            p.on("分析原生库与 CPU 架构", 55);
            parseNative(info, zip, p);

            p.on("分析构建与 DEX 信息", 65);
            parseBuild(info, zip, p);

            p.on("解析 APK 签名块与证书指纹", 75);
            SigningBlock.Result block;
            try {
                block = SigningBlock.read(target);
            } catch (IOException e) {
                block = new SigningBlock.Result();
                block.message = "签名块读取失败: " + e.getMessage();
            }
            SignatureParser.parseAll(info, target, zip, block);
            fillSignatureInfo(info);

            p.on("扫描来源、追踪与加固特征", 88);
            try {
                SourceTracker.scan(info, target, zip, block);
            } catch (Exception e) {
                info.notes.add("来源/追踪/加固扫描部分失败: " + e.getMessage());
            }
            fillPackingInfo(info);

            p.on("检测 zipalign 与页对齐", 92);
            fillZipAlign(info, target);

            p.on("解析应用图标", 96);
            resolveIcon(info, zip, arsc);

            info.app.put("签名方案", info.schemeSummary());
            info.elapsedMs = System.currentTimeMillis() - start;
            info.file.put("分析耗时", info.elapsedMs + " ms");
            p.on("完成", 100);
            return info;
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (IOException ignored) {
                }
            }
            for (File f : temps) {
                if (!f.delete()) {
                    f.deleteOnExit();
                }
            }
        }
    }

    // ------------------------------------------------------------- container
    private static File resolveTarget(File input, ApkInfo info, List<File> temps, Progress p) throws IOException {
        ZipFile z = null;
        try {
            z = new ZipFile(input);
        } catch (IOException e) {
            throw new IOException("无法作为 ZIP/APK 打开: " + e.getMessage(), e);
        }
        try {
            boolean hasManifest = z.getEntry("AndroidManifest.xml") != null;
            boolean aab = z.getEntry("BundleConfig.pb") != null || z.getEntry("base/manifest/AndroidManifest.xml") != null;
            List<ZipEntry> inner = new ArrayList<ZipEntry>();
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String n = e.getName();
                if (n.toLowerCase(Locale.ROOT).endsWith(".apk") && e.getSize() > 0) {
                    inner.add(e);
                    info.packageEntries.add(n + "  (" + Digests.humanSize(e.getSize()) + ")");
                }
            }
            if (aab) {
                info.notes.add("这是 Android App Bundle (.aab)，其清单为 Protobuf 格式，本工具只能解析文件/签名/哈希/原生库等静态信息；请另用 base.apk 分析完整清单。");
            }
            if (hasManifest || inner.isEmpty()) {
                info.analyzedPath = input.getAbsolutePath();
                return input;
            }
            ZipEntry chosen = null;
            for (ZipEntry e : inner) {
                String n = e.getName().toLowerCase(Locale.ROOT);
                if (n.equals("base.apk") || n.endsWith("/base.apk")) {
                    chosen = e;
                    break;
                }
            }
            if (chosen == null) {
                long max = -1;
                for (ZipEntry e : inner) {
                    if (e.getSize() > max) {
                        max = e.getSize();
                        chosen = e;
                    }
                }
            }
            info.containerPath = input.getAbsolutePath();
            info.analyzedPath = input.getAbsolutePath() + "  →  " + chosen.getName();
            info.notes.add("识别为类 APK 分包容器（.apks/.xapk 等），已自动提取内部的 " + chosen.getName() + " 进行分析。"
                    + (info.packageEntries.size() > 1 ? " 容器内共 " + info.packageEntries.size() + " 个 APK。" : ""));
            p.on("提取容器内的 " + chosen.getName(), 10);
            File tmp = File.createTempFile("appviewer-", ".apk");
            temps.add(tmp);
            InputStream in = z.getInputStream(chosen);
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            } finally {
                in.close();
                out.close();
            }
            return tmp;
        } finally {
            z.close();
        }
    }

    private static void fillFileInfo(File input, File target, ApkInfo info, Progress p) throws IOException {
        LinkedHashMap<String, String> f = info.file;
        f.put("文件名", input.getName());
        f.put("完整路径", input.getAbsolutePath());
        f.put("文件大小", Digests.humanSize(input.length()) + " (" + input.length() + " 字节)");
        f.put("修改时间", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss")
                .format(new java.util.Date(input.lastModified())));
        p.on("计算 APK 文件 MD5", 12);
        info.fileMd5 = Digests.md5(input);
        f.put("文件 MD5", info.fileMd5);
        // 占位，签名解析完成后回填；保留键顺序
        f.put("签名 MD5", "解析中…");
        f.put("签名方式", "解析中…");
        if (info.containerPath != null) {
            f.put("容器类型", "类 APK 分包容器（.apks / .xapk / 多 APK 压缩包）");
            f.put("容器内 APK 数", String.valueOf(info.packageEntries.size()));
            f.put("被分析 APK 大小", Digests.humanSize(target.length()) + " (" + target.length() + " 字节)");
        }
    }

    /** 用签名证书 MD5 与签名方案替代整文件摘要，只展示真正有用的信息。 */
    private static void fillSignatureInfo(ApkInfo info) {
        ApkInfo.Cert cert = info.primary().cert;
        info.file.put("签名 MD5", cert == null ? "无" : cert.md5Pretty());
        info.file.put("签名方式", info.schemeSummary());
    }

    /** 把加固检测结论回填到文件概览，便于一眼看到是否加固与加固方式。 */
    private static void fillPackingInfo(ApkInfo info) {
        info.file.put("是否加固", info.packing.status);
        info.file.put("加固方式", info.packing.methodText());
    }

    /** zipalign 4 字节对齐检测，以及 STORED 存放的 .so 是否按 16 KB 页对齐。 */
    private static void fillZipAlign(ApkInfo info, File target) {
        ZipAlign.Result r = ZipAlign.analyze(target);
        ApkInfo.ZipAlignInfo z = info.zipAlign;
        z.parsed = r.parsed;
        z.fourByteAligned = r.fourByteAligned();
        z.hasStoredSo = r.storedSoCount > 0;
        z.soPage16k = r.soPage16k();
        z.storedCount = r.storedCount;
        z.misalignedCount = r.misalignedCount;
        z.storedSoCount = r.storedSoCount;
        z.soPage16kCount = r.soPage16kCount;
        z.fourByteText = r.fourByteText();
        z.soPageText = r.soPageText();
        z.summary = r.summary();
        z.issues.addAll(r.misaligned);
        for (String issue : r.unalignedSo) {
            String name = issue.contains(" (") ? issue.substring(0, issue.indexOf(" (")) : issue;
            boolean dup = false;
            for (String m : r.misaligned) {
                if (m.startsWith(name + " (")) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                z.issues.add(issue);
            }
        }
        info.file.put("zipalign 对齐", z.fourByteText);
        if (z.hasStoredSo) {
            info.file.put(".so 页对齐", z.soPageText);
        }

        if (!r.parsed) {
            info.notes.add("zipalign 检测失败：" + r.message);
        } else if (r.misalignedCount > 0) {
            info.notes.add(r.misalignedCount + " 个未压缩条目未按 4 字节对齐（未 zipalign），"
                    + "系统无法直接 mmap 这些资源，安装后占用更多内存；建议执行 zipalign -f -p 4 后重新签名");
        } else if (r.storedCount == 0) {
            info.notes.add("APK 内没有未压缩条目，zipalign 的 4 字节对齐无实际检查对象（常见于全量 DEFLATED 打包）");
        }
        if (r.parsed && r.storedSoCount > 0 && !r.soPage16k()) {
            info.notes.add((r.storedSoCount - r.soPage16kCount) + " 个以 STORED 存放的 .so 未按 16 KB 页对齐，"
                    + "Android 15+ 的 16 KB 页面设备可能拒绝加载；请使用 zipalign -P 16 或 AGP 8.5+ 打包");
        }
    }

    // ---------------------------------------------------------------- entries
    private static void collectEntries(ApkInfo info, ZipFile zip, Progress p) {
        long uncompressed = 0;
        long compressed = 0;
        int count = 0;
        int maxRows = 8000;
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
            if (count <= maxRows) {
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
        info.file.put("ZIP 条目数", String.valueOf(count) + (count > maxRows ? "（清单仅展示前 " + maxRows + " 条）" : ""));
        info.file.put("未压缩总大小", Digests.humanSize(uncompressed));
        info.file.put("压缩后总大小", Digests.humanSize(compressed));
        if (uncompressed > 0) {
            double ratio = 100.0 * (1.0 - (double) compressed / (double) uncompressed);
            info.file.put("整体压缩率", String.format(Locale.ROOT, "%.1f%%", ratio));
        }
    }

    // --------------------------------------------------------------- manifest
    private static ArscParser parseManifest(ApkInfo info, ZipFile zip, Progress p) {
        ArscParser arsc = null;
        ZipEntry arscEntry = zip.getEntry("resources.arsc");
        if (arscEntry != null && arscEntry.getSize() < 96L * 1024 * 1024) {
            try {
                arsc = ArscParser.parse(SourceTracker.readSmall(zip, arscEntry, 96 * 1024 * 1024));
                info.build.put("资源表 (resources.arsc)", arsc.stats());
                if (!arsc.packageNames.isEmpty()) {
                    info.build.put("资源包", join(arsc.packageNames));
                }
            } catch (Exception e) {
                info.notes.add("resources.arsc 解析失败（资源引用将无法还原）: " + e.getMessage());
            }
        } else if (arscEntry == null) {
            info.notes.add("未找到 resources.arsc（可能是纯代码包或 AAB 分片）");
        }

        ZipEntry man = zip.getEntry("AndroidManifest.xml");
        if (man == null) {
            info.warnings.add("未找到 AndroidManifest.xml，无法解析包名、版本、权限与组件");
            return arsc;
        }
        try {
            byte[] data = SourceTracker.readSmall(zip, man, 32 * 1024 * 1024);
            AxmlParser xml = AxmlParser.parseAny(data);
            ManifestExtractor.extract(info, xml, arsc);
            info.build.put("清单格式", data.length > 1 && (data[0] & 0xFF) == 0x03 ? "二进制 AXML" : "明文 XML");
            info.build.put("清单字符串池", xml.strings.size() + " 条");
            info.build.put("清单元素数", xml.flat.size() + " 个");
        } catch (Exception e) {
            info.warnings.add("AndroidManifest.xml 解析失败: " + e.getMessage());
        }
        return arsc;
    }

    // ----------------------------------------------------------- native libs
    private static void parseNative(ApkInfo info, ZipFile zip, Progress p) {
        Map<String, long[]> abiStat = new LinkedHashMap<String, long[]>();
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            String n = e.getName();
            if (e.isDirectory() || !n.toLowerCase(Locale.ROOT).endsWith(".so")) {
                continue;
            }
            String[] parts = n.split("/");
            String abi = parts.length >= 3 && parts[0].equalsIgnoreCase("lib") ? parts[1] : "(非 lib/ 目录)";
            ApkInfo.NativeLib lib = new ApkInfo.NativeLib();
            lib.path = n;
            lib.abi = abi;
            lib.name = parts[parts.length - 1];
            lib.size = e.getSize();
            lib.compressedSize = e.getCompressedSize();
            lib.method = e.getMethod() == ZipEntry.STORED ? "STORED" : "DEFLATED";
            byte[] head = head(zip, e, 64 * 1024);
            String[] d = ElfParser.describe(head);
            lib.elfClass = d[0];
            lib.machine = d[1];
            lib.match = ElfParser.matchAbi(abi, d[0], d[1]);
            ElfParser.LoadAlign la = ElfParser.loadAlign(head);
            lib.pageAlignBytes = la.minAlign;
            if (d[0].contains("32")) {
                lib.pageAlign = "不适用 · 32 位";
                lib.page16k = false;
            } else {
                lib.pageAlign = la.shortVerdict();
                lib.page16k = la.supports16k();
            }
            info.nativeLibs.add(lib);
            long[] st = abiStat.get(abi);
            if (st == null) {
                st = new long[]{0, 0};
                abiStat.put(abi, st);
            }
            st[0]++;
            st[1] += Math.max(0, e.getSize());
        }
        info.abi.put("原生库文件总数", String.valueOf(info.nativeLibs.size()));
        if (info.nativeLibs.isEmpty()) {
            info.abi.put("架构", "未包含 .so 原生库（纯 Java/Kotlin 或资源型 APK）");
            info.abi.put("16 KB 页对齐", "不适用（无原生库）");
            info.app.put("原生架构", "无");
            return;
        }
        info.abi.put("ABI 列表", join(abiStat.keySet()));
        List<String> bits = new ArrayList<String>();
        for (Map.Entry<String, long[]> e : abiStat.entrySet()) {
            String abi = e.getKey();
            long[] st = e.getValue();
            String firstBits = "";
            for (ApkInfo.NativeLib l : info.nativeLibs) {
                if (l.abi.equals(abi)) {
                    firstBits = ElfParser.bitsOf(l.elfClass);
                    break;
                }
            }
            info.abi.put("ABI " + abi, st[0] + " 个库 / " + Digests.humanSize(st[1]) + " / " + firstBits);
            if (!bits.contains(firstBits)) {
                bits.add(firstBits);
            }
        }
        info.abi.put("支持位数", join(bits));
        info.app.put("原生架构", join(abiStat.keySet()));
        String extract = info.app.get("提取原生库");
        info.abi.put("extractNativeLibs", extract == null || extract.length() == 0
                ? "未声明（默认 true；AGP 新版本默认 false）" : extract);

        // Android 15+ 的 16 KB 页面大小适配：64 位 .so 的 PT_LOAD 段需按 16 KB 对齐。
        int lib64 = 0;
        int lib64ok = 0;
        int noPtLoad = 0;
        List<String> badAlign = new ArrayList<String>();
        for (ApkInfo.NativeLib l : info.nativeLibs) {
            if (!l.elfClass.contains("64")) {
                continue;
            }
            lib64++;
            if (l.page16k) {
                lib64ok++;
            } else {
                if (l.pageAlign.startsWith("未检测")) {
                    noPtLoad++;
                }
                if (badAlign.size() < 5) {
                    badAlign.add(l.name + (l.pageAlignBytes > 0
                            ? " (p_align=0x" + Long.toHexString(l.pageAlignBytes) + ")" : " (未能解析程序头)"));
                }
            }
        }
        if (lib64 == 0) {
            info.abi.put("16 KB 页对齐", "不适用（无 64 位原生库）");
        } else if (lib64ok == lib64) {
            info.abi.put("16 KB 页对齐", "支持（" + lib64 + " 个 64 位库均按 16 KB 对齐）");
        } else {
            info.abi.put("16 KB 页对齐", "不支持（" + (lib64 - lib64ok) + " / " + lib64
                    + " 个 64 位库未按 16 KB 对齐）");
            info.notes.add((lib64 - lib64ok) + " 个 64 位 .so 的 PT_LOAD 段未按 16 KB 对齐"
                    + (noPtLoad > 0 ? "（其中 " + noPtLoad + " 个未解析到程序头）" : "")
                    + "，Android 15 起在 16 KB 页面设备上可能无法加载；建议使用 NDK r28+ / AGP 8.5+ 重新编译"
                    + (badAlign.isEmpty() ? "" : "，例如：" + join(badAlign)));
        }

        if (abiStat.containsKey("armeabi-v7a") && !abiStat.containsKey("arm64-v8a")) {
            info.notes.add("仅提供 32 位 ARM 库，缺少 arm64-v8a；Google Play 自 2019 年起要求提供 64 位版本");
        }
        int mismatch = 0;
        for (ApkInfo.NativeLib l : info.nativeLibs) {
            if (l.match.startsWith("不匹配") || l.match.equals("非 ELF")) {
                mismatch++;
            }
        }
        if (mismatch > 0) {
            info.notes.add(mismatch + " 个 .so 文件的 ELF 架构与所在 ABI 目录不匹配，或不是标准 ELF（可能被加密/加固）");
        }
    }

    // ------------------------------------------------------------------ build
    private static void parseBuild(ApkInfo info, ZipFile zip, Progress p) {
        List<String> dex = new ArrayList<String>();
        String dexVersion = "";
        int assets = 0;
        int resources = 0;
        int png = 0;
        int xml = 0;
        int jars = 0;
        boolean kotlin = false;
        boolean aab = false;
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            String n = e.getName();
            String lower = n.toLowerCase(Locale.ROOT);
            if (lower.matches("classes[0-9]*\\.dex")) {
                dex.add(n);
                if (dexVersion.length() == 0) {
                    byte[] head = head(zip, e);
                    if (head.length >= 8 && new String(head, 0, 3, java.nio.charset.Charset.forName("US-ASCII")).equals("dex")) {
                        dexVersion = new String(head, 4, 3, java.nio.charset.Charset.forName("US-ASCII"));
                    }
                }
            }
            if (lower.startsWith("assets/")) {
                assets++;
            }
            if (lower.startsWith("res/")) {
                resources++;
            }
            if (lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".jpg")) {
                png++;
            }
            if (lower.endsWith(".xml")) {
                xml++;
            }
            if (lower.endsWith(".jar")) {
                jars++;
            }
            if (lower.startsWith("kotlin/")) {
                kotlin = true;
            }
            if (lower.startsWith("base/manifest/") || lower.equals("bundleconfig.pb")) {
                aab = true;
            }
        }
        info.build.put("DEX 文件数", String.valueOf(dex.size()) + (dex.isEmpty() ? "" : " (" + join(dex) + ")"));
        info.build.put("DEX 版本", dexVersion.length() > 0 ? dexVersion : "未识别");
        info.build.put("MultiDex", dex.size() > 1 ? "是 (" + dex.size() + " 个 dex)" : "否");
        info.build.put("资源文件数 (res/)", String.valueOf(resources));
        info.build.put("图片资源数", String.valueOf(png));
        info.build.put("XML 资源数", String.valueOf(xml));
        info.build.put("assets 文件数", String.valueOf(assets));
        info.build.put("内嵌 JAR 数", String.valueOf(jars));
        info.build.put("Kotlin 运行时元数据", kotlin ? "存在 (kotlin/)" : "未发现");
        info.build.put("AAB 结构", aab ? "是" : "否");
        if (dex.isEmpty()) {
            info.notes.add("未发现 classes*.dex：可能是资源型分包、AAB 分片，或使用了加固壳/动态加载");
        }
    }

    // ------------------------------------------------------------------- icon
    private static void resolveIcon(ApkInfo info, ZipFile zip, ArscParser arsc) {
        if (arsc != null && info.iconResId != 0) {
            List<ArscParser.Value> vals = arsc.candidates(info.iconResId);
            String bestAdaptive = null;
            int bestAdaptiveScore = Integer.MIN_VALUE;
            String bestRaster = null;
            long bestRasterScore = Long.MIN_VALUE;
            for (ArscParser.Value v : vals) {
                if (v.value == null) {
                    continue;
                }
                String path = v.value.trim();
                String lower = path.toLowerCase(Locale.ROOT);
                if (!lower.startsWith("res/")) {
                    continue;
                }
                ZipEntry e = zip.getEntry(path);
                if (e == null || e.isDirectory() || e.getSize() <= 0) {
                    continue;
                }
                if (isRaster(lower)) {
                    long score = (long) densityRank(v.density) * 100000L + Math.min(e.getSize(), 99999L);
                    if (score > bestRasterScore) {
                        bestRasterScore = score;
                        bestRaster = path;
                    }
                } else if (lower.endsWith(".xml")) {
                    int score = v.sdk * 1000 + densityRank(v.density);
                    if (score > bestAdaptiveScore) {
                        bestAdaptiveScore = score;
                        bestAdaptive = path;
                    }
                }
            }
            // 自适应图标（mipmap-anydpi-v26）才是新系统上的实际图标，优先于旧版方图。
            if (bestAdaptive != null && tryAdaptiveIcon(info, zip, arsc, bestAdaptive)) {
                return;
            }
            if (bestRaster != null && tryIcon(info, zip, bestRaster)) {
                return;
            }
            if (info.iconKey.length() > 0 && findIconByKey(info, zip, info.iconKey)) {
                return;
            }
        } else if (info.iconKey.length() > 0 && findIconByKey(info, zip, info.iconKey)) {
            return;
        }
        findIconByKey(info, zip, "ic_launcher");
    }

    private static boolean isRaster(String lower) {
        return lower.endsWith(".png") || lower.endsWith(".jpg")
                || lower.endsWith(".jpeg") || lower.endsWith(".webp");
    }

    /** 密度排序：数值越大分辨率越高；nodpi / anydpi / 未限定按基准密度处理。 */
    private static int densityRank(int density) {
        if (density == 0) {
            return 160;
        }
        if (density == 0xFFFE || density == 0xFFFF) {
            return 160;
        }
        return density;
    }

    private static boolean tryIcon(ApkInfo info, ZipFile zip, String path) {
        if (path == null || path.length() == 0) {
            return false;
        }
        String lower = path.toLowerCase(Locale.ROOT);
        ZipEntry e = zip.getEntry(path);
        if (e != null && isRaster(lower)) {
            byte[] b = SourceTracker.readSmall(zip, e, 8 * 1024 * 1024);
            if (b.length > 0) {
                info.icon = b;
                info.iconPath = path;
                return true;
            }
        }
        if (lower.endsWith(".xml") || lower.contains("anydpi")) {
            String base = path.substring(path.lastIndexOf('/') + 1, path.lastIndexOf('.'));
            return findIconByKey(info, zip, base);
        }
        return false;
    }

    /**
     * 解析 adaptive-icon XML，把 background / foreground 两层合成一张带圆形遮罩的位图。
     * 任一层无法解码（例如矢量图）时返回 false，由调用方回退到旧版图标。
     */
    private static boolean tryAdaptiveIcon(ApkInfo info, ZipFile zip, ArscParser arsc, String xmlPath) {
        ZipEntry xe = zip.getEntry(xmlPath);
        if (xe == null) {
            return false;
        }
        byte[] xd = SourceTracker.readSmall(zip, xe, 2 * 1024 * 1024);
        if (xd.length == 0) {
            return false;
        }
        AxmlParser.Node root;
        try {
            root = AxmlParser.parseAny(xd).root;
        } catch (Exception e) {
            return false;
        }
        if (root == null) {
            return false;
        }
        AxmlParser.Node ai = "adaptive-icon".equals(root.name) ? root : root.child("adaptive-icon");
        if (ai == null) {
            return false;
        }
        AxmlParser.Node fgNode = ai.child("foreground");
        if (fgNode == null) {
            return false;
        }
        BufferedImage fg = decodeDrawable(zip, arsc, fgNode);
        if (fg == null) {
            return false;
        }
        BufferedImage bg = null;
        int bgColor = 0x00000000;
        AxmlParser.Node bgNode = ai.child("background");
        if (bgNode != null) {
            int ref = bgNode.ref("drawable");
            List<ArscParser.Value> bvals = ref != 0
                    ? arsc.candidates(ref) : new ArrayList<ArscParser.Value>();
            for (ArscParser.Value v : bvals) {
                if (v.value != null && v.value.trim().startsWith("#")) {
                    bgColor = parseColor(v.value.trim());
                    break;
                }
            }
            if (bgColor == 0) {
                bg = decodeDrawable(zip, arsc, bgNode);
            }
        }

        int size = 192;
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = out.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING,
                java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        if (bg != null) {
            drawAdaptiveLayer(g, bg, size);
        } else if ((bgColor >>> 24) != 0) {
            g.setColor(new java.awt.Color(bgColor, true));
            g.fillRect(0, 0, size, size);
        }
        drawAdaptiveLayer(g, fg, size);
        BufferedImage mask = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D mg = mask.createGraphics();
        mg.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING,
                java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
        mg.setColor(java.awt.Color.WHITE);
        mg.fillOval(0, 0, size, size);
        mg.dispose();
        g.setComposite(java.awt.AlphaComposite.DstIn);
        g.drawImage(mask, 0, 0, null);
        g.dispose();

        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        try {
            if (!javax.imageio.ImageIO.write(out, "png", bos)) {
                return false;
            }
        } catch (IOException e) {
            return false;
        }
        info.icon = bos.toByteArray();
        info.iconPath = xmlPath + " (自适应图标)";
        return true;
    }

    /** 自适应图标图层为 108dp，可见区域为居中 72dp，需要放大 1.5 倍后居中裁切。 */
    private static void drawAdaptiveLayer(java.awt.Graphics2D g, BufferedImage img, int size) {
        int big = Math.round(size * 1.5f);
        int off = (big - size) / 2;
        g.drawImage(img, -off, -off, big, big, null);
    }

    private static BufferedImage decodeDrawable(ZipFile zip, ArscParser arsc, AxmlParser.Node node) {
        int ref = node.ref("drawable");
        if (ref != 0) {
            List<ArscParser.Value> vals = arsc.candidates(ref);
            String bestRasterPath = null;
            int bestRank = -1;
            String bestVector = null;
            for (ArscParser.Value v : vals) {
                if (v.value == null) {
                    continue;
                }
                String path = v.value.trim();
                String lower = path.toLowerCase(Locale.ROOT);
                if (!lower.startsWith("res/")) {
                    continue;
                }
                if (isRaster(lower)) {
                    int rank = densityRank(v.density);
                    if (rank > bestRank) {
                        bestRank = rank;
                        bestRasterPath = path;
                    }
                } else if (lower.endsWith(".xml") && bestVector == null) {
                    bestVector = path;
                }
            }
            if (bestRasterPath != null) {
                return decodeEntry(zip, bestRasterPath);
            }
            if (bestVector != null) {
                return decodeVectorEntry(zip, arsc, bestVector);
            }
        }
        return null;
    }

    /** 解析并渲染 vector drawable XML；失败返回 null。 */
    private static BufferedImage decodeVectorEntry(ZipFile zip, ArscParser arsc, String path) {
        ZipEntry e = zip.getEntry(path);
        if (e == null) {
            return null;
        }
        byte[] b = SourceTracker.readSmall(zip, e, 4 * 1024 * 1024);
        if (b.length == 0) {
            return null;
        }
        try {
            AxmlParser.Node root = AxmlParser.parseAny(b).root;
            return VectorRenderer.render(root, 192, arsc);
        } catch (Exception ex) {
            return null;
        }
    }

    private static BufferedImage decodeEntry(ZipFile zip, String path) {
        ZipEntry e = zip.getEntry(path);
        if (e == null) {
            return null;
        }
        byte[] b = SourceTracker.readSmall(zip, e, 8 * 1024 * 1024);
        return com.macapkinfo.util.Images.decode(b);
    }

    private static int parseColor(String s) {
        try {
            String hex = s.substring(1);
            long v = Long.parseLong(hex, 16);
            if (hex.length() <= 6) {
                return (int) (0xFF000000L | v);
            }
            return (int) v;
        } catch (Exception e) {
            return 0x00000000;
        }
    }

    private static boolean findIconByKey(ApkInfo info, ZipFile zip, String key) {
        if (key == null || key.length() == 0) {
            return false;
        }
        String k = key.toLowerCase(Locale.ROOT);
        ZipEntry best = null;
        String bestName = "";
        int bestRank = -1;
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            String n = e.getName();
            String lower = n.toLowerCase(Locale.ROOT);
            if (!lower.startsWith("res/") || !isRaster(lower)) {
                continue;
            }
            String base = n.substring(n.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
            if (!base.startsWith(k)) {
                continue;
            }
            // 自适应图标的 foreground/background 是图层而非完整图标，仅在无其它候选时才用。
            boolean layer = base.contains("foreground") || base.contains("background");
            String folder = lower.substring(0, lower.lastIndexOf('/'));
            int rank = densityFromFolder(folder) + (base.startsWith(k + ".") ? 10000 : 0) - (layer ? 20000 : 0);
            if (best == null || rank > bestRank || (rank == bestRank && e.getSize() > best.getSize())) {
                best = e;
                bestName = n;
                bestRank = rank;
            }
        }
        if (best != null) {
            byte[] b = SourceTracker.readSmall(zip, best, 8 * 1024 * 1024);
            if (b.length > 0) {
                info.icon = b;
                info.iconPath = bestName + " (按资源名 " + key + " 兜底匹配)";
                return true;
            }
        }
        return false;
    }

    private static int densityFromFolder(String folder) {
        if (folder.contains("xxxhdpi")) {
            return 640;
        }
        if (folder.contains("xxhdpi")) {
            return 480;
        }
        if (folder.contains("xhdpi")) {
            return 320;
        }
        if (folder.contains("hdpi")) {
            return 240;
        }
        if (folder.contains("tvdpi")) {
            return 213;
        }
        if (folder.contains("mdpi")) {
            return 160;
        }
        if (folder.contains("ldpi")) {
            return 120;
        }
        return 0;
    }

    // ----------------------------------------------------------------- utils
    private static byte[] head(ZipFile zip, ZipEntry e) {
        return head(zip, e, 64);
    }

    private static byte[] head(ZipFile zip, ZipEntry e, int max) {
        InputStream in = null;
        try {
            in = zip.getInputStream(e);
            byte[] b = new byte[max];
            int n = 0;
            while (n < max) {
                int r = in.read(b, n, max - n);
                if (r < 0) {
                    break;
                }
                n += r;
            }
            if (n <= 0) {
                return new byte[0];
            }
            byte[] out = new byte[n];
            System.arraycopy(b, 0, out, 0, n);
            return out;
        } catch (Exception ex) {
            return new byte[0];
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static String join(Iterable<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(s);
        }
        return sb.length() == 0 ? "—" : sb.toString();
    }
}
