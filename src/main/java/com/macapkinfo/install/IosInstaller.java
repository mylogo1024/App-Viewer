package com.macapkinfo.install;

import com.macapkinfo.util.Digests;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * iOS 设备检测与 IPA 安装。
 *
 * <p>优先使用 libimobiledevice 的 {@code idevice_id} / {@code ideviceinfo} / {@code ideviceinstaller}
 * （跨平台，直接安装 .ipa，不要求开发者模式）；未安装时退回 macOS Xcode 15+ 的
 * {@code xcrun devicectl}（需要 iOS 16+ 开发者模式，安装前把 .app 解压到缓存）。</p>
 */
public final class IosInstaller {

    public interface Listener {
        void onLine(String line);
    }

    /** 一台 iOS 设备。 */
    public static final class Device {
        public String udid = "";
        public String name = "";
        public String model = "";
        public String os = "";
        public String build = "";
        public String state = "";
        public boolean connected;

        public String summaryLine() {
            StringBuilder sb = new StringBuilder(name == null || name.length() == 0 ? "iOS 设备" : name);
            if (model != null && model.length() > 0) {
                sb.append(" · ").append(model);
            }
            if (os != null && os.length() > 0) {
                sb.append(" · iOS ").append(os);
            }
            sb.append(" · ").append(udid);
            return sb.toString();
        }
    }

    public static final class DevicesResult {
        public boolean ok;
        public final List<Device> devices = new ArrayList<Device>();
        public String message = "";

        public int connectedCount() {
            int n = 0;
            for (Device d : devices) {
                if (d.connected) {
                    n++;
                }
            }
            return n;
        }
    }

    public static final class Result {
        public boolean ok;
        public boolean stopped;
        public String message = "";
    }

    private static final Pattern DEVICECTL_ROW = Pattern.compile(
            "^(.*?)\\s{2,}([0-9A-Fa-f]{8}-[0-9A-Fa-f]{16})\\s+\\(UDID\\)\\s+(\\S+)\\s+(.*?)\\s+(physical|simulated)\\s*$");

    private static final String[] COMMON_DIRS = {
            "/opt/homebrew/bin", "/usr/local/bin", "/usr/bin", "/bin"
    };

    private static volatile Process current;
    private static volatile boolean cancelRequested;
    private static Boolean devicectlOk;

    private IosInstaller() {
    }

    // ------------------------------------------------------------------- tools
    /** 在 PATH 与常见目录中查找可执行文件。 */
    public static String findTool(String name) {
        if (name == null || name.length() == 0) {
            return null;
        }
        String exe = isWindows() && !name.toLowerCase(Locale.ROOT).endsWith(".exe") ? name + ".exe" : name;
        Set<String> dirs = new LinkedHashSet<String>();
        String path = System.getenv("PATH");
        if (path != null) {
            dirs.addAll(Arrays.asList(path.split(Pattern.quote(File.pathSeparator))));
        }
        dirs.addAll(Arrays.asList(COMMON_DIRS));
        for (String dir : dirs) {
            if (dir == null || dir.length() == 0) {
                continue;
            }
            File f = new File(dir, exe);
            if (f.isFile() && f.canExecute()) {
                return f.getAbsolutePath();
            }
        }
        return null;
    }

    /** xcrun devicectl 是否可用（结果缓存，首次调用会执行一次 xcrun）。 */
    public static synchronized boolean hasDevicectl() {
        if (devicectlOk != null) {
            return devicectlOk.booleanValue();
        }
        String xcrun = findTool("xcrun");
        if (xcrun == null) {
            devicectlOk = Boolean.FALSE;
            return false;
        }
        Cmd c = exec(Arrays.asList(xcrun, "devicectl", "--version"), null, 20000, false);
        devicectlOk = c.exit == 0 ? Boolean.TRUE : Boolean.FALSE;
        return devicectlOk.booleanValue();
    }

    /** 供界面展示的工具状态（可能触发一次 xcrun 检测，勿在 EDT 调用）。 */
    public static String describeTools() {
        String inst = findTool("ideviceinstaller");
        String xcrun = findTool("xcrun");
        StringBuilder sb = new StringBuilder();
        sb.append(inst == null ? "ideviceinstaller: 未找到" : "ideviceinstaller: " + inst);
        sb.append("  ·  ");
        if (xcrun == null) {
            sb.append("xcrun devicectl: 不可用");
        } else if (hasDevicectl()) {
            sb.append("xcrun devicectl: 可用（需 iOS 16+ 开发者模式）");
        } else {
            sb.append("xcrun devicectl: 不可用");
        }
        if (inst == null && !hasDevicectl()) {
            sb.append("\n未找到可用的 iOS 安装工具：macOS 可执行 brew install ideviceinstaller，"
                    + "或安装 Xcode 15+ 使用 devicectl。");
        }
        return sb.toString();
    }

    // ----------------------------------------------------------------- devices
    public static DevicesResult devices(Listener listener) {
        DevicesResult r = new DevicesResult();
        String idTool = findTool("idevice_id");
        String infoTool = findTool("ideviceinfo");
        if (idTool != null) {
            Cmd c = exec(Arrays.asList(idTool, "-l"), listener, 15000, false);
            for (String line : c.lines) {
                String udid = line.trim();
                if (udid.length() < 20 || udid.indexOf(' ') >= 0 || udid.indexOf('\t') >= 0) {
                    continue;
                }
                r.devices.add(readDevice(infoTool, udid));
            }
        }
        if (r.devices.isEmpty()) {
            parseDevicectlList(r, listener);
        }
        for (Device d : r.devices) {
            if (listener != null) {
                listener.onLine("设备: " + d.summaryLine() + " [" + d.state + "]");
            }
        }
        r.ok = r.connectedCount() > 0;
        if (!r.ok) {
            if (r.devices.isEmpty()) {
                r.message = "未检测到 iOS 设备。请用数据线连接 iPhone / iPad，解锁并在手机上点「信任此电脑」。"
                        + (findTool("ideviceinstaller") == null && !hasDevicectl()
                        ? "\n当前也没有可用的安装工具，请先安装 ideviceinstaller 或 Xcode 15+。" : "");
            } else {
                r.message = "检测到 " + r.devices.size() + " 台设备，但没有已连接/已信任的设备。"
                        + "请解锁手机并在弹窗中点「信任」，然后重新刷新。";
            }
        }
        return r;
    }

    private static Device readDevice(String infoTool, String udid) {
        Device d = new Device();
        d.udid = udid;
        d.name = "iPhone / iPad";
        d.state = "已连接";
        d.connected = true;
        if (infoTool == null) {
            return d;
        }
        Cmd c = exec(Arrays.asList(infoTool, "-u", udid), null, 15000, false);
        if (c.exit != 0) {
            d.connected = false;
            d.state = "未配对 / 未信任";
            return d;
        }
        Map<String, String> kv = new HashMap<String, String>();
        for (String line : c.lines) {
            int i = line.indexOf(':');
            if (i > 0) {
                kv.put(line.substring(0, i).trim(), line.substring(i + 1).trim());
            }
        }
        d.name = first(kv.get("DeviceName"), d.name);
        d.model = first(kv.get("ProductType"), "");
        d.os = first(kv.get("ProductVersion"), "");
        d.build = first(kv.get("BuildVersion"), "");
        return d;
    }

    private static void parseDevicectlList(DevicesResult r, Listener listener) {
        if (!hasDevicectl()) {
            return;
        }
        String xcrun = findTool("xcrun");
        if (xcrun == null) {
            return;
        }
        Cmd c = exec(Arrays.asList(xcrun, "devicectl", "list", "devices"), listener, 30000, false);
        for (String line : c.lines) {
            Matcher m = DEVICECTL_ROW.matcher(line);
            if (!m.matches()) {
                continue;
            }
            if (!"physical".equals(m.group(5))) {
                continue;
            }
            String name = m.group(1).trim();
            int split = name.indexOf("  ");
            if (split > 0) {
                name = name.substring(0, split).trim();
            }
            Device d = new Device();
            d.udid = m.group(2);
            d.name = name.length() == 0 ? "iPhone / iPad" : name;
            d.state = m.group(3);
            d.model = m.group(4).trim();
            d.connected = "connected".equalsIgnoreCase(d.state);
            r.devices.add(d);
        }
    }

    // ----------------------------------------------------------------- install
    /** 安装 IPA；listener 会收到完整命令输出。 */
    public static Result install(File ipa, String udid, Listener listener) {
        Result r = new Result();
        if (ipa == null || !ipa.isFile()) {
            r.message = "IPA 文件不存在或不可读";
            return r;
        }
        if (udid == null || udid.length() == 0) {
            r.message = "未指定目标设备";
            return r;
        }
        List<String> failures = new ArrayList<String>();
        cancelRequested = false;

        String installer = findTool("ideviceinstaller");
        if (installer != null) {
            log(listener, "使用 ideviceinstaller 安装: " + installer);
            Cmd c = exec(Arrays.asList(installer, "-u", udid, "install", ipa.getAbsolutePath()),
                    listener, 600000, true);
            if (c.exit == 0 && !containsError(c.lines)) {
                r.ok = true;
                r.message = "安装成功（ideviceinstaller）";
                return r;
            }
            if (isCancelled(c)) {
                r.stopped = true;
                r.message = "安装已停止";
                return r;
            }
            failures.add("ideviceinstaller 失败（退出码 " + c.exit + "）：" + tail(c.lines));
        }

        if (hasDevicectl()) {
            log(listener, "尝试使用 xcrun devicectl 安装 …");
            try {
                File app = extractApp(ipa, listener);
                String xcrun = findTool("xcrun");
                Cmd c = exec(Arrays.asList(xcrun, "devicectl", "device", "install", "app",
                                "--device", udid, app.getAbsolutePath()),
                        listener, 600000, true);
                if (c.exit == 0) {
                    r.ok = true;
                    r.message = "安装成功（devicectl）";
                    return r;
                }
                if (isCancelled(c)) {
                    r.stopped = true;
                    r.message = "安装已停止";
                    return r;
                }
                failures.add("devicectl 失败（退出码 " + c.exit + "）：" + tail(c.lines));
            } catch (Exception e) {
                failures.add("devicectl 准备失败：" + e.getMessage());
            }
        }

        if (failures.isEmpty()) {
            r.message = "未找到可用的 iOS 安装工具。macOS 可执行 brew install ideviceinstaller，"
                    + "或安装 Xcode 15+ 使用 devicectl。";
        } else {
            r.message = join(failures, "\n");
        }
        return r;
    }

    /** 终止当前安装进程。 */
    public static void cancel() {
        cancelRequested = true;
        Process p = current;
        if (p != null) {
            p.destroyForcibly();
        }
    }

    private static boolean isCancelled(Cmd c) {
        return c.cancelled || (!c.timedOut && (c.exit == 137 || c.exit == 143));
    }

    // --------------------------------------------------------------- extraction
    private static File extractApp(File ipa, Listener listener) throws IOException {
        File cache = new File(cacheRoot(), "ios-install-" + cacheKey(ipa).substring(0, 16));
        File marker = new File(cache, ".ready");
        File[] existing = marker.isFile() ? findApps(cache) : new File[0];
        if (existing.length > 0) {
            log(listener, "复用已解压的 .app: " + existing[0].getAbsolutePath());
            return existing[0];
        }
        deleteTree(cache);
        if (!cache.mkdirs()) {
            throw new IOException("无法创建缓存目录: " + cache);
        }
        String ditto = "/usr/bin/ditto";
        if (new File(ditto).canExecute()) {
            log(listener, "解压 IPA（ditto）: " + ipa.getName());
            Cmd c = exec(Arrays.asList(ditto, "-x", "-k", ipa.getAbsolutePath(), cache.getAbsolutePath()),
                    listener, 300000, false);
            if (c.exit != 0) {
                throw new IOException("解压 IPA 失败（退出码 " + c.exit + "）");
            }
        } else {
            log(listener, "解压 IPA（内置 ZIP）: " + ipa.getName());
            unzip(ipa, cache);
        }
        File[] apps = findApps(cache);
        if (apps.length == 0) {
            throw new IOException("IPA 中未找到 Payload/*.app");
        }
        try {
            marker.createNewFile();
        } catch (IOException ignored) {
            // 标记失败不影响安装，只是下次会重新解压
        }
        return apps[0];
    }

    private static File[] findApps(File dir) {
        List<File> out = new ArrayList<File>();
        File payload = new File(dir, "Payload");
        File[] children = payload.listFiles();
        if (children != null) {
            for (File f : children) {
                if (f.isDirectory() && f.getName().endsWith(".app")) {
                    out.add(f);
                }
            }
        }
        return out.toArray(new File[0]);
    }

    private static void unzip(File ipa, File dest) throws IOException {
        ZipFile zip = new ZipFile(ipa);
        try {
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                File out = new File(dest, e.getName());
                String root = dest.getCanonicalPath();
                if (!out.getCanonicalPath().startsWith(root + File.separator)) {
                    continue;
                }
                if (e.isDirectory()) {
                    out.mkdirs();
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null) {
                    parent.mkdirs();
                }
                InputStream in = zip.getInputStream(e);
                try {
                    OutputStream os = new FileOutputStream(out);
                    try {
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            os.write(buf, 0, n);
                        }
                    } finally {
                        os.close();
                    }
                } finally {
                    in.close();
                }
            }
        } finally {
            zip.close();
        }
    }

    private static String cacheKey(File f) {
        String seed = f.getAbsolutePath() + "|" + f.length() + "|" + f.lastModified();
        return Digests.sha1(seed.getBytes(Charset.forName("UTF-8")));
    }

    private static File cacheRoot() {
        String home = System.getProperty("user.home", ".");
        File f;
        if (isMac()) {
            f = new File(home, "Library/Caches/MacApkInfo");
        } else {
            f = new File(System.getProperty("java.io.tmpdir", "."), "MacApkInfo");
        }
        return f;
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) {
            return;
        }
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) {
                deleteTree(c);
            }
        }
        f.delete();
    }

    // ------------------------------------------------------------------ process
    private static final class Cmd {
        int exit = -1;
        boolean cancelled;
        boolean timedOut;
        final List<String> lines = new ArrayList<String>();
    }

    private static Cmd exec(List<String> command, Listener listener, long timeoutMs, boolean cancellable) {
        Cmd r = new Cmd();
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            p = pb.start();
            if (cancellable) {
                current = p;
            }
            final Process proc = p;
            if (timeoutMs > 0) {
                final long timeout = timeoutMs;
                final Cmd result = r;
                Thread watchdog = new Thread(new Runnable() {
                    public void run() {
                        try {
                            if (!proc.waitFor(timeout, TimeUnit.MILLISECONDS)) {
                                result.timedOut = true;
                                proc.destroyForcibly();
                            }
                        } catch (InterruptedException ignored) {
                            // 进程已结束
                        }
                    }
                });
                watchdog.setDaemon(true);
                watchdog.start();
            }
            BufferedReader br = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), Charset.forName("UTF-8")));
            String line;
            while ((line = br.readLine()) != null) {
                r.lines.add(line);
                if (listener != null) {
                    listener.onLine(line);
                }
            }
            r.exit = p.waitFor();
            r.cancelled = cancellable && cancelRequested;
        } catch (Exception e) {
            r.exit = -1;
            String msg = e.getClass().getSimpleName() + ": " + e.getMessage();
            r.lines.add(msg);
            if (listener != null) {
                listener.onLine(msg);
            }
        } finally {
            if (cancellable) {
                current = null;
            }
        }
        return r;
    }

    private static void log(Listener listener, String text) {
        if (listener != null) {
            listener.onLine(text);
        }
    }

    private static boolean containsError(List<String> lines) {
        for (String line : lines) {
            String s = line.toUpperCase(Locale.ROOT);
            if (s.contains("ERROR:") || s.contains("FAILED") || s.contains("FAILURE")) {
                return true;
            }
        }
        return false;
    }

    private static String tail(List<String> lines) {
        if (lines.isEmpty()) {
            return "无输出";
        }
        int from = Math.max(0, lines.size() - 6);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < lines.size(); i++) {
            if (sb.length() > 0) {
                sb.append(" / ");
            }
            sb.append(lines.get(i));
        }
        return sb.toString();
    }

    private static String join(List<String> parts, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (sb.length() > 0) {
                sb.append(sep);
            }
            sb.append(p);
        }
        return sb.toString();
    }

    private static String first(String a, String fallback) {
        return a == null || a.length() == 0 ? fallback : a;
    }

    private static boolean isMac() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }
}
