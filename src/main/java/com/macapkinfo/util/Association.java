package com.macapkinfo.util;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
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
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** 跨平台 .apk / .ipa 文件关联（仅操作当前用户配置，不需要管理员权限）。 */
public final class Association {

    private static final String HOME = System.getProperty("user.home", ".");
    private static final String OS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);

    private Association() {
    }

    public static boolean isWindows() {
        return OS.contains("win");
    }

    public static boolean isMac() {
        return OS.contains("mac") || OS.contains("darwin");
    }

    public static boolean isLinux() {
        return !isWindows() && !isMac();
    }

    public static String currentJar() {
        try {
            File f = new File(Association.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (f.isFile()) {
                return f.getAbsolutePath();
            }
        } catch (Exception ignored) {
            // 回退到默认构建输出
        }
        return new File("dist/AppViewer.jar").getAbsolutePath();
    }

    public static String javaBinary() {
        String exe = isWindows() ? "javaw.exe" : "java";
        File f = new File(System.getProperty("java.home", ""), "bin" + File.separator + exe);
        if (f.isFile()) {
            return f.getAbsolutePath();
        }
        return isWindows() ? "javaw" : "java";
    }

    public static String associate() {
        return associate(null);
    }

    /** @param sample 当前打开的 APK / IPA（仅 macOS 使用，关联成功后会打开它的「显示简介」引导设置默认程序） */
    public static String associate(File sample) {
        if (isWindows()) {
            return associateWindows();
        }
        if (isMac()) {
            return associateMac(defaultAppDir(), sample);
        }
        return associateLinux();
    }

    public static String unassociate() {
        if (isWindows()) {
            return unassociateWindows();
        }
        if (isMac()) {
            return unassociateMac(defaultAppDir());
        }
        Path desktop = Paths.get(HOME, ".local", "share", "applications", "appviewer.desktop");
        boolean ok;
        try {
            ok = Files.deleteIfExists(desktop);
        } catch (IOException e) {
            ok = false;
        }
        return (ok ? "已删除 " + desktop : "未找到 " + desktop)
                + "\n若仍显示为默认程序，请编辑 ~/.config/mimeapps.list 移除 appviewer.desktop，"
                + "或在文件管理器中重新设置 .apk / .ipa 的默认打开方式。";
    }

    public static String helpText() {
        if (isWindows()) {
            return "Windows：写入 HKCU\\Software\\Classes 下的 .apk / .ipa 关联，无需管理员权限。"
                    + "关联后可在 APK / IPA 文件右键选择「打开方式 → App Viewer」，"
                    + "也可在「设置 → 应用 → 默认应用」中把 .apk / .ipa 指定给 App Viewer。";
        }
        if (isMac()) {
            return "macOS：在 ~/Applications 生成 App Viewer.app（AppleScript 小程序，可接收 Finder 双击/拖放的 APK / IPA），"
                    + "声明 APK 与 IPA 的 UTI（public.archive.apk / com.android.package-archive / com.apple.itunes.ipa）"
                    + "并向 LaunchServices 注册。若本机安装了 duti（brew install duti），会自动把 .apk 与 .ipa 的默认打开方式设为 App Viewer；\n"
                    + "注意：macOS 出于安全限制，部分情况下仍需用户在 Finder 手动确认一次："
                    + "右键文件 → 显示简介 → 打开方式选择 App Viewer → 点「全部更改」。"
                    + "程序会在关联成功后尝试自动打开当前文件的「显示简介」窗口；也可把文件拖到 App Viewer.app 图标上直接打开。";
        }
        return "Linux：写入 ~/.local/share/applications/appviewer.desktop 并通过 xdg-mime 设置默认程序。"
                + "部分桌面环境需要在文件管理器中手动确认一次。";
    }

    // --------------------------------------------------------------- Windows
    private static String associateWindows() {
        String javaw = javaBinary();
        String jar = currentJar();
        String command = "\"" + javaw + "\" -jar \"" + jar + "\" \"%1\"";
        List<Result> rs = new ArrayList<Result>();
        boolean ok = true;
        for (String ext : new String[]{"apk", "ipa"}) {
            String cls = "AppViewer." + ext;
            String desc = "apk".equals(ext) ? "APK 包文件 (App Viewer)" : "iOS 应用包 (App Viewer)";
            Result a = run(Arrays.asList("reg", "add", "HKCU\\Software\\Classes\\" + cls,
                    "/ve", "/d", desc, "/f"));
            Result b = run(Arrays.asList("reg", "add", "HKCU\\Software\\Classes\\" + cls + "\\shell\\open\\command",
                    "/ve", "/d", command, "/f"));
            Result c = run(Arrays.asList("reg", "add", "HKCU\\Software\\Classes\\." + ext,
                    "/ve", "/d", cls, "/f"));
            rs.add(a);
            rs.add(b);
            rs.add(c);
            ok = ok && c.ok;
        }
        StringBuilder sb = new StringBuilder("Windows .apk / .ipa 关联命令：\n" + command + "\n\n");
        for (Result r : rs) {
            sb.append(r.ok ? "[成功] " : "[失败] ").append(r.output.trim()).append('\n');
        }
        if (ok) {
            sb.append("\n已完成关联。也可以直接把 APK / IPA 拖入窗口，或使用命令行 java -jar \"")
                    .append(jar).append("\" 文件.apk");
        }
        return sb.toString();
    }

    private static String unassociateWindows() {
        StringBuilder sb = new StringBuilder("Windows 关联已清理。\n");
        for (String ext : new String[]{"apk", "ipa"}) {
            Result a = run(Arrays.asList("reg", "delete", "HKCU\\Software\\Classes\\AppViewer." + ext, "/f"));
            Result b = run(Arrays.asList("reg", "delete", "HKCU\\Software\\Classes\\." + ext, "/ve", "/f"));
            sb.append(a.output).append(b.output);
        }
        return sb.append("\n如果之前手工设置过其他默认程序，请在「设置 → 应用 → 默认应用」中重新指定。").toString();
    }

    // ------------------------------------------------------------------ Linux
    private static String associateLinux() {
        Path dir = Paths.get(HOME, ".local", "share", "applications");
        Path desktop = dir.resolve("appviewer.desktop");
        String content = "[Desktop Entry]\n"
                + "Type=Application\n"
                + "Version=1.0\n"
                + "Name=App Viewer\n"
                + "GenericName=APK / IPA Info Viewer\n"
                + "Comment=APK / IPA / 类 APK 包信息查看工具\n"
                + "Exec=\"" + javaBinary() + "\" -jar \"" + currentJar() + "\" %f\n"
                + "TryExec=" + javaBinary() + "\n"
                + "Icon=utilities-system-monitor\n"
                + "Terminal=false\n"
                + "Categories=Utility;Development;\n"
                + "MimeType=application/vnd.android.package-archive;application/x-ios-app;application/x-itunes-ipa;\n"
                + "NoDisplay=false\n";
        try {
            Files.createDirectories(dir);
            Files.write(desktop, content.getBytes(Charset.forName("UTF-8")));
        } catch (IOException e) {
            return "写入 desktop 文件失败: " + e.getMessage();
        }
        String[] mimes = {
                "application/vnd.android.package-archive",
                "application/x-ios-app",
                "application/x-itunes-ipa"
        };
        StringBuilder result = new StringBuilder();
        for (String mimeType : mimes) {
            Result mime = run(Arrays.asList("xdg-mime", "default", "appviewer.desktop", mimeType));
            result.append(mimeType).append(": ").append(mime.ok ? "成功" : mime.output.trim()).append('\n');
        }
        run(Arrays.asList("update-desktop-database", dir.toString()));
        return "已创建 " + desktop + "\n" + result
                + "\n若文件管理器未立即生效，请右键 .apk / .ipa → 属性 → 打开方式选择 App Viewer。";
    }

    // ------------------------------------------------------------------- macOS
    private static Path defaultAppDir() {
        return Paths.get(HOME, "Applications");
    }

    private static String lsregister() {
        return "/System/Library/Frameworks/CoreServices.framework/Frameworks/"
                + "LaunchServices.framework/Support/lsregister";
    }

    /** 查找 duti（用于把 App Viewer 设为默认打开方式），优先 PATH，其次 Homebrew 默认路径。 */
    private static String findDuti() {
        String path = System.getenv("PATH");
        if (path != null) {
            for (String dir : path.split(java.io.File.pathSeparator)) {
                File f = new File(dir, "duti");
                if (f.isFile() && f.canExecute()) {
                    return f.getAbsolutePath();
                }
            }
        }
        String[] fallback = {"/opt/homebrew/bin/duti", "/usr/local/bin/duti"};
        for (String p : fallback) {
            File f = new File(p);
            if (f.isFile() && f.canExecute()) {
                return p;
            }
        }
        return null;
    }

    /**
     * 通过 duti 把 .apk / .ipa 的默认打开方式设为 App Viewer。
     * 系统把 .apk 识别为 public.archive.apk / com.android.package-archive，
     * .ipa 识别为 com.apple.itunes.ipa，需分别设置。
     * 返回 null 表示本机没有 duti（只能走 Finder 手动设置）。
     */
    private static String setDefaultMac() {
        String duti = findDuti();
        if (duti == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        String[] targets = {
                "public.archive.apk", "com.android.package-archive",
                "com.apple.itunes.ipa"
        };
        boolean any = false;
        for (String target : targets) {
            Result r = run(Arrays.asList(duti, "-s", "com.appviewer.viewer", target, "all"));
            if (r.ok) {
                any = true;
            }
        }
        // LaunchServices 更新是异步的，稍等再验证；未生效时再设置一次。
        sleep(600);
        String apk = defaultHandler(duti, "apk");
        String ipa = defaultHandler(duti, "ipa");
        if (!apk.contains("com.appviewer.viewer") || !ipa.contains("com.appviewer.viewer")) {
            for (String target : targets) {
                run(Arrays.asList(duti, "-s", "com.appviewer.viewer", target, "all"));
            }
            sleep(900);
            apk = defaultHandler(duti, "apk");
            ipa = defaultHandler(duti, "ipa");
        }
        boolean apkOk = apk.contains("com.appviewer.viewer");
        boolean ipaOk = ipa.contains("com.appviewer.viewer");
        sb.append(any ? "默认打开方式设置命令已执行。" : "默认打开方式设置失败。").append('\n');
        sb.append(apkOk ? "验证通过：.apk 默认打开方式已是 App Viewer。"
                : "当前 .apk 默认打开方式: " + apk
                + "\n（若未生效，请在 Finder 中右键 APK → 显示简介 → 打开方式 → 全部更改。）").append('\n');
        sb.append(ipaOk ? "验证通过：.ipa 默认打开方式已是 App Viewer。"
                : "当前 .ipa 默认打开方式: " + ipa
                + "\n（若未生效，请在 Finder 中右键 IPA → 显示简介 → 打开方式 → 全部更改。）");
        return sb.toString();
    }

    private static String defaultHandler(String duti, String ext) {
        Result r = run(Arrays.asList(duti, "-x", ext));
        return r.output == null ? "" : r.output.trim();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String unassociateMac(Path dir) {
        Path app = dir.resolve("App Viewer.app");
        boolean ok = deleteTree(app);
        run(Arrays.asList(lsregister(), "-u", app.toString()));
        StringBuilder sb = new StringBuilder(ok ? "已删除 " + app : "未找到 " + app);
        String duti = findDuti();
        if (duti != null
                && new File("/System/Library/CoreServices/Applications/iOS App Installer.app").isDirectory()) {
            Result r = run(Arrays.asList(duti, "-s", "com.apple.IPAInstaller", "com.apple.itunes.ipa", "all"));
            if (r.ok) {
                sb.append("\n已把 .ipa 默认打开方式恢复为「iOS App Installer」。");
            }
        }
        sb.append("\n如需彻底恢复，请在 Finder 中对 .apk / .ipa 使用「显示简介 → 打开方式」重新选择。");
        return sb.toString();
    }

    /**
     * macOS 下用 AppleScript applet 生成 .app：脚本实现 on open 处理器，Finder 双击或拖放 APK / IPA 时
     * 才能把文件路径传进来；同时声明 UTI，否则新版 macOS 不会把文件关联到该应用。
     */
    private static String associateMac(Path dir, File sample) {
        Path app = dir.resolve("App Viewer.app");
        deleteTree(app);
        Path source = null;
        try {
            Files.createDirectories(dir);
            source = Files.createTempFile("appviewer-applescript-", ".applescript");
            writeUtf8(source, appleScript(currentJar(), javaBinary()));
            Result compile = run(Arrays.asList("osacompile", "-o", app.toString(), source.toString()));
            if (!compile.ok || !Files.exists(app)) {
                return "生成 App Viewer.app 失败（osacompile）: " + compile.output.trim()
                        + "\n请确认系统自带 /usr/bin/osacompile 可用。";
            }
            Path info = app.resolve("Contents/Info.plist");
            String exe = executableFromPlist(readUtf8(info));
            writeUtf8(info, macPlist(exe));
            Path exeFile = app.resolve("Contents/MacOS").resolve(exe);
            run(Arrays.asList("chmod", "+x", exeFile.toString()));
        } catch (IOException e) {
            return "生成 App Viewer.app 失败: " + e.getMessage();
        } finally {
            if (source != null) {
                try {
                    Files.deleteIfExists(source);
                } catch (IOException ignored) {
                }
            }
        }
        Result reg = run(Arrays.asList(lsregister(), "-f", app.toString()));
        StringBuilder sb = new StringBuilder();
        sb.append("已生成 ").append(app).append('\n');
        sb.append("LaunchServices 注册: ").append(reg.ok ? "成功" : reg.output.trim()).append('\n');
        String def = setDefaultMac();
        if (def != null) {
            sb.append(def).append('\n');
        }
        if (sample != null && sample.isFile()) {
            sb.append(showFinderInfo(sample)
                    ? "已尝试打开该文件的 Finder「显示简介」窗口。\n"
                    : "未能自动打开 Finder 简介窗口，请手动右键文件 → 显示简介。\n");
        }
        sb.append('\n').append(helpText()).append('\n')
                .append("\n也可把 APK / IPA 直接拖到 ").append(app).append(" 图标上打开。");
        return sb.toString();
    }

    private static String appleScript(String jar, String javaExe) {
        return "on launchJava(args)\n"
                + "    set javaCmd to quoted form of " + asAppleScriptString(javaExe) + "\n"
                + "    set jarCmd to quoted form of " + asAppleScriptString(jar) + "\n"
                + "    do shell script \"nohup \" & javaCmd & \" -jar \" & jarCmd & \" \" & args"
                + " & \" >/dev/null 2>&1 </dev/null &\"\n"
                + "end launchJava\n"
                + "on run\n"
                + "    launchJava(\"\")\n"
                + "end run\n"
                + "on open (theFiles)\n"
                + "    set argList to \"\"\n"
                + "    repeat with aFile in theFiles\n"
                + "        set argList to argList & \" \" & quoted form of POSIX path of aFile\n"
                + "    end repeat\n"
                + "    launchJava(argList)\n"
                + "end open\n";
    }

    private static String asAppleScriptString(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static String executableFromPlist(String plist) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "<key>CFBundleExecutable</key>\\s*<string>([^<]+)</string>").matcher(plist);
        return m.find() ? m.group(1).trim() : "applet";
    }

    private static String macPlist(String exe) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" "
                + "\"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n"
                + "<plist version=\"1.0\">\n<dict>\n"
                + "  <key>CFBundleDevelopmentRegion</key><string>English</string>\n"
                + "  <key>CFBundleIdentifier</key><string>com.appviewer.viewer</string>\n"
                + "  <key>CFBundleName</key><string>App Viewer</string>\n"
                + "  <key>CFBundleDisplayName</key><string>App Viewer</string>\n"
                + "  <key>CFBundleExecutable</key><string>" + exe + "</string>\n"
                + "  <key>CFBundlePackageType</key><string>APPL</string>\n"
                + "  <key>CFBundleSignature</key><string>aplt</string>\n"
                + "  <key>CFBundleInfoDictionaryVersion</key><string>6.0</string>\n"
                + "  <key>CFBundleShortVersionString</key><string>1.0</string>\n"
                + "  <key>CFBundleVersion</key><string>1.0</string>\n"
                + "  <key>LSMinimumSystemVersion</key><string>10.10</string>\n"
                + "  <key>NSAppleScriptEnabled</key><true/>\n"
                + "  <key>UTImportedTypeDeclarations</key>\n  <array>\n    <dict>\n"
                + "      <key>UTTypeIdentifier</key><string>com.android.package-archive</string>\n"
                + "      <key>UTTypeDescription</key><string>Android Package (APK)</string>\n"
                + "      <key>UTTypeConformsTo</key><array><string>public.data</string>"
                + "<string>public.archive</string></array>\n"
                + "      <key>UTTypeTagSpecification</key><dict>\n"
                + "        <key>public.filename-extension</key><array>"
                + "<string>apk</string><string>apks</string><string>xapk</string><string>aab</string></array>\n"
                + "      </dict>\n"
                + "    </dict>\n  </array>\n"
                + "  <key>CFBundleDocumentTypes</key>\n  <array>\n    <dict>\n"
                + "      <key>CFBundleTypeName</key><string>Android Package (APK)</string>\n"
                + "      <key>CFBundleTypeRole</key><string>Viewer</string>\n"
                + "      <key>LSHandlerRank</key><string>Owner</string>\n"
                + "      <key>LSItemContentTypes</key><array>"
                + "<string>com.android.package-archive</string>"
                + "<string>public.archive.apk</string></array>\n"
                + "      <key>CFBundleTypeExtensions</key><array>"
                + "<string>apk</string><string>apks</string><string>xapk</string><string>aab</string></array>\n"
                + "    </dict>\n    <dict>\n"
                + "      <key>CFBundleTypeName</key><string>iOS App Package (IPA)</string>\n"
                + "      <key>CFBundleTypeRole</key><string>Viewer</string>\n"
                + "      <key>LSHandlerRank</key><string>Owner</string>\n"
                + "      <key>LSItemContentTypes</key><array>"
                + "<string>com.apple.itunes.ipa</string></array>\n"
                + "      <key>CFBundleTypeExtensions</key><array>"
                + "<string>ipa</string></array>\n"
                + "    </dict>\n  </array>\n"
                + "</dict>\n</plist>\n";
    }

    /** 打开示例 APK / IPA 的 Finder「显示简介」窗口，引导用户手动确认默认打开方式。 */
    private static boolean showFinderInfo(File file) {
        String script = "tell application \"Finder\"\n"
                + "    activate\n"
                + "    open information window of (POSIX file "
                + asAppleScriptString(file.getAbsolutePath())
                + " as alias)\n"
                + "end tell\n";
        Path tmp = null;
        try {
            tmp = Files.createTempFile("appviewer-finder-", ".applescript");
            writeUtf8(tmp, script);
            return run(Arrays.asList("osascript", tmp.toString())).ok;
        } catch (IOException e) {
            return false;
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static String readUtf8(Path p) throws IOException {
        return new String(Files.readAllBytes(p), Charset.forName("UTF-8"));
    }

    private static void writeUtf8(Path p, String content) throws IOException {
        Files.write(p, content.getBytes(Charset.forName("UTF-8")));
    }

    // ------------------------------------------------------------------ utils
    private static boolean deleteTree(Path root) {
        if (!Files.exists(root)) {
            return false;
        }
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                    Files.delete(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static Result run(List<String> cmd) {
        Result r = new Result();
        Process proc = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            proc = pb.start();
            BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(),
                    Charset.forName("UTF-8")));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
            if (!proc.waitFor(20, TimeUnit.SECONDS)) {
                proc.destroyForcibly();
                sb.append("(命令超时)\n");
            }
            r.output = sb.toString();
            try {
                r.ok = proc.exitValue() == 0;
            } catch (Exception ignored) {
                r.ok = false;
            }
        } catch (Exception e) {
            r.output = e.getClass().getSimpleName() + ": " + e.getMessage();
            r.ok = false;
        } finally {
            if (proc != null) {
                proc.destroy();
            }
        }
        return r;
    }

    private static final class Result {
        boolean ok;
        String output = "";
    }
}
