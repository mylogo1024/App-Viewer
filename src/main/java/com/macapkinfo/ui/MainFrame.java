package com.macapkinfo.ui;

import com.macapkinfo.model.ApkInfo;
import com.macapkinfo.model.IpaInfo;
import com.macapkinfo.model.Report;
import com.macapkinfo.parse.ApkAnalyzer;
import com.macapkinfo.parse.IpaAnalyzer;
import com.macapkinfo.util.Digests;
import com.macapkinfo.util.EnvironmentManager;
import com.macapkinfo.util.JadxLauncher;
import com.macapkinfo.util.NativeDialogs;
import com.macapkinfo.util.Updater;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.ProgressMonitor;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetAdapter;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 主窗口。 */
public final class MainFrame extends JFrame {

    private static final String APP_TITLE = "App Viewer " + Updater.VERSION
            + "  ·  APK / IPA / 类 APK 包信息查看工具";
    private static final int ENV_AUTO = 0;
    private static final int ENV_NEVER = 1;
    private static final int ENV_LATER = 2;

    private final JTabbedPane tabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
    private final InstallPanel installPanel = new InstallPanel();
    private final IosInstallPanel iosInstallPanel = new IosInstallPanel();
    private final LogcatPanel logcatPanel = new LogcatPanel();
    private final JLabel status = new JLabel("就绪");
    private final JLabel elapsed = new JLabel("");
    private final JProgressBar progress = new JProgressBar(0, 100);
    private final JCheckBox onTop = new JCheckBox("窗口置顶");

    private ApkInfo current;
    private IpaInfo currentIpa;
    private SwingWorker<Object, String> worker;
    private JButton installButton;
    private JMenuItem installMenuItem;
    private File lastDir;
    private File currentFile;
    /** 启动依赖提示里「以后自动下载」复选框，仅在提示期间非空。 */
    private JCheckBox envAutoDownloadChoice;
    /** 启动依赖提示弹窗期间为 true，避免与版本更新提示叠开。 */
    private boolean envPromptActive;
    /** 启动阶段已弹过依赖提示时，更新提示只写状态栏，避免连续弹窗。 */
    private boolean startupPromptShown;
    /** 详情页按需构建：占位面板 → 真正的标签页，避免打开大 APK 时一次性构建全部表格。 */
    private final Map<JPanel, TabBuilder> lazyTabs = new java.util.IdentityHashMap<JPanel, TabBuilder>();

    private interface TabBuilder {
        JPanel build();
    }

    public MainFrame(File initialFile) {
        super(APP_TITLE);
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(1220, 800);
        setMinimumSize(new Dimension(980, 620));
        setLocationRelativeTo(null);
        // macOS：额外注册系统应用菜单的「关于 / 设置…」（Java 9+，Cmd+, 可用）；
        // 「帮助 → 设置…」始终存在，不依赖原生菜单。
        MacAppMenu.install(new Runnable() {
            public void run() {
                showAbout();
            }
        }, new Runnable() {
            public void run() {
                openSettings();
            }
        });
        buildMenu();
        buildLayout();
        setupDrop();
        installPanel.setStatusListener(new InstallPanel.StatusListener() {
            public void status(String text) {
                status.setText(text);
            }
        });
        iosInstallPanel.setStatusListener(new IosInstallPanel.StatusListener() {
            public void status(String text) {
                status.setText(text);
            }
        });
        logcatPanel.setStatusListener(new LogcatPanel.StatusListener() {
            public void status(String text) {
                status.setText(text);
            }
        });
        tabs.addChangeListener(new javax.swing.event.ChangeListener() {
            public void stateChanged(javax.swing.event.ChangeEvent e) {
                materializeSelectedTab();
                if (tabs.getSelectedComponent() == installPanel) {
                    installPanel.activate();
                }
                if (tabs.getSelectedComponent() == iosInstallPanel) {
                    iosInstallPanel.activate();
                }
                if (tabs.getSelectedComponent() == logcatPanel) {
                    logcatPanel.activate();
                }
            }
        });
        showWelcome();
        if (initialFile != null) {
            load(initialFile);
        }
    }

    /** 窗口显示后检测外部依赖；缺少可自动下载的依赖时才提示一次。 */
    public void checkEnvironmentOnStartup() {
        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                new SwingWorker<List<EnvironmentManager.Status>, Void>() {
                    @Override
                    protected List<EnvironmentManager.Status> doInBackground() {
                        return EnvironmentManager.detect();
                    }

                    @Override
                    protected void done() {
                        try {
                            List<EnvironmentManager.Status> statuses = get();
                            if (!EnvironmentManager.anyMissingDownloadable(statuses)) {
                                return;
                            }
                            // 用户此前选过「以后自动下载并配置」：直接补齐，不再打扰。
                            if (EnvironmentManager.autoDownload()) {
                                status.setText("正在自动下载缺失的依赖（adb / jadx）…");
                                downloadEnvironment(statuses);
                                return;
                            }
                            if (EnvironmentManager.promptDismissed()) {
                                // 用户之前选过「以后再说」：不弹窗，但给出可见提示，避免误以为没有下载入口。
                                status.setText("缺少 adb / jadx，可在「设置」中一键下载并配置");
                                return;
                            }
                            int choice = showEnvironmentPrompt(statuses);
                            if (choice == ENV_NEVER) {
                                EnvironmentManager.setPromptDismissed(true);
                                status.setText("缺少 adb / jadx，可在「设置」中一键下载并配置");
                                return;
                            }
                            if (choice != ENV_AUTO) {
                                return;
                            }
                            if (envAutoDownloadChoice != null && envAutoDownloadChoice.isSelected()) {
                                EnvironmentManager.setAutoDownload(true);
                            }
                            downloadEnvironment(statuses);
                        } catch (Exception e) {
                            status.setText("依赖环境检测失败: " + e.getMessage());
                        }
                    }
                }.execute();
            }
        });
    }

    /** 启动后后台检测 GitHub 最新版本；网络异常静默处理，不打断正常使用。 */
    public void checkUpdateOnStartup() {
        new SwingWorker<Updater.Release, Void>() {
            @Override
            protected Updater.Release doInBackground() {
                try {
                    return Updater.latest();
                } catch (Exception e) {
                    return null;
                }
            }

            @Override
            protected void done() {
                Updater.Release latest;
                try {
                    latest = get();
                } catch (Exception e) {
                    return;
                }
                if (latest == null || !Updater.differs(Updater.VERSION, latest.version)
                        || Updater.isIgnored(latest.version)) {
                    return;
                }
                if (envPromptActive || startupPromptShown) {
                    status.setText("发现新版本 " + latest.version + "，可在「帮助 → 检查更新」中更新");
                    return;
                }
                showUpdatePrompt(latest);
            }
        }.execute();
    }

    /** 手动检查更新：无论是否有更新都会给出明确反馈。 */
    private void checkUpdateNow() {
        status.setText("正在检查 GitHub 最新版本…");
        new SwingWorker<Updater.Release, Void>() {
            @Override
            protected Updater.Release doInBackground() {
                try {
                    return Updater.latest();
                } catch (Exception e) {
                    return null;
                }
            }

            @Override
            protected void done() {
                Updater.Release latest;
                try {
                    latest = get();
                } catch (Exception e) {
                    latest = null;
                }
                if (latest == null) {
                    status.setText("检查更新失败，可稍后重试");
                    showText("检查更新失败",
                            "无法连接到 GitHub 获取最新版本，请检查网络后重试。\n\n"
                                    + "也可直接访问发行版页面手动查看：\n" + Updater.releasesPage());
                    return;
                }
                if (!Updater.differs(Updater.VERSION, latest.version)) {
                    status.setText("当前已是最新版本 " + Updater.VERSION);
                    JOptionPane.showMessageDialog(MainFrame.this,
                            "当前已是最新版本：" + Updater.VERSION, "检查更新",
                            JOptionPane.INFORMATION_MESSAGE);
                    return;
                }
                showUpdatePrompt(latest);
            }
        }.execute();
    }

    private void showUpdatePrompt(final Updater.Release latest) {
        StringBuilder sb = new StringBuilder();
        sb.append("当前版本：").append(Updater.VERSION).append('\n');
        sb.append("线上版本：").append(latest.version).append("（").append(latest.tag).append("）\n");
        if (latest.publishedAt != null && latest.publishedAt.length() > 0) {
            sb.append("发布时间：").append(latest.publishedAt).append('\n');
        }
        Updater.Target target = Updater.detectTarget();
        String asset = Updater.expectedAsset(target);
        if (asset != null) {
            sb.append("自动更新包：").append(asset).append('\n');
            if (target != null) {
                sb.append("覆盖安装到：").append(target.path.getAbsolutePath()).append('\n');
            }
        }
        if (latest.notes != null && latest.notes.trim().length() > 0) {
            String notes = latest.notes.trim();
            if (notes.length() > 600) {
                notes = notes.substring(0, 600) + "…";
            }
            sb.append("\n更新说明：\n").append(notes).append('\n');
        }
        sb.append("\n「自动更新」会下载对应系统/芯片的安装包并直接覆盖当前安装，完成后可重启生效；\n")
                .append("「手动下载」会打开 GitHub 最新发行版页面，由您自行选择下载。");

        JTextArea text = new JTextArea(sb.toString(), 15, 62);
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setFont(Theme.UI);
        text.setCaretPosition(0);
        text.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        Object[] options = {"自动更新", "手动下载", "暂时不", "忽略此版本"};
        int choice = JOptionPane.showOptionDialog(this, new JScrollPane(text), "发现可用更新",
                JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        if (choice == 1) {
            openReleasesPage(latest.pageUrl);
        } else if (choice == 3) {
            Updater.setIgnored(latest.version);
            status.setText("已忽略版本 " + latest.version);
        } else if (choice == 0) {
            performAutoUpdate(latest);
        }
    }

    private void openReleasesPage(String url) {
        try {
            Updater.openUrl(url);
        } catch (IOException e) {
            status.setText("无法打开浏览器，请手动访问 " + url);
            showText("手动下载", "请在浏览器中打开以下地址下载安装包：\n\n" + url
                    + "\n\n自动打开失败：" + e.getMessage());
        }
    }

    private void performAutoUpdate(final Updater.Release latest) {
        final ProgressMonitor monitor = new ProgressMonitor(this, "正在下载并安装更新",
                "准备…", 0, 100);
        monitor.setMillisToDecideToPopup(0);
        monitor.setMillisToPopup(0);
        new SwingWorker<String, String>() {
            @Override
            protected String doInBackground() {
                try {
                    return Updater.downloadAndInstall(latest, new EnvironmentManager.Progress() {
                        public void on(String message, int percent) {
                            publish(message + "|" + percent);
                        }

                        public boolean canceled() {
                            return monitor.isCanceled();
                        }
                    });
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            }

            @Override
            protected void process(List<String> chunks) {
                String last = chunks.get(chunks.size() - 1);
                int sep = last.lastIndexOf('|');
                if (sep < 0) {
                    monitor.setNote(last);
                    return;
                }
                monitor.setNote(last.substring(0, sep));
                try {
                    monitor.setProgress(Integer.parseInt(last.substring(sep + 1)));
                } catch (NumberFormatException ignored) {
                    // 忽略非法进度值
                }
            }

            @Override
            protected void done() {
                monitor.close();
                try {
                    String message = get();
                    status.setText("已更新至 " + latest.version);
                    Updater.Target target = Updater.detectTarget();
                    if (target != null && Updater.Target.WIN_APP.equals(target.kind)) {
                        showText("更新完成", message + "\n\n应用即将自动重启。");
                        System.exit(0);
                        return;
                    }
                    int restart = JOptionPane.showConfirmDialog(MainFrame.this,
                            message + "\n\n是否立即重启 App Viewer 以使用新版本？",
                            "更新完成", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
                    if (restart == JOptionPane.YES_OPTION) {
                        try {
                            Updater.restart(target);
                        } catch (IOException ignored) {
                            // 自动重启失败时由用户手动打开
                        }
                        System.exit(0);
                    } else {
                        showText("更新完成", message + "\n\n新版本将在下次启动时生效。");
                    }
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    if (cause instanceof EnvironmentManager.CanceledException) {
                        status.setText("已取消更新");
                        return;
                    }
                    status.setText("自动更新失败：" + cause.getMessage());
                    int open = JOptionPane.showConfirmDialog(MainFrame.this,
                            "自动更新失败：" + cause.getMessage()
                                    + "\n\n是否打开 GitHub 最新发行版页面手动下载？",
                            "自动更新失败", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
                    if (open == JOptionPane.YES_OPTION) {
                        openReleasesPage(latest.pageUrl);
                    }
                }
            }
        }.execute();
    }

    @Override
    public void dispose() {
        installPanel.dispose();
        iosInstallPanel.dispose();
        logcatPanel.dispose();
        super.dispose();
    }

    private void selectInstallTab() {
        JPanel target = currentIpa != null ? iosInstallPanel : installPanel;
        int index = tabs.indexOfComponent(target);
        if (index < 0) {
            tabs.addTab("安装到设备", target);
            index = tabs.indexOfComponent(target);
        }
        if (index >= 0) {
            tabs.setSelectedIndex(index);
            if (target == iosInstallPanel) {
                iosInstallPanel.activate();
            } else {
                installPanel.activate();
            }
        }
    }

    /** 按平台调整「安装到设备」的提示文案；两个平台都支持安装。 */
    private void setIosMode(boolean ios) {
        if (installButton != null) {
            installButton.setToolTipText(ios
                    ? "把 IPA 安装到已连接的 iPhone / iPad（需要 ideviceinstaller 或 Xcode 15+）"
                    : "把 APK 安装到已连接的 Android 设备（需要 adb）");
        }
        if (installMenuItem != null) {
            installMenuItem.setText(ios ? "安装到 iPhone / iPad" : "安装到设备");
        }
    }

    private void selectLogcatTab() {
        int index = tabs.indexOfComponent(logcatPanel);
        if (index < 0) {
            tabs.addTab("实时日志", logcatPanel);
            index = tabs.indexOfComponent(logcatPanel);
        }
        if (index >= 0) {
            tabs.setSelectedIndex(index);
            logcatPanel.activate();
        }
    }

    private void addLazyTab(String title, final TabBuilder builder) {
        JPanel placeholder = new JPanel(new BorderLayout());
        placeholder.setBackground(Theme.BG);
        JLabel l = new JLabel("正在准备「" + title + "」…", SwingConstants.CENTER);
        l.setFont(Theme.TITLE);
        l.setForeground(Theme.MUTED);
        placeholder.add(l, BorderLayout.CENTER);
        lazyTabs.put(placeholder, builder);
        tabs.addTab(title, placeholder);
    }

    private void materializeSelectedTab() {
        Component sel = tabs.getSelectedComponent();
        if (!(sel instanceof JPanel)) {
            return;
        }
        TabBuilder builder = lazyTabs.remove(sel);
        if (builder == null) {
            return;
        }
        int index = tabs.indexOfComponent(sel);
        if (index < 0) {
            return;
        }
        JPanel built = builder.build();
        tabs.setComponentAt(index, built);
    }

    private void clearLazyTabs() {
        lazyTabs.clear();
    }

    // ------------------------------------------------------------------ layout
    private void buildMenu() {
        JMenuBar bar = new JMenuBar();
        int mask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMask();

        JMenu file = new JMenu("文件");
        file.setFont(Theme.UI);
        JMenuItem open = item("打开 APK / IPA / 类 APK 包", KeyStroke.getKeyStroke(KeyEvent.VK_O, mask));
        open.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                chooseFile();
            }
        });
        JMenuItem exportTxt = item("导出文本报告", null);
        exportTxt.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                export(false);
            }
        });
        JMenuItem exportJson = item("导出 JSON 报告", null);
        exportJson.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                export(true);
            }
        });
        JMenuItem exit = item("退出", KeyStroke.getKeyStroke(KeyEvent.VK_Q, mask));
        exit.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                dispose();
                System.exit(0);
            }
        });
        file.add(open);
        file.addSeparator();
        file.add(exportTxt);
        file.add(exportJson);
        file.addSeparator();
        file.add(exit);

        JMenu edit = new JMenu("编辑");
        edit.setFont(Theme.UI);
        JMenuItem copySummary = item("复制信息摘要", KeyStroke.getKeyStroke(KeyEvent.VK_C, mask));
        copySummary.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                copySummary();
            }
        });
        JMenuItem copyPkg = item("复制包名", null);
        copyPkg.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                copyPackage();
            }
        });
        JMenuItem copySign = item("复制签名 MD5", null);
        copySign.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                if (currentIpa != null && currentIpa.primaryCert() != null) {
                    copy(currentIpa.primaryCert().md5Pretty());
                    status.setText("已复制证书 MD5（IPA）");
                } else if (current != null) {
                    copy(current.file.get("签名 MD5"));
                }
            }
        });
        JMenuItem copyFileMd5 = item("复制文件 MD5", null);
        copyFileMd5.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                if (current != null) {
                    copy(current.fileMd5);
                    status.setText("已复制 APK 文件 MD5");
                } else if (currentIpa != null) {
                    copy(currentIpa.fileMd5);
                    status.setText("已复制 IPA 文件 MD5");
                }
            }
        });
        edit.add(copySummary);
        edit.add(copyPkg);
        edit.add(copySign);
        edit.add(copyFileMd5);

        JMenu tools = new JMenu("工具");
        tools.setFont(Theme.UI);
        JMenuItem installItem = item("安装到设备", KeyStroke.getKeyStroke(KeyEvent.VK_I, mask));
        installMenuItem = installItem;
        installItem.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                selectInstallTab();
            }
        });
        JMenuItem jadxItem = item("使用 jadx 打开", KeyStroke.getKeyStroke(KeyEvent.VK_J, mask));
        jadxItem.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                openWithJadx();
            }
        });
        JMenuItem logcatItem = item("实时日志 (logcat)", KeyStroke.getKeyStroke(KeyEvent.VK_L, mask));
        logcatItem.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                selectLogcatTab();
            }
        });
        JMenuItem saveLogItem = item("日志另存为…", KeyStroke.getKeyStroke(KeyEvent.VK_S, mask));
        saveLogItem.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                if (!logcatPanel.hasLogs()) {
                    status.setText("当前没有日志可保存");
                    selectLogcatTab();
                    return;
                }
                selectLogcatTab();
                logcatPanel.saveLog();
            }
        });
        JMenuItem closeJadxItem = item("关闭 jadx", null);
        closeJadxItem.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                closeJadx();
            }
        });
        tools.add(installItem);
        tools.add(logcatItem);
        tools.add(saveLogItem);
        tools.add(jadxItem);
        tools.add(closeJadxItem);

        JMenu help = new JMenu("帮助");
        help.setFont(Theme.UI);
        JMenuItem usage = item("使用说明", null);
        usage.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                showText("使用说明", usageText());
            }
        });
        JMenuItem checkUpdate = item("检查更新…", null);
        checkUpdate.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                checkUpdateNow();
            }
        });
        JMenuItem about = item("关于", null);
        about.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                showAbout();
            }
        });
        help.add(usage);
        help.add(checkUpdate);
        help.addSeparator();
        help.add(about);
        // 始终提供「设置」入口：macOS 原生应用菜单的偏好项在部分 JDK / 系统组合下不显示，
        // 原生注册只作为附加入口（Cmd+,），不能依赖它。
        JMenuItem settings = item("设置…", KeyStroke.getKeyStroke(KeyEvent.VK_COMMA, mask));
        settings.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                openSettings();
            }
        });
        help.add(settings);

        bar.add(file);
        bar.add(edit);
        bar.add(tools);
        bar.add(help);
        setJMenuBar(bar);
    }

    private static JMenuItem item(String text, KeyStroke key) {
        JMenuItem m = new JMenuItem(text);
        m.setFont(Theme.UI);
        if (key != null) {
            m.setAccelerator(key);
        }
        return m;
    }

    private void buildLayout() {
        JPanel root = new JPanel(new BorderLayout(0, 0));
        root.setBackground(Theme.BG);

        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 8));
        toolbar.setBackground(Theme.CARD);
        toolbar.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.BORDER));
        JButton open = Theme.primary("打开文件");
        open.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                chooseFile();
            }
        });
        JButton txt = Theme.plain("导出 TXT");
        txt.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                export(false);
            }
        });
        JButton json = Theme.plain("导出 JSON");
        json.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                export(true);
            }
        });
        JButton copy = Theme.plain("复制摘要");
        copy.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                copySummary();
            }
        });
        JButton install = Theme.primary("安装到设备");
        installButton = install;
        install.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                selectInstallTab();
            }
        });
        JButton jadx = Theme.plain("jadx 打开");
        jadx.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                openWithJadx();
            }
        });
        JButton logcat = Theme.plain("实时日志");
        logcat.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                selectLogcatTab();
            }
        });
        JButton closeJadx = Theme.plain("关闭 jadx");
        closeJadx.setToolTipText("结束由本程序启动的 jadx 进程（jadx 窗口卡住时使用）");
        closeJadx.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                closeJadx();
            }
        });
        toolbar.add(open);
        toolbar.add(install);
        toolbar.add(logcat);
        toolbar.add(jadx);
        toolbar.add(closeJadx);
        toolbar.add(txt);
        toolbar.add(json);
        toolbar.add(copy);
        toolbar.add(Box.createHorizontalStrut(14));
        onTop.setFont(Theme.SMALL);
        onTop.setBackground(Theme.CARD);
        onTop.setForeground(Theme.TEXT);
        onTop.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                setAlwaysOnTop(onTop.isSelected());
            }
        });
        toolbar.add(onTop);
        toolbar.add(Box.createHorizontalStrut(8));
        JButton settings = Theme.plain("设置");
        settings.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                openSettings();
            }
        });
        JButton about = Theme.plain("关于");
        about.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                showAbout();
            }
        });
        toolbar.add(settings);
        toolbar.add(about);
        root.add(toolbar, BorderLayout.NORTH);

        // 不再固定占用左侧栏：应用图标、名称、版本等信息统一放进「概览」标签页顶部，
        // 主区域整块留给标签页，小窗口下也能看到完整内容。
        tabs.setFont(Theme.UI);
        tabs.setBackground(Theme.BG);
        root.add(tabs, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(8, 0));
        bottom.setBackground(Theme.CARD);
        bottom.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.BORDER),
                BorderFactory.createEmptyBorder(6, 10, 6, 10)));
        status.setFont(Theme.SMALL);
        status.setForeground(Theme.MUTED);
        elapsed.setFont(Theme.SMALL);
        elapsed.setForeground(Theme.MUTED);
        progress.setPreferredSize(new Dimension(180, 14));
        progress.setStringPainted(false);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.setBackground(Theme.CARD);
        right.add(elapsed);
        right.add(progress);
        bottom.add(status, BorderLayout.CENTER);
        bottom.add(right, BorderLayout.EAST);
        root.add(bottom, BorderLayout.SOUTH);

        setContentPane(root);
    }

    private void setupDrop() {
        new DropTarget(getContentPane(), DnDConstants.ACTION_COPY, new DropTargetAdapter() {
            @Override
            public void drop(DropTargetDropEvent e) {
                try {
                    e.acceptDrop(DnDConstants.ACTION_COPY);
                    java.awt.datatransfer.Transferable t = e.getTransferable();
                    if (t.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.javaFileListFlavor)) {
                        @SuppressWarnings("unchecked")
                        List<File> files = (List<File>) t.getTransferData(
                                java.awt.datatransfer.DataFlavor.javaFileListFlavor);
                        if (!files.isEmpty()) {
                            if (files.size() > 1) {
                                status.setText("提示：一次仅支持单个文件，已使用第一个 " + files.get(0).getName());
                            }
                            load(files.get(0));
                        }
                    } else {
                        status.setText("请拖入 APK / IPA 文件");
                    }
                    e.dropComplete(true);
                } catch (Exception ex) {
                    e.dropComplete(false);
                    status.setText("拖放失败: " + ex.getMessage());
                }
            }
        });
    }

    // ------------------------------------------------------------------ actions
    private void chooseFile() {
        File f = NativeDialogs.openPackage(this, "选择 APK / IPA / 类 APK 包文件", lastDir);
        if (f == null) {
            return;
        }
        lastDir = f.getParentFile();
        load(f);
    }

    private void load(final File file) {
        if (file == null || !file.isFile()) {
            JOptionPane.showMessageDialog(this, "文件不存在或不是普通文件:\n" + file, "错误",
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (worker != null && !worker.isDone()) {
            worker.cancel(true);
        }
        final boolean ipa = IpaAnalyzer.isIpa(file);
        setIosMode(ipa);
        current = null;
        currentIpa = null;
        currentFile = file;
        if (!ipa) {
            installPanel.setApkFile(file, null);
        }
        tabs.removeAll();
        clearLazyTabs();
        JPanel loading = new JPanel(new BorderLayout());
        loading.setBackground(Theme.BG);
        JLabel l = new JLabel("正在分析 " + file.getName() + " …", SwingConstants.CENTER);
        l.setFont(Theme.TITLE);
        l.setForeground(Theme.MUTED);
        loading.add(l, BorderLayout.CENTER);
        tabs.addTab("分析中", loading);
        if (!ipa) {
            tabs.addTab("安装到设备", installPanel);
            tabs.addTab("实时日志", logcatPanel);
        }
        status.setText("正在分析 " + file.getName());
        elapsed.setText("");
        progress.setValue(0);

        // iOS 与 Android 的分析结果类型不同，统一按 Object 返回后再分派到各自的展示逻辑。
        worker = new SwingWorker<Object, String>() {
            @Override
            protected Object doInBackground() throws Exception {
                if (ipa) {
                    return IpaAnalyzer.analyze(file, new IpaAnalyzer.Progress() {
                        public void on(String message, int percent) {
                            publish(percent + "|" + message);
                        }
                    });
                }
                return ApkAnalyzer.analyze(file, new ApkAnalyzer.Progress() {
                    public void on(String message, int percent) {
                        publish(percent + "|" + message);
                    }
                });
            }

            @Override
            protected void process(List<String> chunks) {
                if (chunks.isEmpty()) {
                    return;
                }
                String s = chunks.get(chunks.size() - 1);
                int idx = s.indexOf('|');
                try {
                    progress.setValue(Integer.parseInt(s.substring(0, idx)));
                    status.setText(s.substring(idx + 1));
                } catch (Exception ignored) {
                    status.setText(s);
                }
            }

            @Override
            protected void done() {
                if (isCancelled()) {
                    return;
                }
                try {
                    Object info = get();
                    if (info instanceof IpaInfo) {
                        showIpa((IpaInfo) info);
                    } else {
                        show((ApkInfo) info);
                    }
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    status.setText("分析失败");
                    progress.setValue(0);
                    tabs.removeAll();
                    clearLazyTabs();
                    tabs.addTab("错误", errorPanel(cause.getMessage()));
                    if (!ipa) {
                        tabs.addTab("安装到设备", installPanel);
                        tabs.addTab("实时日志", logcatPanel);
                    }
                    JOptionPane.showMessageDialog(MainFrame.this,
                            "无法分析该文件:\n" + cause.getMessage(), "分析失败", JOptionPane.ERROR_MESSAGE);
                }
            }
        };
        worker.execute();
    }

    private JPanel errorPanel(String msg) {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(Theme.BG);
        JTextArea a = new JTextArea("分析失败：\n\n" + msg
                + "\n\n请确认文件是有效的 APK / IPA / ZIP；.ipa 需包含 Payload/*.app/Info.plist，"
                + ".aab 的清单为 Protobuf 格式，仅支持基础信息。");
        a.setEditable(false);
        a.setLineWrap(true);
        a.setWrapStyleWord(true);
        a.setFont(Theme.UI);
        a.setBorder(BorderFactory.createEmptyBorder(30, 30, 30, 30));
        p.add(a, BorderLayout.CENTER);
        return p;
    }

    private void show(final ApkInfo info) {
        current = info;
        currentIpa = null;
        setIosMode(false);
        installPanel.setApkFile(currentFile, info);
        logcatPanel.setApkInfo(currentFile, info);
        tabs.removeAll();
        clearLazyTabs();
        // 概览优先展示，其余标签页在首次点开时再构建，打开大 APK 时界面秒出。
        tabs.addTab("概览", overview(info));
        addLazyTab("签名与指纹", new TabBuilder() {
            public JPanel build() {
                return signing(info);
            }
        });
        addLazyTab("权限清单 (" + info.permissions.size() + ")", new TabBuilder() {
            public JPanel build() {
                return permissions(info);
            }
        });
        addLazyTab("组件清单 (" + info.components.size() + ")", new TabBuilder() {
            public JPanel build() {
                return components(info);
            }
        });
        addLazyTab("原生库与架构", new TabBuilder() {
            public JPanel build() {
                return nativeTab(info);
            }
        });
        addLazyTab("加固检测 (" + info.packing.rows.size() + ")", new TabBuilder() {
            public JPanel build() {
                return packingTab(info);
            }
        });
        addLazyTab("来源与追踪 (" + info.findings.size() + ")", new TabBuilder() {
            public JPanel build() {
                return tracking(info);
            }
        });
        addLazyTab("文件清单 (" + info.entries.size() + ")", new TabBuilder() {
            public JPanel build() {
                return files(info);
            }
        });
        addLazyTab("原始 JSON", new TabBuilder() {
            public JPanel build() {
                return jsonTab(info);
            }
        });
        tabs.addTab("安装到设备", installPanel);
        tabs.addTab("实时日志", logcatPanel);
        tabs.setSelectedIndex(0);
        status.setText("完成: " + (info.containerPath == null
                ? new File(info.analyzedPath).getName() : info.analyzedPath));
        elapsed.setText(info.elapsedMs + " ms");
        progress.setValue(100);
    }

    // ----------------------------------------------------------------- iOS view
    private void showIpa(final IpaInfo info) {
        current = null;
        currentIpa = info;
        setIosMode(true);
        tabs.removeAll();
        clearLazyTabs();
        tabs.addTab("概览", ipaOverview(info));
        addLazyTab("签名与描述文件", new TabBuilder() {
            public JPanel build() {
                return ipaSigning(info);
            }
        });
        addLazyTab("Entitlements (" + info.entitlement.size() + ")", new TabBuilder() {
            public JPanel build() {
                return ipaEntitlements(info);
            }
        });
        addLazyTab("隐私权限 (" + info.privacy.size() + ")", new TabBuilder() {
            public JPanel build() {
                return ipaPrivacy(info);
            }
        });
        addLazyTab("Mach-O 与框架 (" + info.macho.size() + ")", new TabBuilder() {
            public JPanel build() {
                return ipaBinaries(info);
            }
        });
        addLazyTab("文件清单 (" + info.entries.size() + ")", new TabBuilder() {
            public JPanel build() {
                return ipaFiles(info);
            }
        });
        addLazyTab("原始 JSON", new TabBuilder() {
            public JPanel build() {
                return ipaJsonTab(info);
            }
        });
        iosInstallPanel.setIpaFile(currentFile, info);
        tabs.addTab("安装到设备", iosInstallPanel);
        tabs.setSelectedIndex(0);
        status.setText("完成: " + new File(info.analyzedPath).getName());
        elapsed.setText(info.elapsedMs + " ms");
        progress.setValue(100);
    }

    private DetailTab ipaOverview(IpaInfo i) {
        DetailTab t = new DetailTab(false);
        t.addBlock(ipaHeader(i));
        t.addKeyValue("文件信息", i.file);
        t.addKeyValue("应用信息", i.app);
        t.addKeyValue("签名与描述文件", i.signing);
        t.addKeyValue("构建与运行环境", i.build);
        t.addKeyValue("应用配置", i.config);
        StringBuilder s = new StringBuilder();
        for (String w : i.warnings) {
            s.append("[!] ").append(w).append('\n');
        }
        for (String n : i.notes) {
            s.append(" ·  ").append(n).append('\n');
        }
        if (s.length() == 0) {
            s.append("未发现明显风险提示。");
        }
        t.addText("提示与风险", s.toString());
        t.seal();
        return t;
    }

    private DetailTab ipaSigning(IpaInfo i) {
        DetailTab t = new DetailTab(false);
        t.addKeyValue("描述文件与签名", i.signing);
        List<String[]> rows = new ArrayList<String[]>();
        for (ApkInfo.Cert c : i.certs) {
            rows.add(new String[]{c.subject, c.issuer, c.notBefore + " ~ " + c.notAfter,
                    c.sha1Pretty(), c.sha256Pretty(), c.pubKey + " / " + c.sigAlg, c.source});
        }
        t.addTable("描述文件中的开发者证书 (" + i.certs.size() + ")",
                new String[]{"Subject", "颁发者", "有效期", "证书 SHA-1", "证书 SHA-256",
                        "公钥 / 签名算法", "来源"},
                rows, new int[]{320, 280, 260, 220, 320, 180, 160});
        t.addText("说明",
                "IPA 的代码签名由 _CodeSignature/CodeResources 与主程序签名共同校验；"
                        + "开发者身份、Team ID、有效期与设备授权范围来自内嵌的 embedded.mobileprovision。\n"
                        + "描述文件类型：企业（In-House）可在任意设备信任证书后安装，常被第三方渠道使用；"
                        + "Ad Hoc 仅限描述文件中列出的设备 UDID；开发（Development）带 get-task-allow，可调试；"
                        + "App Store 包不含设备列表，通常带有 SC_Info 加密。\n"
                        + "证书 SHA-1 / SHA-256 为 X.509 证书 DER 编码的摘要，可用于比对是否为同一开发者的正版包。");
        t.seal();
        return t;
    }

    private DetailTab ipaEntitlements(IpaInfo i) {
        DetailTab t = new DetailTab(true);
        List<String[]> rows = new ArrayList<String[]>();
        for (Map.Entry<String, String> e : i.entitlement.entrySet()) {
            rows.add(new String[]{e.getKey(), e.getValue()});
        }
        t.addTable("Entitlements（授权项）",
                new String[]{"授权项", "值"}, rows, new int[]{360, 860});
        t.addText("说明",
                "Entitlements 决定应用能使用哪些系统能力（推送、App Groups、iCloud、钥匙串共享、"
                        + "Associated Domains、Network Extensions 等），由描述文件授权并写入代码签名。\n"
                        + "出现 get-task-allow=true 表示该包可被调试；application-identifier 与 Team ID "
                        + "可用于确认包的开发者归属。");
        t.seal();
        return t;
    }

    private DetailTab ipaPrivacy(IpaInfo i) {
        DetailTab t = new DetailTab(true);
        int high = 0;
        int mid = 0;
        for (String[] r : i.privacy) {
            if ("高".equals(r[2])) {
                high++;
            } else if ("中".equals(r[2])) {
                mid++;
            }
        }
        LinkedHashMap<String, String> summary = new LinkedHashMap<String, String>();
        summary.put("隐私权限总数", String.valueOf(i.privacy.size()));
        summary.put("高敏感", String.valueOf(high));
        summary.put("中等敏感", String.valueOf(mid));
        summary.put("低敏感", String.valueOf(i.privacy.size() - high - mid));
        t.addKeyValue("概览", summary);
        t.addTable("Info.plist 隐私权限声明（NS*UsageDescription）",
                new String[]{"权限", "Info.plist 键", "敏感度", "用途说明"},
                i.privacy, new int[]{190, 380, 80, 660});
        t.addText("说明",
                "iOS 要求应用在访问相机、麦克风、定位、相册、通讯录等隐私数据前，"
                        + "必须在 Info.plist 中声明用途说明，否则会被系统拒绝或审核驳回。\n"
                        + "列出的用途说明是开发者填写的用户提示文案，可据此判断应用实际会采集哪些数据；"
                        + "未声明某项权限而代码中尝试访问时，应用会直接崩溃。");
        t.seal();
        return t;
    }

    private DetailTab ipaBinaries(IpaInfo i) {
        DetailTab t = new DetailTab(true);
        t.addTable("Mach-O 可执行文件与框架",
                new String[]{"路径", "类型", "架构", "最低 iOS", "加密", "大小"},
                i.macho, new int[]{450, 110, 190, 120, 160, 120});
        t.addTable("内嵌框架与动态库",
                new String[]{"名称", "类型", "路径"}, i.bundles, new int[]{320, 120, 720});
        if (!i.extensions.isEmpty()) {
            t.addTable("App 扩展与组件",
                    new String[]{"扩展", "类型", "Bundle ID", "路径"},
                    i.extensions, new int[]{220, 130, 380, 520});
        }
        t.addText("架构与加密说明",
                "iOS 真机常见架构为 ARM64（arm64）与 ARMv7（32 位旧设备）；"
                        + "模拟器切片为 x86_64 / arm64-sim，通常不会出现在正式 IPA 中。\n"
                        + "App Store 下发的包会经过 FairPlay 加密（cryptid=1，并带有 SC_Info 目录），"
                        + "静态反编译前需要先脱壳；企业签名或开发包一般未加密。\n"
                        + "内嵌框架（Frameworks/*.framework）与扩展（PlugIns/*.appex）可能包含额外的权限与网络能力，"
                        + "排查第三方 SDK 时应一并检查。");
        t.seal();
        return t;
    }

    private DetailTab ipaFiles(IpaInfo i) {
        DetailTab t = new DetailTab(true);
        t.addKeyValue("文件概览", i.file);
        List<String[]> rows = new ArrayList<String[]>();
        for (ApkInfo.FileEntry e : i.entries) {
            rows.add(e.row());
        }
        t.addTable("IPA（ZIP）条目清单（可按路径/CRC 筛选）",
                new String[]{"条目路径", "大小", "字节数", "压缩后", "压缩方式", "CRC32", "目录"},
                rows, new int[]{480, 110, 120, 110, 130, 100, 70});
        t.seal();
        return t;
    }

    private JPanel ipaJsonTab(final IpaInfo i) {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setBackground(Theme.BG);
        p.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        top.setBackground(Theme.BG);
        JLabel l = new JLabel("完整结构化报告（可全选复制，或用工具栏导出 JSON）");
        l.setFont(Theme.SMALL);
        l.setForeground(Theme.MUTED);
        JButton export = Theme.plain("导出 JSON");
        export.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                export(true);
            }
        });
        top.add(l);
        top.add(export);
        p.add(top, BorderLayout.NORTH);
        JTextArea area = new JTextArea(Report.toJson(i));
        area.setEditable(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        area.setForeground(Theme.TEXT);
        area.setBackground(Theme.CARD);
        area.setCaretPosition(0);
        area.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JScrollPane sp = new JScrollPane(area);
        sp.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        p.add(sp, BorderLayout.CENTER);
        return p;
    }

    private void showWelcome() {
        setIosMode(false);
        tabs.removeAll();
        clearLazyTabs();
        JPanel p = new JPanel(new BorderLayout(0, 12));
        p.setBackground(Theme.BG);
        p.setBorder(BorderFactory.createEmptyBorder(28, 32, 28, 32));
        JPanel drop = new JPanel(new BorderLayout());
        drop.setBackground(new Color(0xECFDF5));
        drop.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(0xA7F3D0), 2),
                BorderFactory.createEmptyBorder(26, 20, 26, 20)));
        JLabel title = new JLabel("把 APK / IPA 文件拖到这里，或点击左上角「打开文件」", SwingConstants.CENTER);
        title.setFont(Theme.TITLE);
        title.setForeground(Theme.PRIMARY_DARK);
        JLabel sub = new JLabel("支持 .apk / .ipa / .apks / .xapk / .apkm / .aab / 其它 ZIP 形式的分发包（单个文件）",
                SwingConstants.CENTER);
        sub.setFont(Theme.UI);
        sub.setForeground(Theme.MUTED);
        drop.add(title, BorderLayout.CENTER);
        drop.add(sub, BorderLayout.SOUTH);
        p.add(drop, BorderLayout.NORTH);

        JTextArea features = new JTextArea();
        features.setEditable(false);
        features.setFont(Theme.UI);
        features.setForeground(Theme.TEXT);
        features.setBackground(Theme.CARD);
        features.setBorder(BorderFactory.createCompoundBorder(
                Theme.section("功能一览"), BorderFactory.createEmptyBorder(8, 12, 8, 12)));
        features.setText(
                "  • 包名 / 应用名称 / 版本名 / versionCode / Min·Target·Compile SDK / 平台构建版本\n"
                        + "  • iOS 应用包 (.ipa)：Bundle ID / 名称 / 版本 / 构建号 / 最低 iOS / 设备族 / Xcode 构建信息\n"
                        + "  • IPA 签名与描述文件：企业 / Ad Hoc / 开发 / App Store 类型、Team ID、过期时间、证书指纹\n"
                        + "  • IPA 权限与结构：Entitlements、隐私权限 (NS*UsageDescription)、Mach-O 架构与 FairPlay 加密、内嵌框架 / 扩展\n"
                        + "  • 文件 MD5（APK / IPA 文件本身，用于校验下载包完整性与比对官方包）\n"
                        + "  • APK 签名 MD5（证书指纹）与签名方式（v1 / v2 / v3 / v3.1 / v4）\n"
                        + "  • 签名方案版本总览：v1、v2、v3、v3.1、v4（.idsig），含签名者 SDK 范围与证书链一致性\n"
                        + "  • 权限清单：uses-permission / 自定义权限，含危险权限与高敏感权限分级、中文说明\n"
                        + "  • 组件清单：Activity / Service / Receiver / Provider，含导出状态、权限、Intent-Filter\n"
                        + "  • 原生库与架构：ABI 汇总、ELF 位数与机器架构、架构匹配校验\n"
                        + "  • 安装来源与追踪（如有）：Source Stamp、渠道标记、归因/统计/推送 SDK、加固壳、构建环境\n"
                        + "  • 安装到设备（Android）：自动检测 adb 设备，单设备直接显示、多设备可选，一键安装（支持多 APK 容器）\n"
                        + "  • 安装到设备（iOS）：自动检测 iPhone / iPad，使用 ideviceinstaller 或 Xcode 15+ devicectl 安装 IPA\n"
                        + "  • 使用 jadx 打开（Android）：自动查找 jadx-gui，按官方参数放宽堆内存，支持分包容器，可一键关闭卡住的 jadx\n"
                        + "  • 实时日志（Android）：仿 Android Studio Logcat，按包名 / 关键字 / 级别筛选，关闭即清理缓存\n"
                        + "  • 设置解读（工具栏「设置」或「帮助 → 设置…」，Ctrl/Cmd+, 可快速打开）：\n"
                        + "      - 依赖环境：adb / jadx 自动查找与一键下载，也可用「指定路径…」选文件或目录，或恢复自动查找；iOS 工具仅检测并给出安装说明\n"
                        + "      - 文件关联：把 .apk / .ipa 设为默认用本软件打开（仅当前用户），可随时取消\n"
                        + "      - 启动行为：控制启动时是否检查缺失依赖，缺少时是否自动下载配置，避免反复询问\n"
                        + "  • 完整 ZIP 条目清单、文本报告 / JSON 报告导出、剪贴板摘要、窗口置顶、跨平台文件关联\n"
                        + "\n"
                        + "  命令行：java -jar AppViewer.jar --cli app.apk      # 输出文本报告（IPA 同理）\n"
                        + "          java -jar AppViewer.jar --json app.ipa     # 输出 JSON\n"
                        + "          java -jar AppViewer.jar --json --out report.json app.apk\n"
                        + "\n"
                        + "  纯 JDK 实现，不依赖 aapt / apksigner / apkanalyzer / 第三方库；macOS、Windows、Linux 通用。\n");
        p.add(features, BorderLayout.CENTER);
        tabs.addTab("概览", p);
        tabs.addTab("安装到设备", installPanel);
        tabs.addTab("实时日志", logcatPanel);
        tabs.setSelectedIndex(0);
        status.setText("就绪 — 拖入 APK / IPA 或点击「打开文件」");
        progress.setValue(0);
    }

    // --------------------------------------------------------------------- tabs
    private DetailTab overview(ApkInfo i) {
        DetailTab t = new DetailTab(false);
        t.addBlock(overviewHeader(i));
        t.addKeyValue("文件信息", i.file);
        t.addKeyValue("应用与包信息", i.app);
        t.addKeyValue("构建与运行环境", i.build);
        LinkedHashMap<String, String> pack = new LinkedHashMap<String, String>();
        pack.put("是否加固", i.packing.status);
        pack.put("加固方式", i.packing.methodText());
        pack.put("检测结论", i.packing.summary);
        t.addKeyValue("加固检测", pack);
        StringBuilder s = new StringBuilder();
        for (String w : i.warnings) {
            s.append("[!] ").append(w).append('\n');
        }
        for (String n : i.notes) {
            s.append(" ·  ").append(n).append('\n');
        }
        if (s.length() == 0) {
            s.append("未发现明显风险提示。");
        }
        t.addText("提示与风险", s.toString());
        t.seal();
        return t;
    }

    private DetailTab signing(ApkInfo i) {
        DetailTab t = new DetailTab(false);
        t.addTable("签名方案版本（v1 / v2 / v3 / v3.1 / v4）",
                new String[]{"签名方案", "状态", "最低 Android 版本", "证据 / 说明"},
                i.schemeRows, new int[]{170, 90, 200, 620});

        List<String[]> certRows = new ArrayList<String[]>();
        int certCount = 0;
        for (ApkInfo.Signer s : i.signing.signers) {
            for (ApkInfo.Cert c : s.certs) {
                certCount++;
                certRows.add(new String[]{s.scheme, s.sdkRange(), c.md5Pretty(), c.sha1Pretty(),
                        c.sha256Pretty(), c.subject + "  |  颁发者: " + c.issuer,
                        c.notBefore + " ~ " + c.notAfter, c.pubKey + " / " + c.sigAlg, c.source});
            }
        }
        t.addTable("签名者证书与指纹（MD5 / SHA-1 / SHA-256）",
                new String[]{"方案", "SDK 范围", "证书 MD5", "证书 SHA-1", "证书 SHA-256",
                        "Subject / 颁发者", "有效期", "公钥 / 签名算法", "来源"},
                certRows,
                new int[]{80, 120, 155, 215, 330, 330, 260, 160, 170});

        LinkedHashMap<String, String> summary = new LinkedHashMap<String, String>();
        summary.put("已启用方案", i.schemeSummary());
        summary.put("签名者数量", String.valueOf(i.signing.signers.size()));
        summary.put("证书数量", String.valueOf(certCount));
        summary.put("主证书 MD5", i.primary().cert == null ? "无" : i.primary().cert.md5Pretty());
        summary.put("主证书 SHA-1", i.primary().cert == null ? "无" : i.primary().cert.sha1Pretty());
        summary.put("主证书 SHA-256", i.primary().cert == null ? "无" : i.primary().cert.sha256Pretty());
        summary.put("v4 外部签名文件", i.signing.v4Evidence.length() > 0 ? i.signing.v4Evidence : "未发现 .idsig");
        summary.put("zipalign 对齐", i.zipAlign.fourByteText);
        summary.put("原生库页对齐", i.zipAlign.hasStoredSo ? i.zipAlign.soPageText
                : "不适用（无 STORED 方式存放的 .so）");
        t.addKeyValue("主签名指纹速览", summary);

        if (!i.zipAlign.issues.isEmpty()) {
            StringBuilder z = new StringBuilder();
            for (String issue : i.zipAlign.issues) {
                z.append("· ").append(issue).append('\n');
            }
            t.addText("zipalign / 页对齐问题条目（前 8 条）", z.toString());
        }

        StringBuilder details = new StringBuilder();
        for (String d : i.signing.details) {
            details.append("· ").append(d).append('\n');
        }
        if (details.length() == 0) {
            details.append("（无）");
        }
        t.addText("签名块、META-INF 与属性细节", details.toString());
        t.addText("说明",
                "证书指纹是对 X.509 证书 DER 编码计算的摘要，可用于比对官方包是否一致；"
                        + "其中「签名 MD5」就是开发者平台/第三方 SDK 常要求填写的那串 MD5。\n"
                        + "「文件 MD5」则是对整个 APK 文件计算的摘要，用于校验下载包是否完整、是否与官方分发包一致；"
                        + "两者含义不同，请勿混淆。\n"
                        + "「签名方式」列出该 APK 实际启用的签名方案版本（v1 / v2 / v3 / v3.1 / v4）。\n"
                        + "v2/v3/v3.1 的证书来自 ZIP 中央目录之前的 APK Signing Block；\n"
                        + "v1 来自 META-INF/*.RSA|DSA|EC 中的 PKCS#7 证书；\n"
                        + "v4 基于 fs-verity，签名数据存放在 APK 外部的同名 .idsig 文件中，因此仅能检测其存在。\n"
                        + "不同签名方案证书不一致时，可能是正常的密钥轮换，也可能是签名被替换，请结合官方渠道核对。\n"
                        + "zipalign 检测未压缩条目的数据偏移是否按 4 字节对齐；若 .so 以 STORED 存放，"
                        + "还需按 16 KB 页对齐，否则 Android 15+ 的 16 KB 页面设备可能拒绝加载。");
        t.seal();
        return t;
    }

    private DetailTab permissions(ApkInfo i) {
        DetailTab t = new DetailTab(true);
        int dangerous = 0;
        int special = 0;
        int custom = 0;
        StringBuilder risky = new StringBuilder();
        for (ApkInfo.Permission p : i.permissions) {
            if (p.risk.equals("危险权限")) {
                dangerous++;
                risky.append("· [危险] ").append(p.name).append(" — ").append(p.description).append('\n');
            } else if (p.risk.equals("特殊/高敏感") || p.risk.equals("系统/特权")) {
                special++;
                risky.append("· [高敏感] ").append(p.name).append(" — ").append(p.description).append('\n');
            }
            if (p.kind.equals("自定义权限声明")) {
                custom++;
            }
        }
        LinkedHashMap<String, String> sum = new LinkedHashMap<String, String>();
        sum.put("权限条目总数", String.valueOf(i.permissions.size()));
        sum.put("危险权限 (运行时申请)", String.valueOf(dangerous));
        sum.put("高敏感 / 系统特权", String.valueOf(special));
        sum.put("自定义权限声明", String.valueOf(custom));
        t.addKeyValue("权限概览", sum);
        List<String[]> rows = new ArrayList<String[]>();
        for (ApkInfo.Permission p : i.permissions) {
            rows.add(p.row());
        }
        t.addTable("权限清单", new String[]{"权限名称", "类型", "风险分级", "保护级别", "说明",
                        "maxSdkVersion", "来源节点"}, rows,
                new int[]{350, 130, 110, 130, 230, 120, 150});
        t.addText("高敏感权限提示", risky.length() == 0 ? "未发现危险或高敏感权限。" : risky.toString());
        t.seal();
        return t;
    }

    private DetailTab components(ApkInfo i) {
        DetailTab t = new DetailTab(true);
        LinkedHashMap<String, String> sum = new LinkedHashMap<String, String>();
        int[] counts = new int[5];
        for (ApkInfo.Component c : i.components) {
            if (c.type.equals("Activity")) {
                counts[0]++;
            } else if (c.type.equals("Activity-Alias")) {
                counts[1]++;
            } else if (c.type.equals("Service")) {
                counts[2]++;
            } else if (c.type.equals("BroadcastReceiver")) {
                counts[3]++;
            } else if (c.type.equals("ContentProvider")) {
                counts[4]++;
            }
        }
        sum.put("组件总数", String.valueOf(i.components.size()));
        sum.put("Activity / Alias", counts[0] + " / " + counts[1]);
        sum.put("Service", String.valueOf(counts[2]));
        sum.put("BroadcastReceiver", String.valueOf(counts[3]));
        sum.put("ContentProvider", String.valueOf(counts[4]));
        sum.put("启动入口 (MAIN + LAUNCHER)", empty(i.app.get("启动入口")));
        t.addKeyValue("组件概览", sum);
        List<String[]> rows = new ArrayList<String[]>();
        for (ApkInfo.Component c : i.components) {
            rows.add(c.row());
        }
        t.addTable("组件清单", new String[]{"类型", "组件名", "导出状态", "权限", "Intent-Filter",
                        "其他属性", "提示"}, rows,
                new int[]{140, 340, 200, 170, 340, 330, 190});
        t.addText("说明",
                "导出判定：优先使用 android:exported 显式值；未声明但有 intent-filter 时，"
                        + "Android 12 (targetSdk 31) 以下默认导出，Android 12+ 必须显式声明。\n"
                        + "导出且无权限保护的组件可被其他应用直接调用，是常见的攻击面。");
        t.seal();
        return t;
    }

    private DetailTab nativeTab(ApkInfo i) {
        DetailTab t = new DetailTab(true);
        t.addKeyValue("架构概览", i.abi);
        Map<String, long[]> stat = new LinkedHashMap<String, long[]>();
        Map<String, String> sample = new LinkedHashMap<String, String>();
        Map<String, String> machine = new LinkedHashMap<String, String>();
        for (ApkInfo.NativeLib l : i.nativeLibs) {
            long[] s = stat.get(l.abi);
            if (s == null) {
                s = new long[]{0, 0};
                stat.put(l.abi, s);
                sample.put(l.abi, l.name);
                machine.put(l.abi, l.machine);
            }
            s[0]++;
            s[1] += Math.max(0, l.size);
        }
        List<String[]> abiRows = new ArrayList<String[]>();
        for (Map.Entry<String, long[]> e : stat.entrySet()) {
            String bits = "—";
            for (ApkInfo.NativeLib l : i.nativeLibs) {
                if (l.abi.equals(e.getKey())) {
                    bits = l.elfClass;
                    break;
                }
            }
            abiRows.add(new String[]{e.getKey(), String.valueOf(e.getValue()[0]),
                    Digests.humanSize(e.getValue()[1]), bits,
                    sample.get(e.getKey()), machine.get(e.getKey())});
        }
        t.addTable("ABI 目录汇总", new String[]{"ABI", "库数量", "总大小", "ELF 类别", "代表库", "ELF 机器架构"},
                abiRows, new int[]{170, 100, 130, 110, 240, 240});
        List<String[]> rows = new ArrayList<String[]>();
        for (ApkInfo.NativeLib l : i.nativeLibs) {
            rows.add(l.row());
        }
        t.addTable("原生库文件明细", new String[]{"路径", "ABI", "文件名", "大小", "ELF 类别",
                        "机器架构", "压缩方式", "架构校验", "16 KB 页对齐"}, rows,
                new int[]{350, 120, 180, 95, 85, 175, 100, 160, 140});
        t.addText("架构说明",
                "常见 ABI：armeabi-v7a (ARM 32 位)、arm64-v8a (ARM 64 位)、x86、x86_64、mips/mips64。\n"
                        + "适配 64 位的设备要求应用提供对应 64 位库；extractNativeLibs=false 时 .so 需以 STORED 方式页对齐存放。\n"
                        + "若 ELF 头与所在 ABI 目录不匹配或不是标准 ELF，通常是加固/加密壳或多架构打包错误。\n"
                        + "16 KB 页对齐：Android 15 起支持 16 KB 页面大小的设备要求 64 位 .so 的 PT_LOAD 段 p_align ≥ 16384；"
                        + "使用 NDK r28+（默认 16 KB 对齐）或 AGP 8.5+ 重新构建即可，"
                        + "以 STORED 存放的 .so 还需用 zipalign -P 16（或 zipalign -f -p 4 之后的 AGP 新版默认行为）保证包内 16 KB 对齐。");
        t.seal();
        return t;
    }

    private DetailTab packingTab(ApkInfo i) {
        DetailTab t = new DetailTab(true);
        LinkedHashMap<String, String> sum = new LinkedHashMap<String, String>();
        sum.put("是否加固", i.packing.status);
        sum.put("加固方式", i.packing.methodText());
        sum.put("检测结论", i.packing.summary);
        sum.put("证据数", String.valueOf(i.packing.rows.size()));
        t.addKeyValue("检测结论", sum);
        t.addTable("加固特征与证据", new String[]{"厂商 / 标识", "加固方式", "置信度", "证据", "位置"},
                i.packing.rows, new int[]{250, 230, 90, 430, 240});
        t.addText("检测说明",
                "基于 ZIP 条目名（如 libjiagu.so / libshell.so）、classes*.dex 与 resources.arsc 中的壳特征字符串、"
                        + "以及 DEX 缺失等结构性线索静态识别。\n"
                        + "「高」= 文件名命中已知壳；「中」= DEX/资源中出现壳特征字符串；「低」= 结构性疑似。\n"
                        + "静态检测只能识别已知特征，不能证明未检出的包一定未加固；被加固的 APK 其真实 DEX 可能被隐藏，"
                        + "权限、组件与 SDK 线索可能不完整。");
        t.seal();
        return t;
    }

    private DetailTab tracking(ApkInfo i) {
        DetailTab t = new DetailTab(true);
        t.addText("关于「安装来源与追踪信息」",
                "安装器包名（installerPackageName / 从哪个商店安装）是设备安装时由系统记录的状态，"
                        + "APK 文件本身并不包含，静态分析无法取得。\n"
                        + "下面列出的是 APK 内可静态提取的线索：APK Signing Block 中的来源印章（Source Stamp）、"
                        + "外部 v4 .idsig、META-INF/ 与 assets/ 中的渠道标记、清单 meta-data 中的渠道/归因键、"
                        + "DEX 中的统计/归因/推送 SDK、设备标识（OAID/GAID）SDK、加固壳以及 JAR 构建环境信息。\n"
                        + "带有 Google Play Source Stamp 的包通常可认为是商店原版；"
                        + "出现第三方渠道号或未知签名证书时，需警惕非官方修改包。");
        List<String[]> rows = new ArrayList<String[]>();
        for (ApkInfo.Finding f : i.findings) {
            rows.add(f.row());
        }
        t.addTable("来源 / 渠道 / 追踪线索", new String[]{"类别", "标识 / 名称", "值 / 证据", "位置", "说明"},
                rows, new int[]{190, 240, 330, 200, 380});
        t.addKeyValue("AndroidManifest meta-data", i.metaData);
        t.addKeyValue("设备特性声明 (uses-feature)", i.features);
        if (!i.packageEntries.isEmpty()) {
            LinkedHashMap<String, String> m = new LinkedHashMap<String, String>();
            int n = 1;
            for (String e : i.packageEntries) {
                m.put("容器 APK #" + (n++), e);
            }
            t.addKeyValue("容器内的 APK 列表", m);
        }
        t.seal();
        return t;
    }

    private DetailTab files(ApkInfo i) {
        DetailTab t = new DetailTab(true);
        t.addKeyValue("文件概览", i.file);
        List<String[]> rows = new ArrayList<String[]>();
        for (ApkInfo.FileEntry e : i.entries) {
            rows.add(e.row());
        }
        t.addTable("ZIP 条目清单（可按路径/CRC 筛选）",
                new String[]{"条目路径", "大小", "字节数", "压缩后", "压缩方式", "CRC32", "目录"},
                rows, new int[]{480, 110, 120, 110, 130, 100, 70});
        t.seal();
        return t;
    }

    private JPanel jsonTab(ApkInfo i) {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setBackground(Theme.BG);
        p.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        top.setBackground(Theme.BG);
        JLabel l = new JLabel("完整结构化报告（可全选复制，或用工具栏导出 JSON）");
        l.setFont(Theme.SMALL);
        l.setForeground(Theme.MUTED);
        JButton export = Theme.plain("导出 JSON");
        export.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                export(true);
            }
        });
        top.add(l);
        top.add(export);
        p.add(top, BorderLayout.NORTH);
        JTextArea area = new JTextArea(Report.toJson(i));
        area.setEditable(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        area.setForeground(Theme.TEXT);
        area.setBackground(Theme.CARD);
        area.setCaretPosition(0);
        area.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JScrollPane sp = new JScrollPane(area);
        sp.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        p.add(sp, BorderLayout.CENTER);
        return p;
    }

    // ------------------------------------------------------------------- export
    private void export(boolean json) {
        if (current == null && currentIpa == null) {
            JOptionPane.showMessageDialog(this, "请先打开一个 APK / IPA 文件", "提示", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String base = current != null ? current.file.get("文件名") : currentIpa.file.get("文件名");
        if (base == null) {
            base = "report";
        }
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        JFileChooser chooser = new JFileChooser(lastDir);
        chooser.setDialogTitle(json ? "导出 JSON 报告" : "导出文本报告");
        chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), base + (json ? ".json" : ".txt")));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File out = chooser.getSelectedFile();
        lastDir = out.getParentFile();
        try {
            String content;
            if (currentIpa != null) {
                content = json ? Report.toJson(currentIpa) : Report.toText(currentIpa);
            } else {
                content = json ? Report.toJson(current) : Report.toText(current);
            }
            Files.write(out.toPath(), content.getBytes(Charset.forName("UTF-8")));
            status.setText("已导出 " + out.getAbsolutePath());
            JOptionPane.showMessageDialog(this, "报告已保存:\n" + out.getAbsolutePath(),
                    "导出成功", JOptionPane.INFORMATION_MESSAGE);
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "导出失败: " + e.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void copySummary() {
        if (current == null && currentIpa == null) {
            JOptionPane.showMessageDialog(this, "请先打开一个 APK / IPA 文件", "提示", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        copy(currentIpa != null ? Report.toSummary(currentIpa) : Report.toSummary(current));
        status.setText("已复制信息摘要到剪贴板");
    }

    private void copyPackage() {
        if (currentIpa != null) {
            copy(currentIpa.app.get("Bundle ID"));
            status.setText("已复制 Bundle ID: " + currentIpa.app.get("Bundle ID"));
            return;
        }
        if (current == null) {
            return;
        }
        copy(current.app.get("包名"));
        status.setText("已复制包名: " + current.app.get("包名"));
    }

    private void copy(String text) {
        if (text == null) {
            return;
        }
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
        } catch (Exception ignored) {
            // 忽略无剪贴板环境
        }
    }

    private void openWithJadx() {
        final File file = currentFile;
        if (file == null || !file.isFile()) {
            JOptionPane.showMessageDialog(this, "请先打开一个 APK 文件（jadx 仅支持 Android 格式）",
                    "提示", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (currentIpa != null || IpaAnalyzer.isIpa(file)) {
            showText("jadx 不支持 IPA",
                    "jadx 只能反编译 Android 的 APK / DEX / AAB 等格式，无法打开 iOS 的 .ipa 包。\n\n"
                            + "本工具对 IPA 可查看：Info.plist、描述文件与证书、Entitlements、隐私权限、"
                            + "Mach-O 架构与加密状态、内嵌框架 / 扩展、完整文件清单。\n"
                            + "如需反编译 iOS 可执行文件，请使用 Hopper Disassembler、IDA Pro 等支持 Mach-O 的工具。");
            return;
        }
        status.setText("正在启动 jadx …");
        new SwingWorker<JadxLauncher.Result, Void>() {
            @Override
            protected JadxLauncher.Result doInBackground() {
                return JadxLauncher.open(file);
            }

            @Override
            protected void done() {
                JadxLauncher.Result r;
                try {
                    r = get();
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    status.setText("jadx 启动失败");
                    showText("无法启动 jadx", "启动 jadx 失败: " + cause.getMessage());
                    return;
                }
                if (r.ok) {
                    // 成功时只更新状态栏：jadx 窗口是独立进程，弹出模态框会抢焦点、挡住后续操作
                    int nl = r.message.indexOf('\n');
                    String first = nl < 0 ? r.message : r.message.substring(0, nl);
                    status.setText("jadx: " + first);
                } else {
                    status.setText("jadx 启动失败");
                    showText("无法启动 jadx", r.message);
                }
            }
        }.execute();
    }

    /** 关闭由本程序启动的 jadx（窗口卡死时用进程级终止兜底）。 */
    private void closeJadx() {
        int count = JadxLauncher.runningCount();
        if (count == 0) {
            status.setText("没有由本程序启动、仍在运行的 jadx");
            return;
        }
        String msg = JadxLauncher.closeAll();
        status.setText(msg);
        showText("关闭 jadx", msg + "\n\n若窗口仍在，请稍等片刻或到「活动监视器」中结束对应的 java 进程。");
    }

    /** 启动时提示：一键下载并配置 / 以后再说 / 不再提示，全部可一键完成，不需要手动配置。 */
    private int showEnvironmentPrompt(List<EnvironmentManager.Status> statuses) {
        StringBuilder sb = new StringBuilder("首次使用需要补齐以下组件：\n\n");
        for (EnvironmentManager.Status s : statuses) {
            if (s.downloadable && s.missing()) {
                sb.append("• ").append(s.tool.title).append(" — ").append(s.tool.purpose).append('\n');
            }
        }
        sb.append("\n点击「一键下载并配置」后会自动下载到本软件私有目录并直接使用，\n")
                .append("无需安装 Android SDK，也无需配置 PATH。\n")
                .append("暂时不用安装到设备或 jadx 反编译可点「以后再说」，\n")
                .append("之后仍可从「设置」中一键补齐。");

        JTextArea text = new JTextArea(sb.toString(), 12, 56);
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setFont(Theme.UI);
        text.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        JCheckBox auto = new JCheckBox("以后启动时自动下载并配置，不再询问");
        auto.setFont(Theme.SMALL);
        auto.setBackground(Theme.CARD);
        envAutoDownloadChoice = auto;

        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.setBackground(Theme.CARD);
        panel.add(text, BorderLayout.CENTER);
        panel.add(auto, BorderLayout.SOUTH);

        Object[] options = {"一键下载并配置（推荐）", "以后再说", "不再提示"};
        envPromptActive = true;
        startupPromptShown = true;
        int choice = JOptionPane.showOptionDialog(this, panel, "依赖环境检测",
                JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        envAutoDownloadChoice = null;
        envPromptActive = false;
        if (choice == 1) {
            return ENV_LATER;
        }
        if (choice == 2) {
            return ENV_NEVER;
        }
        return choice;
    }

    private void downloadEnvironment(final List<EnvironmentManager.Status> statuses) {
        final List<EnvironmentManager.Tool> missing = EnvironmentManager.missingDownloadable(statuses);
        if (missing.isEmpty()) {
            status.setText("adb / jadx 均已就绪，无需下载");
            showText("依赖环境检测结果", EnvironmentManager.describe(statuses));
            return;
        }
        EnvironmentUi.download(this, missing, "正在下载依赖环境", new EnvironmentUi.Callback() {
            public void done(EnvironmentManager.Result result, Exception error) {
                if (error != null) {
                    status.setText("依赖环境下载失败");
                    showText("环境依赖下载结果", "下载过程异常: " + error.getMessage());
                } else if (result != null) {
                    status.setText(result.ok ? "依赖环境已下载并配置"
                            : "部分依赖下载失败，请到「设置」手动配置");
                    showText("环境依赖下载结果", result.message);
                }
                installPanel.refreshAdbPath();
            }
        });
    }

    // ------------------------------------------------------------------ settings
    /** 打开统一设置窗口（依赖环境、文件关联、启动行为）；已打开时直接前置，避免重复叠开。 */
    void openSettings() {
        for (java.awt.Window window : java.awt.Window.getWindows()) {
            if (window instanceof SettingsDialog && window.isVisible()) {
                window.toFront();
                return;
            }
        }
        new SettingsDialog(this).setVisible(true);
    }

    /** 设置窗口下载或修改路径后，刷新依赖这些工具的面板。 */
    void environmentChanged() {
        installPanel.refreshAdbPath();
    }

    void setStatusText(String text) {
        status.setText(text);
    }

    /** 设置窗口做文件关联时用作示例的目标文件。 */
    File openedFile() {
        return currentFile;
    }

    private void showAbout() {
        showText("关于 App Viewer", aboutText());
    }

    private void showText(String title, String text) {
        JTextArea a = new JTextArea(text, 16, 62);
        a.setEditable(false);
        a.setLineWrap(true);
        a.setWrapStyleWord(true);
        a.setFont(Theme.UI);
        a.setCaretPosition(0);
        a.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JOptionPane.showMessageDialog(this, new JScrollPane(a), title, JOptionPane.INFORMATION_MESSAGE);
    }

    private static String empty(String s) {
        return s == null || s.length() == 0 ? "—" : s;
    }

    private static String usageText() {
        return "图形界面\n"
                + "  1) 点击「打开文件」，或把单个 APK / IPA / .apks / .xapk 文件拖入窗口；\n"
                + "  2) 也可在命令行传入文件路径：java -jar AppViewer.jar app.apk（或 app.ipa）；\n"
                + "  3) 「设置 → 文件关联」可设置文件右键/双击打开；\n"
                + "  4) 「编辑 → 复制包名」相当于 APK Helper 的『获取 apk 包名』，结果直接进剪贴板；\n"
                + "     IPA 下则复制 Bundle ID；\n"
                + "  5) 表格支持关键字筛选与 Ctrl/Cmd+C 复制选中行。\n\n"
                + "iOS 应用包 (IPA)\n"
                + "  1) 打开 .ipa 后默认显示「概览」：图标、应用名称、Bundle ID、版本 / 构建号、最低 iOS、\n"
                + "     设备族、Team ID、签名类型、Mach-O 架构与 FairPlay 加密状态；\n"
                + "  2) 「签名与描述文件」：企业 / Ad Hoc / 开发 / App Store 类型、Team、过期时间、\n"
                + "     授权设备数、证书 Subject / 颁发者 / SHA-1 / SHA-256；\n"
                + "  3) 「Entitlements」：推送、App Groups、iCloud、Associated Domains 等授权项；\n"
                + "  4) 「隐私权限」：Info.plist 中的 NS*UsageDescription 按敏感度分级并列出用途说明；\n"
                + "  5) 「Mach-O 与框架」：主程序、Frameworks、PlugIns 的架构、最低 iOS、加密状态与大小；\n"
                + "  6) 「文件清单」展示完整 ZIP 条目；「原始 JSON」可复制或导出结构化报告；\n"
                + "  7) 「安装到设备」可把当前 IPA 安装到已连接的 iPhone / iPad：自动检测设备，\n"
                + "     优先使用 ideviceinstaller，未安装时使用 Xcode 15+ 的 devicectl（需 iOS 16+ 开发者模式）；\n"
                + "     IPA 不显示「实时日志」标签页；jadx 不支持 IPA，会给出提示。\n\n"
                + "安装到设备\n"
                + "  1) 点击工具栏「安装到设备」，程序自动查找 adb（也可手动指定路径）；\n"
                + "  2) 打开本标签页会自动刷新一次设备；也可随时点「刷新设备」：只有一台设备时直接显示并自动选中，多台设备则列出可选项；\n"
                + "  3) 选好设备后点「安装到选中设备」，安装结束后会在「安装结果」绿色/红色结果条中常驻显示成功或失败、设备、应用与耗时，\n"
                + "     点「安装并启动应用」则安装成功后自动启动应用（解析 LAUNCHER Activity，失败时回退 monkey 启动）；\n"
                + "     同时弹出结果对话框、底部状态栏同步提示，成功时还有提示音；日志区保留完整 adb 输出；\n"
                + "  4) 默认覆盖安装 -r，可另选允许降级 / 允许测试包 / 授予所有运行时权限；\n"
                + "  5) .apks/.xapk 容器会自动解出全部分包，用 adb install-multiple 安装。\n\n"
                + "实时日志\n"
                + "  1) 点击工具栏「实时日志」或「工具 → 实时日志 (logcat)」；\n"
                + "  2) 选择设备后点「读取应用」，可直接从手机里挑选已安装应用包名（可只列第三方应用）；\n"
                + "     也可手动输入包名，留空表示查看全部进程日志；\n"
                + "  3) 选级别与「Tag过滤」，点「开始采集」；每次开始会先清空设备端历史缓冲区，避免重复灌入旧日志；\n"
                + "     「暂停」冻结显示、「继续」恢复、「清除」清空表格、「停止」结束采集；运行中修改级别 / 包名 / Tag 过滤即时生效；\n"
                + "  4) 「查找」框可实时定位内容，勾选「正则」支持正则表达式，Enter 下一个、Shift+Enter 上一个，\n"
                + "     命中行黄色高亮并显示 1/N 计数；双击某行可把该 Tag 填入过滤框；\n"
                + "  5) 「另存为…」/ Cmd(Ctrl)+S 可把日志保存为 .txt/.log，可选择保存「当前筛选结果」、\n"
                + "     「全部缓存日志」或「仅选中行」，文件头会记录设备、过滤条件与保存范围；\n"
                + "  6) 默认缓存 100 万条（可在「缓存上限」切换），支持「自动尾行」「首行固定」与按列宽「自动换行」；\n"
                + "     点「停止」、关闭标签或退出程序都会终止 adb logcat 并清空日志缓存。\n\n"
                + "使用 jadx 打开\n"
                + "  1) 点击工具栏「jadx 打开」或「工具 → 使用 jadx 打开」用 jadx-gui 反编译当前 APK；\n"
                + "  2) 程序自动查找 jadx-gui（PATH / JADX_HOME / 常见安装目录 / all-in-one jar），\n"
                + "     找不到时可在「设置 → 依赖环境」中手动指定；\n"
                + "  3) 启动时按 jadx 官方脚本的关键参数设置堆内存（约 70% 物理内存），\n"
                + "     大 APK 不会因为默认堆太小而长时间 GC 或直接失败；\n"
                + "  4) 同一个文件只会启动一个 jadx，重复点击不会叠加进程；\n"
                + "  5) jadx 窗口卡住关不掉时，点工具栏「关闭 jadx」（或「工具 → 关闭 jadx」）强制结束；\n"
                + "  6) .apks / .zip 分包包会自动提取 base.apk 到稳定缓存再交给 jadx；\n"
                + "     .xapk / .apkm / .aab 由 jadx 原生解析（会合并分包 dex）。\n\n"
                + "命令行\n"
                + "  java -jar AppViewer.jar --cli app.apk                 输出文本报告到终端\n"
                + "  java -jar AppViewer.jar --json app.apk                输出 JSON 到终端\n"
                + "  java -jar AppViewer.jar --json --out r.json app.apk  写入文件\n"
                + "  java -jar AppViewer.jar --cli app.ipa                 IPA 同样输出文本报告\n"
                + "  java -jar AppViewer.jar --install app.apk             安装（单设备自动选择）\n"
                + "  java -jar AppViewer.jar --install --serial X app.apk  指定设备安装\n"
                + "  java -jar AppViewer.jar --help\n\n"
                + "注意\n"
                + "  · 本工具只做静态分析，不执行 APK / IPA、不联网、不修改被分析文件；\n"
                + "  · .aab 的清单是 Protobuf 格式，无法解析包名/权限/组件，但哈希、签名、库仍可查看；\n"
                + "  · 加固壳可能隐藏真实 DEX，导致权限/组件/SDK 痕迹不完整；\n"
                + "  · 安装器包名属于设备侧状态，APK 中不存在，仅能列出包内自带的渠道/归因信息；\n"
                + "  · IPA 的签名信息来自内嵌 embedded.mobileprovision，缺失时只能确认代码签名文件是否存在。\n";
    }

    private static String aboutText() {
        return "App Viewer " + Updater.VERSION + "\n\n"
                + "一个跨平台的 APK / IPA / 类 APK 包信息查看工具，纯 Java 实现（JDK 8+，无第三方依赖）。\n"
                + "Android（APK）能力：\n"
                + "  · 文件 MD5（APK / IPA 文件本身；菜单「编辑 → 复制文件 MD5」可单独复制）\n"
                + "  · APK 签名 MD5 与签名方式（v1 / v2 / v3 / v3.1 / v4）\n"
                + "  · 签名方案版本 v1 / v2 / v3 / v3.1 / v4（含 .idsig 检测）\n"
                + "  · 权限清单与风险分级\n"
                + "  · 四大组件清单与导出状态\n"
                + "  · 原生库与 CPU 架构（ELF 头校验）\n"
                + "  · 加固检测（是否加固、加固厂商与技术方式、证据与置信度）\n"
                + "  · 安装来源与追踪信息（Source Stamp、渠道、归因 SDK、加固壳）\n"
                + "  · 依赖环境检测与自动下载（adb / jadx，支持手动指定路径）\n"
                + "  · adb 设备检测与一键安装（单设备直显、多设备可选、安装日志）\n"
                + "iOS（IPA）能力：\n"
                + "  · Info.plist：Bundle ID、名称、版本、构建号、最低 iOS、设备族、Xcode 构建信息\n"
                + "  · 描述文件：企业 / Ad Hoc / 开发 / App Store 类型、Team、有效期、设备授权\n"
                + "  · 证书指纹（SHA-1 / SHA-256）与 Entitlements\n"
                + "  · 隐私权限（NS*UsageDescription）与敏感度分级\n"
                + "  · Mach-O 架构、最低 iOS、FairPlay 加密、内嵌框架 / 扩展\n\n"
                + "解析全部由内置代码实现：二进制 AXML、resources.arsc、PKCS#7 证书、\n"
                + "APK Signing Block、ELF 头、XML / 二进制 plist、Mach-O 头，\n"
                + "不依赖 aapt / apksigner / apkanalyzer / plutil。\n\n"
                + "适用于 macOS / Windows / Linux。\n";
    }

    // ---------------------------------------------------------- overview header
    /** 概览顶部：应用图标、名称、包名、版本，以及签名方案与关键指标。 */
    private JPanel overviewHeader(ApkInfo i) {
        JPanel card = new JPanel(new BorderLayout(16, 8));
        card.setBackground(Theme.CARD);

        JLabel icon = new JLabel("", SwingConstants.CENTER);
        icon.setPreferredSize(new Dimension(88, 88));
        icon.setMinimumSize(new Dimension(88, 88));
        javax.swing.ImageIcon ic = Theme.icon(i.icon, 88);
        if (ic != null) {
            icon.setIcon(ic);
        } else {
            icon.setText("APK");
            icon.setFont(new Font(Font.DIALOG, Font.BOLD, 22));
            icon.setForeground(Theme.PRIMARY_DARK);
            icon.setOpaque(true);
            icon.setBackground(new Color(0xECFDF5));
            icon.setBorder(BorderFactory.createLineBorder(new Color(0xA7F3D0), 1));
        }
        card.add(icon, BorderLayout.WEST);

        JPanel text = new JPanel();
        text.setLayout(new BoxLayout(text, BoxLayout.Y_AXIS));
        text.setBackground(Theme.CARD);
        JLabel name = new JLabel(i.appName());
        name.setFont(new Font(Font.DIALOG, Font.BOLD, 20));
        name.setForeground(Theme.TEXT);
        JLabel pkg = new JLabel(empty(i.app.get("包名")));
        pkg.setFont(Theme.MONO);
        pkg.setForeground(Theme.BLUE);
        JLabel ver = new JLabel("版本 " + empty(i.app.get("版本名"))
                + "   ·   versionCode " + empty(i.app.get("内部版本号(versionCode)")));
        ver.setFont(Theme.UI);
        ver.setForeground(Theme.MUTED);
        name.setAlignmentX(Component.LEFT_ALIGNMENT);
        pkg.setAlignmentX(Component.LEFT_ALIGNMENT);
        ver.setAlignmentX(Component.LEFT_ALIGNMENT);
        text.add(name);
        text.add(Box.createVerticalStrut(6));
        text.add(pkg);
        text.add(Box.createVerticalStrut(4));
        text.add(ver);
        card.add(text, BorderLayout.CENTER);

        JPanel actions = new JPanel(new GridLayout(2, 1, 0, 6));
        actions.setBackground(Theme.CARD);
        JButton copyPkg = Theme.plain("复制包名");
        copyPkg.setFont(Theme.SMALL);
        copyPkg.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                copyPackage();
            }
        });
        JButton copySum = Theme.plain("复制摘要");
        copySum.setFont(Theme.SMALL);
        copySum.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                copySummary();
            }
        });
        actions.add(copyPkg);
        actions.add(copySum);
        card.add(actions, BorderLayout.EAST);

        JPanel south = new JPanel();
        south.setLayout(new BoxLayout(south, BoxLayout.Y_AXIS));
        south.setBackground(Theme.CARD);

        JPanel chips = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 2));
        chips.setBackground(Theme.CARD);
        chips.setAlignmentX(Component.LEFT_ALIGNMENT);
        addChip(chips, "v1", i.signing.v1);
        addChip(chips, "v2", i.signing.v2);
        addChip(chips, "v3", i.signing.v3);
        addChip(chips, "v3.1", i.signing.v31);
        addChip(chips, "v4", i.signing.v4);
        south.add(chips);

        JPanel facts = new JPanel(new FlowLayout(FlowLayout.LEFT, 16, 2));
        facts.setBackground(Theme.CARD);
        facts.setAlignmentX(Component.LEFT_ALIGNMENT);
        facts.add(fact("大小", i.file.get("文件大小")));
        facts.add(fact("Min SDK", i.app.get("Min SDK")));
        facts.add(fact("Target SDK", i.app.get("Target SDK")));
        facts.add(fact("权限 / 组件", i.permissions.size() + " / " + i.components.size()));
        facts.add(fact("原生 ABI", i.app.get("原生架构")));
        facts.add(fact("zipalign", !i.zipAlign.parsed ? "未检测"
                : (i.zipAlign.storedCount == 0 ? "不适用"
                : (i.zipAlign.aligned() ? "已对齐" : "未对齐"))));
        facts.add(fact("加固", i.packing.status
                + (i.packing.detected ? " · " + i.packing.methodText() : "")));
        south.add(facts);

        JLabel sign = new JLabel("签名 MD5 " + (i.primary().cert == null ? "无" : i.primary().cert.md5Pretty())
                + "     " + empty(i.file.get("签名方式")));
        sign.setFont(Theme.MONO);
        sign.setForeground(Theme.MUTED);
        sign.setAlignmentX(Component.LEFT_ALIGNMENT);
        sign.setBorder(BorderFactory.createEmptyBorder(2, 2, 0, 0));
        south.add(sign);
        JLabel fileMd5 = new JLabel("文件 MD5 " + empty(i.file.get("文件 MD5")));
        fileMd5.setFont(Theme.MONO);
        fileMd5.setForeground(Theme.MUTED);
        fileMd5.setAlignmentX(Component.LEFT_ALIGNMENT);
        fileMd5.setBorder(BorderFactory.createEmptyBorder(2, 2, 0, 0));
        south.add(fileMd5);
        card.add(south, BorderLayout.SOUTH);
        return card;
    }

    private void addChip(JPanel parent, String text, boolean on) {
        JLabel l = new JLabel(text);
        l.setFont(Theme.SMALL_BOLD);
        l.setForeground(on ? Color.WHITE : Theme.MUTED);
        l.setBackground(on ? Theme.PRIMARY : Theme.CHIP_OFF);
        l.setOpaque(true);
        l.setBorder(BorderFactory.createEmptyBorder(3, 9, 3, 9));
        l.setToolTipText(text + (on ? " 已启用" : " 未启用"));
        parent.add(l);
    }

    private JPanel fact(String key, String value) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        p.setBackground(Theme.CARD);
        JLabel k = new JLabel(key);
        k.setFont(Theme.SMALL_BOLD);
        k.setForeground(Theme.MUTED);
        JLabel v = new JLabel(empty(value));
        v.setFont(Theme.SMALL);
        v.setForeground(Theme.TEXT);
        v.setToolTipText(empty(value));
        p.add(k);
        p.add(v);
        return p;
    }

    /** IPA 概览顶部：应用图标、名称、Bundle ID、版本，以及签名与关键指标。 */
    private JPanel ipaHeader(IpaInfo i) {
        JPanel card = new JPanel(new BorderLayout(16, 8));
        card.setBackground(Theme.CARD);

        JLabel icon = new JLabel("", SwingConstants.CENTER);
        icon.setPreferredSize(new Dimension(88, 88));
        icon.setMinimumSize(new Dimension(88, 88));
        javax.swing.ImageIcon ic = Theme.icon(i.icon, 88);
        if (ic != null) {
            icon.setIcon(ic);
        } else {
            icon.setText("IPA");
            icon.setFont(new Font(Font.DIALOG, Font.BOLD, 22));
            icon.setForeground(Theme.PRIMARY_DARK);
            icon.setOpaque(true);
            icon.setBackground(new Color(0xECFDF5));
            icon.setBorder(BorderFactory.createLineBorder(new Color(0xA7F3D0), 1));
        }
        card.add(icon, BorderLayout.WEST);

        JPanel text = new JPanel();
        text.setLayout(new BoxLayout(text, BoxLayout.Y_AXIS));
        text.setBackground(Theme.CARD);
        JLabel name = new JLabel(i.appName());
        name.setFont(new Font(Font.DIALOG, Font.BOLD, 20));
        name.setForeground(Theme.TEXT);
        JLabel pkg = new JLabel(empty(i.app.get("Bundle ID")));
        pkg.setFont(Theme.MONO);
        pkg.setForeground(Theme.BLUE);
        JLabel ver = new JLabel("版本 " + empty(i.app.get("版本名"))
                + "   ·   构建号 " + empty(i.app.get("构建号")));
        ver.setFont(Theme.UI);
        ver.setForeground(Theme.MUTED);
        name.setAlignmentX(Component.LEFT_ALIGNMENT);
        pkg.setAlignmentX(Component.LEFT_ALIGNMENT);
        ver.setAlignmentX(Component.LEFT_ALIGNMENT);
        text.add(name);
        text.add(Box.createVerticalStrut(6));
        text.add(pkg);
        text.add(Box.createVerticalStrut(4));
        text.add(ver);
        card.add(text, BorderLayout.CENTER);

        JPanel actions = new JPanel(new GridLayout(2, 1, 0, 6));
        actions.setBackground(Theme.CARD);
        JButton copyPkg = Theme.plain("复制 Bundle ID");
        copyPkg.setFont(Theme.SMALL);
        copyPkg.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                copyPackage();
            }
        });
        JButton copySum = Theme.plain("复制摘要");
        copySum.setFont(Theme.SMALL);
        copySum.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                copySummary();
            }
        });
        actions.add(copyPkg);
        actions.add(copySum);
        card.add(actions, BorderLayout.EAST);

        JPanel south = new JPanel();
        south.setLayout(new BoxLayout(south, BoxLayout.Y_AXIS));
        south.setBackground(Theme.CARD);

        JPanel chips = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 2));
        chips.setBackground(Theme.CARD);
        chips.setAlignmentX(Component.LEFT_ALIGNMENT);
        addInfoChip(chips, "iOS " + empty(i.app.get("最低 iOS")));
        addInfoChip(chips, ipaArchSummary(i));
        addInfoChip(chips, empty(i.signing.get("描述文件类型")));
        addInfoChip(chips, "加密: " + ipaEncrypted(i));
        south.add(chips);

        JPanel facts = new JPanel(new FlowLayout(FlowLayout.LEFT, 16, 2));
        facts.setBackground(Theme.CARD);
        facts.setAlignmentX(Component.LEFT_ALIGNMENT);
        facts.add(fact("大小", i.file.get("文件大小")));
        facts.add(fact("设备族", i.app.get("设备族")));
        facts.add(fact("隐私权限", String.valueOf(i.privacy.size())));
        facts.add(fact("Mach-O", String.valueOf(i.macho.size())));
        facts.add(fact("Team ID", i.signing.get("Team ID")));
        south.add(facts);

        JLabel sign = new JLabel("证书 SHA-1 " + i.certSummary()
                + "     " + empty(i.signing.get("描述文件类型")));
        sign.setFont(Theme.MONO);
        sign.setForeground(Theme.MUTED);
        sign.setAlignmentX(Component.LEFT_ALIGNMENT);
        sign.setBorder(BorderFactory.createEmptyBorder(2, 2, 0, 0));
        south.add(sign);
        JLabel fileMd5 = new JLabel("文件 MD5 " + empty(i.file.get("文件 MD5")));
        fileMd5.setFont(Theme.MONO);
        fileMd5.setForeground(Theme.MUTED);
        fileMd5.setAlignmentX(Component.LEFT_ALIGNMENT);
        fileMd5.setBorder(BorderFactory.createEmptyBorder(2, 2, 0, 0));
        south.add(fileMd5);
        card.add(south, BorderLayout.SOUTH);
        return card;
    }

    private void addInfoChip(JPanel parent, String text) {
        JLabel l = new JLabel(text);
        l.setFont(Theme.SMALL_BOLD);
        l.setForeground(Theme.PRIMARY_DARK);
        l.setBackground(new Color(0xECFDF5));
        l.setOpaque(true);
        l.setBorder(BorderFactory.createEmptyBorder(3, 9, 3, 9));
        l.setToolTipText(text);
        parent.add(l);
    }

    /** 汇总 IPA 内所有 Mach-O 的架构（去重）。 */
    private static String ipaArchSummary(IpaInfo i) {
        StringBuilder sb = new StringBuilder();
        for (String[] r : i.macho) {
            if (r.length < 3 || r[2].length() == 0 || r[2].startsWith("非 Mach-O")) {
                continue;
            }
            if (sb.indexOf(r[2]) < 0) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(r[2]);
            }
        }
        return sb.length() == 0 ? "架构未知" : sb.toString();
    }

    /** 主程序的 FairPlay 加密状态。 */
    private static String ipaEncrypted(IpaInfo i) {
        for (String[] r : i.macho) {
            if (r.length >= 5 && "主程序".equals(r[1])) {
                return r[4];
            }
        }
        return "—";
    }
}
