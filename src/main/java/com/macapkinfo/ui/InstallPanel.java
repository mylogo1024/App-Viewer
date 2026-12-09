package com.macapkinfo.ui;

import com.macapkinfo.install.AdbDevice;
import com.macapkinfo.install.AdbRunner;
import com.macapkinfo.model.ApkInfo;
import com.macapkinfo.parse.ApkAnalyzer;
import com.macapkinfo.util.Digests;
import com.macapkinfo.util.NativeDialogs;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import javax.swing.SwingConstants;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Toolkit;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** 安装标签页：adb 配置、设备检测与选择、安装选项、实时日志。 */
public final class InstallPanel extends JPanel {

    public interface StatusListener {
        void status(String text);
    }

    private final JTextField adbField = new JTextField();
    private final JButton browseAdb = Theme.plain("选择…");
    private final JButton refreshBtn = Theme.plain("刷新设备");
    private final JButton restartBtn = Theme.plain("重启 adb 服务");
    private final JButton chooseApkBtn = Theme.plain("选择 APK");
    private final JButton installBtn = Theme.primary("安装到选中设备");
    private final JButton launchBtn = Theme.plain("安装并启动应用");
    private final JButton stopBtn = Theme.plain("停止");
    private final JButton clearLogBtn = Theme.plain("清空日志");

    private final JCheckBox replaceCb = new JCheckBox("覆盖安装 -r", true);
    private final JCheckBox downgradeCb = new JCheckBox("允许降级 -d", false);
    private final JCheckBox testCb = new JCheckBox("允许测试包 -t", false);
    private final JCheckBox grantCb = new JCheckBox("授予所有运行时权限 -g", false);

    private final JLabel deviceSummary = new JLabel("尚未检测设备");
    private final JPanel devicePanel = new JPanel();
    private final JLabel fileLabel = new JLabel("尚未选择待安装的 APK");
    private final JTextArea log = new JTextArea();

    private final JPanel resultBanner = new JPanel(new BorderLayout(10, 0));
    private final JLabel resultIcon = new JLabel("—", SwingConstants.CENTER);
    private final JLabel resultTitle = new JLabel("尚未执行安装");
    private final JLabel resultDetail = new JLabel(" ");
    private final JLabel resultDuration = new JLabel("");

    private final List<AdbDevice> devices = new ArrayList<AdbDevice>();
    private AdbDevice selected;
    private File apkFile;
    private ApkInfo currentInfo;
    private StatusListener statusListener;
    private SwingWorker<Void, String> worker;
    private AdbRunner.DevicesResult pendingDevices;
    private boolean everRefreshed;
    private boolean working;
    private boolean stoppedByUser;
    private boolean lastInstallOk;
    private String lastInstallMessage = "";
    private boolean launchAfterInstall;
    private boolean lastLaunchOk;
    private String lastLaunchMessage = "";
    private long installStartMs;

    public InstallPanel() {
        bindActions();
        setLayout(new BorderLayout(0, 10));
        setBackground(Theme.BG);
        setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JPanel north = new JPanel();
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        north.setBackground(Theme.BG);
        north.add(adbSection());
        north.add(Box.createVerticalStrut(10));
        north.add(deviceSection());
        add(north, BorderLayout.NORTH);

        JPanel center = new JPanel(new BorderLayout(0, 10));
        center.setBackground(Theme.BG);
        center.add(installSection(), BorderLayout.NORTH);
        JPanel body = new JPanel(new BorderLayout(0, 10));
        body.setBackground(Theme.BG);
        body.add(resultSection(), BorderLayout.NORTH);
        body.add(logSection(), BorderLayout.CENTER);
        center.add(body, BorderLayout.CENTER);
        add(center, BorderLayout.CENTER);

        showResult("idle", "尚未执行安装", "开始安装后，这里会持续显示成功或失败的结果（不会自动消失）。", "");

        String adb = AdbRunner.findAdb();
        adbField.setText(adb == null ? "" : adb);
        if (adb == null) {
            appendLog(AdbRunner.adbHint());
        } else {
            appendLog("已找到 adb: " + adb);
        }
        updateButtons();
    }

    public void setStatusListener(StatusListener listener) {
        this.statusListener = listener;
    }

    /** 主窗口分析完文件后同步待安装文件。 */
    public void setApkFile(File file, ApkInfo info) {
        boolean changed = this.apkFile == null || !this.apkFile.equals(file);
        this.apkFile = file;
        this.currentInfo = info;
        if (changed) {
            showResult("idle", "尚未执行安装", "待安装文件已更新，点击「安装到选中设备」或「安装并启动应用」开始安装。", "");
        }
        updateFileLabel();
        updateButtons();
    }

    /** 切换到本标签页时调用，首次自动刷新设备。 */
    public void activate() {
        if (!everRefreshed) {
            refreshDevices();
        }
    }

    /** 环境依赖自动下载/手动配置后同步刷新路径输入框。 */
    public void refreshAdbPath() {
        String adb = AdbRunner.findAdb();
        adbField.setText(adb == null ? "" : adb);
    }

    public void dispose() {
        AdbRunner.cancel();
        if (worker != null && !worker.isDone()) {
            worker.cancel(true);
        }
    }

    // ------------------------------------------------------------------ sections
    private JPanel adbSection() {
        JPanel p = new JPanel(new BorderLayout(6, 6));
        p.setBackground(Theme.CARD);
        p.setBorder(Theme.section("adb 配置"));
        JPanel row = new JPanel(new BorderLayout(6, 0));
        row.setBackground(Theme.CARD);
        JLabel l = new JLabel("adb 路径:");
        l.setFont(Theme.SMALL_BOLD);
        l.setForeground(Theme.MUTED);
        adbField.setFont(Theme.MONO);
        adbField.setToolTipText("留空则自动查找 ANDROID_HOME / PATH / 各平台默认 SDK 路径");
        row.add(l, BorderLayout.WEST);
        row.add(adbField, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.setBackground(Theme.CARD);
        buttons.add(browseAdb);
        buttons.add(refreshBtn);
        buttons.add(restartBtn);
        row.add(buttons, BorderLayout.EAST);
        p.add(row, BorderLayout.CENTER);
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, p.getPreferredSize().height));
        return p;
    }

    private JPanel deviceSection() {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setBackground(Theme.CARD);
        p.setBorder(Theme.section("已连接的设备"));
        deviceSummary.setFont(Theme.SMALL_BOLD);
        deviceSummary.setForeground(Theme.PRIMARY_DARK);
        p.add(deviceSummary, BorderLayout.NORTH);
        devicePanel.setLayout(new BoxLayout(devicePanel, BoxLayout.Y_AXIS));
        devicePanel.setBackground(Theme.CARD);
        devicePanel.add(hintLabel("点击「刷新设备」检测通过 USB / 网络连接的 Android 设备。"));
        JScrollPane sp = new JScrollPane(devicePanel);
        sp.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        sp.setBackground(Theme.CARD);
        sp.getViewport().setBackground(Theme.CARD);
        sp.setPreferredSize(new Dimension(0, 110));
        p.add(sp, BorderLayout.CENTER);
        p.add(hintLabel("只有状态为 device 的设备可以安装；unauthorized 请在手机上点「允许 USB 调试」。"),
                BorderLayout.SOUTH);
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, p.getPreferredSize().height));
        return p;
    }

    private JPanel installSection() {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setBackground(Theme.CARD);
        p.setBorder(Theme.section("待安装文件与安装选项"));
        fileLabel.setFont(Theme.UI_BOLD);
        fileLabel.setForeground(Theme.TEXT);
        JPanel fileRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        fileRow.setBackground(Theme.CARD);
        fileRow.add(fileLabel);
        fileRow.add(chooseApkBtn);
        p.add(fileRow, BorderLayout.NORTH);

        JPanel options = new JPanel(new FlowLayout(FlowLayout.LEFT, 14, 0));
        options.setBackground(Theme.CARD);
        for (JCheckBox cb : new JCheckBox[]{replaceCb, downgradeCb, testCb, grantCb}) {
            cb.setFont(Theme.SMALL);
            cb.setBackground(Theme.CARD);
            cb.setForeground(Theme.TEXT);
            options.add(cb);
        }
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        actions.setBackground(Theme.CARD);
        actions.add(installBtn);
        actions.add(launchBtn);
        actions.add(stopBtn);
        JPanel middle = new JPanel(new BorderLayout(0, 6));
        middle.setBackground(Theme.CARD);
        middle.add(options, BorderLayout.NORTH);
        middle.add(actions, BorderLayout.SOUTH);
        p.add(middle, BorderLayout.CENTER);
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, p.getPreferredSize().height));
        return p;
    }

    private JPanel logSection() {
        JPanel p = new JPanel(new BorderLayout(0, 6));
        p.setBackground(Theme.CARD);
        p.setBorder(Theme.section("安装日志"));
        log.setEditable(false);
        log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        log.setForeground(Theme.TEXT);
        log.setBackground(Theme.CARD);
        log.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        JScrollPane sp = new JScrollPane(log);
        sp.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        p.add(sp, BorderLayout.CENTER);
        JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        bottom.setBackground(Theme.CARD);
        bottom.add(clearLogBtn);
        p.add(bottom, BorderLayout.SOUTH);
        return p;
    }

    /** 常驻的安装结果条：成功后一直保留绿色醒目提示，失败/停止则显示红/橙色。 */
    private JPanel resultSection() {
        resultIcon.setFont(new Font(Font.DIALOG, Font.BOLD, 20));
        resultIcon.setPreferredSize(new Dimension(30, 30));
        resultTitle.setFont(new Font(Font.DIALOG, Font.BOLD, 15));
        resultDetail.setFont(Theme.SMALL);
        resultDuration.setFont(Theme.SMALL_BOLD);
        resultDuration.setHorizontalAlignment(SwingConstants.RIGHT);

        JPanel text = new JPanel();
        text.setLayout(new BoxLayout(text, BoxLayout.Y_AXIS));
        text.setOpaque(false);
        resultTitle.setAlignmentX(Component.LEFT_ALIGNMENT);
        resultDetail.setAlignmentX(Component.LEFT_ALIGNMENT);
        text.add(resultTitle);
        text.add(Box.createVerticalStrut(3));
        text.add(resultDetail);

        resultBanner.setOpaque(true);
        resultBanner.add(resultIcon, BorderLayout.WEST);
        resultBanner.add(text, BorderLayout.CENTER);
        resultBanner.add(resultDuration, BorderLayout.EAST);

        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(Theme.BG);
        p.setBorder(BorderFactory.createEmptyBorder(0, 0, 2, 0));
        p.add(resultBanner, BorderLayout.CENTER);
        return p;
    }

    private void showResult(String kind, String title, String detail, String duration) {
        Color bg;
        Color line;
        Color fg;
        String icon;
        if ("success".equals(kind)) {
            bg = new Color(0xECFDF5);
            line = new Color(0x86EFAC);
            fg = Theme.PRIMARY_DARK;
            icon = "✔";
        } else if ("failure".equals(kind)) {
            bg = new Color(0xFEF2F2);
            line = new Color(0xFECACA);
            fg = Theme.RED;
            icon = "✘";
        } else if ("running".equals(kind)) {
            bg = new Color(0xEFF6FF);
            line = new Color(0xBFDBFE);
            fg = Theme.BLUE;
            icon = "…";
        } else if ("stopped".equals(kind)) {
            bg = new Color(0xFFFBEB);
            line = new Color(0xFDE68A);
            fg = Theme.ORANGE;
            icon = "■";
        } else {
            bg = Theme.ALT;
            line = Theme.BORDER;
            fg = Theme.MUTED;
            icon = "—";
        }
        resultBanner.setBackground(bg);
        resultBanner.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(line, 1),
                BorderFactory.createEmptyBorder(10, 12, 10, 12)));
        resultIcon.setText(icon);
        resultIcon.setForeground(fg);
        resultTitle.setText(title);
        resultTitle.setForeground(fg);
        resultDetail.setText(detail == null || detail.length() == 0 ? " " : detail);
        resultDetail.setForeground("idle".equals(kind) ? Theme.MUTED : Theme.TEXT);
        resultDetail.setToolTipText(detail);
        resultDuration.setText(duration == null ? "" : duration);
        resultDuration.setForeground(fg);
        resultBanner.revalidate();
        resultBanner.repaint();
    }

    // ------------------------------------------------------------------ actions
    private String resolveAdb() {
        String typed = adbField.getText().trim();
        if (typed.length() > 0) {
            if (!AdbRunner.validAdb(typed)) {
                appendLog("adb 路径无效或不可执行: " + typed);
                appendLog(AdbRunner.adbHint());
                return null;
            }
            AdbRunner.setAdbPath(typed);
            return typed;
        }
        String found = AdbRunner.findAdb();
        if (found == null) {
            appendLog(AdbRunner.adbHint());
        } else {
            adbField.setText(found);
        }
        return found;
    }

    private void refreshDevices() {
        if (working) {
            appendLog("当前有任务正在执行，请稍候或点击「停止」。");
            return;
        }
        final String adb = resolveAdb();
        if (adb == null) {
            deviceSummary.setText("未找到 adb，无法检测设备");
            if (isShowing()) {
                // 直接提供一键下载入口，不需要再去设置里手动配置
                EnvironmentUi.ensureAdb(this, new Runnable() {
                    public void run() {
                        refreshAdbPath();
                        refreshDevices();
                    }
                });
            }
            return;
        }
        everRefreshed = true;
        setWorking(true);
        appendLog("---- 检测设备 ----");
        worker = new SwingWorker<Void, String>() {
            @Override
            protected Void doInBackground() {
                publish("[adb] " + adb);
                AdbRunner.DevicesResult dr = AdbRunner.devices(adb, new AdbRunner.LineListener() {
                    public void onLine(String line) {
                        publish(line);
                    }
                });
                pendingDevices = dr;
                for (AdbDevice d : dr.devices) {
                    if (d.online()) {
                        AdbRunner.fillDetails(adb, d);
                        publish("  详情 " + d.serial + ": " + d.summaryLine());
                    }
                }
                publish("[结果] " + dr.message);
                return null;
            }

            @Override
            protected void process(List<String> chunks) {
                for (String s : chunks) {
                    appendLog(s);
                }
            }

            @Override
            protected void done() {
                if (pendingDevices != null && pendingDevices.ok) {
                    devices.clear();
                    devices.addAll(pendingDevices.devices);
                    renderDevices();
                } else if (pendingDevices != null) {
                    deviceSummary.setText("设备检测失败");
                    selected = null;
                    devicePanel.removeAll();
                    devicePanel.add(hintLabel(pendingDevices.message));
                    devicePanel.revalidate();
                    devicePanel.repaint();
                }
                setWorking(false);
            }
        };
        worker.execute();
    }

    private void renderDevices() {
        devicePanel.removeAll();
        selected = null;
        if (devices.isEmpty()) {
            deviceSummary.setText("未检测到设备");
            devicePanel.add(hintLabel("未检测到设备。请确认：数据线已连接、手机已开启「开发者选项 → USB 调试」、已授权本电脑，"
                    + "或先点击「重启 adb 服务」。"));
        } else if (devices.size() == 1) {
            AdbDevice d = devices.get(0);
            if (d.online()) {
                selected = d;
            }
            deviceSummary.setText("当前只有 1 台设备，已自动使用该设备"
                    + (d.online() ? "：" + d.title() : "（但该设备当前不可安装）"));
            devicePanel.add(singleDeviceCard(d));
        } else {
            int online = 0;
            for (AdbDevice d : devices) {
                if (d.online()) {
                    online++;
                }
            }
            deviceSummary.setText("检测到 " + devices.size() + " 台设备（在线 " + online
                    + " 台），请选择安装目标");
            ButtonGroup group = new ButtonGroup();
            for (final AdbDevice d : devices) {
                JRadioButton rb = new JRadioButton(deviceHtml(d));
                rb.setFont(Theme.UI);
                rb.setBackground(Theme.CARD);
                rb.setForeground(Theme.TEXT);
                rb.setEnabled(d.online());
                rb.setBorder(BorderFactory.createEmptyBorder(5, 8, 5, 8));
                rb.addActionListener(new java.awt.event.ActionListener() {
                    public void actionPerformed(java.awt.event.ActionEvent e) {
                        selected = d;
                        appendLog("已选择设备: " + d.serial + " — " + d.summaryLine());
                        updateButtons();
                    }
                });
                group.add(rb);
                if (d.online() && selected == null) {
                    rb.setSelected(true);
                    selected = d;
                }
                devicePanel.add(rb);
            }
            if (selected != null) {
                appendLog("默认选中第一台在线设备: " + selected.serial);
            }
        }
        devicePanel.revalidate();
        devicePanel.repaint();
        updateButtons();
    }

    private JPanel singleDeviceCard(AdbDevice d) {
        JPanel p = new JPanel(new BorderLayout(8, 0));
        p.setBackground(d.online() ? new Color(0xECFDF5) : new Color(0xFEF2F2));
        p.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(d.online() ? new Color(0xA7F3D0) : new Color(0xFECACA)),
                BorderFactory.createEmptyBorder(8, 10, 8, 10)));
        JLabel info = new JLabel(deviceHtml(d));
        info.setFont(Theme.UI);
        info.setForeground(Theme.TEXT);
        JLabel tag = new JLabel(d.online() ? "已自动选中" : "不可安装");
        tag.setFont(Theme.SMALL_BOLD);
        tag.setForeground(d.online() ? Theme.PRIMARY_DARK : Theme.RED);
        p.add(info, BorderLayout.CENTER);
        p.add(tag, BorderLayout.EAST);
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, p.getPreferredSize().height));
        return p;
    }

    private String deviceHtml(AdbDevice d) {
        StringBuilder detail = new StringBuilder();
        detail.append("序列号 ").append(esc(d.serial));
        if (d.isEmulator()) {
            detail.append(" · 模拟器");
        }
        if (d.androidVersion.length() > 0) {
            detail.append(" · Android ").append(esc(d.androidVersion));
        }
        if (d.sdk.length() > 0) {
            detail.append(" / API ").append(esc(d.sdk));
        }
        if (d.abi.length() > 0) {
            detail.append(" · ").append(esc(d.abi));
        }
        if (d.buildId.length() > 0) {
            detail.append(" · ").append(esc(d.buildId));
        }
        return "<html><b>" + esc(d.title()) + "</b> &nbsp;<font color='"
                + (d.online() ? "#12833B" : "#DC2626") + "' size='2'>[" + esc(d.stateText())
                + "]</font><br><font color='#64748B' size='2'>" + detail + "</font></html>";
    }

    private void chooseApk() {
        File chosen = NativeDialogs.openPackage(this, "选择要安装的 APK / 类 APK 包",
                apkFile == null ? null : apkFile.getParentFile());
        if (chosen == null) {
            return;
        }
        apkFile = chosen;
        currentInfo = null;
        showResult("idle", "尚未执行安装", "待安装文件已更新，点击「安装到选中设备」或「安装并启动应用」开始安装。", "");
        updateFileLabel();
        updateButtons();
        appendLog("已选择待安装文件: " + apkFile.getAbsolutePath());
    }

    private void doInstall(final boolean launchAfter) {
        if (working) {
            return;
        }
        final String adb = resolveAdb();
        if (adb == null) {
            return;
        }
        if (apkFile == null || !apkFile.isFile()) {
            JOptionPane.showMessageDialog(this, "请先选择待安装的 APK 文件", "提示", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (selected == null || !selected.online()) {
            JOptionPane.showMessageDialog(this, "没有可安装的在线设备，请先点击「刷新设备」", "提示",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        final AdbDevice target = selected;
        final File file = apkFile;
        final AdbRunner.Options options = new AdbRunner.Options();
        options.replace = replaceCb.isSelected();
        options.downgrade = downgradeCb.isSelected();
        options.test = testCb.isSelected();
        options.grant = grantCb.isSelected();
        stoppedByUser = false;
        launchAfterInstall = launchAfter;
        lastLaunchOk = false;
        lastLaunchMessage = "";
        installStartMs = System.currentTimeMillis();
        setWorking(true);
        showResult("running", launchAfter ? "正在安装并在安装完成后启动…" : "正在安装…",
                "目标设备: " + target.serial + "  ·  文件: " + file.getName(), "");
        appendLog("================ 开始安装 ================");
        appendLog("目标设备: " + target.serial + " — " + target.summaryLine());
        appendLog("待安装文件: " + file.getAbsolutePath());
        if (launchAfter) {
            appendLog("安装完成后将自动启动应用");
        }
        worker = new SwingWorker<Void, String>() {
            @Override
            protected Void doInBackground() {
                AdbRunner.Prepared prepared = null;
                try {
                    prepared = AdbRunner.prepare(file, new AdbRunner.LineListener() {
                        public void onLine(String line) {
                            publish(line);
                        }
                    });
                    publish("[文件] " + prepared.describe()
                            + (prepared.multiple() ? "（多 APK，使用 install-multiple）" : ""));
                    final String launchPkg = launchAfter ? packageForLaunch(prepared) : "";
                    if (launchAfter) {
                        publish("[启动] 目标包名: " + (launchPkg.length() == 0 ? "未识别，安装成功后会再尝试" : launchPkg));
                    }
                    AdbRunner.Result r = AdbRunner.install(adb, target.serial, prepared.apks, options,
                            new AdbRunner.LineListener() {
                                public void onLine(String line) {
                                    publish(line);
                                }
                            });
                    lastInstallOk = r.ok;
                    lastInstallMessage = r.ok ? "安装成功" : r.message;
                    publish("[结果] " + lastInstallMessage);
                    if (r.ok && launchAfter) {
                        if (launchPkg.length() == 0) {
                            lastLaunchOk = false;
                            lastLaunchMessage = "已安装，但无法识别包名，未自动启动";
                            publish("[启动] " + lastLaunchMessage);
                        } else {
                            publish("---- 启动 " + launchPkg + " ----");
                            AdbRunner.Result lr = AdbRunner.launchApp(adb, target.serial, launchPkg,
                                    new AdbRunner.LineListener() {
                                        public void onLine(String line) {
                                            publish(line);
                                        }
                                    });
                            lastLaunchOk = lr.ok;
                            lastLaunchMessage = lr.message;
                        }
                    }
                } catch (Exception e) {
                    lastInstallOk = false;
                    lastInstallMessage = e.getMessage();
                    publish("[错误] " + e.getMessage());
                } finally {
                    if (prepared != null) {
                        prepared.cleanup();
                    }
                }
                return null;
            }

            @Override
            protected void process(List<String> chunks) {
                for (String s : chunks) {
                    appendLog(s);
                }
            }

            @Override
            protected void done() {
                setWorking(false);
                String duration = elapsed(installStartMs);
                String app = appLabel(file);
                if (stoppedByUser || isCancelled()) {
                    showResult("stopped", "安装已停止",
                            "设备: " + target.serial + "  ·  文件: " + file.getName(), "耗时 " + duration);
                    appendLog("================ 安装已停止 ================");
                    notifyStatus("安装已停止: " + file.getName());
                    return;
                }
                if (lastInstallOk) {
                    String launchNote = launchAfterInstall
                            ? "  ·  启动: " + (lastLaunchOk ? "已启动" : lastLaunchMessage)
                            : "";
                    showResult(lastLaunchOk || !launchAfterInstall ? "success" : "stopped",
                            launchAfterInstall
                                    ? (lastLaunchOk ? "安装成功，应用已启动 ✔" : "安装成功，但启动失败")
                                    : "安装成功 ✔",
                            "设备: " + target.serial + "  ·  应用: " + app + "  ·  文件: " + file.getName()
                                    + launchNote,
                            "耗时 " + duration);
                    appendLog("================ 安装成功 ================");
                    appendLog("设备: " + target.serial + "  ·  应用: " + app + "  ·  耗时 " + duration);
                    if (launchAfterInstall) {
                        appendLog("启动结果: " + (lastLaunchOk ? "应用已启动" : lastLaunchMessage));
                    }
                    notifyStatus(launchAfterInstall
                            ? (lastLaunchOk ? "安装并启动成功: " + app : "安装成功但启动失败: " + lastLaunchMessage)
                            : "安装成功: " + app + " → " + target.serial);
                    try {
                        Toolkit.getDefaultToolkit().beep();
                    } catch (Exception ignored) {
                        // 无图形环境时忽略提示音
                    }
                } else {
                    showResult("failure", "安装失败 ✘",
                            "设备: " + target.serial + "  ·  文件: " + file.getName()
                                    + "  ·  " + lastInstallMessage,
                            "耗时 " + duration);
                    appendLog("================ 安装失败 ================");
                    appendLog("原因: " + lastInstallMessage);
                    notifyStatus("安装失败: " + lastInstallMessage);
                }
                String launchLine = launchAfterInstall
                        ? "\n启动: " + (lastInstallOk
                        ? (lastLaunchOk ? "已启动应用" : "失败 — " + lastLaunchMessage)
                        : "未执行（安装失败）")
                        : "";
                JOptionPane.showMessageDialog(InstallPanel.this,
                        (lastInstallOk ? "✔ 安装成功" : "✘ 安装失败") + "\n\n"
                                + "设备: " + target.serial + "\n"
                                + "应用: " + app + "\n"
                                + "文件: " + file.getName() + "\n"
                                + "耗时: " + duration + "\n"
                                + "详情: " + lastInstallMessage
                                + launchLine,
                        lastInstallOk ? "安装成功" : "安装失败",
                        lastInstallOk ? JOptionPane.INFORMATION_MESSAGE : JOptionPane.ERROR_MESSAGE);
            }
        };
        worker.execute();
    }

    private void stop() {
        stoppedByUser = true;
        AdbRunner.cancel();
        if (worker != null && !worker.isDone()) {
            worker.cancel(true);
        }
        appendLog("已请求停止当前任务");
        setWorking(false);
    }

    private void restartServer() {
        if (working) {
            return;
        }
        final String adb = resolveAdb();
        if (adb == null) {
            return;
        }
        setWorking(true);
        appendLog("---- 重启 adb 服务 ----");
        worker = new SwingWorker<Void, String>() {
            @Override
            protected Void doInBackground() {
                AdbRunner.Result r = AdbRunner.restartServer(adb, new AdbRunner.LineListener() {
                    public void onLine(String line) {
                        publish(line);
                    }
                });
                publish("[结果] " + (r.ok ? "adb 服务已重启" : "重启服务失败: " + r.message));
                return null;
            }

            @Override
            protected void process(List<String> chunks) {
                for (String s : chunks) {
                    appendLog(s);
                }
            }

            @Override
            protected void done() {
                setWorking(false);
                refreshDevices();
            }
        };
        worker.execute();
    }

    // ------------------------------------------------------------------- helpers
    private void setWorking(boolean busy) {
        working = busy;
        updateButtons();
    }

    private void updateButtons() {
        refreshBtn.setEnabled(!working);
        restartBtn.setEnabled(!working);
        browseAdb.setEnabled(!working);
        chooseApkBtn.setEnabled(!working);
        stopBtn.setEnabled(working);
        installBtn.setText(working ? "正在执行…" : "安装到选中设备");
        installBtn.setEnabled(!working && apkFile != null && apkFile.isFile()
                && selected != null && selected.online());
        launchBtn.setText(working ? "正在执行…" : "安装并启动应用");
        launchBtn.setEnabled(installBtn.isEnabled());
    }

    /** 识别待启动的包名：优先用已分析的信息，否则直接解析待安装 APK 的清单。 */
    private String packageForLaunch(AdbRunner.Prepared prepared) {
        if (currentInfo != null) {
            String pkg = currentInfo.app.get("包名");
            if (pkg != null && pkg.length() > 0 && !"—".equals(pkg)) {
                return pkg;
            }
        }
        if (prepared == null || prepared.apks.isEmpty()) {
            return "";
        }
        File base = null;
        for (File f : prepared.apks) {
            if (f.getName().toLowerCase(java.util.Locale.ROOT).contains("base")) {
                base = f;
                break;
            }
        }
        if (base == null && prepared.apks.size() == 1) {
            base = prepared.apks.get(0);
        }
        if (base == null) {
            return "";
        }
        try {
            ApkInfo info = ApkAnalyzer.analyze(base);
            String pkg = info.app.get("包名");
            if (pkg != null && pkg.length() > 0 && !"—".equals(pkg)) {
                return pkg;
            }
        } catch (Exception ignored) {
            // 清单解析失败时退回到不启动
        }
        return "";
    }

    private String appLabel(File file) {
        if (currentInfo != null) {
            String pkg = currentInfo.app.get("包名");
            String ver = currentInfo.app.get("版本名");
            if (pkg != null && pkg.length() > 0 && !"—".equals(pkg)) {
                return ver == null || ver.length() == 0 ? pkg : pkg + " v" + ver;
            }
        }
        return file.getName();
    }

    private static String elapsed(long start) {
        long ms = Math.max(0, System.currentTimeMillis() - start);
        if (ms < 1000) {
            return ms + " ms";
        }
        return String.format(java.util.Locale.ROOT, "%.1f 秒", ms / 1000.0);
    }

    private void notifyStatus(String text) {
        if (statusListener != null) {
            statusListener.status(text);
        }
    }

    private void updateFileLabel() {
        if (apkFile == null) {
            fileLabel.setText("尚未选择待安装的 APK（也可先用「打开 APK」分析再安装）");
            return;
        }
        StringBuilder sb = new StringBuilder("待安装: ").append(apkFile.getName())
                .append("  (").append(Digests.humanSize(apkFile.length())).append(")");
        if (currentInfo != null) {
            String pkg = currentInfo.app.get("包名");
            String ver = currentInfo.app.get("版本名");
            if (pkg != null) {
                sb.append("  ·  ").append(pkg);
            }
            if (ver != null) {
                sb.append(" v").append(ver);
            }
        }
        fileLabel.setText(sb.toString());
    }

    private void appendLog(String text) {
        if (text == null) {
            return;
        }
        // 安装超大 APK 时 adb 会持续输出进度，日志文档必须限长，否则越积越卡
        if (log.getDocument().getLength() > 200000) {
            try {
                log.getDocument().remove(0, 60000);
            } catch (Exception ignored) {
                // 忽略文档移除异常
            }
        }
        log.append(text.replace("\r", "") + "\n");
        log.setCaretPosition(log.getDocument().getLength());
        if (statusListener != null) {
            statusListener.status(text.length() > 120 ? text.substring(0, 120) : text);
        }
    }

    private JLabel hintLabel(String text) {
        JLabel l = new JLabel("<html><body style='width:100%'>" + esc(text) + "</body></html>");
        l.setFont(Theme.SMALL);
        l.setForeground(Theme.MUTED);
        l.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        return l;
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private void bindActions() {
        browseAdb.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) {
                JFileChooser c = new JFileChooser();
                c.setDialogTitle("选择 platform-tools 目录下的 adb 可执行文件");
                if (c.showOpenDialog(InstallPanel.this) == JFileChooser.APPROVE_OPTION) {
                    String p = c.getSelectedFile().getAbsolutePath();
                    if (!AdbRunner.validAdb(p)) {
                        JOptionPane.showMessageDialog(InstallPanel.this,
                                "所选文件不是可执行的 adb / adb.exe:\n" + p, "路径无效", JOptionPane.ERROR_MESSAGE);
                        return;
                    }
                    adbField.setText(p);
                    AdbRunner.setAdbPath(p);
                    appendLog("已设置 adb: " + p);
                }
            }
        });
        refreshBtn.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) {
                refreshDevices();
            }
        });
        restartBtn.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) {
                restartServer();
            }
        });
        chooseApkBtn.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) {
                chooseApk();
            }
        });
        installBtn.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) {
                doInstall(false);
            }
        });
        launchBtn.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) {
                doInstall(true);
            }
        });
        stopBtn.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) {
                stop();
            }
        });
        clearLogBtn.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) {
                log.setText("");
            }
        });
    }
}
