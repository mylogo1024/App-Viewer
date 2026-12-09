package com.macapkinfo.util;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.prefs.Preferences;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 定位并启动 jadx（图形界面反编译器）打开当前 APK / 类 APK 包。 */
public final class JadxLauncher {

    private static final String PREF_JADX = "jadxPath";
    /** 缓存已定位到的 jadx 路径，避免每次打开都重新扫描 PATH / 常见目录。 */
    private static volatile String cachedPath;
    /** 由本程序启动、仍在运行的 jadx 进程（key = 输入文件绝对路径）。 */
    private static final Map<String, Process> RUNNING = new LinkedHashMap<String, Process>();
    /** 正在启动中的文件，避免连点按钮拉起多个 jadx。 */
    private static final Set<String> STARTING = new java.util.HashSet<String>();

    private JadxLauncher() {
    }

    public static final class Result {
        public boolean ok;
        public String message = "";
        public String command = "";
    }

    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    public static String configured() {
        try {
            return Preferences.userNodeForPackage(JadxLauncher.class).get(PREF_JADX, "").trim();
        } catch (Exception e) {
            return "";
        }
    }

    public static void setPath(String path) {
        cachedPath = null;
        try {
            Preferences prefs = Preferences.userNodeForPackage(JadxLauncher.class);
            if (path == null || path.trim().length() == 0) {
                prefs.remove(PREF_JADX);
            } else {
                prefs.put(PREF_JADX, path.trim());
            }
            prefs.flush();
        } catch (Exception ignored) {
            // 无 Preferences 权限时忽略
        }
    }

    public static boolean valid(String path) {
        if (path == null || path.trim().length() == 0) {
            return false;
        }
        File f = new File(path.trim());
        if (!f.isFile()) {
            return false;
        }
        if (f.getName().toLowerCase(Locale.ROOT).endsWith(".jar")) {
            return looksLikeJar(f);
        }
        if (isWindows()) {
            return true;
        }
        // 非 Windows 下必须真的是可执行脚本/二进制，避免把 PATH 中其它平台的 jadx-gui
        // 当成可用工具（例如 Windows 发行包里的同名 .bat 被误识别）。
        return f.canExecute() && looksRunnable(f);
    }

    private static boolean looksLikeJar(File f) {
        try {
            ZipFile zip = new ZipFile(f);
            try {
                return zip.size() > 0;
            } finally {
                zip.close();
            }
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean looksRunnable(File f) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            int a = in.read();
            int b = in.read();
            int c = in.read();
            int d = in.read();
            if (a == '#' && b == '!') {
                return true;
            }
            if (a == 0x7F && b == 'E' && c == 'L' && d == 'F') {
                return true;
            }
            // Mach-O 32 / 64 / Universal。
            if (a == 0xCE && b == 0xFA && c == 0xED && d == 0xFE) {
                return true;
            }
            if (a == 0xCF && b == 0xFA && c == 0xED && d == 0xFE) {
                return true;
            }
            return a == 0xCA && b == 0xFE && c == 0xBA && d == 0xBE;
        } catch (Exception e) {
            return false;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /**
     * 依次尝试：用户配置 → JADX_HOME → PATH（优先 jadx-gui）→ 各平台常见安装路径 → jadx all-in-one jar。
     * 返回 null 表示未找到。首次定位结果会被缓存。
     */
    public static String find() {
        String cached = cachedPath;
        if (cached != null && valid(cached)) {
            return cached;
        }
        String found = findUncached();
        if (found != null) {
            cachedPath = found;
        }
        return found;
    }

    private static String findUncached() {
        String configured = configured();
        if (valid(configured)) {
            return configured.trim();
        }
        Set<String> roots = new LinkedHashSet<String>();
        String jhome = System.getenv("JADX_HOME");
        if (jhome != null && jhome.length() > 0) {
            roots.add(jhome);
        }
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            for (String dir : pathEnv.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
                if (dir.trim().length() > 0) {
                    roots.add(dir.trim());
                }
            }
        }
        String home = System.getProperty("user.home", "");
        add(roots, new File(home, "jadx"));
        add(roots, new File(home, "Applications"));
        add(roots, new File(home, "dev_environment"));
        add(roots, new File(home, "tools"));
        add(roots, new File(home, "Downloads"));
        add(roots, new File("/opt/jadx"));
        add(roots, new File("/opt/homebrew/bin"));
        add(roots, new File("/usr/local/bin"));
        add(roots, new File("/usr/bin"));
        add(roots, new File("/Applications"));
        add(roots, new File("/Volumes/mac/dev_environment"));
        String programFiles = System.getenv("ProgramFiles");
        if (programFiles != null) {
            add(roots, new File(programFiles, "jadx"));
        }
        String localAppData = System.getenv("LOCALAPPDATA");
        if (localAppData != null) {
            add(roots, new File(localAppData, "Programs"));
        }
        // 扫描上述根目录中的 jadx* 子目录（如 jadx-gui-1.5.6 / jadx-1.4.7）
        Set<String> expanded = new LinkedHashSet<String>();
        for (String root : roots) {
            File r = new File(root);
            if (!r.isDirectory()) {
                continue;
            }
            expanded.add(root);
            File[] children = r.listFiles();
            if (children != null) {
                for (File c : children) {
                    if (c.isDirectory() && c.getName().toLowerCase(Locale.ROOT).startsWith("jadx")) {
                        expanded.add(c.getAbsolutePath());
                        add(expanded, new File(c, "bin"));
                    }
                }
            }
        }
        // 优先 GUI 可执行文件，其次 CLI，最后 all-in-one jar
        String[] guiNames = {"jadx-gui", "jadx-gui.exe", "jadx-gui.bat", "jadx-gui.sh"};
        String[] cliNames = {"jadx", "jadx.exe", "jadx.bat"};
        for (String dir : expanded) {
            File base = new File(dir);
            String hit = firstExisting(base, guiNames);
            if (valid(hit)) {
                return hit;
            }
        }
        for (String dir : expanded) {
            File base = new File(dir);
            String hit = firstExisting(base, cliNames);
            if (valid(hit)) {
                return hit;
            }
        }
        for (String dir : expanded) {
            String jar = firstJarStartingWith(new File(dir), "jadx-gui-");
            if (jar != null) {
                return jar;
            }
        }
        return null;
    }

    private static void add(Set<String> set, File f) {
        if (f != null) {
            set.add(f.getAbsolutePath());
        }
    }

    private static String firstExisting(File dir, String[] names) {
        for (String n : names) {
            File f = new File(dir, n);
            if (f.isFile() && (isWindows() || f.canExecute())) {
                return f.getAbsolutePath();
            }
        }
        return null;
    }

    private static String firstJarStartingWith(File dir, String prefix) {
        File[] files = dir.listFiles();
        if (files == null) {
            return null;
        }
        for (File f : files) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (f.isFile() && n.startsWith(prefix) && n.endsWith("-all.jar")) {
                return f.getAbsolutePath();
            }
        }
        for (File f : files) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (f.isFile() && n.startsWith(prefix) && n.endsWith(".jar")) {
                return f.getAbsolutePath();
            }
        }
        return null;
    }

    /** 用 jadx 打开 APK。若未指定 jadx 路径则自动查找。 */
    public static Result open(File apk) {
        return open(apk, find());
    }

    /** 用指定的 jadx（可执行文件或 all-in-one jar）打开 APK。 */
    public static Result open(File apk, String jadx) {
        Result r = new Result();
        if (apk == null || !apk.isFile()) {
            r.message = "文件不存在: " + apk;
            return r;
        }
        if (!valid(jadx)) {
            r.message = hint();
            return r;
        }
        File target = apk;
        boolean extracted = false;
        try {
            target = prepare(apk);
            extracted = target != apk;
        } catch (IOException e) {
            r.message = "准备 jadx 输入文件失败: " + e.getMessage();
            return r;
        }
        // 优先用发行包里的 jadx-gui-*-all.jar 直接启动：与双击 jar 的行为一致，
        // 也不会带上 bin/jadx-gui 脚本里的 Windows 专用 JVM 参数。
        String launcher = preferJar(jadx.trim());
        String key = target.getAbsolutePath();
        synchronized (RUNNING) {
            pruneDead();
            Process alive = RUNNING.get(key);
            if (alive != null) {
                r.ok = true;
                r.message = "该文件已经由 jadx 打开" + pidText(alive) + "，本次未重复启动。\n"
                        + "如需重新打开，请先点工具栏「关闭 jadx」。";
                return r;
            }
            // 启动确认有 700ms 窗口，连点按钮时用 STARTING 占位，避免同时拉起多个 jadx
            if (STARTING.contains(key)) {
                r.ok = true;
                r.message = "jadx 正在启动该文件，请稍候…";
                return r;
            }
            STARTING.add(key);
        }
        try {
            List<String> cmd = command(launcher, target);
            StringBuilder pretty = new StringBuilder();
            for (String s : cmd) {
                if (pretty.length() > 0) {
                    pretty.append(' ');
                }
                pretty.append(quote(s));
            }
            r.command = pretty.toString();
            File logFile = new File(System.getProperty("java.io.tmpdir", "."),
                    "appviewer-jadx-" + Integer.toHexString(key.hashCode()) + ".log");
            try {
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.redirectErrorStream(true);
                // 必须把 jadx 的输出重定向到文件：如果留在未读取的管道里，
                // jadx 日志/警告写满 64KB 管道缓冲区后会阻塞反编译，表现为"打开特别慢"。
                pb.redirectOutput(ProcessBuilder.Redirect.to(logFile));
                Process process = pb.start();
                // 有些环境（JDK 版本不兼容、jar 损坏）里 jadx 会立即退出，短暂等待后确认，避免误报"已启动"
                try {
                    Thread.sleep(700);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                if (!process.isAlive()) {
                    int exit = -1;
                    try {
                        exit = process.exitValue();
                    } catch (Exception ignored) {
                        // 忽略
                    }
                    String tail = tail(logFile, 4000);
                    r.message = "jadx 启动后立即退出（退出码 " + exit + "）。\n" + r.command
                            + "\n\n输出日志:\n" + (tail.length() == 0 ? "（无输出）" : tail);
                    return r;
                }
                synchronized (RUNNING) {
                    RUNNING.put(key, process);
                }
                r.ok = true;
                r.message = "已启动 jadx" + pidText(process)
                        + (extracted ? "（已从容器中提取 " + target.getName() + "）" : "")
                        + "。\n" + r.command + "\n\njadx 输出日志: " + logFile.getAbsolutePath();
            } catch (IOException e) {
                r.message = "启动 jadx 失败: " + e.getMessage() + "\n命令: " + r.command;
            }
            return r;
        } finally {
            synchronized (RUNNING) {
                STARTING.remove(key);
            }
        }
    }

    /** 读取日志文件末尾，用于把 jadx 的启动失败原因直接呈现给用户。 */
    private static String tail(File f, int maxChars) {
        try {
            byte[] all = java.nio.file.Files.readAllBytes(f.toPath());
            int start = Math.max(0, all.length - maxChars);
            String s = new String(all, start, all.length - start, java.nio.charset.StandardCharsets.UTF_8);
            return s.trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static void pruneDead() {
        Iterator<Map.Entry<String, Process>> it = RUNNING.entrySet().iterator();
        while (it.hasNext()) {
            if (!it.next().getValue().isAlive()) {
                it.remove();
            }
        }
    }

    /** 本程序启动且仍在运行的 jadx 数量。 */
    public static int runningCount() {
        synchronized (RUNNING) {
            pruneDead();
            return RUNNING.size();
        }
    }

    /** 关闭本程序启动的所有 jadx 进程（jadx 窗口可能已经卡住，用进程级终止兜底）。 */
    public static String closeAll() {
        List<Process> targets = new ArrayList<Process>();
        synchronized (RUNNING) {
            pruneDead();
            targets.addAll(RUNNING.values());
            RUNNING.clear();
        }
        if (targets.isEmpty()) {
            return "没有由本程序启动、仍在运行的 jadx。";
        }
        for (Process p : targets) {
            try {
                p.destroy();
            } catch (Exception ignored) {
                // 忽略
            }
        }
        // 先给 jadx 正常退出的机会，仍不退出再强杀，避免窗口卡住关不掉。
        final List<Process> leftovers = targets;
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    Thread.sleep(800);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                for (Process p : leftovers) {
                    if (p.isAlive()) {
                        p.destroyForcibly();
                    }
                }
            }
        }, "appviewer-jadx-closer");
        t.setDaemon(true);
        t.start();
        return "已关闭 " + targets.size() + " 个 jadx 进程。";
    }

    /** 仅用于提示：从 Process.toString() 里取出 pid（JDK 8 没有 Process.pid()）。 */
    private static String pidText(Process p) {
        String s = String.valueOf(p);
        int i = s.indexOf("pid=");
        if (i < 0) {
            return "";
        }
        int j = i + 4;
        while (j < s.length() && Character.isDigit(s.charAt(j))) {
            j++;
        }
        return j > i + 4 ? "（pid " + s.substring(i + 4, j) + "）" : "";
    }

    /** 若给的是发行包里的 bin/jadx-gui 脚本，则改为直接执行同一发行包中的 all-in-one jar。 */
    static String preferJar(String jadx) {
        if (jadx == null || jadx.length() == 0) {
            return jadx;
        }
        File f = new File(jadx);
        String name = f.getName().toLowerCase(Locale.ROOT);
        if (name.endsWith(".jar")) {
            return jadx;
        }
        if (!name.equals("jadx-gui") && !name.equals("jadx-gui.sh") && !name.equals("jadx-gui.bat")) {
            return jadx;
        }
        File bin = f.getParentFile();
        File home = bin == null ? null : bin.getParentFile();
        if (home == null) {
            return jadx;
        }
        String jar = firstJarStartingWith(new File(home, "lib"), "jadx-gui-");
        if (jar == null) {
            jar = firstJarStartingWith(home, "jadx-gui-");
        }
        if (jar == null) {
            jar = firstJarStartingWith(new File(home, "lib"), "jadx-");
        }
        return jar == null ? jadx : jar;
    }

    private static List<String> command(String jadx, File apk) {
        List<String> cmd = new ArrayList<String>();
        String lower = jadx.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".jar")) {
            cmd.add(Association.javaBinary());
            addJvmOptions(cmd);
            cmd.add("-jar");
            cmd.add(jadx);
        } else if (lower.endsWith(".bat")) {
            cmd.add("cmd");
            cmd.add("/c");
            cmd.add(jadx);
        } else {
            cmd.add(jadx);
        }
        cmd.add(apk.getAbsolutePath());
        return cmd;
    }

    /**
     * jadx 发行包脚本里的关键 JVM 参数：默认堆只有物理内存的 1/4，
     * 打开大 APK（多 dex / 数万条目）时容易 GC 抖动甚至 OOM，表现为"又慢又打不开"。
     */
    private static void addJvmOptions(List<String> cmd) {
        cmd.add("-XX:+IgnoreUnrecognizedVMOptions");
        cmd.add("-Xms128M");
        cmd.add("-XX:MaxRAMPercentage=70.0");
        cmd.add("-Dawt.useSystemAAFontSettings=lcd");
        cmd.add("-Dswing.aatext=true");
        cmd.add("-Djava.util.Arrays.useLegacyMergeSort=true");
        cmd.add("-Djdk.util.zip.disableZip64ExtraFieldValidation=true");
        if (javaFeature() >= 9) {
            cmd.add("--add-opens=java.base/java.lang=ALL-UNNAMED");
        }
    }

    private static int javaFeature() {
        String v = System.getProperty("java.specification.version", "1.8");
        try {
            if (v.startsWith("1.")) {
                return Integer.parseInt(v.substring(2));
            }
            int dot = v.indexOf('.');
            return Integer.parseInt(dot < 0 ? v : v.substring(0, dot));
        } catch (Exception e) {
            return 8;
        }
    }

    /**
     * .apks / .zip 这类分包容器无法直接交给 jadx，提取 base.apk（或最大的 APK）到缓存目录。
     * .xapk / .apkm / .aab 由 jadx 原生支持（会合并分包里的 dex），直接传原文件，避免只分析 base.apk。
     */
    private static File prepare(File input) throws IOException {
        String n = input.getName().toLowerCase(Locale.ROOT);
        if (n.endsWith(".xapk") || n.endsWith(".apkm") || n.endsWith(".aab")) {
            return input;
        }
        boolean container = n.endsWith(".apks") || n.endsWith(".zip");
        if (!container) {
            return input;
        }
        ZipFile z = new ZipFile(input);
        try {
            ZipEntry chosen = null;
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String name = e.getName().toLowerCase(Locale.ROOT);
                if (name.endsWith(".apk") && e.getSize() > 0
                        && (name.equals("base.apk") || name.endsWith("/base.apk"))) {
                    chosen = e;
                    break;
                }
            }
            if (chosen == null) {
                en = z.entries();
                long max = -1;
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    if (e.getName().toLowerCase(Locale.ROOT).endsWith(".apk") && e.getSize() > max) {
                        max = e.getSize();
                        chosen = e;
                    }
                }
            }
            if (chosen == null) {
                return input;
            }
            File dir = cacheDir();
            if (!dir.isDirectory() && !dir.mkdirs()) {
                dir = new File(System.getProperty("java.io.tmpdir", "."));
            }
            String key = Integer.toHexString((input.getAbsolutePath() + "|" + input.length() + "|"
                    + input.lastModified() + "|" + chosen.getName()).hashCode());
            String base = new File(chosen.getName()).getName().replaceAll("[^A-Za-z0-9._-]", "_");
            File out = new File(dir, key + "_" + base);
            if (out.isFile() && out.length() > 0
                    && (chosen.getSize() <= 0 || out.length() == chosen.getSize())) {
                return out;
            }
            // 先写 .part 再改名，避免中途中断留下坏文件；稳定路径可让 jadx 复用磁盘反编译缓存。
            File part = new File(dir, key + ".part");
            InputStream in = z.getInputStream(chosen);
            FileOutputStream fos = new FileOutputStream(part);
            try {
                byte[] buf = new byte[64 * 1024];
                int len;
                while ((len = in.read(buf)) > 0) {
                    fos.write(buf, 0, len);
                }
            } finally {
                in.close();
                fos.close();
            }
            if (out.exists() && !out.delete()) {
                out = part;
            } else if (!part.renameTo(out)) {
                out = part;
            }
            cleanupOld(dir, out);
            return out;
        } finally {
            z.close();
        }
    }

    /** 分包容器解包缓存目录：路径稳定，重复打开同一个容器时 jadx 可以命中自己的磁盘缓存。 */
    private static File cacheDir() {
        String home = System.getProperty("user.home", ".");
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (isWindows()) {
            String local = System.getenv("LOCALAPPDATA");
            return new File(local == null ? home : local, "MacApkInfo" + File.separator + "jadx-cache");
        }
        if (os.contains("mac")) {
            return new File(home, "Library/Caches/MacApkInfo/jadx-cache");
        }
        return new File(home, ".cache/MacApkInfo/jadx-cache");
    }

    private static void cleanupOld(File dir, File keep) {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        long cutoff = System.currentTimeMillis() - 7L * 24 * 3600 * 1000;
        for (File f : files) {
            if (!f.equals(keep) && f.isFile() && f.lastModified() < cutoff) {
                if (!f.delete()) {
                    f.deleteOnExit();
                }
            }
        }
    }

    private static String quote(String s) {
        return s.indexOf(' ') >= 0 ? "\"" + s + "\"" : s;
    }

    public static String hint() {
        return "未找到 jadx。请安装 jadx / jadx-gui 后重试：\n"
                + "  · macOS: brew install jadx\n"
                + "  · 或下载 jadx 发行包（含 bin/jadx-gui），解压到任意目录\n"
                + "  · Windows: 解压 jadx 后将 bin 加入 PATH\n"
                + "也可以在「设置 → 依赖环境」中手动指定 jadx-gui 或 jadx-gui-*-all.jar。\n"
                + "当前检测到的候选目录："
                + (configured().length() > 0 ? "已配置=" + configured() : "（未配置）");
    }
}
