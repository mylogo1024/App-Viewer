package com.macapkinfo.ui;

import com.macapkinfo.install.IosInstaller;
import com.macapkinfo.model.IpaInfo;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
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

/** IPA 安装标签页：iOS 设备检测、选择与安装日志。 */
public final class IosInstallPanel extends JPanel {

    public interface StatusListener {
        void status(String text);
    }

    private final JButton refreshBtn = Theme.plain("刷新设备");
    private final JButton installBtn = Theme.primary("安装到选中设备");
    private final JButton stopBtn = Theme.plain("停止");
    private final JButton clearLogBtn = Theme.plain("清空日志");

    private final JLabel toolLabel = new JLabel("正在检测 iOS 安装工具…");
    private final JLabel deviceSummary = new JLabel("尚未检测设备");
    private final JPanel devicePanel = new JPanel();
    private final JLabel fileLabel = new JLabel("尚未选择待安装的 IPA");
    private final JTextArea log = new JTextArea();

    private final JPanel resultBanner = new JPanel(new BorderLayout(10, 0));
    private final JLabel resultIcon = new JLabel("—", SwingConstants.CENTER);
    private final JLabel resultTitle = new JLabel("尚未执行安装");
    private final JLabel resultDetail = new JLabel(" ");
    private final JLabel resultDuration = new JLabel("");

    private final List<IosInstaller.Device> devices = new ArrayList<IosInstaller.Device>();
    private IosInstaller.Device selected;
    private File ipaFile;
    private IpaInfo currentInfo;
    private StatusListener statusListener;
    private SwingWorker<Void, String> worker;
    private SwingWorker<IosInstaller.DevicesResult, Void> refreshWorker;
    private boolean everRefreshed;
    private boolean working;
    private boolean stoppedByUser;
    private long installStartMs;

    public IosInstallPanel() {
        bindActions();
        setLayout(new BorderLayout(0, 10));
        setBackground(Theme.BG);
        setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JPanel north = new JPanel();
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        north.setBackground(Theme.BG);
        north.add(toolSection());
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
        updateButtons();
        loadToolSummary();
        appendLog("IPA 安装：优先使用 ideviceinstaller，未安装时尝试 xcrun devicectl。");
    }

    public void setStatusListener(StatusListener listener) {
        this.statusListener = listener;
    }

    /** 主窗口分析完 IPA 后同步待安装文件。 */
    public void setIpaFile(File file, IpaInfo info) {
        boolean changed = this.ipaFile == null || !this.ipaFile.equals(file);
        this.ipaFile = file;
        this.currentInfo = info;
        if (changed) {
            showResult("idle", "尚未执行安装", "待安装 IPA 已更新，点击「安装到选中设备」开始安装。", "");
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

    public void dispose() {
        IosInstaller.cancel();
        if (worker != null && !worker.isDone()) {
            worker.cancel(true);
        }
        if (refreshWorker != null && !refreshWorker.isDone()) {
            refreshWorker.cancel(true);
        }
    }

    // ------------------------------------------------------------------ sections
    private JPanel toolSection() {
        JPanel p = new JPanel(new BorderLayout(0, 6));
        p.setBackground(Theme.CARD);
        p.setBorder(Theme.section("iOS 安装工具"));
        toolLabel.setFont(Theme.SMALL);
        toolLabel.setForeground(Theme.TEXT);
        p.add(toolLabel, BorderLayout.NORTH);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        buttons.setBackground(Theme.CARD);
        buttons.add(refreshBtn);
        p.add(buttons, BorderLayout.CENTER);
        p.add(hintLabel("ideviceinstaller 可直接安装 .ipa（brew install ideviceinstaller）；"
                + "devicectl 需要 Xcode 15+ 与 iOS 16+ 开发者模式。"), BorderLayout.SOUTH);
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, p.getPreferredSize().height));
        return p;
    }

    private JPanel deviceSection() {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setBackground(Theme.CARD);
        p.setBorder(Theme.section("已连接的 iPhone / iPad"));
        deviceSummary.setFont(Theme.SMALL_BOLD);
        deviceSummary.setForeground(Theme.PRIMARY_DARK);
        p.add(deviceSummary, BorderLayout.NORTH);
        devicePanel.setLayout(new BoxLayout(devicePanel, BoxLayout.Y_AXIS));
        devicePanel.setBackground(Theme.CARD);
        devicePanel.add(hintLabel("点击「刷新设备」检测通过 USB 连接的 iOS 设备。"));
        JScrollPane sp = new JScrollPane(devicePanel);
        sp.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        sp.setBackground(Theme.CARD);
        sp.getViewport().setBackground(Theme.CARD);
        sp.setPreferredSize(new Dimension(0, 118));
        p.add(sp, BorderLayout.CENTER);
        p.add(hintLabel("安装前请解锁设备并在弹窗中点「信任此电脑」；只有已连接/已信任的设备可以安装。"),
                BorderLayout.SOUTH);
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, p.getPreferredSize().height));
        return p;
    }

    private JPanel installSection() {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setBackground(Theme.CARD);
        p.setBorder(Theme.section("待安装的 IPA"));
        fileLabel.setFont(Theme.UI_BOLD);
        fileLabel.setForeground(Theme.TEXT);
        JPanel fileRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        fileRow.setBackground(Theme.CARD);
        fileRow.add(fileLabel);
        p.add(fileRow, BorderLayout.NORTH);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        actions.setBackground(Theme.CARD);
        actions.add(installBtn);
        actions.add(stopBtn);
        p.add(actions, BorderLayout.CENTER);
        p.add(hintLabel("IPA 必须使用有效签名；App Store 下载的加密包需要先脱壳并重签。"),
                BorderLayout.SOUTH);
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
        String shown = detail == null || detail.length() == 0 ? " " : detail;
        if (shown.length() > 220) {
            shown = shown.substring(0, 220) + " …";
        }
        resultDetail.setText(shown);
        resultDetail.setForeground("idle".equals(kind) ? Theme.MUTED : Theme.TEXT);
        resultDetail.setToolTipText(detail);
        resultDuration.setText(duration == null ? "" : duration);
        resultDuration.setForeground(fg);
        resultBanner.revalidate();
        resultBanner.repaint();
    }

    // ------------------------------------------------------------------ actions
    private void loadToolSummary() {
        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() {
                return IosInstaller.describeTools();
            }

            @Override
            protected void done() {
                try {
                    toolLabel.setText("<html>" + esc(get()).replace("\n", "<br>") + "</html>");
                } catch (Exception e) {
                    toolLabel.setText("无法检测 iOS 安装工具: " + e.getMessage());
                }
            }
        }.execute();
    }

    private void refreshDevices() {
        if (working || (refreshWorker != null && !refreshWorker.isDone())) {
            return;
        }
        deviceSummary.setText("正在检测 iOS 设备…");
        refreshBtn.setEnabled(false);
        refreshWorker = new SwingWorker<IosInstaller.DevicesResult, Void>() {
            @Override
            protected IosInstaller.DevicesResult doInBackground() {
                return IosInstaller.devices(null);
            }

            @Override
            protected void done() {
                refreshBtn.setEnabled(!working);
                everRefreshed = true;
                IosInstaller.DevicesResult r;
                try {
                    r = get();
                } catch (Exception e) {
                    deviceSummary.setText("设备检测失败: " + e.getMessage());
                    showResult("failure", "设备检测失败", e.getMessage(), "");
                    return;
                }
                devices.clear();
                devices.addAll(r.devices);
                selected = null;
                if (r.connectedCount() == 1) {
                    for (IosInstaller.Device d : devices) {
                        if (d.connected) {
                            selected = d;
                            break;
                        }
                    }
                }
                renderDevices();
                if (r.connectedCount() > 0) {
                    deviceSummary.setText("检测到 " + r.connectedCount() + " 台已连接设备"
                            + (selected != null ? "（已自动选中）" : "，请选择一台"));
                    appendLog("设备检测完成: " + r.connectedCount() + " 台可安装");
                } else {
                    deviceSummary.setText("未检测到可安装的 iOS 设备");
                    appendLog(r.message);
                }
                updateButtons();
            }
        };
        refreshWorker.execute();
    }

    private void renderDevices() {
        devicePanel.removeAll();
        ButtonGroup group = new ButtonGroup();
        for (final IosInstaller.Device d : devices) {
            JRadioButton rb = new JRadioButton("<html>" + deviceHtml(d) + "</html>");
            rb.setFont(Theme.SMALL);
            rb.setForeground(Theme.TEXT);
            rb.setBackground(Theme.CARD);
            rb.setOpaque(true);
            rb.setEnabled(d.connected);
            rb.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
            rb.setToolTipText(d.udid);
            if (selected == d) {
                rb.setSelected(true);
            }
            rb.addActionListener(new java.awt.event.ActionListener() {
                public void actionPerformed(java.awt.event.ActionEvent e) {
                    selected = d;
                    updateButtons();
                }
            });
            group.add(rb);
            devicePanel.add(rb);
        }
        if (devices.isEmpty()) {
            devicePanel.add(hintLabel("未发现设备。请连接 iPhone / iPad，解锁并点「信任」。"));
        }
        devicePanel.revalidate();
        devicePanel.repaint();
    }

    private String deviceHtml(IosInstaller.Device d) {
        StringBuilder sb = new StringBuilder();
        sb.append("<b>").append(esc(d.name)).append("</b>");
        if (d.model != null && d.model.length() > 0) {
            sb.append("　").append(esc(d.model));
        }
        if (d.os != null && d.os.length() > 0) {
            sb.append("　iOS ").append(esc(d.os));
        }
        sb.append("<br><span style='color:#64748b'>").append(esc(d.udid))
                .append("　").append(esc(d.state)).append("</span>");
        return sb.toString();
    }

    private void doInstall() {
        if (working) {
            return;
        }
        if (ipaFile == null || !ipaFile.isFile()) {
            JOptionPane.showMessageDialog(this, "请先打开一个 IPA 文件", "提示", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (selected == null || !selected.connected) {
            JOptionPane.showMessageDialog(this, "没有可安装的 iOS 设备，请先点击「刷新设备」并选择设备",
                    "提示", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        final IosInstaller.Device target = selected;
        final File file = ipaFile;
        stoppedByUser = false;
        installStartMs = System.currentTimeMillis();
        log.setText("");
        setWorking(true);
        showResult("running", "正在安装…",
                "目标设备: " + target.name + "  ·  文件: " + file.getName(), "");
        appendLog("================ 开始安装 ================");
        appendLog("目标设备: " + target.summaryLine());
        appendLog("待安装文件: " + file.getAbsolutePath());
        worker = new SwingWorker<Void, String>() {
            private IosInstaller.Result result;

            @Override
            protected Void doInBackground() {
                result = IosInstaller.install(file, target.udid, new IosInstaller.Listener() {
                    public void onLine(String line) {
                        publish(line);
                    }
                });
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
                String duration = "耗时 " + elapsed(installStartMs);
                String app = appLabel();
                if (stoppedByUser || (result != null && result.stopped)) {
                    showResult("stopped", "安装已停止",
                            "设备: " + target.name + "  ·  文件: " + file.getName(), duration);
                    appendLog("================ 安装已停止 ================");
                    notifyStatus("IPA 安装已停止: " + file.getName());
                    return;
                }
                if (result != null && result.ok) {
                    showResult("success", "安装成功 ✔",
                            "设备: " + target.name + "  ·  应用: " + app + "  ·  文件: " + file.getName(),
                            duration);
                    appendLog("================ 安装成功 ================");
                    appendLog("设备: " + target.summaryLine() + "  ·  应用: " + app + "  ·  " + duration);
                    notifyStatus("IPA 安装成功: " + app + " → " + target.name);
                    try {
                        Toolkit.getDefaultToolkit().beep();
                    } catch (Exception ignored) {
                        // 无图形环境时忽略提示音
                    }
                } else {
                    String msg = result == null ? "未知错误" : result.message;
                    showResult("failure", "安装失败 ✘",
                            "设备: " + target.name + "  ·  文件: " + file.getName() + "  ·  " + oneLine(msg),
                            duration);
                    appendLog("================ 安装失败 ================");
                    appendLog("原因: " + msg);
                    notifyStatus("IPA 安装失败: " + oneLine(msg));
                }
                JOptionPane.showMessageDialog(IosInstallPanel.this,
                        (result != null && result.ok ? "✔ 安装成功" : "✘ 安装失败") + "\n\n"
                                + "设备: " + target.summaryLine() + "\n"
                                + "应用: " + app + "\n"
                                + "文件: " + file.getName() + "\n"
                                + "耗时: " + elapsed(installStartMs) + "\n"
                                + "详情: " + (result == null ? "未知错误" : result.message),
                        result != null && result.ok ? "安装成功" : "安装失败",
                        result != null && result.ok ? JOptionPane.INFORMATION_MESSAGE : JOptionPane.ERROR_MESSAGE);
            }
        };
        worker.execute();
    }

    private void stop() {
        if (!working) {
            return;
        }
        stoppedByUser = true;
        IosInstaller.cancel();
        appendLog("已请求停止当前安装…");
        notifyStatus("正在停止 IPA 安装");
        stopBtn.setEnabled(false);
    }

    private void setWorking(boolean busy) {
        this.working = busy;
        refreshBtn.setEnabled(!busy && !(refreshWorker != null && !refreshWorker.isDone()));
        stopBtn.setEnabled(busy);
        installBtn.setText(busy ? "正在安装…" : "安装到选中设备");
        updateButtons();
    }

    private void updateButtons() {
        boolean canInstall = !working && ipaFile != null && ipaFile.isFile()
                && selected != null && selected.connected;
        installBtn.setEnabled(canInstall);
    }

    private void updateFileLabel() {
        if (ipaFile == null) {
            fileLabel.setText("尚未选择待安装的 IPA");
            fileLabel.setToolTipText(null);
            return;
        }
        StringBuilder sb = new StringBuilder(ipaFile.getName());
        if (currentInfo != null) {
            sb.append("   ·   ").append(currentInfo.appName());
            String bundle = currentInfo.app.get("Bundle ID");
            if (bundle != null && bundle.length() > 0) {
                sb.append("   ·   ").append(bundle);
            }
            String ver = currentInfo.app.get("版本名");
            if (ver != null && ver.length() > 0) {
                sb.append("   ·   版本 ").append(ver);
            }
        }
        fileLabel.setText(sb.toString());
        fileLabel.setToolTipText(ipaFile.getAbsolutePath());
    }

    private String appLabel() {
        if (currentInfo != null) {
            return currentInfo.appName();
        }
        return ipaFile == null ? "IPA" : ipaFile.getName();
    }

    private void appendLog(String text) {
        if (text == null) {
            return;
        }
        String current = log.getText();
        if (current.length() > 200000) {
            current = current.substring(current.length() - 140000);
        }
        log.setText(current.length() == 0 ? text : current + "\n" + text);
        log.setCaretPosition(log.getDocument().getLength());
    }

    private void notifyStatus(String text) {
        if (statusListener != null) {
            statusListener.status(text);
        }
    }

    private JLabel hintLabel(String text) {
        JLabel l = new JLabel("<html>" + esc(text) + "</html>");
        l.setFont(Theme.SMALL);
        l.setForeground(Theme.MUTED);
        return l;
    }

    private static String elapsed(long start) {
        long ms = System.currentTimeMillis() - start;
        if (ms < 1000) {
            return ms + " ms";
        }
        return String.format(java.util.Locale.ROOT, "%.1f s", ms / 1000.0);
    }

    private static String oneLine(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\r", " ").replace("\n", " ");
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private void bindActions() {
        refreshBtn.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) {
                refreshDevices();
            }
        });
        installBtn.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent e) {
                doInstall();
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
        stopBtn.setEnabled(false);
    }
}
