package com.macapkinfo;

import com.macapkinfo.install.AdbDevice;
import com.macapkinfo.install.AdbRunner;
import com.macapkinfo.install.IosInstaller;
import com.macapkinfo.log.LogEntry;
import com.macapkinfo.log.LogcatRunner;
import com.macapkinfo.model.ApkInfo;
import com.macapkinfo.model.IpaInfo;
import com.macapkinfo.model.Report;
import com.macapkinfo.parse.ApkAnalyzer;
import com.macapkinfo.parse.IpaAnalyzer;
import com.macapkinfo.ui.MainFrame;
import com.macapkinfo.ui.Theme;
import com.macapkinfo.util.JadxLauncher;
import com.macapkinfo.util.Updater;

import javax.swing.SwingUtilities;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** 入口：GUI / 命令行两种模式。 */
public final class Main {

    private static final String VERSION = "App Viewer " + Updater.VERSION;

    private Main() {
    }

    public static void main(String[] args) {
        boolean cli = false;
        boolean json = false;
        boolean help = false;
        boolean version = false;
        boolean install = false;
        boolean jadx = false;
        String out = null;
        String serial = null;
        String adbPath = null;
        String jadxPath = null;
        boolean logcat = false;
        String logPkg = null;
        String logKeyword = null;
        char logLevel = 'V';
        List<String> files = new ArrayList<String>();

        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if ("--help".equals(a) || "-h".equals(a)) {
                help = true;
            } else if ("--version".equals(a) || "-v".equals(a)) {
                version = true;
            } else if ("--cli".equals(a) || "--text".equals(a)) {
                cli = true;
            } else if ("--json".equals(a)) {
                json = true;
                cli = true;
            } else if ("--install".equals(a)) {
                install = true;
            } else if ("--jadx".equals(a)) {
                jadx = true;
            } else if ("--jadx-path".equals(a)) {
                if (i + 1 < args.length) {
                    jadxPath = args[++i];
                } else {
                    fail("--jadx-path 缺少 jadx 路径");
                    return;
                }
            } else if ("--logcat".equals(a) || "--log".equals(a)) {
                logcat = true;
            } else if ("--log-package".equals(a) || "--pkg".equals(a)) {
                if (i + 1 < args.length) {
                    logPkg = args[++i];
                } else {
                    fail("--log-package 缺少包名");
                    return;
                }
            } else if ("--log-keyword".equals(a) || "--grep".equals(a)) {
                if (i + 1 < args.length) {
                    logKeyword = args[++i];
                } else {
                    fail("--log-keyword 缺少关键字");
                    return;
                }
            } else if ("--log-level".equals(a)) {
                if (i + 1 < args.length) {
                    String v = args[++i].trim();
                    if (v.length() == 0) {
                        fail("--log-level 缺少级别 (V/D/I/W/E/F/A)");
                        return;
                    }
                    logLevel = Character.toUpperCase(v.charAt(0));
                } else {
                    fail("--log-level 缺少级别 (V/D/I/W/E/F/A)");
                    return;
                }
            } else if ("--serial".equals(a) || "-s".equals(a)) {
                if (i + 1 < args.length) {
                    serial = args[++i];
                } else {
                    fail("--serial 缺少设备序列号");
                    return;
                }
            } else if ("--adb".equals(a)) {
                if (i + 1 < args.length) {
                    adbPath = args[++i];
                } else {
                    fail("--adb 缺少 adb 路径");
                    return;
                }
            } else if ("--out".equals(a) || "-o".equals(a)) {
                if (i + 1 < args.length) {
                    out = args[++i];
                } else {
                    fail("--out 缺少输出路径");
                    return;
                }
            } else if (a.startsWith("--")) {
                fail("未知参数: " + a);
                return;
            } else {
                files.add(a);
            }
        }

        if (help) {
            System.out.println(helpText());
            return;
        }
        if (version) {
            System.out.println(VERSION);
            return;
        }
        if (install) {
            if (files.isEmpty()) {
                fail("安装模式需要指定 APK 文件");
                return;
            }
            runInstall(files.get(0), serial, adbPath);
            return;
        }
        if (jadx) {
            if (files.isEmpty()) {
                fail("jadx 模式需要指定 APK 文件");
                return;
            }
            runJadx(files.get(0), jadxPath);
            return;
        }
        if (logcat) {
            runLogcat(serial, adbPath, logPkg, logKeyword, logLevel);
            return;
        }
        if (cli || out != null) {
            if (files.isEmpty()) {
                fail("命令行模式需要指定 APK 文件");
                return;
            }
            runCli(files, json, out);
            return;
        }
        final File initial = files.isEmpty() ? null : new File(files.get(0));
        System.setProperty("apple.awt.application.name", "App Viewer");
        Theme.install();
        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                MainFrame frame = new MainFrame(initial);
                frame.setVisible(true);
                frame.checkEnvironmentOnStartup();
                frame.checkUpdateOnStartup();
            }
        });
    }

    private static void runCli(List<String> files, boolean json, String out) {
        PrintStream ps;
        try {
            ps = new PrintStream(System.out, true, "UTF-8");
        } catch (Exception e) {
            ps = System.out;
        }
        StringBuilder combined = new StringBuilder();
        for (String path : files) {
            File f = new File(path);
            if (!f.isFile()) {
                fail("文件不存在: " + path);
                return;
            }
            try {
                String report;
                if (IpaAnalyzer.isIpa(f)) {
                    IpaInfo info = IpaAnalyzer.analyze(f);
                    report = json ? Report.toJson(info) : Report.toText(info);
                } else {
                    ApkInfo info = ApkAnalyzer.analyze(f);
                    report = json ? Report.toJson(info) : Report.toText(info);
                }
                if (combined.length() > 0) {
                    combined.append('\n');
                }
                combined.append(report);
                ps.print(report);
                ps.flush();
            } catch (Exception e) {
                fail("分析失败 (" + path + "): " + e.getMessage());
                return;
            }
        }
        if (out != null) {
            try {
                Files.write(new File(out).toPath(), combined.toString().getBytes(Charset.forName("UTF-8")));
                ps.println("[已写入] " + new File(out).getAbsolutePath());
            } catch (Exception e) {
                fail("写出报告失败: " + e.getMessage());
            }
        }
    }

    /** 命令行实时日志：阻塞输出到终端，Ctrl+C 结束（进程退出时缓存随之释放）。 */
    private static void runLogcat(String serial, String adbPath, String pkg, String keyword, char level) {
        String adb = adbPath != null ? adbPath : AdbRunner.findAdb();
        if (!AdbRunner.validAdb(adb)) {
            fail(AdbRunner.adbHint());
            return;
        }
        String target = serial;
        if (target == null || target.length() == 0) {
            AdbRunner.DevicesResult dr = AdbRunner.devices(adb, null);
            List<AdbDevice> online = new ArrayList<AdbDevice>();
            for (AdbDevice d : dr.devices) {
                if (d.online()) {
                    online.add(d);
                }
            }
            if (online.isEmpty()) {
                fail("没有在线设备，无法采集日志。");
                return;
            }
            if (online.size() > 1) {
                System.out.println("检测到多台在线设备，请用 --serial 指定：");
                for (AdbDevice d : online) {
                    System.out.println("  " + d.serial + "  " + d.summaryLine());
                }
                System.exit(1);
                return;
            }
            target = online.get(0).serial;
            System.out.println("仅 1 台在线设备，自动选择: " + target);
        }
        LogcatRunner.Filter f = new LogcatRunner.Filter();
        f.minLevel = LogcatRunner.indexOfLevel(level);
        f.packageName = pkg == null ? "" : pkg;
        f.keyword = keyword == null ? "" : keyword;
        final LogcatRunner runner = new LogcatRunner(adb, target, f, new LogcatRunner.Listener() {
            public void onEntry(LogEntry e) {
                System.out.println(e.formatted());
            }

            public void onEnd(String reason) {
                System.err.println("[logcat] " + reason);
            }
        });
        if (f.packageName.length() > 0) {
            runner.addPackagePids(f.packageName);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
            public void run() {
                runner.close();
            }
        }));
        System.out.println("[logcat] 设备=" + target + " 过滤: " + f.describe() + "（Ctrl+C 结束）");
        try {
            runner.start();
        } catch (Exception e) {
            fail("启动 logcat 失败: " + e.getMessage());
            return;
        }
        try {
            while (runner.running()) {
                Thread.sleep(300);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            runner.close();
        }
    }

    private static void runJadx(String path, String jadxPath) {
        File file = new File(path);
        if (!file.isFile()) {
            fail("文件不存在: " + path);
            return;
        }
        if (IpaAnalyzer.isIpa(file)) {
            fail("jadx 不支持 IPA：jadx 只能反编译 Android 的 APK / DEX / AAB；"
                    + "iOS 可执行文件请使用 Hopper / IDA 等 Mach-O 工具。");
            return;
        }
        String jadx = jadxPath != null ? jadxPath : JadxLauncher.find();
        JadxLauncher.Result r = JadxLauncher.open(file, jadx);
        if (r.ok) {
            System.out.println(r.message);
        } else {
            System.err.println(r.message);
            System.exit(1);
        }
    }

    /** 命令行安装 IPA：检测 iOS 设备，单设备自动选择，多设备需 --serial 指定 UDID。 */
    private static void runIosInstall(File ipa, String udid) {
        System.out.println("iOS 安装: 正在检测设备…");
        IosInstaller.DevicesResult dr = IosInstaller.devices(new IosInstaller.Listener() {
            public void onLine(String line) {
                System.out.println(line);
            }
        });
        IosInstaller.Device target = null;
        if (udid != null && udid.length() > 0) {
            for (IosInstaller.Device d : dr.devices) {
                if (d.udid.equals(udid)) {
                    target = d;
                    break;
                }
            }
            if (target == null) {
                fail("未找到 UDID 为 " + udid + " 的 iOS 设备");
                return;
            }
        } else {
            if (dr.connectedCount() == 0) {
                fail(dr.message);
                return;
            }
            if (dr.connectedCount() > 1) {
                System.out.println("检测到多台已连接设备，请用 --serial 指定 UDID：");
                for (IosInstaller.Device d : dr.devices) {
                    if (d.connected) {
                        System.out.println("  " + d.udid + "  " + d.summaryLine());
                    }
                }
                System.exit(1);
                return;
            }
            for (IosInstaller.Device d : dr.devices) {
                if (d.connected) {
                    target = d;
                    break;
                }
            }
            System.out.println("仅 1 台已连接设备，自动选择: " + target.summaryLine());
        }
        if (!target.connected) {
            fail("设备 " + target.udid + " 当前状态为 " + target.state
                    + "，请解锁手机并在弹窗中点「信任此电脑」后重试");
            return;
        }
        System.out.println("目标设备: " + target.summaryLine());
        IosInstaller.Result r = IosInstaller.install(ipa, target.udid, new IosInstaller.Listener() {
            public void onLine(String line) {
                System.out.println(line);
            }
        });
        if (r.ok) {
            System.out.println("安装成功");
        } else {
            System.err.println("安装失败: " + r.message);
            System.exit(1);
        }
    }

    private static void runInstall(String path, String serial, String adbPath) {
        File file = new File(path);
        if (!file.isFile()) {
            fail("文件不存在: " + path);
            return;
        }
        if (IpaAnalyzer.isIpa(file)) {
            runIosInstall(file, serial);
            return;
        }
        String adb = adbPath != null ? adbPath : AdbRunner.findAdb();
        if (!AdbRunner.validAdb(adb)) {
            fail(AdbRunner.adbHint());
            return;
        }
        AdbRunner.LineListener printer = new AdbRunner.LineListener() {
            public void onLine(String line) {
                System.out.println(line);
            }
        };
        AdbRunner.DevicesResult dr = AdbRunner.devices(adb, printer);
        if (!dr.ok) {
            fail("设备检测失败: " + dr.message);
            return;
        }
        AdbDevice target = null;
        if (serial != null && serial.length() > 0) {
            for (AdbDevice d : dr.devices) {
                if (d.serial.equals(serial)) {
                    target = d;
                    break;
                }
            }
            if (target == null) {
                fail("未找到序列号为 " + serial + " 的设备");
                return;
            }
        } else if (dr.onlineCount() == 0) {
            fail("没有在线设备。请确认已连接设备、开启 USB 调试并授权本电脑。");
            return;
        } else if (dr.onlineCount() == 1) {
            for (AdbDevice d : dr.devices) {
                if (d.online()) {
                    target = d;
                    break;
                }
            }
            System.out.println("仅检测到 1 台在线设备，自动选择: " + target.serial);
        } else {
            System.out.println("检测到多台在线设备，请用 --serial 指定目标：");
            for (AdbDevice d : dr.devices) {
                if (d.online()) {
                    System.out.println("  " + d.serial + "  " + d.summaryLine());
                }
            }
            System.exit(1);
            return;
        }
        if (!target.online()) {
            fail("设备 " + target.serial + " 当前状态为 " + target.stateText() + "，无法安装");
            return;
        }
        AdbRunner.fillDetails(adb, target);
        System.out.println("目标设备: " + target.serial + " — " + target.summaryLine());
        AdbRunner.Prepared prepared = null;
        try {
            prepared = AdbRunner.prepare(file, printer);
            System.out.println("待安装: " + prepared.describe()
                    + (prepared.multiple() ? "（多 APK，使用 install-multiple）" : ""));
            AdbRunner.Result r = AdbRunner.install(adb, target.serial, prepared.apks,
                    new AdbRunner.Options(), printer);
            if (r.ok) {
                System.out.println("安装成功");
            } else {
                System.err.println("安装失败: " + r.message);
                System.exit(1);
            }
        } catch (Exception e) {
            fail("安装失败: " + e.getMessage());
        } finally {
            if (prepared != null) {
                prepared.cleanup();
            }
        }
    }

    private static void fail(String message) {
        System.err.println(message);
        System.err.println(helpText());
        System.exit(1);
    }

    private static String helpText() {
        return VERSION + "  —  跨平台 APK / IPA / 类 APK 包信息查看工具（纯 JDK，无第三方依赖）\n"
                + "\n"
                + "用法:\n"
                + "  java -jar AppViewer.jar [文件.apk|文件.ipa]      打开图形界面（带文件时自动分析）\n"
                + "  java -jar AppViewer.jar --cli 文件.apk          输出文本报告（IPA 同理）\n"
                + "  java -jar AppViewer.jar --json 文件.apk         输出 JSON 报告（IPA 同理）\n"
                + "  java -jar AppViewer.jar --json --out r.json 文件.apk\n"
                + "  java -jar AppViewer.jar --install 文件.apk       安装 APK（单设备自动选择）\n"
                + "  java -jar AppViewer.jar --install 文件.ipa       安装 IPA 到 iPhone / iPad\n"
                + "  java -jar AppViewer.jar --install --serial 设备号 --adb /path/adb 文件.apk\n"
                + "  java -jar AppViewer.jar --jadx 文件.apk          用 jadx-gui 打开（自动查找）\n"
                + "  java -jar AppViewer.jar --jadx --jadx-path /path/jadx-gui 文件.apk\n"
                + "  java -jar AppViewer.jar --logcat                 实时日志（单设备自动选择）\n"
                + "  java -jar AppViewer.jar --logcat --pkg com.demo --grep TAG --log-level W\n"
                + "  java -jar AppViewer.jar --help / --version\n"
                + "\n"
                + "选项:\n"
                + "  --cli, --text   终端输出文本报告（不启动 GUI）\n"
                + "  --json          终端输出 JSON 报告（不启动 GUI）\n"
                + "  --out, -o       同时把报告写入指定文件（UTF-8）\n"
                + "  --install       安装 APK（adb）或 IPA（ideviceinstaller / devicectl）\n"
                + "  --serial, -s    指定目标设备：Android 为序列号，iOS 为 UDID；多设备时必须指定\n"
                + "  --adb           指定 adb 可执行文件完整路径\n"
                + "  --jadx          用 jadx-gui 打开 APK（.apks/.xapk 会提取 base.apk）\n"
                + "  --jadx-path     指定 jadx-gui 可执行文件或 jadx-gui-*-all.jar 路径\n"
                + "  --logcat        实时输出设备日志（Ctrl+C 结束）\n"
                + "  --pkg           按应用包名过滤日志\n"
                + "  --grep          按关键字过滤日志（匹配 tag 与正文，忽略大小写）\n"
                + "  --log-level     最低日志级别 V/D/I/W/E/F/A（默认 V）\n"
                + "  -h, --help      显示帮助\n"
                + "  -v, --version   显示版本\n"
                + "\n"
                + "说明:\n"
                + "  · 支持 .apk / .apks / .xapk 等类 APK 分包容器（自动提取 base.apk 分析）\n"
                + "  · 支持 iOS 应用包 .ipa：Info.plist、描述文件与证书、Entitlements、隐私权限、\n"
                + "    Mach-O 架构与 FairPlay 加密、内嵌框架 / 扩展、完整文件清单\n"
                + "  · 安装时容器会自动解出全部分包并用 adb install-multiple 安装\n"
                + "  · adb 自动查找顺序：用户配置 → ANDROID_HOME / ANDROID_SDK_ROOT → PATH → 各平台默认 SDK 路径\n"
                + "  · .aab 清单为 Protobuf 格式，只能解析基础信息，且不能直接安装\n"
                + "  · IPA 不能通过 adb 安装；需要 ideviceinstaller（推荐）或 Xcode 15+ 的 devicectl\n"
                + "  · APK 报告包含：APK 签名 MD5 与签名方式 v1/v2/v3/v3.1/v4、\n"
                + "    权限清单、组件清单、原生库与架构、安装来源与追踪线索、完整文件清单\n";
    }
}
