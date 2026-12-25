package com.macapkinfo.util;

import com.macapkinfo.install.AdbRunner;
import com.macapkinfo.install.IosInstaller;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.prefs.Preferences;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 外部依赖环境（adb / jadx / iOS 工具）的检测与自动补齐。
 *
 * <p>自动下载的二进制保存在本软件私有目录，不会污染系统 PATH；下载成功后会写入
 * {@link AdbRunner} / {@link JadxLauncher} 已有的路径配置，后续分析、安装与反编译直接使用。</p>
 */
public final class EnvironmentManager {

    private static final String PREF_PROMPT_DISMISSED = "envPromptDismissed";
    private static final String PREF_AUTO_DOWNLOAD = "envAutoDownload";
    private static final long MAX_DOWNLOAD = 512L * 1024 * 1024;
    private static final Pattern JADX_ASSET = Pattern.compile(
            "\"browser_download_url\"\\s*:\\s*\"([^\"]+)\"");

    private EnvironmentManager() {
    }

    public enum Tool {
        ADB("adb", "Android 安装 / 实时日志"),
        JADX("jadx-gui", "反编译打开 APK"),
        IOS("iOS 安装工具", "ideviceinstaller / Xcode devicectl");

        public final String title;
        public final String purpose;

        Tool(String title, String purpose) {
            this.title = title;
            this.purpose = purpose;
        }
    }

    public static final class Status {
        public final Tool tool;
        /** 已找到的可执行文件 / jar 路径；null 表示未找到。 */
        public final String path;
        public final String detail;
        public final boolean downloadable;

        Status(Tool tool, String path, String detail, boolean downloadable) {
            this.tool = tool;
            this.path = path;
            this.detail = detail == null ? "" : detail;
            this.downloadable = downloadable;
        }

        public boolean missing() {
            return path == null || path.length() == 0;
        }

        public String line() {
            StringBuilder sb = new StringBuilder();
            sb.append("• ").append(tool.title).append("（").append(tool.purpose).append("）：");
            if (missing()) {
                sb.append(downloadable ? "未找到，可自动下载" : "未找到，需手动安装");
            } else {
                sb.append("已就绪 — ").append(path);
            }
            if (detail.length() > 0) {
                sb.append('\n').append("  ").append(detail.replace("\n", "\n  "));
            }
            return sb.toString();
        }
    }

    public interface Progress {
        void on(String message, int percent);

        boolean canceled();
    }

    public static final class Result {
        public boolean ok;
        public String message = "";
        public final List<String> failures = new ArrayList<String>();
    }

    /** 用户主动取消下载；不应被归类为失败。 */
    public static final class CanceledException extends IOException {
        CanceledException() {
            super("已取消下载");
        }
    }

    // ------------------------------------------------------------------ detect
    /** 只做本地文件检查，不联网。可安全在后台线程调用。 */
    public static List<Status> detect() {
        List<Status> list = new ArrayList<Status>();

        String adb = AdbRunner.findAdb();
        list.add(new Status(Tool.ADB, adb,
                adb == null ? AdbRunner.adbHint() : "已写入/识别为当前 adb 配置。", true));

        String jadx = JadxLauncher.find();
        list.add(new Status(Tool.JADX, jadx,
                jadx == null ? JadxLauncher.hint() : "已写入/识别为当前 jadx 配置。", true));

        String installer = IosInstaller.findTool("ideviceinstaller");
        String xcrun = IosInstaller.findTool("xcrun");
        StringBuilder ios = new StringBuilder();
        ios.append("ideviceinstaller: ").append(installer == null ? "未找到" : installer);
        ios.append(" · xcrun: ").append(xcrun == null ? "未找到" : xcrun);
        ios.append("\n自动下载暂不覆盖 iOS 工具：macOS 可用 brew install ideviceinstaller，"
                + "或安装 Xcode 15+ 后使用 devicectl（需 iOS 16+ 开发者模式）。");
        list.add(new Status(Tool.IOS, installer != null ? installer : xcrun, ios.toString(), false));

        return list;
    }

    public static List<Tool> missingDownloadable(List<Status> statuses) {
        List<Tool> out = new ArrayList<Tool>();
        if (statuses == null) {
            statuses = detect();
        }
        for (Status s : statuses) {
            if (s.downloadable && s.missing()) {
                out.add(s.tool);
            }
        }
        return out;
    }

    public static boolean anyMissingDownloadable(List<Status> statuses) {
        return !missingDownloadable(statuses).isEmpty();
    }

    public static String describe(List<Status> statuses) {
        StringBuilder sb = new StringBuilder("依赖环境检测结果：\n\n");
        for (Status s : statuses) {
            sb.append(s.line()).append("\n");
        }
        sb.append("提示：自动下载只覆盖 adb 与 jadx；下载完成后会自动设为默认使用路径。\n");
        sb.append("已下载的文件保存在本软件私有目录：").append(envRoot().getAbsolutePath());
        return sb.toString();
    }

    // --------------------------------------------------------------- preference
    public static boolean promptDismissed() {
        try {
            return prefs().getBoolean(PREF_PROMPT_DISMISSED, false);
        } catch (Exception e) {
            return false;
        }
    }

    public static void setPromptDismissed(boolean dismissed) {
        try {
            prefs().putBoolean(PREF_PROMPT_DISMISSED, dismissed);
            prefs().flush();
        } catch (Exception ignored) {
            // 无 Preferences 权限时忽略
        }
    }

    /** 用户选择「以后自动下载并配置」后为 true：启动时不再询问，直接补齐缺失组件。 */
    public static boolean autoDownload() {
        try {
            return prefs().getBoolean(PREF_AUTO_DOWNLOAD, false);
        } catch (Exception e) {
            return false;
        }
    }

    public static void setAutoDownload(boolean auto) {
        try {
            prefs().putBoolean(PREF_AUTO_DOWNLOAD, auto);
            if (auto) {
                prefs().putBoolean(PREF_PROMPT_DISMISSED, false);
            }
            prefs().flush();
        } catch (Exception ignored) {
            // 无 Preferences 权限时忽略
        }
    }

    private static Preferences prefs() {
        return Preferences.userNodeForPackage(EnvironmentManager.class);
    }

    // ---------------------------------------------------------------- download
    /** 下载并配置当前缺失的 adb / jadx。 */
    public static Result downloadAll(Progress p) {
        return download(missingDownloadable(null), p);
    }

    public static Result download(List<Tool> tools, Progress p) {
        Result result = new Result();
        if (tools == null || tools.isEmpty()) {
            result.ok = true;
            result.message = "没有需要下载的依赖环境。";
            notify(p, "没有需要下载的依赖环境", 100);
            return result;
        }
        StringBuilder ok = new StringBuilder();
        for (Tool tool : tools) {
            if (p != null && p.canceled()) {
                result.message = "已取消下载。";
                return result;
            }
            try {
                String path = downloadOne(tool, p);
                if (ok.length() > 0) {
                    ok.append('\n');
                }
                ok.append("✔ ").append(tool.title).append(" 已下载并配置：").append(path);
            } catch (CanceledException e) {
                if (ok.length() > 0) {
                    ok.append('\n');
                }
                ok.append("已取消下载。");
                result.ok = result.failures.isEmpty();
                result.message = ok.toString();
                notify(p, "已取消下载", 100);
                return result;
            } catch (Exception e) {
                String line = "✘ " + tool.title + " 下载失败：" + e.getMessage();
                result.failures.add(line);
                if (ok.length() > 0) {
                    ok.append('\n');
                }
                ok.append(line);
            }
        }
        result.ok = result.failures.isEmpty();
        result.message = ok.toString()
                + "\n\n所有已下载的依赖均由本软件直接调用，无需手动加入 PATH。";
        notify(p, "下载结束", 100);
        return result;
    }

    private static String downloadOne(Tool tool, Progress p) throws IOException {
        if (tool == Tool.ADB) {
            return downloadAdb(p);
        }
        if (tool == Tool.JADX) {
            return downloadJadx(p);
        }
        throw new IOException("该工具暂不支持自动下载：" + tool.title);
    }

    private static String downloadAdb(Progress p) throws IOException {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String asset;
        String exe;
        if (os.contains("win")) {
            asset = "platform-tools-latest-windows.zip";
            exe = "adb.exe";
        } else if (os.contains("mac") || os.contains("darwin")) {
            asset = "platform-tools-latest-darwin.zip";
            exe = "adb";
        } else {
            asset = "platform-tools-latest-linux.zip";
            exe = "adb";
        }

        File dir = new File(envRoot(), "adb");
        ensureDir(dir);
        File zip = new File(dir, "platform-tools-download.zip");
        downloadToFile("https://dl.google.com/android/repository/" + asset, zip, p, "adb");

        File dest = new File(dir, "platform-tools");
        ensureDir(dest);
        extractAdb(zip, dest, p);
        if (!zip.delete()) {
            zip.deleteOnExit();
        }

        String path = new File(dest, exe).getAbsolutePath();
        if (!AdbRunner.validAdb(path)) {
            throw new IOException("下载包解压后未找到有效的 adb：" + path);
        }
        smokeTestAdb(path);
        AdbRunner.setAdbPath(path);
        return path;
    }

    private static String downloadJadx(Progress p) throws IOException {
        String api = "https://api.github.com/repos/skylot/jadx/releases/latest";
        String json = readString(api, p);
        String url = findAsset(json, true);
        if (url == null) {
            url = findAsset(json, false);
        }
        if (url == null) {
            throw new IOException("未能从 GitHub 发行版中找到可用的 jadx 下载包，请手动指定 jadx 路径");
        }
        String name = url.substring(url.lastIndexOf('/') + 1);
        String expected = assetDigest(json, name);
        List<String> sources = sourcesFor(url, expected);
        File dir = new File(envRoot(), "jadx");
        ensureDir(dir);

        // 老版本直接提供 all-in-one jar；新版本提供通用 zip（内含 jar / bin 脚本）。
        if (name.toLowerCase(Locale.ROOT).endsWith(".jar")) {
            File jar = new File(dir, name);
            String path = jar.getAbsolutePath();
            if (!JadxLauncher.valid(path) || !looksLikeJar(jar)) {
                if (jar.exists() && !jar.delete()) {
                    throw new IOException("无法删除损坏的 jadx 缓存：" + path);
                }
                downloadFromSources(sources, jar, p, "jadx", expected);
            }
            if (!JadxLauncher.valid(path) || !looksLikeJar(jar)) {
                throw new IOException("下载的文件不是有效的 jadx jar：" + path);
            }
            JadxLauncher.setPath(path);
            return path;
        }

        String version = name.replaceFirst("(?i)^jadx-", "").replaceFirst("\\.zip$", "");
        File home = new File(dir, "jadx-" + version);
        File zip = new File(dir, name);

        File found = findJadxRuntime(home);
        if (found == null) {
            // 上次解压中断会留下空/半成品目录，必须清掉，否则会永远跳过下载。
            if (home.exists() && !deleteTree(home)) {
                throw new IOException("无法清理损坏的 jadx 目录：" + home.getAbsolutePath());
            }
            if (!looksLikeZip(zip)) {
                if (zip.exists() && !zip.delete()) {
                    throw new IOException("无法删除损坏的 jadx 缓存：" + zip.getAbsolutePath());
                }
                downloadFromSources(sources, zip, p, "jadx", expected);
            }
            ensureDir(home);
            try {
                extractJadx(zip, home, p);
            } catch (IOException e) {
                deleteTree(home);
                throw e;
            }
            if (!zip.delete()) {
                zip.deleteOnExit();
            }
            found = findJadxRuntime(home);
        }

        if (found == null) {
            throw new IOException("jadx 解压后未找到可用的 jadx-gui jar 或启动脚本：" + home.getAbsolutePath());
        }
        JadxLauncher.setPath(found.getAbsolutePath());
        return found.getAbsolutePath();
    }

    /** GitHub 直连 + 镜像源；镜像只在能拿到官方 SHA-256 时启用，下载后强制校验。 */
    private static List<String> sourcesFor(String url, String expectedDigest) {
        List<String> sources = new ArrayList<String>();
        sources.add(url);
        if (expectedDigest != null && expectedDigest.startsWith("sha256:") && url.contains("://github.com/")) {
            sources.add("https://ghfast.top/" + url);
            sources.add("https://gh-proxy.com/" + url);
        }
        return sources;
    }

    private static void downloadFromSources(List<String> sources, File dest, Progress p,
                                            String label, String expectedDigest) throws IOException {
        IOException last = null;
        for (String source : sources) {
            try {
                downloadToFile(source, dest, p, label, 2);
                if (expectedDigest != null && expectedDigest.startsWith("sha256:")) {
                    String actual = sha256Hex(dest);
                    if (!expectedDigest.substring("sha256:".length()).equalsIgnoreCase(actual)) {
                        if (!dest.delete()) {
                            dest.deleteOnExit();
                        }
                        File part = new File(dest.getAbsolutePath() + ".part");
                        if (part.exists() && !part.delete()) {
                            part.deleteOnExit();
                        }
                        last = new IOException("下载文件校验失败（SHA-256 不一致）");
                        continue;
                    }
                }
                return;
            } catch (CanceledException e) {
                throw e;
            } catch (IOException e) {
                last = e;
            }
        }
        throw new IOException(last == null ? "下载失败" : last.getMessage());
    }

    /** 计算文件 SHA-256（小写十六进制），供依赖与程序更新包校验共用。 */
    public static String sha256Hex(File file) throws IOException {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            FileInputStream in = new FileInputStream(file);
            try {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    md.update(buf, 0, n);
                }
            } finally {
                in.close();
            }
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException("当前 Java 不支持 SHA-256 校验");
        }
    }

    /** 从 release JSON 中取指定资产的官方 SHA-256。 */
    private static String assetDigest(String json, String assetName) {
        int at = json.indexOf("\"assets\"");
        if (at < 0) {
            return null;
        }
        int start = json.indexOf('[', at);
        if (start < 0) {
            return null;
        }
        int depth = 0;
        int objStart = -1;
        for (int i = start; i < json.length(); i++) {
            char ch = json.charAt(i);
            if (ch == '"') {
                i = skipJsonString(json, i);
                continue;
            }
            if (ch == '{') {
                depth++;
                if (depth == 1) {
                    objStart = i;
                }
            } else if (ch == '}') {
                if (depth == 1 && objStart >= 0) {
                    String obj = json.substring(objStart, i + 1);
                    String name = jsonString(obj, "name");
                    String digest = jsonString(obj, "digest");
                    if (assetName.equals(name) && digest != null) {
                        return digest;
                    }
                    objStart = -1;
                }
                depth--;
                if (depth <= 0) {
                    break;
                }
            } else if (ch == ']' && depth == 0) {
                break;
            }
        }
        return null;
    }

    private static int skipJsonString(String json, int quote) {
        int i = quote + 1;
        while (i < json.length()) {
            char c = json.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == '"') {
                return i;
            }
            i++;
        }
        return json.length() - 1;
    }

    private static String jsonString(String obj, String key) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").matcher(obj);
        if (!m.find()) {
            return null;
        }
        return m.group(1).replace("\\/", "/");
    }

    private static File findJadxRuntime(File home) {
        File jar = findFile(home, "jadx-gui-", "-all.jar");
        if (jar != null && JadxLauncher.valid(jar.getAbsolutePath())) {
            return jar;
        }
        File script = findFile(home, isWindows() ? "jadx-gui.bat" : "jadx-gui", null);
        if (script != null && JadxLauncher.valid(script.getAbsolutePath())) {
            return script;
        }
        return null;
    }

    /** @param jarOnly true 时找 all-in-one jar；false 时找通用发行 zip。 */
    private static String findAsset(String json, boolean jarOnly) throws IOException {
        Matcher m = JADX_ASSET.matcher(json);
        while (m.find()) {
            String url = m.group(1).replace("\\/", "/");
            String name = url.substring(url.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
            if (jarOnly) {
                if (name.contains("jadx-gui-") && name.endsWith("-all.jar")
                        && !name.contains("-sources") && !name.contains("-javadoc")) {
                    return url;
                }
            } else if (name.startsWith("jadx-") && name.endsWith(".zip")
                    && !name.contains("-gui") && !name.contains("-with-jre")) {
                return url;
            }
        }
        return null;
    }

    private static void extractJadx(File zip, File destDir, Progress p) throws IOException {
        String canonicalRoot = destDir.getCanonicalPath() + File.separator;
        ZipFile z = new ZipFile(zip);
        try {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                checkCanceled(p);
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) {
                    continue;
                }
                String name = e.getName().replace('\\', '/');
                File out = new File(destDir, name);
                if (!out.getCanonicalPath().startsWith(canonicalRoot)) {
                    throw new IOException("ZIP 条目路径非法：" + name);
                }
                File parent = out.getParentFile();
                if (parent != null) {
                    ensureDir(parent);
                }
                InputStream in = z.getInputStream(e);
                FileOutputStream fos = new FileOutputStream(out);
                try {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                    }
                } finally {
                    fos.close();
                    in.close();
                }
                String lower = name.toLowerCase(Locale.ROOT);
                if (!isWindows() && (lower.endsWith("/bin/jadx-gui") || lower.equals("bin/jadx-gui"))) {
                    out.setExecutable(true, false);
                }
            }
        } finally {
            z.close();
        }
        notify(p, "jadx 解压完成", 95);
    }

    private static File findFile(File dir, String nameStartOrExact, String nameEnd) {
        File[] files = dir.listFiles();
        if (files == null) {
            return null;
        }
        for (File f : files) {
            if (f.isDirectory()) {
                File found = findFile(f, nameStartOrExact, nameEnd);
                if (found != null) {
                    return found;
                }
                continue;
            }
            String n = f.getName().toLowerCase(Locale.ROOT);
            boolean match = nameEnd == null
                    ? n.equals(nameStartOrExact.toLowerCase(Locale.ROOT))
                    : n.startsWith(nameStartOrExact.toLowerCase(Locale.ROOT))
                            && n.endsWith(nameEnd.toLowerCase(Locale.ROOT));
            if (match) {
                return f;
            }
        }
        return null;
    }

    // --------------------------------------------------------------------- net
    private static HttpURLConnection open(String address) throws IOException {
        return open(address, 0);
    }

    /** 打开下载地址；offset &gt; 0 时带上 Range 头做断点续传，返回码可能是 200 或 206。 */
    private static HttpURLConnection open(String address, long offset) throws IOException {
        String current = address;
        for (int i = 0; i < 10; i++) {
            String host = new URL(current).getHost().toLowerCase(Locale.ROOT);
            if (!allowedHost(host)) {
                throw new IOException("下载跳转到未信任的主机: " + host);
            }
            HttpURLConnection c = (HttpURLConnection) new URL(current).openConnection();
            c.setConnectTimeout(20000);
            // 大文件（jadx 约 100 MB）在慢网络下按块读取，块间超时放宽到 60 秒。
            c.setReadTimeout(60000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "AppViewer/1.0");
            c.setRequestProperty("Accept", "application/octet-stream, application/json");
            if (offset > 0) {
                c.setRequestProperty("Range", "bytes=" + offset + "-");
            }
            int code = c.getResponseCode();
            String location = c.getHeaderField("Location");
            if (code >= 300 && code < 400 && location != null && location.length() > 0) {
                c.disconnect();
                current = new URL(new URL(current), location).toString();
                continue;
            }
            if (code == 200 || code == 206) {
                return c;
            }
            c.disconnect();
            throw new IOException("HTTP " + code + " " + c.getResponseMessage() + " — " + current);
        }
        throw new IOException("下载重定向次数过多：" + address);
    }

    private static void downloadToFile(String address, File dest, Progress p, String label) throws IOException {
        downloadToFile(address, dest, p, label, 3);
    }

    /**
     * 下载到文件：失败自动重试，并用 {@code .part} + Range 续传，避免慢网络下一次超时前功尽弃。
     */
    /** 带重试与断点续传的文件下载，供依赖补齐与程序自更新共用。 */
    public static void downloadToFile(String address, File dest, Progress p, String label,
                                      int maxAttempts) throws IOException {
        File parent = dest.getParentFile();
        if (parent != null) {
            ensureDir(parent);
        }
        File part = new File(dest.getAbsolutePath() + ".part");

        IOException last = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            long offset = part.isFile() ? part.length() : 0;
            if (offset > MAX_DOWNLOAD) {
                if (!part.delete()) {
                    throw new IOException("下载缓存过大且无法删除：" + part.getAbsolutePath());
                }
                offset = 0;
            }
            HttpURLConnection c = open(address, offset);
            try {
                int code = c.getResponseCode();
                int contentLength = c.getContentLength();
                boolean append = code == 206 && offset > 0;
                if (!append) {
                    offset = 0;
                }
                long total = contentLength > 0 ? offset + contentLength : -1;
                InputStream in = c.getInputStream();
                FileOutputStream out = new FileOutputStream(part, append);
                long written = offset;
                try {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        checkCanceled(p);
                        out.write(buf, 0, n);
                        written += n;
                        if (written > MAX_DOWNLOAD) {
                            throw new IOException("下载文件过大（超过 512 MB），已中止");
                        }
                        int pct = total > 0 ? (int) (written * 100L / total) : 0;
                        if (pct > 100) {
                            pct = 100;
                        }
                        notify(p, label + " 下载中 " + pct + "%", pct);
                    }
                } finally {
                    out.close();
                    in.close();
                }
                if (total > 0 && written != total) {
                    throw new IOException("下载不完整：预期 " + total + " 字节，实际 " + written + " 字节");
                }
                if (dest.exists() && !dest.delete()) {
                    throw new IOException("无法覆盖已有文件：" + dest.getAbsolutePath());
                }
                if (!part.renameTo(dest)) {
                    throw new IOException("下载文件保存失败：" + dest.getAbsolutePath());
                }
                return;
            } catch (CanceledException e) {
                throw e;
            } catch (IOException e) {
                last = e;
                if (e.getMessage() != null && e.getMessage().contains("下载文件过大")) {
                    throw e;
                }
                if (attempt < maxAttempts) {
                    notify(p, "网络中断，正在重试（" + attempt + "/" + maxAttempts + "）…", 0);
                    sleepQuietly(1200L * attempt);
                }
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("下载失败（网络超时或中断）："
                + (last == null || last.getMessage() == null ? "未知错误" : last.getMessage()));
    }

    private static String readString(String address, Progress p) throws IOException {
        IOException last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            HttpURLConnection c = open(address);
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                InputStream in = c.getInputStream();
                try {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        checkCanceled(p);
                        out.write(buf, 0, n);
                        if (out.size() > 4 * 1024 * 1024) {
                            throw new IOException("接口返回内容过大");
                        }
                    }
                } finally {
                    in.close();
                }
                notify(p, "已获取发行版信息", 10);
                return new String(out.toByteArray(), "UTF-8");
            } catch (CanceledException e) {
                throw e;
            } catch (IOException e) {
                last = e;
                if (attempt < 3) {
                    sleepQuietly(1000L * attempt);
                }
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("获取版本信息失败（网络超时或中断）："
                + (last == null || last.getMessage() == null ? "未知错误" : last.getMessage()));
    }

    // ------------------------------------------------------------------- unzip
    private static void extractAdb(File zip, File destDir, Progress p) throws IOException {
        String canonicalRoot = destDir.getCanonicalPath() + File.separator;
        ZipFile z = new ZipFile(zip);
        try {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                checkCanceled(p);
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) {
                    continue;
                }
                String name = e.getName().replace('\\', '/');
                String base = name.substring(name.lastIndexOf('/') + 1);
                if (!isAdbComponent(base)) {
                    continue;
                }
                File out = new File(destDir, base);
                if (!out.getCanonicalPath().startsWith(canonicalRoot)) {
                    throw new IOException("ZIP 条目路径非法：" + name);
                }
                File parent = out.getParentFile();
                if (parent != null) {
                    ensureDir(parent);
                }
                InputStream in = z.getInputStream(e);
                FileOutputStream fos = new FileOutputStream(out);
                try {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                    }
                } finally {
                    fos.close();
                    in.close();
                }
                if ("adb".equals(base) && !isWindows()) {
                    out.setExecutable(true, false);
                }
            }
        } finally {
            z.close();
        }
        notify(p, "adb 解压完成", 95);
    }

    private static boolean isAdbComponent(String base) {
        String n = base.toLowerCase(Locale.ROOT);
        return n.equals("adb") || n.equals("adb.exe")
                || n.equals("adbwinapi.dll") || n.equals("adbwinusbapi.dll");
    }

    // ------------------------------------------------------------------- utils
    private static File envRoot() {
        String home = System.getProperty("user.home", ".");
        if (isWindows()) {
            String local = System.getenv("LOCALAPPDATA");
            File base = local == null || local.length() == 0
                    ? new File(home, "AppData" + File.separator + "Local") : new File(local);
            return new File(base, "MacApkInfo" + File.separator + "env");
        }
        if (isMac()) {
            return new File(home, "Library" + File.separator + "Application Support"
                    + File.separator + "MacApkInfo" + File.separator + "env");
        }
        return new File(home, ".local" + File.separator + "share"
                + File.separator + "MacApkInfo" + File.separator + "env");
    }

    private static boolean looksLikeJar(File file) {
        try {
            ZipFile zip = new ZipFile(file);
            try {
                return zip.size() > 0;
            } finally {
                zip.close();
            }
        } catch (Exception e) {
            return false;
        }
    }

    /** 判断缓存 zip 是否完整可读，避免半截文件被反复解压。 */
    private static boolean looksLikeZip(File file) {
        if (!file.isFile() || file.length() == 0) {
            return false;
        }
        try {
            ZipFile zip = new ZipFile(file);
            try {
                return zip.size() > 0;
            } finally {
                zip.close();
            }
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean deleteTree(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteTree(child);
                }
            }
        }
        return !file.exists() || file.delete();
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean allowedHost(String host) {
        return Arrays.asList("dl.google.com", "api.github.com", "github.com",
                "objects.githubusercontent.com", "github-releases.githubusercontent.com",
                "release-assets.githubusercontent.com", "raw.githubusercontent.com",
                "api.adoptium.net", "ghfast.top", "gh-proxy.com").contains(host);
    }

    private static void smokeTestAdb(String path) throws IOException {
        Process process = new ProcessBuilder(path, "version").redirectErrorStream(true).start();
        boolean exited;
        try {
            exited = process.waitFor(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            throw new IOException("adb 检测被中断");
        }
        if (!exited) {
            process.destroyForcibly();
            throw new IOException("adb version 检测超时");
        }
        if (process.exitValue() != 0) {
            throw new IOException("adb version 检测失败，退出码 " + process.exitValue());
        }
    }

    private static void ensureDir(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("无法创建目录：" + dir.getAbsolutePath());
        }
    }

    private static void checkCanceled(Progress p) throws IOException {
        if (p != null && p.canceled()) {
            throw new CanceledException();
        }
    }

    private static void notify(Progress p, String message, int percent) {
        if (p != null) {
            p.on(message, percent);
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static boolean isMac() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        return os.contains("mac") || os.contains("darwin");
    }
}
