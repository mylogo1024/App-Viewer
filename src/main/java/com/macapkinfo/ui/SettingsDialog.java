package com.macapkinfo.ui;

import com.macapkinfo.install.AdbRunner;
import com.macapkinfo.util.Association;
import com.macapkinfo.util.EnvironmentManager;
import com.macapkinfo.util.JadxLauncher;
import com.macapkinfo.util.NativeDialogs;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.KeyEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 统一设置窗口：依赖环境（adb / jadx / iOS 工具）、文件关联与启动行为。
 *
 * <p>从「设置」入口打开；macOS 上同时注册到系统应用菜单的「关于」旁边。</p>
 */
public final class SettingsDialog extends JDialog {

    private final MainFrame owner;
    private final JPanel envRows = new JPanel();
    private final JLabel envSummary = new JLabel(" ");
    private final JButton reloadBtn = Theme.plain("重新检测");
    private final JButton downloadBtn = Theme.primary("一键下载并配置");
    private final JCheckBox autoDetect = new JCheckBox("启动时检查缺失的 adb / jadx");
    private final JCheckBox autoDownloadCb = new JCheckBox("缺少依赖时自动下载并配置（不再询问）");

    private List<EnvironmentManager.Status> statuses;
    private boolean downloading;

    SettingsDialog(MainFrame owner) {
        super(owner, "设置", true);
        this.owner = owner;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(new Dimension(760, 640));
        setMinimumSize(new Dimension(660, 520));
        setLocationRelativeTo(owner);
        setContentPane(buildContent());

        autoDetect.setFont(Theme.UI);
        autoDetect.setForeground(Theme.TEXT);
        autoDetect.setBackground(Theme.CARD);
        autoDetect.setSelected(!EnvironmentManager.promptDismissed());
        autoDetect.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                EnvironmentManager.setPromptDismissed(!autoDetect.isSelected());
                if (!autoDetect.isSelected() && autoDownloadCb.isSelected()) {
                    autoDownloadCb.setSelected(false);
                    EnvironmentManager.setAutoDownload(false);
                }
                owner.setStatusText(autoDetect.isSelected()
                        ? "启动时将自动检测缺失的依赖环境"
                        : "启动时不再提示依赖环境，可在设置中重新开启");
            }
        });

        autoDownloadCb.setFont(Theme.UI);
        autoDownloadCb.setForeground(Theme.TEXT);
        autoDownloadCb.setBackground(Theme.CARD);
        autoDownloadCb.setSelected(EnvironmentManager.autoDownload());
        autoDownloadCb.setToolTipText("勾选后，启动时发现缺少 adb / jadx 会直接在后台下载配置，不再弹窗询问");
        autoDownloadCb.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                EnvironmentManager.setAutoDownload(autoDownloadCb.isSelected());
                if (autoDownloadCb.isSelected()) {
                    autoDetect.setSelected(true);
                }
                owner.setStatusText(autoDownloadCb.isSelected()
                        ? "已开启：缺少依赖时自动下载并配置"
                        : "已关闭自动下载，缺少依赖时会先询问");
            }
        });

        reloadBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                reload();
            }
        });
        downloadBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                List<EnvironmentManager.Tool> missing = statuses == null
                        ? new ArrayList<EnvironmentManager.Tool>()
                        : EnvironmentManager.missingDownloadable(statuses);
                if (missing.isEmpty()) {
                    showResult("依赖环境", "adb / jadx 均已就绪，无需下载。");
                    return;
                }
                downloadTools(missing);
            }
        });

        reload();
        getRootPane().registerKeyboardAction(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                dispose();
            }
        }, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    // ------------------------------------------------------------------ layout
    private JPanel buildContent() {
        JPanel content = new JPanel(new GridBagLayout());
        content.setBackground(Theme.BG);
        content.setBorder(BorderFactory.createEmptyBorder(14, 16, 14, 16));

        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(0, 0, 12, 0);

        c.gridy = 0;
        content.add(environmentSection(), c);
        c.gridy = 1;
        content.add(associationSection(), c);
        c.gridy = 2;
        content.add(startupSection(), c);

        c.gridy = 3;
        c.weighty = 1;
        c.fill = GridBagConstraints.BOTH;
        c.insets = new Insets(0, 0, 0, 0);
        JPanel filler = new JPanel();
        filler.setBackground(Theme.BG);
        content.add(filler, c);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Theme.BG);
        root.add(new JScrollPane(content, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER), BorderLayout.CENTER);

        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 10));
        footer.setBackground(Theme.BG);
        JButton done = Theme.primary("完成");
        done.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                dispose();
            }
        });
        footer.add(done);
        root.add(footer, BorderLayout.SOUTH);
        getRootPane().setDefaultButton(done);
        return root;
    }

    private JPanel environmentSection() {
        JPanel section = new JPanel(new BorderLayout(0, 6));
        section.setBackground(Theme.CARD);
        section.setBorder(Theme.section("依赖环境"));

        JPanel head = new JPanel();
        head.setLayout(new BoxLayout(head, BoxLayout.Y_AXIS));
        head.setBackground(Theme.CARD);
        head.add(note("安装到设备、实时日志需要 adb；用 jadx 打开 APK 需要 jadx。"
                + "缺失时可一键下载到本软件私有目录，不会修改系统 PATH。"));
        envSummary.setFont(Theme.SMALL_BOLD);
        envSummary.setForeground(Theme.MUTED);
        envSummary.setAlignmentX(Component.LEFT_ALIGNMENT);
        head.add(Box.createVerticalStrut(4));
        head.add(envSummary);
        section.add(head, BorderLayout.NORTH);

        envRows.setLayout(new BoxLayout(envRows, BoxLayout.Y_AXIS));
        envRows.setBackground(Theme.CARD);
        section.add(envRows, BorderLayout.CENTER);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        actions.setBackground(Theme.CARD);
        actions.add(reloadBtn);
        actions.add(downloadBtn);
        section.add(actions, BorderLayout.SOUTH);
        return section;
    }

    private JPanel associationSection() {
        JPanel section = new JPanel(new BorderLayout(0, 6));
        section.setBackground(Theme.CARD);
        section.setBorder(Theme.section("文件关联"));
        section.add(note("为当前用户关联 .apk / .ipa：双击文件或在右键「打开方式」中即可用本软件查看，"
                + "不需要管理员权限。"), BorderLayout.NORTH);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        actions.setBackground(Theme.CARD);
        JButton assoc = Theme.plain("关联 .apk / .ipa");
        assoc.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                associateFiles();
            }
        });
        JButton unassoc = Theme.plain("取消关联");
        unassoc.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                unassociateFiles();
            }
        });
        JButton help = Theme.plain("关联说明");
        help.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                showResult("文件关联说明", Association.helpText());
            }
        });
        actions.add(assoc);
        actions.add(unassoc);
        actions.add(help);
        section.add(actions, BorderLayout.SOUTH);
        return section;
    }

    private JPanel startupSection() {
        JPanel section = new JPanel(new BorderLayout(0, 6));
        section.setBackground(Theme.CARD);
        section.setBorder(Theme.section("启动"));
        section.add(note("关闭后启动时不再自动提示下载依赖，仍可从本窗口随时补齐。"),
                BorderLayout.NORTH);

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBackground(Theme.CARD);
        autoDetect.setAlignmentX(Component.LEFT_ALIGNMENT);
        autoDownloadCb.setAlignmentX(Component.LEFT_ALIGNMENT);
        body.add(autoDetect);
        body.add(Box.createVerticalStrut(6));
        body.add(autoDownloadCb);
        section.add(body, BorderLayout.CENTER);
        return section;
    }

    // ------------------------------------------------------------- environment
    private void reload() {
        statuses = null;
        envRows.removeAll();
        JLabel loading = new JLabel("正在检测本机依赖环境…");
        loading.setFont(Theme.SMALL);
        loading.setForeground(Theme.MUTED);
        loading.setBorder(BorderFactory.createEmptyBorder(10, 2, 10, 2));
        envRows.add(loading);
        envRows.revalidate();
        envRows.repaint();
        envSummary.setText("检测中…");
        envSummary.setForeground(Theme.MUTED);
        reloadBtn.setEnabled(false);
        downloadBtn.setEnabled(false);

        new SwingWorker<List<EnvironmentManager.Status>, Void>() {
            @Override
            protected List<EnvironmentManager.Status> doInBackground() {
                return EnvironmentManager.detect();
            }

            @Override
            protected void done() {
                reloadBtn.setEnabled(true);
                try {
                    render(get());
                } catch (Exception e) {
                    statuses = null;
                    envRows.removeAll();
                    envRows.add(note("依赖检测失败：" + messageOf(e)));
                    envRows.revalidate();
                    envRows.repaint();
                    envSummary.setText("检测失败");
                    envSummary.setForeground(Theme.RED);
                }
            }
        }.execute();
    }

    private void render(List<EnvironmentManager.Status> list) {
        statuses = list;
        envRows.removeAll();
        for (EnvironmentManager.Status s : list) {
            envRows.add(toolRow(s));
        }
        int missing = EnvironmentManager.missingDownloadable(list).size();
        if (missing == 0) {
            envSummary.setText("全部就绪");
            envSummary.setForeground(Theme.PRIMARY_DARK);
        } else {
            envSummary.setText(missing + " 项缺失，可一键下载");
            envSummary.setForeground(Theme.ORANGE);
        }
        downloadBtn.setEnabled(!downloading && missing > 0);
        envRows.revalidate();
        envRows.repaint();
    }

    private JPanel toolRow(final EnvironmentManager.Status s) {
        JPanel row = new JPanel(new BorderLayout(12, 0));
        row.setBackground(Theme.CARD);
        row.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.BORDER),
                BorderFactory.createEmptyBorder(9, 2, 9, 2)));

        JPanel text = new JPanel();
        text.setLayout(new BoxLayout(text, BoxLayout.Y_AXIS));
        text.setBackground(Theme.CARD);

        JPanel head = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        head.setBackground(Theme.CARD);
        JLabel name = new JLabel(s.tool.title);
        name.setFont(Theme.UI_BOLD);
        name.setForeground(Theme.TEXT);
        JLabel state = new JLabel(stateText(s));
        state.setFont(Theme.SMALL_BOLD);
        state.setForeground(s.missing()
                ? (s.downloadable ? Theme.ORANGE : Theme.RED) : Theme.PRIMARY_DARK);
        JLabel purpose = new JLabel("（" + s.tool.purpose + "）");
        purpose.setFont(Theme.SMALL);
        purpose.setForeground(Theme.MUTED);
        head.add(name);
        head.add(state);
        head.add(purpose);
        head.setAlignmentX(Component.LEFT_ALIGNMENT);
        text.add(head);

        JLabel path = new JLabel(pathText(s));
        path.setFont(Theme.MONO);
        path.setForeground(Theme.MUTED);
        path.setToolTipText(htmlTooltip(s));
        path.setAlignmentX(Component.LEFT_ALIGNMENT);
        text.add(Box.createVerticalStrut(2));
        text.add(path);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        actions.setBackground(Theme.CARD);
        if (s.tool == EnvironmentManager.Tool.ADB || s.tool == EnvironmentManager.Tool.JADX) {
            JButton pick = Theme.plain("指定路径…");
            pick.addActionListener(new ActionListener() {
                public void actionPerformed(ActionEvent e) {
                    if (s.tool == EnvironmentManager.Tool.ADB) {
                        configureAdb(s.missing() ? "" : s.path);
                    } else {
                        configureJadx(s.missing() ? "" : s.path);
                    }
                }
            });
            actions.add(pick);
            String configured = s.tool == EnvironmentManager.Tool.ADB
                    ? AdbRunner.configuredAdb() : JadxLauncher.configured();
            if (configured != null && configured.length() > 0) {
                JButton clear = Theme.plain("清除配置");
                clear.addActionListener(new ActionListener() {
                    public void actionPerformed(ActionEvent e) {
                        if (s.tool == EnvironmentManager.Tool.ADB) {
                            AdbRunner.setAdbPath("");
                            owner.setStatusText("已清除 adb 路径配置，改回自动查找");
                        } else {
                            JadxLauncher.setPath("");
                            owner.setStatusText("已清除 jadx 路径配置，改回自动查找");
                        }
                        changed();
                    }
                });
                actions.add(clear);
            }
        } else if (s.missing()) {
            JButton hint = Theme.plain("安装说明");
            hint.addActionListener(new ActionListener() {
                public void actionPerformed(ActionEvent e) {
                    showResult("iOS 安装工具", s.detail);
                }
            });
            actions.add(hint);
        }
        if (s.missing() && s.downloadable) {
            JButton download = Theme.plain("立即下载");
            download.addActionListener(new ActionListener() {
                public void actionPerformed(ActionEvent e) {
                    List<EnvironmentManager.Tool> tools = new ArrayList<EnvironmentManager.Tool>();
                    tools.add(s.tool);
                    downloadTools(tools);
                }
            });
            actions.add(download);
        }

        row.add(text, BorderLayout.CENTER);
        if (actions.getComponentCount() > 0) {
            row.add(actions, BorderLayout.EAST);
        }
        return row;
    }

    private static String stateText(EnvironmentManager.Status s) {
        if (!s.missing()) {
            return "已就绪";
        }
        return s.downloadable ? "未找到 · 可自动下载" : "未找到 · 需手动安装";
    }

    private static String pathText(EnvironmentManager.Status s) {
        if (!s.missing()) {
            return s.path;
        }
        if (s.tool == EnvironmentManager.Tool.IOS && s.detail.length() > 0) {
            int sep = s.detail.indexOf('\n');
            return sep > 0 ? s.detail.substring(0, sep) : s.detail;
        }
        return "未找到可执行文件";
    }

    private static String htmlTooltip(EnvironmentManager.Status s) {
        return s.detail.length() == 0 ? null : s.detail;
    }

    private void downloadTools(List<EnvironmentManager.Tool> tools) {
        if (downloading) {
            return;
        }
        downloading = true;
        downloadBtn.setEnabled(false);
        reloadBtn.setEnabled(false);
        EnvironmentUi.download(this, tools, "正在下载依赖环境", new EnvironmentUi.Callback() {
            public void done(EnvironmentManager.Result result, Exception error) {
                downloading = false;
                if (error != null) {
                    showResult("下载失败", "下载过程异常：" + messageOf(error)
                            + "\n\n可稍后重试；若本机已安装 adb / jadx，也可点对应行的「指定路径…」直接指定。");
                } else if (result != null) {
                    boolean canceled = result.message != null && result.message.indexOf("已取消") >= 0;
                    showResult(canceled ? "已取消下载"
                                    : (result.ok ? "下载完成" : "下载未全部成功"),
                            canceled ? "已取消下载，未完成的文件已保留，下次可继续。"
                                    : result.message
                                    + (result.ok ? "" : "\n\n可稍后重试；若本机已安装 adb / jadx，"
                                    + "也可点对应行的「指定路径…」直接指定。"));
                }
                changed();
            }
        });
    }

    private void changed() {
        owner.environmentChanged();
        reload();
    }

    // ------------------------------------------------------------------ paths
    private void configureAdb(String current) {
        String existing = current == null ? "" : current.trim();
        String input = askToolPath("指定 adb 路径",
                "点「选择文件…」挑选 adb / adb.exe，或点「选择目录…」选择它所在的 platform-tools 目录（会自动识别其中的 adb）；\n"
                        + "也可以直接在输入框里粘贴完整路径。留空并确定表示清除配置、改回自动查找。\n\n"
                        + (existing.length() == 0
                        ? AdbRunner.adbHint()
                        : "当前检测到：" + existing + "\n如需更换，可直接修改上面的路径，或用按钮重新选择。"),
                current, false);
        if (input == null) {
            return;
        }
        String path = input.trim();
        if (path.length() > 0 && !AdbRunner.validAdb(path)) {
            JOptionPane.showMessageDialog(this, "该路径不是有效的 adb / adb.exe：\n" + path,
                    "路径无效", JOptionPane.WARNING_MESSAGE);
            return;
        }
        AdbRunner.setAdbPath(path);
        owner.setStatusText(path.length() == 0 ? "已清除 adb 路径配置" : "adb 路径已设为 " + path);
        changed();
    }

    private void configureJadx(String current) {
        String existing = current == null ? "" : current.trim();
        String input = askToolPath("指定 jadx 路径",
                "点「选择文件…」挑选 jadx-gui 可执行文件或 jadx-gui-*-all.jar，\n"
                        + "或点「选择目录…」选择 jadx 解压目录（会自动查找其中的 bin/jadx-gui 或 lib 下的 jadx jar）；\n"
                        + "也可以直接在输入框里粘贴完整路径。留空并确定表示清除配置、改回自动查找。\n\n"
                        + (existing.length() == 0
                        ? JadxLauncher.hint()
                        : "当前检测到：" + existing + "\n如需更换，可选择 jadx-gui、jadx-gui-*-all.jar，或 jadx 解压目录。"),
                current, true);
        if (input == null) {
            return;
        }
        String path = input.trim();
        if (path.length() > 0 && !JadxLauncher.valid(path)) {
            JOptionPane.showMessageDialog(this, "该路径不是有效的 jadx 可执行文件 / jar：\n" + path,
                    "路径无效", JOptionPane.WARNING_MESSAGE);
            return;
        }
        JadxLauncher.setPath(path);
        owner.setStatusText(path.length() == 0 ? "已清除 jadx 路径配置" : "jadx 路径已设为 " + path);
        changed();
    }

    /**
     * 路径编辑对话框：可直接输入，也可用文件选择器挑文件或目录（目录会自动查找目标工具）。
     *
     * @return 去掉首尾空白的路径（空串表示恢复自动查找）；null 表示取消
     */
    private String askToolPath(String title, String hint, String current, final boolean jadxTool) {
        final JDialog dialog = new JDialog(this, title, true);
        final JTextField field = new JTextField(current == null ? "" : current, 40);
        field.setFont(Theme.MONO);
        final JLabel tip = new JLabel(" ");
        tip.setFont(Theme.SMALL);
        tip.setForeground(Theme.MUTED);

        JLabel help = new JLabel("<html><div style='width:560px'>"
                + hint.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\n", "<br>")
                + "</div></html>");
        help.setFont(Theme.SMALL);
        help.setForeground(Theme.MUTED);

        JPanel fieldRow = new JPanel(new BorderLayout(8, 0));
        fieldRow.setBackground(Theme.CARD);
        fieldRow.add(field, BorderLayout.CENTER);
        JPanel picks = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        picks.setBackground(Theme.CARD);
        JButton pickFile = Theme.plain("选择文件…");
        pickFile.setToolTipText(jadxTool ? "在系统文件面板中选择 jadx-gui 或 jadx jar"
                : "在系统文件面板中选择 adb / adb.exe");
        JButton pickDir = Theme.plain("选择目录…");
        pickDir.setToolTipText(jadxTool ? "选择 jadx 解压目录，自动查找 bin/jadx-gui 或 lib 下的 jar"
                : "选择 platform-tools 目录，自动查找其中的 adb");
        picks.add(pickFile);
        picks.add(pickDir);
        fieldRow.add(picks, BorderLayout.EAST);

        JPanel center = new JPanel(new BorderLayout(0, 8));
        center.setBackground(Theme.CARD);
        center.add(help, BorderLayout.NORTH);
        center.add(fieldRow, BorderLayout.CENTER);
        center.add(tip, BorderLayout.SOUTH);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setBackground(Theme.CARD);
        JButton auto = Theme.plain("恢复自动查找");
        JButton cancel = Theme.plain("取消");
        JButton ok = Theme.primary("确定");
        buttons.add(auto);
        buttons.add(cancel);
        buttons.add(ok);

        JPanel content = new JPanel(new BorderLayout(0, 10));
        content.setBackground(Theme.CARD);
        content.setBorder(BorderFactory.createEmptyBorder(14, 16, 10, 16));
        content.add(center, BorderLayout.CENTER);
        content.add(buttons, BorderLayout.SOUTH);

        dialog.setContentPane(content);
        dialog.pack();
        dialog.setMinimumSize(new Dimension(640, dialog.getHeight()));
        dialog.setLocationRelativeTo(this);

        final String[] result = new String[]{null};

        pickFile.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                File picked = NativeDialogs.openFile(dialog,
                        jadxTool ? "选择 jadx-gui 或 jadx jar" : "选择 adb 或 adb.exe",
                        startDirOf(field.getText().trim()));
                applyPicked(field, tip, picked, jadxTool);
            }
        });
        pickDir.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                File picked = NativeDialogs.openDirectory(dialog,
                        jadxTool ? "选择 jadx 所在目录" : "选择 platform-tools 目录",
                        startDirOf(field.getText().trim()));
                applyPicked(field, tip, picked, jadxTool);
            }
        });
        auto.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                field.setText("");
                tip.setForeground(Theme.MUTED);
                tip.setText("留空并确定即恢复自动查找");
            }
        });
        cancel.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                dialog.dispose();
            }
        });
        ok.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                String p = field.getText().trim();
                if (p.length() > 0) {
                    boolean valid = jadxTool ? JadxLauncher.valid(p) : AdbRunner.validAdb(p);
                    if (!valid) {
                        tip.setForeground(Theme.RED);
                        tip.setText(jadxTool
                                ? "路径无效：请选择 jadx-gui 可执行文件 / jar，或包含它的目录"
                                : "路径无效：请选择 adb / adb.exe，或 platform-tools 目录");
                        return;
                    }
                }
                result[0] = p;
                dialog.dispose();
            }
        });
        dialog.getRootPane().setDefaultButton(ok);
        dialog.getRootPane().registerKeyboardAction(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                dialog.dispose();
            }
        }, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

        dialog.setVisible(true);
        return result[0];
    }

    /** 选择器返回后：目录自动识别目标工具，文件直接填入。 */
    private void applyPicked(JTextField field, JLabel tip, File picked, boolean jadxTool) {
        if (picked == null) {
            return;
        }
        String abs = picked.getAbsolutePath();
        String resolved = resolveToolPick(picked, jadxTool);
        field.setText(resolved);
        if (!resolved.equals(abs)) {
            tip.setForeground(Theme.PRIMARY_DARK);
            tip.setText("已从所选位置识别到：" + resolved);
        } else if (picked.isDirectory()) {
            tip.setForeground(Theme.ORANGE);
            tip.setText("该目录中未找到 " + (jadxTool ? "jadx-gui / jadx jar" : "adb")
                    + "，请用「选择文件…」直接指定");
        } else {
            tip.setForeground(Theme.MUTED);
            tip.setText("已选择：" + resolved);
        }
    }

    private static File startDirOf(String typed) {
        if (typed.length() == 0) {
            return null;
        }
        File f = new File(typed);
        if (f.isDirectory()) {
            return f;
        }
        File parent = f.getParentFile();
        return parent != null && parent.isDirectory() ? parent : null;
    }

    /** 若用户选的是目录，尝试在其中定位 adb / jadx-gui / jadx jar，返回识别到的绝对路径。 */
    private static String resolveToolPick(File picked, boolean jadxTool) {
        if (picked == null) {
            return "";
        }
        String abs = picked.getAbsolutePath();
        if (picked.isFile() || !picked.isDirectory()) {
            return abs;
        }
        if (jadxTool) {
            String[] names = {"jadx-gui", "bin/jadx-gui", "jadx-gui.bat", "bin/jadx-gui.bat"};
            for (String name : names) {
                File f = new File(picked, name);
                if (JadxLauncher.valid(f.getAbsolutePath())) {
                    return f.getAbsolutePath();
                }
            }
            for (File dir : new File[]{picked, new File(picked, "lib")}) {
                File[] kids = dir.listFiles();
                if (kids == null) {
                    continue;
                }
                for (File kid : kids) {
                    String n = kid.getName().toLowerCase(java.util.Locale.ROOT);
                    if (n.endsWith(".jar") && n.contains("jadx")
                            && JadxLauncher.valid(kid.getAbsolutePath())) {
                        return kid.getAbsolutePath();
                    }
                }
            }
            return abs;
        }
        String exe = AdbRunner.isWindows() ? "adb.exe" : "adb";
        String[] names = {exe, "platform-tools/" + exe};
        for (String name : names) {
            File f = new File(picked, name);
            if (AdbRunner.validAdb(f.getAbsolutePath())) {
                return f.getAbsolutePath();
            }
        }
        return abs;
    }

    // ------------------------------------------------------------ association
    private void associateFiles() {
        int answer = JOptionPane.showConfirmDialog(this,
                wrappedText(Association.helpText()
                        + "\n\n是否现在为当前用户设置 .apk / .ipa 文件关联？", 12),
                "关联 .apk / .ipa", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (answer != JOptionPane.YES_OPTION) {
            return;
        }
        showResult("关联结果", Association.associate(owner.openedFile()));
        owner.setStatusText("文件关联操作已完成");
    }

    private void unassociateFiles() {
        int answer = JOptionPane.showConfirmDialog(this,
                wrappedText("将移除本程序创建的 .apk / .ipa 关联项（仅当前用户）。是否继续？", 4),
                "取消关联", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (answer != JOptionPane.YES_OPTION) {
            return;
        }
        showResult("取消关联结果", Association.unassociate());
        owner.setStatusText("已取消文件关联");
    }

    // ------------------------------------------------------------------ utils
    private static JLabel note(String text) {
        JLabel label = new JLabel("<html><div style='width:560px'>" + text + "</div></html>");
        label.setFont(Theme.SMALL);
        label.setForeground(Theme.MUTED);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private void showResult(String title, String text) {
        JOptionPane.showMessageDialog(this, wrappedText(text, 14), title,
                JOptionPane.INFORMATION_MESSAGE);
    }

    /** 长文本用可换行文本框展示，宽度跟随设置窗口但不超出屏幕，避免不换行的 JLabel 撑宽对话框。 */
    private JComponent wrappedText(String text, int rows) {
        JTextArea area = new JTextArea(text == null ? "" : text, rows, 60);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(Theme.UI);
        area.setCaretPosition(0);
        area.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JScrollPane pane = new JScrollPane(area);
        int width = Math.min(760, Math.max(480, getWidth() - 80));
        pane.setPreferredSize(new Dimension(width, Math.min(420, rows * 18 + 24)));
        return pane;
    }

    private static String messageOf(Throwable error) {
        Throwable t = error;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        String message = t.getMessage();
        return message == null || message.length() == 0 ? t.getClass().getSimpleName() : message;
    }
}
