package com.macapkinfo.install;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.prefs.Preferences;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** adb 定位、设备枚举/详情、APK 安装（支持单 APK 与多 APK 容器）。 */
public final class AdbRunner {

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final String PREF_ADB = "adbPath";
    private static volatile Process activeProcess;

    private AdbRunner() {
    }

    public interface LineListener {
        void onLine(String line);
    }

    public static final class Result {
        public boolean ok;
        public boolean timedOut;
        public int exit = -1;
        public String output = "";
        public String message = "";
    }

    public static final class DevicesResult {
        public final List<AdbDevice> devices = new ArrayList<AdbDevice>();
        public boolean ok;
        public String message = "";

        public int onlineCount() {
            int n = 0;
            for (AdbDevice d : devices) {
                if (d.online()) {
                    n++;
                }
            }
            return n;
        }
    }

    public static final class Options {
        public boolean replace = true;
        public boolean downgrade = false;
        public boolean test = false;
        public boolean grant = false;

        public List<String> args() {
            List<String> a = new ArrayList<String>();
            if (replace) {
                a.add("-r");
            }
            if (downgrade) {
                a.add("-d");
            }
            if (test) {
                a.add("-t");
            }
            if (grant) {
                a.add("-g");
            }
            return a;
        }
    }

    /** 待安装的 APK（可能是从 .apks / .xapk 容器解出的多个拆分 APK）。 */
    public static final class Prepared {
        public final List<File> apks = new ArrayList<File>();
        public final Path tempDir;

        Prepared(List<File> apks, Path tempDir) {
            this.apks.addAll(apks);
            this.tempDir = tempDir;
        }

        public boolean multiple() {
            return apks.size() > 1;
        }

        public String describe() {
            StringBuilder sb = new StringBuilder();
            for (File f : apks) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(f.getName());
            }
            return sb.toString();
        }

        public void cleanup() {
            if (tempDir == null) {
                return;
            }
            try {
                Files.walkFileTree(tempDir, new SimpleFileVisitor<Path>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                        Files.deleteIfExists(file);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                        Files.deleteIfExists(dir);
                        return FileVisitResult.CONTINUE;
                    }
                });
            } catch (IOException ignored) {
                // 临时目录清理失败不影响安装结果
            }
        }
    }

    // ------------------------------------------------------------------ adb 定位
    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    public static String configuredAdb() {
        try {
            return Preferences.userNodeForPackage(AdbRunner.class).get(PREF_ADB, "").trim();
        } catch (Exception e) {
            return "";
        }
    }

    public static void setAdbPath(String path) {
        try {
            Preferences prefs = Preferences.userNodeForPackage(AdbRunner.class);
            if (path == null || path.trim().length() == 0) {
                prefs.remove(PREF_ADB);
            } else {
                prefs.put(PREF_ADB, path.trim());
            }
            prefs.flush();
        } catch (Exception ignored) {
            // 无 Preferences 权限时忽略
        }
    }

    public static boolean validAdb(String path) {
        if (path == null || path.trim().length() == 0) {
            return false;
        }
        File f = new File(path.trim());
        if (!f.isFile()) {
            return false;
        }
        String n = f.getName().toLowerCase(Locale.ROOT);
        if (!n.equals("adb") && !n.equals("adb.exe")) {
            return false;
        }
        return isWindows() || f.canExecute();
    }

    /** 依次尝试：用户配置 → SDK 环境变量 → PATH → 各平台默认路径。 */
    public static String findAdb() {
        String configured = configuredAdb();
        if (validAdb(configured)) {
            return configured.trim();
        }
        String exe = isWindows() ? "adb.exe" : "adb";
        String[] envs = {"ANDROID_HOME", "ANDROID_SDK_ROOT", "ANDROID_SDK_PATH"};
        for (String env : envs) {
            String root = System.getenv(env);
            if (root != null && root.length() > 0) {
                String p = new File(new File(root, "platform-tools"), exe).getAbsolutePath();
                if (validAdb(p)) {
                    return p;
                }
            }
        }
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            for (String dir : pathEnv.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
                if (dir.length() == 0) {
                    continue;
                }
                String p = new File(dir.trim(), exe).getAbsolutePath();
                if (validAdb(p)) {
                    return p;
                }
            }
        }
        String home = System.getProperty("user.home", "");
        List<String> candidates = new ArrayList<String>();
        candidates.add(new File(home, "Library/Android/sdk/platform-tools/adb").getAbsolutePath());
        candidates.add(new File(home, "Android/Sdk/platform-tools/adb").getAbsolutePath());
        candidates.add(new File(home, "Android/sdk/platform-tools/adb").getAbsolutePath());
        candidates.add("/usr/bin/adb");
        candidates.add("/usr/local/bin/adb");
        // 双击 .app 启动时 PATH 只有系统默认目录，需覆盖 Homebrew / MacPorts 的常见位置。
        candidates.add("/opt/homebrew/bin/adb");
        candidates.add("/opt/local/bin/adb");
        candidates.add("/opt/android-sdk/platform-tools/adb");
        String localAppData = System.getenv("LOCALAPPDATA");
        if (localAppData != null) {
            candidates.add(new File(localAppData, "Android/Sdk/platform-tools/adb.exe").getAbsolutePath());
        }
        candidates.add(new File(home, "AppData/Local/Android/Sdk/platform-tools/adb.exe").getAbsolutePath());
        candidates.add("C:\\Android\\platform-tools\\adb.exe");
        String programFiles = System.getenv("ProgramFiles");
        if (programFiles != null) {
            candidates.add(new File(programFiles, "Android/android-sdk/platform-tools/adb.exe").getAbsolutePath());
        }
        for (String p : candidates) {
            if (validAdb(p)) {
                return p.trim();
            }
        }
        return null;
    }

    public static String adbHint() {
        return "未找到 adb。请安装 Android SDK Platform-Tools，并在下方手动指定 adb 路径；\n"
                + "常见位置：~/Library/Android/sdk/platform-tools/adb (macOS)、"
                + "%LOCALAPPDATA%\\Android\\Sdk\\platform-tools\\adb.exe (Windows)、"
                + "~/Android/Sdk/platform-tools/adb (Linux)。";
    }

    // ------------------------------------------------------------------- 设备
    public static DevicesResult devices(String adb, LineListener listener) {
        DevicesResult dr = new DevicesResult();
        if (!validAdb(adb)) {
            dr.message = adbHint();
            return dr;
        }
        Result r = exec(Arrays.asList(adb, "devices", "-l"), 20000, listener, false);
        if (!r.ok) {
            dr.message = "adb devices 执行失败: " + (r.message.length() > 0 ? r.message : r.output.trim());
            return dr;
        }
        for (String raw : r.output.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.length() == 0 || line.startsWith("List of") || line.startsWith("*")
                    || line.startsWith("adb ")) {
                continue;
            }
            String[] parts = line.split("\\s+");
            if (parts.length < 2) {
                continue;
            }
            AdbDevice d = new AdbDevice();
            d.serial = parts[0];
            if (parts[1].equals("no") && parts.length > 2 && parts[2].contains("permissions")) {
                d.state = "no permissions";
            } else {
                d.state = parts[1];
            }
            for (int i = 2; i < parts.length; i++) {
                int c = parts[i].indexOf(':');
                if (c <= 0) {
                    continue;
                }
                String k = parts[i].substring(0, c);
                String v = parts[i].substring(c + 1);
                if (k.equals("product")) {
                    d.product = v;
                } else if (k.equals("model")) {
                    d.model = v.replace('_', ' ');
                } else if (k.equals("device")) {
                    d.device = v;
                } else if (k.equals("transport_id")) {
                    d.transportId = v;
                }
            }
            dr.devices.add(d);
            if (listener != null) {
                listener.onLine("  发现 " + d.serial + "  [" + d.stateText() + "]");
            }
        }
        dr.ok = true;
        int online = dr.onlineCount();
        dr.message = dr.devices.isEmpty() ? "未检测到设备"
                : "检测到 " + dr.devices.size() + " 台设备（在线 " + online + " 台）";
        return dr;
    }

    /** 一次 getprop 批量补全设备型号、系统版本、SDK 与 ABI。 */
    public static void fillDetails(String adb, AdbDevice d) {
        if (!d.online() || !validAdb(adb)) {
            return;
        }
        Result r = exec(Arrays.asList(adb, "-s", d.serial, "shell", "getprop"), 15000, null, false);
        if (!r.ok) {
            return;
        }
        Pattern p = Pattern.compile("^\\[([^\\]]+)\\]: \\[(.*)\\]$");
        Map<String, String> props = new HashMap<String, String>();
        for (String line : r.output.split("\\r?\\n")) {
            Matcher m = p.matcher(line.trim());
            if (m.matches()) {
                props.put(m.group(1), m.group(2));
            }
        }
        d.model = firstNonEmpty(props.get("ro.product.model"), d.model);
        d.manufacturer = firstNonEmpty(props.get("ro.product.manufacturer"), d.manufacturer);
        d.brand = firstNonEmpty(props.get("ro.product.brand"), d.brand);
        d.product = firstNonEmpty(props.get("ro.product.name"), d.product);
        d.device = firstNonEmpty(props.get("ro.product.device"), d.device);
        d.androidVersion = firstNonEmpty(props.get("ro.build.version.release"), "");
        d.sdk = firstNonEmpty(props.get("ro.build.version.sdk"), "");
        d.abi = firstNonEmpty(props.get("ro.product.cpu.abi"), "");
        d.abiList = firstNonEmpty(props.get("ro.product.cpu.abilist"), "");
        d.buildId = firstNonEmpty(props.get("ro.build.display.id"), "");
        d.fingerprint = firstNonEmpty(props.get("ro.build.fingerprint"), "");
    }

    public static Result restartServer(String adb, LineListener listener) {
        if (!validAdb(adb)) {
            Result r = new Result();
            r.message = adbHint();
            return r;
        }
        exec(Arrays.asList(adb, "kill-server"), 15000, listener, false);
        return exec(Arrays.asList(adb, "start-server"), 25000, listener, false);
    }

    // ------------------------------------------------------------------- 安装
    /** 单 APK 直接返回；.apks/.xapk 容器解压出全部内部 APK 供 install-multiple 使用。 */
    public static Prepared prepare(File input, LineListener listener) throws IOException {
        if (input == null || !input.isFile()) {
            throw new IOException("待安装文件不存在");
        }
        String name = input.getName().toLowerCase(Locale.ROOT);
        if (name.endsWith(".aab")) {
            throw new IOException("Android App Bundle (.aab) 不能直接安装；请先用 bundletool 生成 .apks，或安装拆分出的 APK");
        }
        ZipFile zip = null;
        try {
            zip = new ZipFile(input);
        } catch (IOException e) {
            throw new IOException("无法作为 APK/ZIP 打开: " + e.getMessage(), e);
        }
        try {
            boolean hasManifest = zip.getEntry("AndroidManifest.xml") != null;
            List<ZipEntry> inner = new ArrayList<ZipEntry>();
            java.util.Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (!e.isDirectory() && e.getName().toLowerCase(Locale.ROOT).endsWith(".apk") && e.getSize() > 0) {
                    inner.add(e);
                }
            }
            if (hasManifest || inner.isEmpty()) {
                return new Prepared(Collections.singletonList(input), null);
            }
            Path dir = Files.createTempDirectory("appviewer-install-");
            List<File> files = new ArrayList<File>();
            int idx = 0;
            for (ZipEntry e : inner) {
                String base = new File(e.getName()).getName();
                File out = dir.resolve(String.format(Locale.ROOT, "%02d_%s", idx++, base)).toFile();
                InputStream in = zip.getInputStream(e);
                FileOutputStream fos = new FileOutputStream(out);
                try {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                    }
                } finally {
                    in.close();
                    fos.close();
                }
                files.add(out);
            }
            Collections.sort(files, new Comparator<File>() {
                public int compare(File a, File b) {
                    boolean ab = a.getName().toLowerCase(Locale.ROOT).contains("base.apk");
                    boolean bb = b.getName().toLowerCase(Locale.ROOT).contains("base.apk");
                    if (ab != bb) {
                        return ab ? -1 : 1;
                    }
                    return a.getName().compareTo(b.getName());
                }
            });
            if (listener != null) {
                listener.onLine("容器 " + input.getName() + " 内提取出 " + files.size() + " 个 APK，将使用 install-multiple 安装");
            }
            return new Prepared(files, dir);
        } finally {
            zip.close();
        }
    }

    public static Result install(String adb, String serial, List<File> apks, Options options, LineListener listener) {
        Result r = new Result();
        if (!validAdb(adb)) {
            r.message = adbHint();
            return r;
        }
        if (apks == null || apks.isEmpty()) {
            r.message = "没有可安装的 APK";
            return r;
        }
        Options opt = options == null ? new Options() : options;
        List<String> cmd = new ArrayList<String>();
        cmd.add(adb);
        if (serial != null && serial.length() > 0) {
            cmd.add("-s");
            cmd.add(serial);
        }
        cmd.add(apks.size() > 1 ? "install-multiple" : "install");
        cmd.addAll(opt.args());
        for (File f : apks) {
            cmd.add(f.getAbsolutePath());
        }
        if (listener != null) {
            listener.onLine("$ " + join(cmd));
        }
        r = exec(cmd, 15L * 60 * 1000, listener, true);
        String lower = r.output.toLowerCase(Locale.ROOT);
        r.ok = r.exit == 0 && lower.contains("success");
        if (!r.ok && r.message.length() == 0) {
            r.message = r.timedOut ? "安装超时（15 分钟）" : failureReason(r);
        }
        if (listener != null) {
            listener.onLine(r.ok ? "✔ 安装成功" : "✘ 安装失败: " + r.message);
        }
        return r;
    }

    /** 中断正在执行的 adb install。 */
    public static void cancel() {
        Process p = activeProcess;
        if (p != null) {
            try {
                p.destroyForcibly();
            } catch (Exception ignored) {
                // 进程可能已结束
            }
        }
    }

    // ------------------------------------------------------------------- 启动
    /**
     * 安装完成后启动应用：先解析 LAUNCHER Activity 用 {@code am start} 精确启动，
     * 老系统解析不到时退回 {@code monkey -p ...}，两种方式都会把输出交给调用方展示。
     */
    public static Result launchApp(String adb, String serial, String pkg, LineListener listener) {
        Result r = new Result();
        if (!validAdb(adb)) {
            r.message = adbHint();
            return r;
        }
        String name = pkg == null ? "" : pkg.trim();
        if (name.length() == 0) {
            r.message = "缺少包名，无法启动应用";
            return r;
        }
        String component = resolveLauncherActivity(adb, serial, name);
        List<String> cmd = new ArrayList<String>();
        cmd.add(adb);
        if (serial != null && serial.length() > 0) {
            cmd.add("-s");
            cmd.add(serial);
        }
        cmd.add("shell");
        if (component != null) {
            cmd.add("am");
            cmd.add("start");
            cmd.add("-W");
            cmd.add("-n");
            cmd.add(component);
        } else {
            cmd.add("monkey");
            cmd.add("-p");
            cmd.add(name);
            cmd.add("-c");
            cmd.add("android.intent.category.LAUNCHER");
            cmd.add("1");
        }
        if (listener != null) {
            listener.onLine("$ " + join(cmd));
        }
        r = exec(cmd, 30000, listener, false);
        String lower = r.output.toLowerCase(Locale.ROOT);
        boolean failed = lower.contains("error:") || lower.contains("does not exist")
                || lower.contains("no activities found") || lower.contains("aborted")
                || lower.contains("unable to resolve intent");
        r.ok = r.exit == 0 && !failed && !r.timedOut;
        if (r.ok) {
            r.message = "应用已启动";
        } else if (r.message.length() == 0) {
            r.message = r.timedOut ? "启动超时（30 秒）" : firstLine(r.output, "启动失败");
        }
        if (listener != null) {
            listener.onLine(r.ok ? "✔ " + r.message : "✘ " + r.message);
        }
        return r;
    }

    /** 查询 MAIN / LAUNCHER Activity，返回 {@code 包名/Activity}；查不到返回 null。 */
    private static String resolveLauncherActivity(String adb, String serial, String pkg) {
        List<String> cmd = new ArrayList<String>();
        cmd.add(adb);
        if (serial != null && serial.length() > 0) {
            cmd.add("-s");
            cmd.add(serial);
        }
        cmd.add("shell");
        cmd.add("cmd");
        cmd.add("package");
        cmd.add("resolve-activity");
        cmd.add("--brief");
        cmd.add("-c");
        cmd.add("android.intent.category.LAUNCHER");
        cmd.add(pkg);
        Result r = exec(cmd, 12000, null, false);
        String[] lines = r.output.split("\\r?\\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String s = lines[i].trim();
            int slash = s.indexOf('/');
            if (slash <= 0 || s.startsWith("priority") || s.startsWith("result")) {
                continue;
            }
            String p = s.substring(0, slash);
            String act = s.substring(slash + 1);
            if (!p.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")) {
                continue;
            }
            if (act.startsWith(".")) {
                act = p + act;
            }
            if (!act.matches("[A-Za-z0-9_.$]+")) {
                continue;
            }
            return p + "/" + act;
        }
        return null;
    }

    private static String firstLine(String text, String fallback) {
        if (text != null) {
            String[] lines = text.split("\\r?\\n");
            // 优先取真正描述错误的行（monkey 失败时会先打印一堆 "bash arg:" 参数回显）
            for (String line : lines) {
                String s = line.trim();
                String lower = s.toLowerCase(Locale.ROOT);
                if (lower.contains("error") || lower.contains("no activities")
                        || lower.contains("does not exist") || lower.contains("unable to resolve")
                        || lower.contains("aborted")) {
                    return clip(s);
                }
            }
            for (String line : lines) {
                String s = line.trim();
                if (s.length() > 0) {
                    return clip(s);
                }
            }
        }
        return fallback;
    }

    private static String clip(String s) {
        return s.length() > 300 ? s.substring(0, 300) : s;
    }

    // ------------------------------------------------------------------- 工具
    private static Result exec(List<String> cmd, long timeoutMs, LineListener listener, boolean track) {
        final Result r = new Result();
        Process p = null;
        ExecutorService pool = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            p = pb.start();
            if (track) {
                activeProcess = p;
            }
            final Process fp = p;
            final LineListener ll = listener;
            final StringBuffer sb = new StringBuffer();
            pool = Executors.newSingleThreadExecutor(new ThreadFactory() {
                public Thread newThread(Runnable runnable) {
                    Thread t = new Thread(runnable, "appviewer-adb-reader");
                    t.setDaemon(true);
                    return t;
                }
            });
            Future<?> future = pool.submit(new Callable<Void>() {
                public Void call() throws Exception {
                    BufferedReader br = new BufferedReader(new InputStreamReader(fp.getInputStream(), UTF8));
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line).append('\n');
                        if (ll != null) {
                            ll.onLine(line);
                        }
                    }
                    return null;
                }
            });
            try {
                future.get(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                future.cancel(true);
                fp.destroyForcibly();
                r.timedOut = true;
            } catch (ExecutionException e) {
                r.message = String.valueOf(e.getCause());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                r.message = "读取输出被中断";
            }
            boolean exited;
            try {
                exited = fp.waitFor(3, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                exited = false;
            }
            r.exit = exited ? fp.exitValue() : -1;
            r.output = sb.toString();
            r.ok = r.exit == 0 && !r.timedOut;
        } catch (IOException e) {
            r.message = e.getClass().getSimpleName() + ": " + e.getMessage();
        } finally {
            if (track) {
                activeProcess = null;
            }
            if (pool != null) {
                pool.shutdownNow();
            }
            if (p != null) {
                try {
                    p.destroy();
                } catch (Exception ignored) {
                }
            }
        }
        return r;
    }

    private static String failureReason(Result r) {
        for (String line : r.output.split("\\r?\\n")) {
            String s = line.trim();
            if (s.length() == 0) {
                continue;
            }
            String up = s.toUpperCase(Locale.ROOT);
            if (up.contains("INSTALL_FAILED") || up.contains("FAILED") || up.contains("ERROR")
                    || up.startsWith("ADB:")) {
                return s.length() > 240 ? s.substring(0, 240) : s;
            }
        }
        String s = r.output.trim();
        if (s.length() > 0) {
            return s.length() > 240 ? s.substring(0, 240) : s.replace('\n', ' ');
        }
        return "安装命令退出码 " + r.exit + (r.timedOut ? "（超时）" : "");
    }

    private static String firstNonEmpty(String a, String b) {
        if (a != null && a.length() > 0) {
            return a;
        }
        return b == null ? "" : b;
    }

    private static String join(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (String s : parts) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(s.indexOf(' ') >= 0 ? "\"" + s + "\"" : s);
        }
        return sb.toString();
    }
}
