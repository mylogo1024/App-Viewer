package com.macapkinfo.log;

import com.macapkinfo.install.AdbRunner;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;

/**
 * 实时 logcat 采集器：启动 {@code adb logcat} 持续读取，按级别 / 包名 / 关键字过滤后回调。
 * 日志只保存在内存缓冲区，调用 {@link #close()} 时立即终止进程并清空缓存。
 */
public final class LogcatRunner {

    private static final Charset UTF8 = Charset.forName("UTF-8");
    /** 默认最多缓存的日志条数；界面可调整，1,000,000 条约占用数百 MB 内存。 */
    public static final int MAX_CACHED = 1000000;
    /** 单次会话实际使用的缓存上限（可由界面切换，≤ MAX_CACHED）。 */
    private static volatile int cacheLimit = MAX_CACHED;

    public static int cacheLimit() {
        return cacheLimit;
    }

    public static void setCacheLimit(int limit) {
        cacheLimit = Math.max(1000, Math.min(MAX_CACHED, limit));
    }

    /** 过滤条件：level 为最低级别；pid/包名/keyword 为空表示不过滤。 */
    public static final class Filter {
        public int minLevel = LogEntry.VERBOSE;
        public String packageName = "";
        public String keyword = "";
        /** 是否在关键字匹配时忽略大小写。 */
        public boolean ignoreCase = true;

        public Filter copy() {
            Filter f = new Filter();
            f.minLevel = minLevel;
            f.packageName = packageName;
            f.keyword = keyword;
            f.ignoreCase = ignoreCase;
            return f;
        }

        public boolean isActive() {
            return minLevel > LogEntry.VERBOSE
                    || (packageName != null && packageName.trim().length() > 0)
                    || (keyword != null && keyword.trim().length() > 0);
        }

        public String describe() {
            StringBuilder sb = new StringBuilder();
            sb.append("级别≥").append(LogEntry.LEVELS[Math.min(minLevel, LogEntry.LEVELS.length - 1)]);
            if (packageName != null && packageName.trim().length() > 0) {
                sb.append(" · 包名 ").append(packageName.trim());
            }
            if (keyword != null && keyword.trim().length() > 0) {
                sb.append(" · 关键字 ").append(keyword.trim());
            }
            return sb.toString();
        }
    }

    /** 收到一条通过过滤的日志。 */
    public interface Listener {
        void onEntry(LogEntry entry);

        /** 采集结束（正常退出或被关闭）。 */
        void onEnd(String reason);
    }

    private final String adb;
    private final String serial;
    private final Filter filter;
    private final Listener listener;
    private final LinkedList<LogEntry> cache = new LinkedList<LogEntry>();
    private final List<String> extraPids = new ArrayList<String>();

    private volatile Process process;
    private volatile boolean running;
    private volatile boolean paused;
    private Thread reader;
    private long dropped;

    public LogcatRunner(String adb, String serial, Filter filter, Listener listener) {
        this.adb = adb;
        this.serial = serial;
        this.filter = filter == null ? new Filter() : filter;
        this.listener = listener;
    }

    /**
     * 每次开始采集都先清空设备端缓冲区，再从头跟随输出：
     * 这样重启后不会把上一次的历史日志再灌一遍，旧版本 Android 也能用（不依赖 {@code -T}）。
     */
    public void start() throws IOException {
        if (!AdbRunner.validAdb(adb)) {
            throw new IOException(AdbRunner.adbHint());
        }
        clearDeviceLog(adb, serial);
        paused = false;
        List<String> cmd = new ArrayList<String>();
        cmd.add(adb);
        if (serial != null && serial.length() > 0) {
            cmd.add("-s");
            cmd.add(serial);
        }
        cmd.add("logcat");
        cmd.add("-v");
        cmd.add("threadtime");
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        process = pb.start();
        running = true;
        reader = new Thread(new Runnable() {
            public void run() {
                readLoop();
            }
        }, "appviewer-logcat");
        reader.setDaemon(true);
        reader.start();
    }

    /** 清空设备端日志缓冲区（{@code adb logcat -c}），失败时忽略。 */
    public static void clearDeviceLog(String adb, String serial) {
        if (!AdbRunner.validAdb(adb)) {
            return;
        }
        List<String> cmd = new ArrayList<String>();
        cmd.add(adb);
        if (serial != null && serial.length() > 0) {
            cmd.add("-s");
            cmd.add(serial);
        }
        cmd.add("logcat");
        cmd.add("-c");
        Process p = null;
        try {
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            p.waitFor(2500, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
            // 部分设备 / ROM 不允许清缓冲，忽略即可
        } finally {
            if (p != null) {
                p.destroy();
            }
        }
    }

    /** 暂停：继续读取管道但不入表，避免暂停期间界面与缓存继续膨胀。 */
    public void pause() {
        paused = true;
    }

    public void resume() {
        paused = false;
    }

    public boolean paused() {
        return paused;
    }

    private void readLoop() {
        Process p = process;
        String reason = "logcat 已结束";
        try {
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), UTF8));
            String line;
            while (running && (line = br.readLine()) != null) {
                handle(line);
            }
            if (!running) {
                reason = "已停止采集";
            }
        } catch (IOException e) {
            reason = running ? "读取 logcat 失败: " + e.getMessage() : "已停止采集";
        } finally {
            running = false;
            if (listener != null) {
                listener.onEnd(reason);
            }
        }
    }

    private void handle(String raw) {
        if (paused || raw.length() == 0) {
            return;
        }
        LogEntry e = LogEntry.parse(raw);
        // 缓冲区分隔行不是日志，直接丢弃
        if (e.bufferMarker) {
            return;
        }
        if (!matches(e)) {
            return;
        }
        synchronized (cache) {
            cache.addLast(e);
            while (cache.size() > cacheLimit) {
                cache.removeFirst();
                dropped++;
            }
        }
        if (listener != null) {
            listener.onEntry(e);
        }
    }

    private boolean matches(LogEntry e) {
        if (e.level < filter.minLevel) {
            return false;
        }
        String pkg = filter.packageName == null ? "" : filter.packageName.trim();
        if (pkg.length() > 0 && !matchesPackage(e, pkg)) {
            return false;
        }
        String kw = filter.keyword == null ? "" : filter.keyword.trim();
        if (kw.length() > 0) {
            String hay = e.tag + " " + e.message;
            if (filter.ignoreCase) {
                if (!hay.toLowerCase(Locale.ROOT).contains(kw.toLowerCase(Locale.ROOT))) {
                    return false;
                }
            } else if (!hay.contains(kw)) {
                return false;
            }
        }
        return true;
    }

    /** 包名既可能出现在消息正文里，也可能出现在 tag 中；同时匹配该应用进程 PID 与进程名。 */
    private boolean matchesPackage(LogEntry e, String pkg) {
        String hay = e.tag + " " + e.message;
        String lower = hay.toLowerCase(Locale.ROOT);
        String p = pkg.toLowerCase(Locale.ROOT);
        if (lower.contains(p)) {
            return true;
        }
        // 进程名形如 com.foo:remote / com.foo:push，出现在 ActivityManager 等系统日志的消息里
        if (lower.contains(p + ":") || lower.contains(p + "/")) {
            return true;
        }
        if (e.pid.length() == 0) {
            return false;
        }
        synchronized (extraPids) {
            if (extraPids.contains(e.pid)) {
                return true;
            }
        }
        // 应用可能在本会话开始后才启动（PID 变化），按需补查一次
        if (System.currentTimeMillis() - lastPidLookup > 5000) {
            lastPidLookup = System.currentTimeMillis();
            addPackagePids(pkg);
            synchronized (extraPids) {
                return extraPids.contains(e.pid);
            }
        }
        return false;
    }

    private volatile long lastPidLookup;

    /**
     * 通过 {@code adb shell pidof} 取得应用进程 PID 并加入匹配集合，
     * 使只打了 PID 不打包名的系统日志也能被筛出来。
     */
    public void addPackagePids(String pkg) {
        if (pkg == null || pkg.trim().length() == 0) {
            return;
        }
        for (String pid : pidOf(pkg.trim())) {
            synchronized (extraPids) {
                if (!extraPids.contains(pid)) {
                    extraPids.add(pid);
                }
            }
        }
    }

    private List<String> pidOf(String pkg) {
        List<String> pids = new ArrayList<String>();
        for (String arg : new String[]{"pidof", "pgrep -f"}) {
            List<String> cmd = new ArrayList<String>();
            cmd.add(adb);
            if (serial != null && serial.length() > 0) {
                cmd.add("-s");
                cmd.add(serial);
            }
            cmd.add("shell");
            if (arg.indexOf(' ') > 0) {
                cmd.add(arg.substring(0, arg.indexOf(' ')));
                cmd.add(arg.substring(arg.indexOf(' ') + 1));
            } else {
                cmd.add(arg);
            }
            cmd.add(pkg);
            Process p = null;
            try {
                p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
                BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), UTF8));
                String line = br.readLine();
                if (line != null) {
                    for (String s : line.trim().split("\\s+")) {
                        if (s.matches("\\d+") && !pids.contains(s)) {
                            pids.add(s);
                        }
                    }
                }
                if (!pids.isEmpty()) {
                    break;
                }
            } catch (IOException ignored) {
                // 该方式不可用，尝试下一种
            } finally {
                if (p != null) {
                    p.destroy();
                }
            }
        }
        return pids;
    }

    public boolean running() {
        return running;
    }

    // ------------------------------------------------------- 设备端包名查询

    /**
     * 列出设备上已安装应用的包名。
     *
     * @param thirdPartyOnly true 只返回第三方应用（pm list packages -3）
     */
    public static List<String> listPackages(String adb, String serial, boolean thirdPartyOnly) {
        List<String> cmd = shellCommand(adb, serial);
        cmd.add("pm");
        cmd.add("list");
        cmd.add("packages");
        if (thirdPartyOnly) {
            cmd.add("-3");
        }
        List<String> out = new ArrayList<String>();
        for (String line : runForLines(cmd, 20000)) {
            String s = line.trim();
            if (!s.startsWith("package:")) {
                continue;
            }
            String p = s.substring("package:".length()).trim();
            // 兼容 package:com.foo=123 形式
            int eq = p.indexOf('=');
            if (eq > 0) {
                p = p.substring(0, eq);
            }
            if (p.length() > 0 && !out.contains(p)) {
                out.add(p);
            }
        }
        java.util.Collections.sort(out);
        return out;
    }

    /** 读取当前前台应用的包名，失败返回空串。 */
    public static String currentForegroundPackage(String adb, String serial) {
        List<String> cmd = shellCommand(adb, serial);
        cmd.add("dumpsys");
        cmd.add("activity");
        cmd.add("activities");
        for (String line : runForLines(cmd, 12000)) {
            String s = line.trim();
            if (s.startsWith("mResumedActivity") || s.startsWith("topResumedActivity")) {
                String p = packageFromActivityRecord(s);
                if (p.length() > 0) {
                    return p;
                }
            }
        }
        // 旧版本 / 部分 ROM 用 mCurrentFocus
        List<String> winCmd = shellCommand(adb, serial);
        winCmd.add("dumpsys");
        winCmd.add("window");
        winCmd.add("windows");
        for (String line : runForLines(winCmd, 12000)) {
            String s = line.trim();
            if (s.startsWith("mCurrentFocus") || s.startsWith("mFocusedApp")) {
                String p = packageFromActivityRecord(s);
                if (p.length() > 0) {
                    return p;
                }
            }
        }
        return "";
    }

    /** 从 "ActivityRecord{4df4f40 u0 com.foo/.Main t1}" 中取出 com.foo。 */
    private static String packageFromActivityRecord(String line) {
        int brace = line.indexOf("ActivityRecord{");
        String body = brace >= 0 ? line.substring(brace) : line;
        for (String tok : body.split("[\\s{}]+")) {
            int slash = tok.indexOf('/');
            if (slash <= 0) {
                continue;
            }
            String p = tok.substring(0, slash);
            // 排除 u0 / t3895 这类非包名 token，包名至少含一个点
            if (p.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")) {
                return p;
            }
        }
        return "";
    }

    private static List<String> shellCommand(String adb, String serial) {
        List<String> cmd = new ArrayList<String>();
        cmd.add(adb);
        if (serial != null && serial.length() > 0) {
            cmd.add("-s");
            cmd.add(serial);
        }
        cmd.add("shell");
        return cmd;
    }

    /** 执行命令并按行返回输出（带超时保护）。 */
    private static List<String> runForLines(List<String> cmd, long timeoutMs) {
        List<String> lines = new ArrayList<String>();
        Process p = null;
        try {
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            final Process fp = p;
            final List<String> acc = lines;
            Thread reader = new Thread(new Runnable() {
                public void run() {
                    try {
                        BufferedReader br = new BufferedReader(new InputStreamReader(fp.getInputStream(), UTF8));
                        String line;
                        while ((line = br.readLine()) != null) {
                            synchronized (acc) {
                                acc.add(line);
                            }
                        }
                    } catch (IOException ignored) {
                        // 进程结束时忽略
                    }
                }
            }, "appviewer-shell-reader");
            reader.setDaemon(true);
            reader.start();
            if (!p.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                p.destroyForcibly();
            }
            reader.join(1000);
        } catch (Exception ignored) {
            // 命令不可用时返回已读到的部分
        } finally {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Exception ignored) {
                }
            }
        }
        synchronized (lines) {
            return new ArrayList<String>(lines);
        }
    }

    /**
     * 供界面复用同一套包名匹配语义（含 PID 集合），保证「服务端过滤」与「本地重绘」结果一致。
     */
    public boolean matchesPackagePublic(String pkg, LogEntry e) {
        return matchesPackage(e, pkg);
    }

    public static int indexOfLevel(char c) {
        for (int i = 0; i < LogEntry.LEVELS.length; i++) {
            if (LogEntry.LEVELS[i] == Character.toUpperCase(c)) {
                return i;
            }
        }
        return LogEntry.VERBOSE;
    }

    /** 取出当前缓存快照（用于导出或切换过滤条件后重建视图）。 */
    public List<LogEntry> snapshot() {
        synchronized (cache) {
            return new ArrayList<LogEntry>(cache);
        }
    }

    public int cachedCount() {
        synchronized (cache) {
            return cache.size();
        }
    }

    public long droppedCount() {
        return dropped;
    }

    /** 终止 logcat 进程（含其子进程）并清空内存缓存。 */
    public void close() {
        running = false;
        Process p = process;
        process = null;
        if (p != null) {
            killTree(p);
        }
        synchronized (cache) {
            cache.clear();
        }
        synchronized (extraPids) {
            extraPids.clear();
        }
        dropped = 0;
    }

    /**
     * adb 会派生子进程（adb -> logcat），只 destroy 父进程会留下孤儿进程继续占用管道；
     * 这里逐个销毁子孙进程后再销毁父进程，确保连接真正断开。
     */
    private static void killTree(Process p) {
        killDescendants(p);
        try {
            p.destroy();
        } catch (Exception ignored) {
            // 进程可能已退出
        }
        try {
            if (!p.waitFor(1500, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                p.destroyForcibly();
                p.waitFor(1000, java.util.concurrent.TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
        }
    }

    /**
     * 销毁 p 的全部子孙进程。ProcessHandle 是 Java 9+ API，用反射调用，
     * 这样仍能以 Java 8 为目标编译；Java 8 运行时静默跳过（adb 收到父进程退出后一般会自行结束）。
     */
    private static void killDescendants(Process p) {
        try {
            Object handle = Process.class.getMethod("toHandle").invoke(p);
            java.util.List<Object> kids = new ArrayList<Object>();
            collectChildren(handle, kids);
            for (Object h : kids) {
                h.getClass().getMethod("destroy").invoke(h);
            }
        } catch (Throwable ignored) {
            // Java 8 无 ProcessHandle，忽略
        }
    }

    private static void collectChildren(Object parent, java.util.List<Object> out) {
        try {
            Object stream = parent.getClass().getMethod("children").invoke(parent);
            java.util.Iterator<?> it = (java.util.Iterator<?>) stream.getClass()
                    .getMethod("iterator").invoke(stream);
            java.util.List<Object> kids = new ArrayList<Object>();
            while (it.hasNext()) {
                kids.add(it.next());
            }
            for (Object k : kids) {
                collectChildren(k, out);
                out.add(k);
            }
        } catch (Throwable ignored) {
            // 无子进程或 API 不可用
        }
    }
}
