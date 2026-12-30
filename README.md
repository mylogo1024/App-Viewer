# App Viewer

一个跨平台的 **APK / IPA / 类 APK 包信息查看工具**。纯 Java 实现（JDK 8+，零第三方依赖），可编译为直接运行的 JAR，在 **macOS / Windows / Linux** 上使用。

![App Viewer 主界面](picture/image.png)

*主界面：顶部工具栏、APK / IPA 概览与功能一览。*

它在 APK Helper 这类工具的基础上补全了：

| 能力 | 说明 |
| --- | --- |
| 基础信息 | 包名、应用名称、版本名、内部版本号 `versionCode`、Min/Target/Compile/Max SDK、平台构建版本、安装位置、sharedUserId、调试/备份/明文流量等标志 |
| iOS 应用包 | 读取 `.ipa` 的 `Payload/*.app/Info.plist`：Bundle ID、名称、版本名、构建号、最低 iOS、设备族、可执行文件、平台、Xcode/SDK 构建信息、Swift 运行时与 `SC_Info` 标记 |
| IPA 签名与描述文件 | `embedded.mobileprovision` 类型（企业 / Ad Hoc / 开发 / App Store）、描述文件名称、App ID、Team ID / 名称、创建与过期时间、授权设备数、`get-task-allow`；证书 Subject / 颁发者 / 有效期 / SHA-1 / SHA-256 / 公钥 |
| IPA 权限与结构 | Entitlements 授权项、`NS*UsageDescription` 隐私权限（按高/中/低敏感度分级）、Mach-O 架构与 FairPlay 加密（cryptid）、内嵌框架 / 动态库 / App 扩展、ATS、URL Scheme、后台模式 |
| 应用图标 | 按密度择优选取最高分辨率图标；支持自适应图标（adaptive-icon）两层合成与 vector drawable 渲染，WebP 在 macOS 上自动转码显示 |
| 文件摘要 | **文件 MD5**（APK / IPA 文件本身的 MD5，用于校验下载包完整性）、签名 MD5（APK 签名证书指纹）、签名方式、大小、ZIP 条目数、压缩率、**zipalign 4 字节对齐状态** |
| 证书指纹 | **证书 MD5、SHA-1、SHA-256**（对 X.509 证书 DER 编码计算，冒号分隔显示），Subject / Issuer / 序列号 / 有效期 / 签名算法 / 公钥位数 |
| 签名方案 | **v1 / v2 / v3 / v3.1 / v4** 总览表，含最低 Android 版本、证据、签名者 SDK 范围、证书链与跨方案证书一致性 |
| 权限清单 | `uses-permission`、`uses-permission-sdk-23`、自定义 `permission`、权限组/权限树；含危险权限、特殊/高敏感权限分级与中文说明、`maxSdkVersion` |
| 组件清单 | Activity / Activity-Alias / Service / Receiver / Provider / Instrumentation；导出状态、权限、Intent-Filter、authorities、启动入口、风险提示 |
| 原生库与架构 | ABI 汇总、每个 `.so` 的大小/压缩方式、ELF 位数与 `e_machine` 架构、ABI 目录与 ELF 是否匹配、64 位适配提示、**16 KB 页对齐检测**（解析 ELF `PT_LOAD` 的 `p_align`，判定 Android 15+ 16 KB 页面兼容性） |
| 安装来源与追踪 | Source Stamp 来源印章、外部 v4 `.idsig`、META-INF / assets 渠道标记、清单渠道 meta-data、归因/统计/推送/广告 SDK、OAID 设备标识、加固壳、JAR 构建与签名环境 |
| 安装到设备 | **Android**：自动检测 adb 设备与型号/系统版本/ABI，一台设备直接显示并自动选中，多台列出可选；支持 `.apks/.xapk` 多 APK 安装，可「安装到选中设备」或「安装并启动应用」。**iOS**：自动检测 iPhone / iPad，使用 `ideviceinstaller` 或 Xcode 15+ `devicectl` 安装 IPA；两者均有常驻结果条（成功/失败/停止 + 设备/应用/耗时）与实时日志 |
| 实时日志 | 仿 Android Studio Logcat 的实时日志：**按应用包名 + 关键字 + 级别筛选**，彩色分级表格、暂停/继续、清除、自动尾行、首行固定、按列宽自动换行、双击 Tag 聚焦；**日志可另存为** `.txt/.log`（可选当前筛选 / 全部缓存 / 选中行）；默认缓存上限 **100 万条**（可切换），日志仅驻留内存，**关闭标签或退出程序自动清理缓存** |
| 使用 jadx 打开 | 自动查找 `jadx-gui` 并用其反编译当前 APK（支持 `.apks/.xapk/.apkm` 容器，自动提取 `base.apk` 并复用缓存）；同一文件不重复启动，堆内存按官方脚本设置，可直接「关闭 jadx」 |
| 其它 | 完整 ZIP 条目清单、文本 / JSON 报告导出、剪贴板摘要（含「复制包名」）、窗口置顶、单文件拖拽、跨平台 `.apk` / `.ipa` 文件关联、命令行模式 |

> 信息查看部分只做**静态分析**：不执行 APK / IPA、不联网、不修改被分析文件；安装功能通过 `adb` 完成（仅 Android），jadx 打开功能需要 `jadx`（仅 Android）。两者可由本软件自动下载并配置，也可手动指定路径。

---

## 1. 环境要求

- **完全不需要安装 Java**：构建产物 `dist/App Viewer.app`（macOS）或 `dist\App Viewer\App Viewer.exe`（Windows）是自带 Java 运行时的独立应用，双击即可运行，可直接分发给没有 Java 的电脑
- 只有直接运行 `dist/AppViewer.jar`，或通过 `run.sh` / `App Viewer.command` / `run.bat` 启动时才依赖系统 Java；此时若系统没有 Java，脚本会自动从 Adoptium 官方源下载 JDK 17 到 `runtime/` 并直接使用，已安装 Java 8+ 时优先使用系统 Java
- 手动构建仍需 JDK 8 或更高版本（编译目标为 Java 8 字节码）；生成自带运行时的应用包需要 JDK 14+ 自带的 `jpackage`，没有则自动跳过、只产出 jar
- 不需要 Maven / Gradle / Android SDK / aapt / apksigner / apkanalyzer / 任何第三方库
- **仅 Android 安装功能**需要本机有 `adb`（Android SDK Platform-Tools）；信息查看不依赖 adb
- **仅 iOS 安装功能**需要 `ideviceinstaller`（libimobiledevice，推荐）或 macOS 上的 Xcode 15+（`xcrun devicectl`）；信息查看不依赖它们
- **仅 jadx 打开功能**需要本机有 `jadx` / `jadx-gui`（如 `brew install jadx`，或下载 jadx 发行包）；其它功能不依赖 jadx
- **仅实时日志功能**需要本机有 `adb` 和一台处于 `device` 状态的设备；与安装功能共用 adb 自动查找逻辑
- 启动时会检测外部依赖；若缺少 `adb` / `jadx`，可一键从官方来源自动下载并配置，也可在「设置 → 依赖环境」手动指定路径或重新下载。下载文件保存在本软件私有目录，不污染系统 PATH。首次提示里可勾选「以后启动时自动下载并配置」，之后启动直接补齐不再询问；安装 / 实时日志发现缺 adb 时也会直接弹出「立即下载并配置」入口
- 程序改名为 App Viewer 后，已下载依赖的私有目录与 Java 包名仍沿用 `MacApkInfo` 旧名，以便升级后继续复用已有 adb / jadx，无需重新下载
- jadx 发行包约 70 MB：网络中断会自动重试并断点续传；官方直连不可用时会尝试镜像源，且只接受与 GitHub 官方 SHA-256 一致的文件
- iOS 工具（`ideviceinstaller` / Xcode `devicectl`）只做检测与手动配置提示，暂不支持自动下载

AXML、resources.arsc、PKCS#7 证书、APK Signing Block、ELF 头、XML / 二进制 plist、Mach-O 头解析全部由项目内置代码实现。

## 2. 构建

```bash
# macOS / Linux
./build.sh

# Windows
build.bat
```

产物：
- `dist/AppViewer.jar`：含 `Main-Class` 清单，可直接 `java -jar` 运行
- `dist/App Viewer.app`（macOS）/ `dist\App Viewer\App Viewer.exe`（Windows）：自带 Java 运行时的应用包，双击即可运行，不需要目标电脑安装 Java。构建时用 `jlink` 生成精简运行时（去调试信息、常量字符串共享），应用约 50 MB，压缩成 zip 分发约 19 MB
- 应用包跟随构建机器：Apple Silicon 上构建出 arm64 版，Intel Mac 上构建出 x64 版；Windows 版需在 Windows 上构建
- GitHub Release 同时提供 macOS 两个架构的独立应用包：`AppViewer-mac-arm64.zip`（Apple Silicon）与 `AppViewer-mac-x64.zip`（Intel），按自己电脑的芯片下载即可；Windows 版为 `AppViewer-win.zip`，跨平台 JAR 为 `AppViewer.jar`（旧版 v1.0.2 资产名中的空格被 GitHub 转为点，如 `App.Viewer-mac-arm64.zip`，自动更新已兼容）

## 3. 运行

```bash
# 推荐：直接双击应用包（无需安装 Java，也不需要终端）
open "dist/App Viewer.app"                       # macOS，或 Finder 双击
start "" "dist\App Viewer\App Viewer.exe"                 # Windows，双击

# 通用（需要 Java；脚本会自动准备）
java -jar dist/AppViewer.jar                       # 打开 GUI
java -jar dist/AppViewer.jar /path/to/app.apk     # 打开 GUI 并自动分析

# macOS / Linux 一键脚本（未构建时会自动构建）
./run.sh /path/to/app.apk
# macOS 也可在 Finder 双击 App Viewer.command

# Windows
run.bat C:\path\to\app.apk
```

> 分发给别人时请把 `.app` 或 `dist\App Viewer` 整个目录**压缩成 zip** 再传，避免丢失可执行权限/符号链接。应用包未做代码签名与公证，macOS 首次打开若提示“无法验证开发者”，在 Finder 中右键 →「打开」确认一次即可；也可用「系统设置 → 隐私与安全性」放行。

GUI 用法：

1. 点击「打开文件」会弹出**系统原生的文件选择框**（macOS / Windows 的 Finder / 资源管理器面板，不是 Swing 自绘对话框），也可以把**单个** APK / IPA 拖入窗口；
2. 打开 **IPA** 时默认显示 iOS 概览（图标、应用名、Bundle ID、版本 / 构建号、最低 iOS、描述文件类型、架构、加密状态），并提供「签名与描述文件」「Entitlements」「隐私权限」「Mach-O 与框架」「文件清单」「原始 JSON」标签页；「安装到设备」会切换为 iOS 模式，可把 IPA 安装到已连接的 iPhone / iPad；
3. **APK 概览**顶部直接显示应用图标、名称、包名、版本名 / versionCode、签名方案与关键指标（大小、Min/Target SDK、权限与组件数量、ABI、zipalign 对齐、签名 MD5、文件 MD5），右侧可直接「复制包名」「复制摘要」；「编辑 → 复制文件 MD5」可单独复制 APK / IPA 文件本身的 MD5；左侧不再固定占用一栏，内容区占满窗口宽度；
4. 其余标签页（签名与指纹、权限、组件、原生库与架构、来源与追踪、文件清单、原始 JSON、安装到设备）在首次点开时构建，打开大包也很快；
5. 表格支持关键字筛选与 `Ctrl/Cmd + C` 复制选中行；
6. 「导出 TXT」「导出 JSON」保存 UTF-8 报告，「窗口置顶」等同 APK Helper 的置顶选项；
7. 点击工具栏「安装到设备」可检测设备并安装当前 APK，详见第 5 节；
8. 点击工具栏「jadx 打开」或「工具 → 使用 jadx 打开」可用 jadx-gui 反编译当前 APK，详见第 6 节；卡住关不掉时点「关闭 jadx」；
9. 点击工具栏「实时日志」或「工具 → 实时日志 (logcat)」可查看设备实时日志，详见第 7 节；
10. 「设置…」集中管理依赖环境、文件关联与启动检测：「帮助 → 设置…」始终可用；macOS 上系统应用菜单通常还会在「关于 App Viewer」下方提供原生「设置…」（`Cmd + ,`）；
11. **版本更新**：启动时自动后台查询 GitHub 最新发行版，若当前版本与线上不一致会提示「自动更新 / 手动下载 / 暂时不 / 忽略此版本」；自动更新会下载与当前系统及芯片匹配的安装包并直接覆盖当前安装，完成后可一键重启；手动下载则打开 GitHub 最新发行版页面自行下载。也可随时通过「帮助 → 检查更新…」手动检查。

## 4. 命令行模式

```bash
java -jar AppViewer.jar --cli app.apk                     # 文本报告输出到终端
java -jar AppViewer.jar --json app.apk                    # JSON 报告输出到终端
java -jar AppViewer.jar --json --out report.json app.apk # 写入文件
java -jar AppViewer.jar --cli --out report.txt app.apk
java -jar AppViewer.jar --cli app.ipa                     # iOS 应用包文本报告
java -jar AppViewer.jar --json app.ipa                    # iOS 应用包 JSON 报告
java -jar AppViewer.jar --install app.apk                 # 安装（单设备自动选择）
java -jar AppViewer.jar --install app.ipa                 # 安装 IPA 到 iPhone / iPad
java -jar AppViewer.jar --install --serial 设备号 app.apk # 多设备时指定目标
java -jar AppViewer.jar --jadx app.apk                    # 用 jadx-gui 反编译打开（自动查找）
java -jar AppViewer.jar --jadx --jadx-path /path/jadx-gui app.apk
java -jar AppViewer.jar --logcat                          # 实时日志（单设备自动选择）
java -jar AppViewer.jar --logcat --pkg com.demo.app --grep TAG --log-level W
java -jar AppViewer.jar --logcat --serial emulator-5554 --pkg com.demo.app
java -jar AppViewer.jar --help
java -jar AppViewer.jar --version
```

输出为 UTF-8。Windows 终端若出现中文乱码，请用 `--out` 写出文件后以 UTF-8 打开，或先执行 `chcp 65001`。

### 4.1 iOS 应用包（IPA）

以 `.ipa` 结尾的文件会按 iOS 应用包解析（内部同样是 ZIP：`Payload/<App>.app/`），CLI 与 GUI 均支持：

- **Info.plist**：支持 XML 与二进制 plist，自研解析，不依赖 `plutil`；
- **描述文件**：解析 `embedded.mobileprovision` 中的 CMS/PKCS#7 内容，识别企业（In-House）、开发（Development）、Ad Hoc、App Store 类型，并提取 Team、App ID、有效期、设备列表与 Entitlements；
- **证书**：复用 APK 的 X.509 解析，计算 MD5 / SHA-1 / SHA-256；
- **隐私权限**：按 `NS*UsageDescription` 提取用途说明，并按高 / 中 / 低敏感度排序；
- **Mach-O**：只读取每个可执行文件前 16 KB，解析架构（arm64 / armv7 / arm64e 等）、最低 iOS、文件类型与 `LC_ENCRYPTION_INFO`（FairPlay 加密），避免整包大文件读入内存；
- **框架与扩展**：列出 `Frameworks/*.framework`、`*.dylib`、`PlugIns/*.appex`；扩展按 Bundle ID 识别小组件 / 分享 / 通知 / 键盘 / Watch；
- **图标**：按 `iTunesArtwork` → `CFBundleIcons` → `AppIcon*.png` 查找；新版应用若只保留 `Assets.car`，概览使用 IPA 占位图标。

注意：IPA 安装使用 `ideviceinstaller` 或 `xcrun devicectl`，不能用 `adb`；jadx 只支持 Android 格式，打开 IPA 时会给出提示。App Store 下载包通常经过 FairPlay 加密，Mach-O 会标记「加密: 是」，需先脱壳才能反编译。

## 5. 安装到设备（adb）

点击工具栏「安装到设备」或菜单「工具 → 安装到设备」进入安装标签页：

1. **adb 配置**：程序自动按 `用户配置 → ANDROID_HOME / ANDROID_SDK_ROOT → PATH → 各平台默认 SDK 路径` 查找 `adb`；找不到时可用「选择…」手动指定 `platform-tools/adb`（Windows 为 `adb.exe`），路径会被记住。也可点「重启 adb 服务」处理连接异常。
2. **设备检测**：点「刷新设备」（首次进入自动刷新）。设备信息来自 `adb devices -l` 与 `adb -s <serial> shell getprop`，展示序列号、型号、厂商、Android 版本 / API、ABI、构建号、状态。
   - **只有一台设备**：直接显示该设备卡片并标注「已自动选中」，安装按钮立即可用；
   - **多台设备**：列出全部设备供单选（默认选中第一台在线设备，离线 / 未授权设备不可选），点选后日志会记录目标设备；
   - 没有在线设备时安装按钮保持禁用。
3. **一键安装**：点「安装到选中设备」即执行 `adb -s <serial> install -r <apk>`；点「安装并启动应用」会在安装成功后自动解析 LAUNCHER Activity 并 `am start` 启动应用（解析不到时回退到 `monkey -p <包名>`）。日志区实时显示 adb 输出，可点「停止」中断。
   - 安装结束后，安装选项下方会显示**常驻的「安装结果」结果条**：成功为绿色 ✔（含设备、应用包名/版本、文件与耗时），失败为红色 ✘（含失败原因），手动停止为橙色 ■；
   - 同时弹出结果对话框、底部状态栏同步显示「安装成功 / 安装失败」，成功时还会响一声提示音；
   - 结果条会保留到下一次安装或切换待安装文件，不会自动消失。
4. **安装选项**：默认勾选覆盖安装 `-r`，可另选允许降级 `-d`、允许测试包 `-t`、授予所有运行时权限 `-g`。
5. **分包容器**：若当前文件是 `.apks` / `.xapk`，会自动解出内部全部 APK 并使用 `adb install-multiple -r ...` 安装；`.aab` 不能直接安装，工具会给出提示。
6. 安装面板也可独立点「选择 APK」挑文件，不一定需要先做信息分析。

命令行等价用法：

```bash
java -jar AppViewer.jar --install app.apk
java -jar AppViewer.jar --install --serial emulator-5554 app.apk
java -jar AppViewer.jar --install --adb /path/to/platform-tools/adb bundle.apks
```

多设备且未指定 `--serial` 时会列出在线设备并要求指定；只有一台在线设备时自动选择。

### 5.1 iOS 安装（IPA）

打开 `.ipa` 后，「安装到设备」标签页会自动切换为 iOS 模式：

1. **工具检测**：优先使用 libimobiledevice 的 `ideviceinstaller`（`brew install ideviceinstaller`，跨平台、直接安装 `.ipa`、不要求开发者模式）；未安装时退回 macOS Xcode 15+ 的 `xcrun devicectl`（需要 iOS 16+ 打开开发者模式）。标签页顶部会显示实际检测到的工具路径。
2. **设备检测**：点「刷新设备」（首次进入自动刷新），通过 `idevice_id` / `ideviceinfo` 读取设备名称、型号、iOS 版本与 UDID。只有一台已连接设备时自动选中，多台时单选；未配对 / 未信任的设备会标记为不可安装。
3. **一键安装**：点「安装到选中设备」执行 `ideviceinstaller -u <UDID> install <ipa>`；若失败且本机有 Xcode，会自动解压 `Payload/*.app` 到缓存并用 `xcrun devicectl device install app` 再试一次。日志区实时显示完整命令输出，可点「停止」终止。
4. **结果提示**：安装结束同样显示常驻结果条（绿色成功 / 红色失败 / 橙色停止）、弹出结果对话框并同步状态栏，成功时响一声提示音。
5. **签名要求**：IPA 必须带有效签名（企业 / 开发 / Ad Hoc）。App Store 下载的 FairPlay 加密包需要先脱壳并重签；证书未受信任、描述文件过期或设备 UDID 不在授权列表时，安装会被 iOS 拒绝，具体原因见安装日志。

命令行等价用法：

```bash
java -jar AppViewer.jar --install app.ipa
java -jar AppViewer.jar --install --serial 00008110-000E0D342E9A201E app.ipa
```

`--serial` 在 iOS 模式下表示设备 UDID。多台已连接设备且未指定 UDID 时会列出设备并要求指定。

## 6. 使用 jadx 打开（反编译）

点击工具栏「jadx 打开」或菜单「工具 → 使用 jadx 打开」，会用本机的 **jadx-gui** 打开当前 APK 进行反编译查看：

1. **jadx 查找顺序**：用户配置 → `JADX_HOME` → `PATH`（优先 `jadx-gui`）→ 各平台常见安装目录 → 解压目录下的 `jadx-gui-*-all.jar`。首次定位结果会被缓存，后续打开不再重复扫描；若自动查找失败，可在「设置 → 依赖环境」的 jadx 一行点「指定路径…」，选择 `jadx-gui` 可执行文件或 all-in-one jar 的完整路径（会被记住）。
2. **安装 jadx**：macOS 可执行 `brew install jadx`，或从 [jadx  releases](https://github.com/skylot/jadx/releases) 下载发行包（含 `bin/jadx-gui`），解压后将 `bin` 加入 `PATH`。
3. **启动方式**：优先直接 `java -jar <发行包>/jadx-gui-*-all.jar`（等同于双击 jar），并带上 jadx 官方脚本的关键 JVM 参数（`-Xms128M`、`-XX:MaxRAMPercentage=70.0` 等）。默认堆只有物理内存 1/4，大 APK 容易长时间 GC 甚至直接失败，所以这里显式放宽堆上限。jadx 的输出写入临时目录下的 `appviewer-jadx-<hash>.log`，不会因管道写满而阻塞反编译。
4. **分包容器**：`.apks` / 普通 `.zip` 分包包会在后台线程把其中的 `base.apk`（不存在则取最大的 APK）提取到稳定缓存目录（macOS `~/Library/Caches/MacApkInfo/jadx-cache`，Windows `%LOCALAPPDATA%\MacApkInfo\jadx-cache`），同一容器再次打开直接复用，jadx 也能命中自己的反编译缓存；`.xapk` / `.apkm` / `.aab` 由 jadx 原生支持（会合并分包里的 dex），直接交给 jadx。
5. **不重复启动**：同一个文件已经由本程序打开时，再点「jadx 打开」只会提示进程仍在运行，不会叠加新的 jadx 进程（多个实例同时分析大包会把机器拖死）。
6. **启动失败可见**：启动后会短暂确认进程存活；若 jadx 立即退出（JDK 版本不兼容、jar 损坏等），会直接弹出退出码和日志末尾，便于定位原因。
7. **关闭 jadx**：jadx 窗口卡住关不掉时，点工具栏「关闭 jadx」（或「工具 → 关闭 jadx」），本程序会先正常结束、必要时强制终止它启动过的 jadx 进程。jadx 是独立 GUI 程序，关闭本工具不会自动关掉它。

命令行等价用法：

```bash
java -jar AppViewer.jar --jadx app.apk
java -jar AppViewer.jar --jadx --jadx-path /path/to/jadx-gui bundle.apks
```

## 7. 实时日志（logcat）

点击工具栏「实时日志」或「工具 → 实时日志 (logcat)」，界面与 IDE 的 Logcat 保持一致：

1. **设备**：自动列出在线设备；只有一台时直接使用，多台时可下拉切换。采集期间不可切换，需先「停止」。
   首次检测到设备会自动读取应用列表，包名下拉框不再为空；缺少 adb 时会直接给出「立即下载并配置」入口。
2. **级别**：`Verbose / Debug / Info / Warn / Error / Fatal / Assert`，选择某一级别即显示该级别及更严重的日志。
   **包名**：点「读取应用」即可**从设备直接读取已安装应用**（`pm list packages`）填入下拉框，可勾选「仅第三方应用」；
   打开 APK 时自动预填该包名；也可手动输入，**留空表示全部进程**。程序用 `adb shell pidof` 取得应用进程 PID 一起匹配，
   因此只带 PID 的系统日志（如 ActivityManager 启动记录）也能被筛出。
3. **Tag 过滤**：采集前生效，匹配 Tag 与消息正文，忽略大小写；用于减少数据量。
4. **开始 / 暂停 / 停止 / 清除**：点「开始采集」会先清空设备端历史缓冲区（`adb logcat -c`）再从头跟随，避免重启后重复灌入旧日志；
   「暂停」冻结显示（暂停期间不再写入表格），按钮变为「继续」；「停止」终止 `adb logcat` 进程；「清除」立即清空表格，采集继续。
5. **查找**：输入框随窗口拉伸，可输入较长的文本；输入即高亮所有命中行（黄色底）并显示 `1/N` 计数，
   `Enter` 下一个、`Shift+Enter` 上一个、`Esc` 清空；勾选「正则」可按正则表达式查找。输入做了 250ms 防抖，日志量很大时也不会卡住输入框。
6. **表格**：列为 `时间 / PID / TID / 级别 / Tag / 消息`，按级别着色（E 红、W 橙、I 绿、D 蓝、V 灰），隔行浅色底；
   消息列自动占据剩余宽度，双击表头分隔线可自适应列宽；双击某行会把该 Tag 填入过滤框；`Ctrl/Cmd + C` 复制选中行。
   右上角三个开关：**自动尾行**（默认开启，新日志自动滚到最后一行）、**首行固定**（不跟随新日志，保持当前第一条可见日志不动）、
   **自动换行**（按消息列宽度折行显示长日志，行高随内容增加）。
7. **缓存上限**：默认 **100 万条**，可在工具栏切换 `1 万 / 10 万 / 50 万 / 100 万`；超出后丢弃最旧的日志并在表格上方提示。
8. **另存日志**：点「另存为…」（或 `Ctrl/Cmd + S`，或「工具 → 日志另存为…」）把日志保存为 UTF-8 的 `.txt/.log`。
   当存在被筛掉的行或已选中行时，会先询问保存范围：
   - **当前筛选结果**：表格里看到的行；
   - **全部缓存日志**：包含被当前筛选条件隐藏的行，避免误存导致丢日志；
   - **仅选中行**：只保存手动选中的若干行。

   文件名默认形如 `logcat-<包名>-<时间戳>.txt`，扩展名可省略；文件开头会写入设备、过滤条件、保存范围与时间等注释头，
   便于日后定位。保存失败（如无写权限）会弹窗提示，不会影响正在进行的采集。
9. **缓存与清理**：日志只保存在内存缓冲区；点「停止」、关闭标签页或退出程序都会终止 `adb logcat` 进程并**清空日志缓存**——
   因此**另存是长期留存日志的唯一方式**。

命令行等价用法（`Ctrl+C` 结束）：

```bash
java -jar AppViewer.jar --logcat
java -jar AppViewer.jar --logcat --pkg com.demo.app --grep Network
java -jar AppViewer.jar --logcat --serial emulator-5554 --log-level W
```

多设备且未指定 `--serial` 时会列出在线设备并要求指定；只有一台在线设备时自动选择。

## 8. 文件关联（可选）

「设置 → 文件关联」会为**当前用户**配置关联，不需要管理员权限：

| 平台 | 行为 |
| --- | --- |
| Windows | 写入 `HKCU\Software\Classes` 下的 `.apk` / `.ipa` 与 `AppViewer.apk` / `AppViewer.ipa` 项，命令为 `javaw -jar AppViewer.jar "%1"` |
| Linux | 生成 `~/.local/share/applications/appviewer.desktop`，并为 `application/vnd.android.package-archive`、`application/x-ios-app`、`application/x-itunes-ipa` 执行 `xdg-mime default` |
| macOS | 在 `~/Applications` 生成 `App Viewer.app`（**AppleScript 小程序**，可接收 Finder 双击/拖放的 APK / IPA），声明 `public.archive.apk`、`com.android.package-archive`、`com.apple.itunes.ipa` 并调用 `lsregister` 注册；若本机有 `duti`，会直接把 `.apk` 与 `.ipa` 的默认打开方式设为 App Viewer |

「取消关联」只清理本程序创建的项。

> **macOS 说明**：安装了 `duti`（`brew install duti`）时，程序会自动执行
> `duti -s com.appviewer.viewer <UTI|扩展名> all`，并用 `duti -x apk` / `duti -x ipa` 验证结果。
> 没有 `duti` 时，请先安装，或按以下步骤手动确认一次：
> 1. 在 Finder 中右键任意 `.apk` / `.ipa` → **显示简介**（或选中后按 `Cmd+I`）；
> 2. 在「打开方式」下拉框中选择 **App Viewer**；
> 3. 点击 **全部更改…** → 确认。
>
> `.ipa` 的系统默认程序通常是「iOS App Installer」，关联后会被改为 App Viewer；再次双击 IPA 即可直接用本工具打开。
> 也可随时把 APK / IPA 直接拖入程序窗口打开（跨平台通用）。

## 9. 关于「安装来源与追踪信息」

`installerPackageName`（由哪个商店/安装器安装）是**设备安装时由系统记录的状态**，APK 文件本身不包含，任何静态工具都无法从 APK 中读出。因此本工具列出的是 APK 内可以静态提取的线索：

- APK Signing Block 中的 **Source Stamp**（`0x6bff3a3f` / `0x559f8b02`，通常为 Google Play 分发证明）与 SDK 依赖信息块；
- 外部的 **v4 `.idsig`** 签名文件（与 APK 同目录）；
- `META-INF/channel_*`、`mtj_channel`、`assets/channel.json` 等多渠道打包标记；
- `AndroidManifest.xml` 中名称含 channel / source / referrer / install / umeng 等的 `<meta-data>`；
- DEX / 资源字符串中的统计、归因、广告、推送、OAID SDK 痕迹（友盟、AppsFlyer、Adjust、Firebase、极光、个推、Bugly、神策等）；
- 加固壳特征（360、腾讯乐固、梆梆、爱加密、网易易盾等）；
- `META-INF/MANIFEST.MF` / `*.SF` 中的 `Created-By`、`Build-Jdk` 等构建环境信息。

带 Source Stamp 的包通常可认为来自对应商店；出现第三方渠道号、未知证书或与官方包不一致的 SHA-256 指纹时，需警惕非官方修改包。字符串匹配属于**疑似痕迹**，可能来自未使用的代码，需结合证书指纹人工核对。

## 10. 实现说明

| 模块 | 文件 | 作用 |
| --- | --- | --- |
| 二进制 XML | `parse/AxmlParser.java` | 解析 AXML 的字符串池、资源映射、元素/属性与类型化值；兼容明文 XML 清单 |
| 资源表 | `parse/ArscParser.java` | 解析 `resources.arsc`，把 `@0x7f...` 引用还原为字符串（应用名、图标路径等）；保留同一资源的全部密度/SDK 配置，供图标择优 |
| ZIP 对齐 | `parse/ZipAlign.java` | 解析 EOCD / 中央目录 / 本地文件头（支持 ZIP64），检测未压缩条目 4 字节对齐与 STORED `.so` 的 16 KB 页对齐 |
| 签名块 | `parse/SigningBlock.java` | 定位 EOCD / 中央目录（兼容 EOCD 偏移过期的签名产物）、解析 ID-Value 对、支持 ZIP64 |
| 证书 | `parse/SignatureParser.java` | v1 PKCS#7 / v2 / v3 / v3.1 签名者与 X.509 证书，v4 `.idsig` 检测，MD5/SHA-1/SHA-256 指纹 |
| 清单提取 | `parse/ManifestExtractor.java` | 包信息、权限清单（含风险目录）、组件清单、uses-feature、meta-data |
| 架构 | `parse/ElfParser.java` | ELF 头 `EI_CLASS` / `e_machine` 与 ABI 目录匹配校验；程序头 `PT_LOAD` 的 `p_align` 用于 16 KB 页对齐判定 |
| 图标 | `parse/VectorRenderer.java`、`util/Images.java` | 矢量图标 `pathData` 转 Path2D 渲染；WebP 在 macOS 上回退系统 `sips` 解码 |
| 来源追踪 | `parse/SourceTracker.java` | 渠道、来源印章、SDK / 加固壳 / 构建环境静态线索 |
| 总流程 | `parse/ApkAnalyzer.java` | 容器识别、签名摘要、ZIP 清单、DEX 信息、图标解析 |
| plist | `parse/Plist.java` | XML plist 与二进制 plist（bplist00）解析，输出 Map / List / 基础类型 |
| Mach-O | `parse/MachO.java` | FAT / 单架构头、架构、最低 iOS、文件类型、`LC_ENCRYPTION_INFO` 加密状态 |
| IPA 总流程 | `parse/IpaAnalyzer.java` | 定位 `Payload/*.app`、Info.plist、描述文件与证书、Entitlements、隐私权限、Mach-O / 框架 / 扩展、图标、ZIP 清单 |
| 报告 | `model/Report.java` | APK / IPA 的文本报告、JSON 报告与剪贴板摘要 |
| 设备安装 | `install/AdbRunner.java`、`install/AdbDevice.java` | adb 定位与命令执行、设备枚举与 getprop 详情、`install` / `install-multiple`、容器解包 |
| iOS 安装 | `install/IosInstaller.java` | `idevice_id` / `ideviceinfo` 设备检测，`ideviceinstaller` 安装 + `devicectl` 回退，`.app` 缓存解压、进程超时与停止 |
| 安装界面 | `ui/InstallPanel.java`、`ui/IosInstallPanel.java` | Android / iOS 单设备直显、多设备单选、安装选项、实时日志、启停控制 |
| 界面 | `ui/MainFrame.java`、`ui/DetailTab.java` | Swing GUI、拖放、筛选表格、导出、关联 |
| 系统关联 | `util/Association.java` | 三平台 `.apk` 关联与取消关联 |

## 11. 支持的文件与已知限制

- 支持单个 `.apk`；以及 `.apks` / `.xapk` 等**多 APK 容器**（自动选择 `base.apk`，否则取最大的 APK，并同时给出外层容器与内层 APK 的哈希）。
- `.aab`（Android App Bundle）的清单是 Protobuf 格式，无法解析包名/权限/组件，但文件哈希、签名、原生库等基础信息仍可查看。
- `.ipa` 按扩展名识别（内部为 ZIP，需包含 `Payload/*.app/Info.plist`）；`embedded.mobileprovision` 缺失时仍需 `_CodeSignature` 才能确认签名，且无法给出 Team / 证书 / 过期时间。
- IPA 图标为 best-effort：新版应用常只保留 `Assets.car` 编译资源，此时概览显示 IPA 占位图标。
- IPA 安装不使用 `adb`，而是调用 `ideviceinstaller` 或 `xcrun devicectl`；IPA 必须带有效签名，企业 / 开发 / Ad Hoc 包可直接安装，App Store 加密包需先脱壳并重签。
- jadx 只能反编译 Android 格式，打开 IPA 时会提示改用 Hopper / IDA 等 Mach-O 工具。
- App Store 下载的 IPA 通常带 FairPlay 加密（Mach-O 会显示「加密: 是」），需先脱壳才能反编译；企业签名 / 开发包一般未加密。
- IPA 的 Mach-O 表格默认最多展示前 80 个可执行文件 / 框架，超出部分会给出提示。
- 加固壳替换/加密了原始 DEX 时，权限、组件、SDK 痕迹可能不完整（工具会给出提示）。
- v4 签名数据存放在 APK 外部的 `.idsig` 文件中，工具只能检测其存在，不校验 fs-verity 签名内容。
- 应用图标为 best-effort：`application@icon` 若指向自适应图标（`adaptive-icon` XML），会读取 background / foreground 两层（位图或 vector drawable，`pathData` 支持 M/L/H/V/C/S/Q/T/A/Z）并合成圆形遮罩；否则在全部密度配置中挑选最高分辨率位图（`xxxhdpi` 优先）。WebP 图标在 macOS 上通过系统 `sips` 转码显示，其它平台不支持时回退占位图。矢量图中 `<group>` 的旋转/缩放变换暂未实现，复杂渐变填充也可能缺失。
- 16 KB 页对齐检测针对 64 位 `.so` 的 `PT_LOAD` 段 `p_align`（≥ 16384 视为支持）；32 位库标记为「不适用」。若 `.so` 以 STORED 存放，还会检查包内数据偏移是否按 16 KB 对齐。
- zipalign 检测只判断未压缩（STORED）条目的数据偏移；全量 DEFLATED 打包的 APK 显示「无未压缩条目」，这是正常情况。
- 权限风险分级基于内置的常见权限目录，第三方/自定义权限会标记为「未知/自定义」。
- 安装功能需要本机 `adb` 且设备已开启 USB 调试并授权；`unauthorized` / `offline` 设备不可安装。多台设备时 GUI 需手动选择、命令行需 `--serial` 指定。
- `.aab` 无法直接安装；容器多 APK 通过 `adb install-multiple` 安装，要求内部分包属于同一应用且签名一致。

## 12. 目录结构

```
App Viewer/
├── src/main/java/com/macapkinfo/
│   ├── Main.java                 # 入口：GUI / CLI
│   ├── model/                    # ApkInfo、IpaInfo、Report
│   ├── parse/                    # AXML / ARSC / 签名块 / 证书 / ELF / ZIP 对齐 / plist / Mach-O / 清单 / IPA / 追踪
│   ├── install/                  # AdbRunner、AdbDevice（设备检测与安装）
│   ├── log/                      # LogcatRunner、LogEntry（实时日志采集与解析）
│   ├── ui/                       # MainFrame、DetailTab、Theme、InstallPanel、LogcatPanel
│   └── util/                     # 二进制读取、摘要、JSON、文件关联、jadx 启动
├── build.sh / build.bat          # 构建脚本
├── run.sh / run.bat              # 一键运行脚本（无 Java 时自动下载）
├── App Viewer.command            # macOS 双击运行
└── dist/
    ├── AppViewer.jar            # 构建产物（可运行 JAR）
    └── App Viewer.app            # 构建产物（自带 Java 运行时，双击即用；Windows 为 App Viewer\ 目录）
```
