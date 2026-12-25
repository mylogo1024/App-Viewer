package com.macapkinfo.util;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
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
 * App Viewer 版本更新：查询 GitHub 最新发行版，按当前平台下载对应安装包并覆盖安装。
 *
 * <p>版本接口直连 GitHub API，失败时回退到镜像；安装包下载复用
 * {@link EnvironmentManager#downloadToFile} 的重试与断点续传能力，镜像下载强制校验官方 SHA-256。</p>
 */
public final class Updater {

    /** 当前程序版本，与 build.sh / build.bat / Info.plist 保持一致。 */
    public static final String VERSION = "1.0.5";

    private static final String REPO = "mylogo1024/App-Viewer";
    private static final String API_PATH = "repos/" + REPO + "/releases/latest";
    private static final String LATEST_API = "https://api.github.com/" + API_PATH;
    /** GitHub API 国内直连常超时，按顺序回退到可用镜像。 */
    private static final String[] API_SOURCES = {
            LATEST_API,
            "https://gh-proxy.com/https://api.github.com/" + API_PATH,
            "https://ghfast.top/https://api.github.com/" + API_PATH
    };
    /** 安装包下载镜像前缀（仅在拿到官方 SHA-256 时启用并强制校验）。 */
    private static final String[] DOWNLOAD_MIRRORS = {
            "https://gh-proxy.com/",
            "https://ghfast.top/"
    };
    private static final String RELEASES_PAGE = "https://github.com/" + REPO + "/releases/latest";
    private static final String PREF_IGNORE_VERSION = "ignoreUpdateVersion";
    private static final Preferences PREFS = Preferences.userNodeForPackage(Updater.class);
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private static final Pattern TAG = Pattern.compile("\"tag_name\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern HTML_URL = Pattern.compile("\"html_url\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern PUBLISHED_AT = Pattern.compile("\"published_at\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern BODY = Pattern.compile("\"body\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
    private static final Pattern ASSET_URL = Pattern.compile("\"browser_download_url\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern ASSET_DIGEST = Pattern.compile("\"digest\"\\s*:\\s*\"(sha256:[0-9a-fA-F]+)\"");
    private static final Pattern VERSION_CHARS = Pattern.compile("(\\d+(?:\\.\\d+)*)");

    private Updater() {
    }

    /** GitHub 最新发行版信息。 */
    public static final class Release {
        public final String version;
        public final String tag;
        public final String pageUrl;
        public final String publishedAt;
        public final String notes;
        public final String assetName;
        public final String assetUrl;
        /** 官方资产 SHA-256（sha256:...），用于校验镜像下载的完整性；无则为 null。 */
        public final String assetDigest;

        Release(String version, String tag, String pageUrl, String publishedAt,
                String notes, String assetName, String assetUrl, String assetDigest) {
            this.version = version;
            this.tag = tag;
            this.pageUrl = pageUrl;
            this.publishedAt = publishedAt;
            this.notes = notes;
            this.assetName = assetName;
            this.assetUrl = assetUrl;
            this.assetDigest = assetDigest;
        }
    }

    /** 当前程序的安装形态与目标路径。 */
    public static final class Target {
        public static final String MAC_APP = "mac-app";
        public static final String WIN_APP = "win-app";
        public static final String JAR = "jar";

        public final String kind;
        public final File path;

        public Target(String kind, File path) {
            this.kind = kind;
            this.path = path;
        }
    }

    /** 查询 GitHub 最新发行版，并匹配适合当前系统的安装包。 */
    public static Release latest() throws IOException {
        String json = readLatestJson();
        Matcher tag = TAG.matcher(json);
        if (!tag.find()) {
            throw new IOException("GitHub 接口未返回版本号");
        }
        String tagName = unescape(tag.group(1));
        String version = normalizeVersion(tagName);
        if (version == null) {
            throw new IOException("无法解析版本号: " + tagName);
        }
        String page = RELEASES_PAGE;
        Matcher html = HTML_URL.matcher(json);
        if (html.find()) {
            page = unescape(html.group(1));
        }
        String published = "";
        Matcher pub = PUBLISHED_AT.matcher(json);
        if (pub.find()) {
            published = unescape(pub.group(1));
        }
        String notes = "";
        Matcher body = BODY.matcher(json);
        if (body.find()) {
            notes = unescape(body.group(1));
        }
        Target target = detectTarget();
        String assetName = target == null ? null : expectedAsset(target);
        String assetUrl = assetName == null ? null : findAsset(json, assetName);
        String assetDigest = assetUrl == null ? null : findAssetDigest(json, assetUrl);
        return new Release(version, tagName, page, published, notes, assetName, assetUrl, assetDigest);
    }

    /** 当前版本与线上不一致（含低于线上）时返回 true。 */
    public static boolean differs(String current, String latest) {
        return compare(current, latest) != 0;
    }

    /** 点分数字版本比较：a > b 返回正数，a < b 返回负数，相等返回 0。 */
    public static int compare(String a, String b) {
        String[] x = splitVersion(a);
        String[] y = splitVersion(b);
        int len = Math.max(x.length, y.length);
        for (int i = 0; i < len; i++) {
            int xi = i < x.length ? parseInt(x[i]) : 0;
            int yi = i < y.length ? parseInt(y[i]) : 0;
            if (xi != yi) {
                return xi > yi ? 1 : -1;
            }
        }
        return 0;
    }

    /** 用户是否选择过忽略该版本。 */
    public static boolean isIgnored(String version) {
        return version != null && version.equals(PREFS.get(PREF_IGNORE_VERSION, ""));
    }

    public static void setIgnored(String version) {
        if (version == null) {
            PREFS.remove(PREF_IGNORE_VERSION);
        } else {
            PREFS.put(PREF_IGNORE_VERSION, version);
        }
    }

    /** 在系统浏览器中打开网页；失败时抛异常，由调用方展示链接。 */
    public static void openUrl(String url) throws IOException {
        try {
            if (java.awt.Desktop.isDesktopSupported()
                    && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
                java.awt.Desktop.getDesktop().browse(new URI(url));
                return;
            }
        } catch (Exception e) {
            throw new IOException("无法打开系统浏览器: " + e.getMessage(), e);
        }
        throw new IOException("当前环境不支持打开浏览器");
    }

    public static String releasesPage() {
        return RELEASES_PAGE;
    }

    /**
     * 下载与当前安装形态匹配的安装包并覆盖安装。
     *
     * @return 面向用户的结果说明
     */
    public static String downloadAndInstall(Release release, EnvironmentManager.Progress progress)
            throws IOException {
        Target target = detectTarget();
        if (target == null) {
            throw new IOException("无法确定当前安装位置，请使用「手动下载」覆盖安装");
        }
        String asset = expectedAsset(target);
        String url = asset == null ? null : findAssetFromUrl(release.assetUrl, asset);
        if (url == null && release.assetUrl != null && release.assetName != null
                && assetKey(release.assetName).equals(assetKey(asset))) {
            url = release.assetUrl;
        }
        if (url == null) {
            throw new IOException("最新发行版中没有适用于当前系统的安装包（" + asset + "），请使用「手动下载」");
        }
        File tmp = Files.createTempDirectory("appviewer-update-").toFile();
        File download = new File(tmp, asset);
        downloadVerified(url, release.assetDigest, download, progress);

        if (Target.MAC_APP.equals(target.kind)) {
            return installMacApp(download, target.path, tmp, progress);
        }
        if (Target.WIN_APP.equals(target.kind)) {
            return installWinApp(download, target.path, tmp, progress);
        }
        return installJar(download, target.path);
    }

    /** 覆盖安装后重启应用；仅在当前进程即将退出时调用。 */
    public static void restart(Target target) throws IOException {
        if (target == null) {
            return;
        }
        if (Target.MAC_APP.equals(target.kind)) {
            new ProcessBuilder("open", "-n", target.path.getAbsolutePath()).start();
        } else if (Target.WIN_APP.equals(target.kind)) {
            // Windows 的覆盖与重启已由延迟替换脚本完成，这里不再重复启动。
            return;
        } else {
            String java = Association.javaBinary();
            new ProcessBuilder(java, "-jar", target.path.getAbsolutePath()).start();
        }
    }

    /** 检测当前运行程序的安装形态与覆盖目标。 */
    public static Target detectTarget() {
        File src = codeSource();
        if (src != null) {
            if (isMac()) {
                File app = findAppBundle(src);
                if (app != null) {
                    return new Target(Target.MAC_APP, app);
                }
            }
            if (isWindows()) {
                File dir = findWinAppDir(src);
                if (dir != null) {
                    return new Target(Target.WIN_APP, dir);
                }
            }
            if (src.isFile() && src.getName().toLowerCase(Locale.ROOT).endsWith(".jar")) {
                return new Target(Target.JAR, src);
            }
        }
        // 无法从 codeSource 判断安装形态时（如从编译目录运行），回退到标准安装位置。
        if (isMac()) {
            File[] candidates = {
                    new File("/Applications/App Viewer.app"),
                    new File(System.getProperty("user.home", "."), "Applications/App Viewer.app")
            };
            for (File c : candidates) {
                if (c.isDirectory()) {
                    return new Target(Target.MAC_APP, c);
                }
            }
        }
        return null;
    }

    /** 当前安装形态应下载的发行版资产文件名。 */
    public static String expectedAsset(Target target) {
        if (target == null) {
            return null;
        }
        if (Target.MAC_APP.equals(target.kind)) {
            return isArm64() ? "AppViewer-mac-arm64.zip" : "AppViewer-mac-x64.zip";
        }
        if (Target.WIN_APP.equals(target.kind)) {
            return "AppViewer-win.zip";
        }
        return "AppViewer.jar";
    }

    // ------------------------------------------------------------------ install
    private static String installMacApp(File zip, File target, File tmp, EnvironmentManager.Progress p)
            throws IOException {
        File unzip = new File(tmp, "unzip");
        if (!unzip.mkdirs()) {
            throw new IOException("无法创建解压目录");
        }
        run(new String[]{"ditto", "-x", "-k", zip.getAbsolutePath(), unzip.getAbsolutePath()}, p);
        File extracted = new File(unzip, "App Viewer.app");
        File launcher = new File(extracted, "Contents/MacOS/App Viewer");
        if (!launcher.isFile()) {
            throw new IOException("更新包中未找到完整的 App Viewer.app");
        }
        run(new String[]{"chmod", "+x", launcher.getAbsolutePath()}, p);

        File backup = new File(target.getParentFile(), ".App Viewer.old-" + System.currentTimeMillis());
        try {
            Files.move(target.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IOException("无法替换旧应用（可能没有写入权限）：" + target.getAbsolutePath(), e);
        }
        try {
            Files.move(extracted.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            try {
                Files.move(backup.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
                // 回滚失败时保留备份目录，用户仍可手工恢复
            }
            throw new IOException("无法安装新应用到 " + target.getAbsolutePath()
                    + "（旧版本已保留在 " + backup.getAbsolutePath() + "）", e);
        }
        // 路径未变，仅需刷新 LaunchServices 缓存；失败不影响安装结果。
        try {
            runQuiet(new String[]{"/System/Library/Frameworks/CoreServices.framework/Frameworks/"
                    + "LaunchServices.framework/Support/lsregister", "-f", target.getAbsolutePath()});
        } catch (Exception ignored) {
            // 忽略注册失败
        }
        deleteQuietly(backup);
        deleteQuietly(tmp);
        return "已将新版 App Viewer 覆盖安装到 " + target.getAbsolutePath();
    }

    private static String installWinApp(File zip, File targetDir, File tmp, EnvironmentManager.Progress p)
            throws IOException {
        File unzip = new File(tmp, "unzip");
        if (!unzip.mkdirs()) {
            throw new IOException("无法创建解压目录");
        }
        unzip(zip, unzip, p);
        File extracted = new File(unzip, "App Viewer");
        if (!new File(extracted, "App Viewer.exe").isFile()) {
            throw new IOException("更新包中未找到完整的 App Viewer.exe");
        }
        // 正在运行的 exe 无法直接覆盖：写一个延迟替换脚本，等当前进程退出后覆盖并重启。
        File bat = new File(tmp, "appviewer-update.bat");
        String script = "@echo off\r\n"
                + "ping -n 3 127.0.0.1 >nul\r\n"
                + "robocopy \"" + extracted.getAbsolutePath() + "\" \"" + targetDir.getAbsolutePath()
                + "\" /MIR /R:3 /W:1 /NFL /NDL /NJH /NJS >nul\r\n"
                + "if exist \"" + new File(targetDir, "App Viewer.exe").getAbsolutePath() + "\" "
                + "start \"\" \"" + new File(targetDir, "App Viewer.exe").getAbsolutePath() + "\"\r\n"
                + "del /q \"%~f0\"\r\n";
        write(bat, script);
        new ProcessBuilder("cmd", "/c", "start", "", "/min", "\"" + bat.getAbsolutePath() + "\"").start();
        return "已下载新版 App Viewer，正在覆盖安装并自动重启…";
    }

    private static String installJar(File downloaded, File target) throws IOException {
        if (!looksLikeJar(downloaded)) {
            throw new IOException("下载的文件不是有效的 jar 包");
        }
        try {
            Files.move(downloaded.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IOException("无法覆盖当前 jar（文件可能被占用或没有写入权限）："
                    + target.getAbsolutePath() + "，请使用「手动下载」", e);
        }
        return "已覆盖更新 " + target.getAbsolutePath();
    }

    // ------------------------------------------------------------------ helpers
    /** 直连 GitHub API 失败时依次回退到镜像，任一成功即返回。 */
    private static String readLatestJson() throws IOException {
        IOException last = null;
        for (String api : API_SOURCES) {
            try {
                return fetchJson(api);
            } catch (IOException e) {
                last = e;
            }
        }
        throw new IOException("获取 GitHub 最新版本失败（直连与镜像均不可用）："
                + (last == null ? "未知错误" : last.getMessage()));
    }

    private static String fetchJson(String api) throws IOException {
        IOException last = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(api).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(12000);
                c.setInstanceFollowRedirects(true);
                c.setRequestProperty("User-Agent", "AppViewer/" + VERSION);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                int code = c.getResponseCode();
                if (code != 200) {
                    throw new IOException("HTTP " + code);
                }
                InputStream in = c.getInputStream();
                StringBuilder sb = new StringBuilder();
                try {
                    BufferedReader br = new BufferedReader(new InputStreamReader(in, UTF8));
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line).append('\n');
                        if (sb.length() > 4 * 1024 * 1024) {
                            throw new IOException("接口返回内容过大");
                        }
                    }
                } finally {
                    in.close();
                }
                String json = sb.toString();
                if (!json.contains("\"tag_name\"")) {
                    throw new IOException("响应不是有效的发行版数据");
                }
                return json;
            } catch (IOException e) {
                last = e;
                if (attempt < 2) {
                    sleepQuietly(600L);
                }
            } finally {
                if (c != null) {
                    c.disconnect();
                }
            }
        }
        throw new IOException(api + ": " + (last == null ? "未知错误" : last.getMessage()));
    }

    /**
     * 下载安装包并校验官方 SHA-256：直连失败或校验不通过时依次尝试镜像，
     * 镜像仅在拿到官方摘要时启用，避免第三方源篡改。
     */
    private static void downloadVerified(String url, String digest, File dest,
                                         EnvironmentManager.Progress progress) throws IOException {
        List<String> sources = new ArrayList<String>();
        sources.add(url);
        boolean hasDigest = digest != null && digest.startsWith("sha256:");
        if (hasDigest && url != null && url.contains("://github.com/")) {
            for (String mirror : DOWNLOAD_MIRRORS) {
                sources.add(mirror + url);
            }
        }
        IOException last = null;
        for (String source : sources) {
            try {
                EnvironmentManager.downloadToFile(source, dest, progress, "更新包", 2);
                if (hasDigest) {
                    String actual = EnvironmentManager.sha256Hex(dest);
                    if (!digest.substring("sha256:".length()).equalsIgnoreCase(actual)) {
                        deleteQuietly(dest);
                        deleteQuietly(new File(dest.getAbsolutePath() + ".part"));
                        last = new IOException("下载文件校验失败（SHA-256 不一致）");
                        continue;
                    }
                }
                return;
            } catch (EnvironmentManager.CanceledException e) {
                throw e;
            } catch (IOException e) {
                last = e;
            }
        }
        throw new IOException("更新包下载失败：" + (last == null ? "未知错误" : last.getMessage()));
    }

    private static String findAsset(String json, String name) {
        Matcher m = ASSET_URL.matcher(json);
        while (m.find()) {
            String url = unescape(m.group(1));
            String decoded = url;
            try {
                decoded = URLDecoder.decode(url, "UTF-8");
            } catch (Exception ignored) {
                // 保持原始 URL
            }
            String base = decoded.substring(decoded.lastIndexOf('/') + 1);
            if (assetKey(base).equals(assetKey(name))) {
                return url;
            }
        }
        return null;
    }

    /** 提取与指定资产 URL 同属一个 asset 对象的官方 sha256 摘要。 */
    private static String findAssetDigest(String json, String assetUrl) {
        Matcher m = ASSET_URL.matcher(json);
        while (m.find()) {
            String url = unescape(m.group(1));
            if (!url.equals(assetUrl)) {
                continue;
            }
            int pos = m.start();
            int depth = 0;
            int start = -1;
            for (int i = pos; i >= 0; i--) {
                char c = json.charAt(i);
                if (c == '}') {
                    depth++;
                } else if (c == '{') {
                    if (depth == 0) {
                        start = i;
                        break;
                    }
                    depth--;
                }
            }
            if (start >= 0) {
                Matcher d = ASSET_DIGEST.matcher(json.substring(start, pos));
                if (d.find()) {
                    return d.group(1);
                }
            }
            return null;
        }
        return null;
    }

    private static String findAssetFromUrl(String url, String expectedName) {
        if (url == null) {
            return null;
        }
        String decoded = url;
        try {
            decoded = URLDecoder.decode(url, "UTF-8");
        } catch (Exception ignored) {
            // 保持原始 URL
        }
        String base = decoded.substring(decoded.lastIndexOf('/') + 1);
        return assetKey(base).equals(assetKey(expectedName)) ? url : null;
    }

    /** 忽略大小写与空格/点/下划线差异，兼容 GitHub 把文件名空格规范化为点的历史发行版。 */
    private static String assetKey(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static String normalizeVersion(String tag) {
        if (tag == null) {
            return null;
        }
        Matcher m = VERSION_CHARS.matcher(tag);
        return m.find() ? m.group(1) : null;
    }

    private static String[] splitVersion(String v) {
        String s = normalizeVersion(v);
        return s == null ? new String[0] : s.split("\\.");
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 解码 JSON 字符串里的常见转义。 */
    private static String unescape(String s) {
        if (s == null || s.indexOf('\\') < 0) {
            return s;
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                if (n == 'n') {
                    sb.append('\n');
                } else if (n == 'r') {
                    sb.append('\r');
                } else if (n == 't') {
                    sb.append('\t');
                } else if (n == '"') {
                    sb.append('"');
                } else if (n == '\\') {
                    sb.append('\\');
                } else if (n == '/') {
                    sb.append('/');
                } else {
                    sb.append(n);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static File codeSource() {
        try {
            return new File(Updater.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (Exception e) {
            return null;
        }
    }

    private static File findAppBundle(File path) {
        File cur = path.getAbsoluteFile();
        for (int i = 0; i < 8 && cur != null; i++) {
            if (cur.isDirectory() && cur.getName().endsWith(".app")) {
                return cur;
            }
            cur = cur.getParentFile();
        }
        return null;
    }

    private static File findWinAppDir(File path) {
        File cur = path.getAbsoluteFile();
        for (int i = 0; i < 6 && cur != null; i++) {
            if (cur.isDirectory() && new File(cur, "App Viewer.exe").isFile()) {
                return cur;
            }
            cur = cur.getParentFile();
        }
        return null;
    }

    private static boolean looksLikeJar(File f) {
        ZipFile z = null;
        try {
            z = new ZipFile(f);
            return z.getEntry("META-INF/MANIFEST.MF") != null;
        } catch (IOException e) {
            return false;
        } finally {
            if (z != null) {
                try {
                    z.close();
                } catch (IOException ignored) {
                    // 忽略
                }
            }
        }
    }

    private static void unzip(File zip, File dest, EnvironmentManager.Progress p) throws IOException {
        String root = dest.getCanonicalPath() + File.separator;
        ZipFile z = new ZipFile(zip);
        try {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                if (p != null && p.canceled()) {
                    throw new EnvironmentManager.CanceledException();
                }
                ZipEntry e = en.nextElement();
                File out = new File(dest, e.getName().replace('\\', '/'));
                if (!out.getCanonicalPath().startsWith(root)) {
                    throw new IOException("ZIP 条目路径非法：" + e.getName());
                }
                if (e.isDirectory()) {
                    if (!out.isDirectory() && !out.mkdirs()) {
                        throw new IOException("无法创建目录：" + out);
                    }
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    throw new IOException("无法创建目录：" + parent);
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
                if (p != null) {
                    p.on("解压更新包…", 0);
                }
            }
        } finally {
            z.close();
        }
    }

    private static void write(File f, String content) throws IOException {
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write(content.getBytes(UTF8));
        } finally {
            out.close();
        }
    }

    private static void run(String[] cmd, EnvironmentManager.Progress p) throws IOException {
        if (p != null) {
            p.on("正在安装更新…", 0);
        }
        Process proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        boolean exited;
        try {
            exited = proc.waitFor(120, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            proc.destroyForcibly();
            throw new IOException("安装命令被中断");
        }
        if (!exited) {
            proc.destroyForcibly();
            throw new IOException("安装命令超时：" + cmd[0]);
        }
        if (proc.exitValue() != 0) {
            BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), UTF8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
            throw new IOException("安装命令失败（" + cmd[0] + "）：" + sb.toString().trim());
        }
    }

    private static void runQuiet(String[] cmd) throws IOException {
        Process proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        try {
            proc.waitFor(15, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            proc.destroy();
        }
    }

    private static void deleteQuietly(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File c : children) {
                    deleteQuietly(c);
                }
            }
        }
        file.delete();
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean isMac() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        return os.contains("mac") || os.contains("darwin");
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static boolean isArm64() {
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        return "aarch64".equals(arch) || "arm64".equals(arch);
    }
}
