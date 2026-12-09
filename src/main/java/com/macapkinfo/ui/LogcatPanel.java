package com.macapkinfo.ui;

import com.macapkinfo.install.AdbDevice;
import com.macapkinfo.install.AdbRunner;
import com.macapkinfo.log.LogEntry;
import com.macapkinfo.log.LogcatRunner;
import com.macapkinfo.model.ApkInfo;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/** 实时日志标签页：仿 Android Studio Logcat 的设备 / 级别 / 包名 / 关键字筛选与彩色日志表格。 */
public final class LogcatPanel extends JPanel {

    public interface StatusListener {
        void status(String text);
    }

    private static final String[] LEVEL_LABELS = {
            "Verbose (全部)", "Debug", "Info", "Warn", "Error", "Fatal", "Assert"};
    private static final Color[] LEVEL_COLORS = {
            new Color(0x64748B), new Color(0x2563EB), new Color(0x15803D),
            new Color(0xB45309), new Color(0xDC2626), new Color(0x9F1239), new Color(0x7C2D12)};

    private final JComboBox<String> deviceBox = new JComboBox<String>();
    private final JComboBox<String> levelBox = new JComboBox<String>(LEVEL_LABELS);
    private final JComboBox<String> packageBox = new JComboBox<String>();
    private final JTextField keywordField = new JTextField(16);
    private final JComboBox<String> cacheLimitBox = new JComboBox<String>(
            new String[]{"1 万条", "10 万条", "50 万条", "100 万条"});
    private static final int[] CACHE_LIMITS = {10000, 100000, 500000, 1000000};
    private final JButton refreshBtn = Theme.plain("刷新设备");
    private final JButton startBtn = Theme.primary("开始采集");
    private final JButton pauseBtn = Theme.plain("暂停");
    private final JButton stopBtn = Theme.plain("停止");
    private final JButton clearBtn = Theme.plain("清除");
    private final JButton saveBtn = Theme.plain("另存为…");

    // 包名 / 查找相关控件
    private final JButton loadPkgBtn = Theme.plain("读取应用");
    private final JCheckBox thirdPartyOnlyCb = new JCheckBox("仅第三方应用", true);
    private final JCheckBox regexCb = new JCheckBox("正则", false);
    private final JCheckBox autoScrollCb = new JCheckBox("自动尾行", true);
    private final JCheckBox pinFirstCb = new JCheckBox("首行固定", false);
    private final JCheckBox wrapCb = new JCheckBox("自动换行", false);
    private final JTextField searchField = new JTextField();
    private final JLabel searchCount = new JLabel("");
    private final JButton prevHitBtn = Theme.plain("↑");
    private final JButton nextHitBtn = Theme.plain("↓");

    private final JLabel summary = new JLabel("未开始采集");
    private final JLabel countLabel = new JLabel("");
    private final JLabel banner = new JLabel(" ");
    /** 查找命中位置（表格视图行下标）。 */
    private final List<Integer> hits = new ArrayList<Integer>();
    private int hitIndex = -1;
    /** 设备上已安装的应用包名缓存，按设备序列号区分。 */
    private final java.util.Map<String, List<String>> pkgCache =
            new java.util.HashMap<String, List<String>>();

    private final LogTableModel model = new LogTableModel();
    private final WrapTable table = new WrapTable(model);

    private final List<AdbDevice> devices = new ArrayList<AdbDevice>();
    private final List<String> packageNames = new ArrayList<String>();
    private LogcatRunner runner;
    /** 上次另存日志的目录，下次打开文件选择器时沿用。 */
    private File lastSaveDir;
    /** 供表格模型复用采集器的包名/PID 匹配语义。 */
    private static volatile LogcatRunner activeRunner;
    private StatusListener statusListener;
    private String autoPackage = "";
    private boolean everRefreshed;
    private int pendingCount;
    /** 采集线程只入队，由定时器在 EDT 批量写入表格，避免每行一次 invokeLater 把界面卡死。 */
    private final java.util.Queue<LogEntry> incoming =
            new java.util.concurrent.ConcurrentLinkedQueue<LogEntry>();
    private final javax.swing.Timer flushTimer = new javax.swing.Timer(150, new ActionListener() {
        public void actionPerformed(ActionEvent e) {
            drainIncoming();
        }
    });
    /** 输入时防抖：日志量很大时每敲一个字就全表扫描会让输入框卡住。 */
    private final javax.swing.Timer searchTimer = new javax.swing.Timer(250, new ActionListener() {
        public void actionPerformed(ActionEvent e) {
            runSearch(true);
        }
    });
    private final javax.swing.Timer filterTimer = new javax.swing.Timer(250, new ActionListener() {
        public void actionPerformed(ActionEvent e) {
            applyFilterToView();
        }
    });
    /** 列宽变化后重新计算自动换行的每行字符数。 */
    private final javax.swing.Timer wrapTimer = new javax.swing.Timer(200, new ActionListener() {
        public void actionPerformed(ActionEvent e) {
            layoutWrap();
        }
    });
    private int wrapChars;

    public LogcatPanel() {
        searchTimer.setRepeats(false);
        filterTimer.setRepeats(false);
        wrapTimer.setRepeats(false);
        cacheLimitBox.setSelectedIndex(CACHE_LIMITS.length - 1);
        LogcatRunner.setCacheLimit(CACHE_LIMITS[CACHE_LIMITS.length - 1]);
        setLayout(new BorderLayout(0, 8));
        setBackground(Theme.BG);
        setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        add(toolbar(), BorderLayout.NORTH);
        add(tableArea(), BorderLayout.CENTER);
        add(footer(), BorderLayout.SOUTH);
        bindActions();
        installPanelShortcuts();
        updateButtons();
        refreshDevices();
    }

    public void setStatusListener(StatusListener l) {
        this.statusListener = l;
    }

    /** 主窗口分析完 APK 后，把包名预填到包名筛选框。 */
    public void setApkInfo(File file, ApkInfo info) {
        if (info != null) {
            String pkg = info.app.get("包名");
            if (pkg != null && pkg.length() > 0 && !"—".equals(pkg)) {
                autoPackage = pkg;
                addPackageOption(pkg);
                packageBox.setSelectedItem(pkg);
                summary.setText("当前包名已预填: " + pkg);
                return;
            }
        }
        autoPackage = "";
        packageBox.setSelectedIndex(0);
        summary.setText("选择设备后点击「开始采集」");
    }

    /** 供主菜单调用：另存当前日志。 */
    public void saveLog() {
        exportLog();
    }

    /** 当前是否已有可保存的日志。 */
    public boolean hasLogs() {
        return model.total() > 0;
    }

    /** 切到本标签页时调用。 */
    public void activate() {
        if (!everRefreshed) {
            refreshDevices();
        }
    }

    /** 关闭标签页 / 程序退出时：停止采集并清理内存日志缓存、查找状态与定时器。 */
    public void dispose() {
        stopRunner("日志标签已关闭，已清理缓存");
        flushTimer.stop();
        searchTimer.stop();
        filterTimer.stop();
        wrapTimer.stop();
        hits.clear();
        hitIndex = -1;
        searchCount.setText("");
        model.clear();
        devices.clear();
        packageNames.clear();
        countLabel.setText("");
    }

    // ------------------------------------------------------------------- UI
    private JPanel toolbar() {
        JPanel outer = new JPanel(new BorderLayout(0, 6));
        outer.setBackground(Theme.CARD);
        outer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER),
                BorderFactory.createEmptyBorder(6, 8, 6, 8)));

        // 第一行：设备 + 过滤条件（级别 / 包名 / Tag 过滤）
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        row.setBackground(Theme.CARD);

        row.add(label("设备"));
        deviceBox.setFont(Theme.UI);
        deviceBox.setPreferredSize(new Dimension(180, 26));
        row.add(deviceBox);
        row.add(refreshBtn);

        row.add(gap());
        row.add(label("级别"));
        levelBox.setFont(Theme.UI);
        levelBox.setPreferredSize(new Dimension(120, 26));
        levelBox.setSelectedIndex(0);
        row.add(levelBox);

        row.add(gap());
        row.add(label("包名"));
        packageBox.setFont(Theme.MONO);
        packageBox.setEditable(true);
        packageBox.setPreferredSize(new Dimension(180, 26));
        packageBox.addItem("");
        packageBox.setToolTipText("从下拉选择设备上已安装的应用，或直接输入包名（留空=全部进程）");
        row.add(packageBox);
        row.add(loadPkgBtn);
        thirdPartyOnlyCb.setFont(Theme.SMALL);
        thirdPartyOnlyCb.setBackground(Theme.CARD);
        thirdPartyOnlyCb.setToolTipText("勾选后只列出用户安装的第三方应用");
        row.add(thirdPartyOnlyCb);

        // 第二行：Tag 过滤 + 缓存上限 + 采集控制（开始 / 暂停 / 停止 / 清除 / 另存为）
        JPanel row2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        row2.setBackground(Theme.CARD);
        row2.add(label("Tag过滤"));
        keywordField.setFont(Theme.MONO);
        keywordField.setPreferredSize(new Dimension(180, 26));
        keywordField.setToolTipText("只保留 Tag 或消息中包含该文字的日志（采集前生效，减少数据量）");
        row2.add(keywordField);
        row2.add(gap());
        row2.add(label("缓存上限"));
        cacheLimitBox.setFont(Theme.UI);
        cacheLimitBox.setPreferredSize(new Dimension(108, 26));
        cacheLimitBox.setToolTipText("内存中最多保留的日志条数，超出后丢弃最旧的日志");
        row2.add(cacheLimitBox);
        row2.add(gap());
        row2.add(startBtn);
        row2.add(pauseBtn);
        row2.add(stopBtn);
        row2.add(clearBtn);
        row2.add(saveBtn);

        // 第三行：查找（输入框随窗口拉伸）+ 视图开关
        JPanel findRow = new JPanel(new BorderLayout(8, 0));
        findRow.setBackground(Theme.CARD);
        JLabel findLabel = label("查找");
        findLabel.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 4));
        findRow.add(findLabel, BorderLayout.WEST);
        searchField.setFont(Theme.MONO);
        searchField.setToolTipText("在当前列表里实时查找（支持正则），Enter 下一个、Shift+Enter 上一个");
        searchField.setMinimumSize(new Dimension(220, 26));
        findRow.add(searchField, BorderLayout.CENTER);
        JPanel findTools = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 2));
        findTools.setBackground(Theme.CARD);
        regexCb.setFont(Theme.SMALL);
        regexCb.setBackground(Theme.CARD);
        regexCb.setToolTipText("把查找内容当作正则表达式");
        findTools.add(regexCb);
        prevHitBtn.setToolTipText("上一个匹配 (Shift+Enter)");
        nextHitBtn.setToolTipText("下一个匹配 (Enter)");
        prevHitBtn.setFont(Theme.SMALL_BOLD);
        nextHitBtn.setFont(Theme.SMALL_BOLD);
        prevHitBtn.setMargin(new java.awt.Insets(2, 8, 2, 8));
        nextHitBtn.setMargin(new java.awt.Insets(2, 8, 2, 8));
        findTools.add(prevHitBtn);
        findTools.add(nextHitBtn);
        searchCount.setFont(Theme.SMALL);
        searchCount.setForeground(Theme.MUTED);
        findTools.add(searchCount);
        findTools.add(javax.swing.Box.createHorizontalStrut(10));
        autoScrollCb.setFont(Theme.SMALL);
        autoScrollCb.setBackground(Theme.CARD);
        autoScrollCb.setToolTipText("有新日志时自动滚动到最后一行");
        pinFirstCb.setFont(Theme.SMALL);
        pinFirstCb.setBackground(Theme.CARD);
        pinFirstCb.setToolTipText("保持当前第一条可见日志不动，方便回看旧日志");
        wrapCb.setFont(Theme.SMALL);
        wrapCb.setBackground(Theme.CARD);
        wrapCb.setToolTipText("按列宽自动换行显示长日志（行高会随内容增加）");
        findTools.add(autoScrollCb);
        findTools.add(pinFirstCb);
        findTools.add(wrapCb);
        findRow.add(findTools, BorderLayout.EAST);

        JPanel north = new JPanel();
        north.setLayout(new javax.swing.BoxLayout(north, javax.swing.BoxLayout.Y_AXIS));
        north.setBackground(Theme.CARD);
        north.add(row);
        north.add(row2);
        north.add(findRow);

        outer.add(north, BorderLayout.NORTH);
        summary.setFont(Theme.SMALL);
        summary.setForeground(Theme.MUTED);
        outer.add(summary, BorderLayout.SOUTH);
        return outer;
    }

    private JPanel tableArea() {
        table.setFont(Theme.MONO);
        table.setRowHeight(19);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 0));
        table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.getTableHeader().setReorderingAllowed(false);
        table.getTableHeader().setFont(Theme.SMALL_BOLD);
        table.setDefaultRenderer(Object.class, new LogCellRenderer());
        table.setFillsViewportHeight(true);
        table.addComponentListener(new java.awt.event.ComponentAdapter() {
            public void componentResized(java.awt.event.ComponentEvent e) {
                if (wrapCb.isSelected()) {
                    wrapTimer.restart();
                }
            }
        });

        // 时间/PID/TID/级别/Tag 固定视觉宽度，消息列吃掉剩余空间（与 Android Studio 一致）
        int[] widths = {104, 58, 58, 36, 190, 760};
        int[] maxWidths = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, 44, 460, Integer.MAX_VALUE};
        for (int i = 0; i < widths.length; i++) {
            javax.swing.table.TableColumn c = table.getColumnModel().getColumn(i);
            c.setPreferredWidth(widths[i]);
            c.setMaxWidth(maxWidths[i]);
        }
        // 双击表头分隔线按内容自适应列宽
        table.getTableHeader().addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() != 2) {
                    return;
                }
                int col = table.getTableHeader().columnAtPoint(e.getPoint());
                if (col < 0 || col >= 5) {
                    return;
                }
                int w = 0;
                for (int r = 0; r < table.getRowCount(); r++) {
                    Object v = table.getValueAt(r, col);
                    String s = v == null ? "" : v.toString();
                    w = Math.max(w, table.getFontMetrics(table.getFont()).stringWidth(s));
                }
                w = Math.max(40, w + 22);
                table.getColumnModel().getColumn(col).setPreferredWidth(w);
            }
        });

        JScrollPane sp = new JScrollPane(table);
        sp.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        sp.getViewport().setBackground(Theme.CARD);

        JPanel p = new JPanel(new BorderLayout(0, 0));
        p.setBackground(Theme.CARD);
        p.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        banner.setFont(Theme.SMALL);
        banner.setForeground(Theme.ORANGE);
        banner.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        banner.setVisible(false);
        p.add(banner, BorderLayout.NORTH);
        p.add(sp, BorderLayout.CENTER);
        return p;
    }

    private JPanel footer() {
        JPanel p = new JPanel(new BorderLayout(8, 0));
        p.setBackground(Theme.BG);
        countLabel.setFont(Theme.SMALL);
        countLabel.setForeground(Theme.MUTED);
        JLabel hint = new JLabel("Enter 下一个匹配 · Shift+Enter 上一个 · 双击表头分隔线自适应列宽 · Ctrl/Cmd+C 复制");
        hint.setFont(Theme.SMALL);
        hint.setForeground(Theme.MUTED);
        p.add(countLabel, BorderLayout.WEST);
        p.add(hint, BorderLayout.EAST);
        return p;
    }

    private JLabel label(String s) {
        JLabel l = new JLabel(s);
        l.setFont(Theme.SMALL_BOLD);
        l.setForeground(Theme.MUTED);
        return l;
    }

    private Component gap() {
        JLabel l = new JLabel("  ");
        l.setFont(Theme.SMALL);
        return l;
    }

    // --------------------------------------------------------------- actions
    private void bindActions() {
        refreshBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                refreshDevices();
            }
        });
        startBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                startCapture();
            }
        });
        stopBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                stopRunner("已停止采集");
            }
        });
        pauseBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                togglePause();
            }
        });
        clearBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                model.clear();
                pendingCount = 0;
                hits.clear();
                hitIndex = -1;
                searchCount.setText("");
                updateCount();
                status("日志已清除");
            }
        });
        // 自动尾行 / 首行固定互斥：一个负责跟随新日志，一个负责停在当前位置回看
        autoScrollCb.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                if (autoScrollCb.isSelected()) {
                    pinFirstCb.setSelected(false);
                }
                if (autoScrollCb.isSelected()) {
                    scrollToEnd();
                }
            }
        });
        pinFirstCb.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                if (pinFirstCb.isSelected()) {
                    autoScrollCb.setSelected(false);
                }
            }
        });
        wrapCb.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                layoutWrap();
            }
        });
        cacheLimitBox.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                LogcatRunner.setCacheLimit(CACHE_LIMITS[cacheLimitBox.getSelectedIndex()]);
                int removed = model.trimToLimit();
                if (removed > 0) {
                    shiftHits(removed);
                }
                if (wrapCb.isSelected()) {
                    table.syncHeights(0);
                }
                updateCount();
                status("日志缓存上限已设为 " + LogcatRunner.cacheLimit() + " 条");
            }
        });
        saveBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                exportLog();
            }
        });
        loadPkgBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                loadPackages();
            }
        });
        thirdPartyOnlyCb.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                // 切换"仅第三方"后，若该设备已缓存过，可直接重新加载
                if (!pkgCache.isEmpty()) {
                    loadPackages();
                }
            }
        });
        DocumentListener live = new DocumentListener() {
            public void insertUpdate(DocumentEvent e) {
                filterTimer.restart();
            }

            public void removeUpdate(DocumentEvent e) {
                filterTimer.restart();
            }

            public void changedUpdate(DocumentEvent e) {
                filterTimer.restart();
            }
        };
        keywordField.getDocument().addDocumentListener(live);
        levelBox.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                filterTimer.restart();
            }
        });
        ActionListener pkgChange = new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                filterTimer.restart();
            }
        };
        packageBox.addActionListener(pkgChange);
        if (packageBox.getEditor() != null) {
            packageBox.getEditor().getEditorComponent().addMouseListener(new MouseAdapter() {
                public void mouseReleased(MouseEvent e) {
                    filterTimer.restart();
                }
            });
        }
        // ---- 查找：实时定位 + 上下跳转 + 正则 ----
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) {
                searchTimer.restart();
            }

            public void removeUpdate(DocumentEvent e) {
                searchTimer.restart();
            }

            public void changedUpdate(DocumentEvent e) {
                searchTimer.restart();
            }
        });
        regexCb.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                runSearch(true);
            }
        });
        nextHitBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                stepHit(1);
            }
        });
        prevHitBtn.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                stepHit(-1);
            }
        });
        // 查找框回车：下一个匹配；Shift+回车：上一个
        searchField.getInputMap().put(javax.swing.KeyStroke.getKeyStroke("ENTER"), "nextHit");
        searchField.getInputMap().put(javax.swing.KeyStroke.getKeyStroke("shift ENTER"), "prevHit");
        searchField.getInputMap().put(javax.swing.KeyStroke.getKeyStroke("ESCAPE"), "clearHit");
        searchField.getActionMap().put("nextHit", new javax.swing.AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                stepHit(1);
            }
        });
        searchField.getActionMap().put("prevHit", new javax.swing.AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                stepHit(-1);
            }
        });
        searchField.getActionMap().put("clearHit", new javax.swing.AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                searchField.setText("");
            }
        });
        // 设备切换后清空包名缓存提示
        deviceBox.addActionListener(new ActionListener() {
            public void actionPerformed(ActionEvent e) {
                updatePkgComboHint();
            }
        });

        // 双击某行：把该行的 Tag 填入「Tag过滤」，快速聚焦同一来源
        table.addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent e) {
                int row = table.getSelectedRow();
                if (e.getClickCount() == 2 && row >= 0) {
                    Object tag = model.getValueAt(row, 4);
                    if (tag != null && tag.toString().trim().length() > 0) {
                        keywordField.setText(tag.toString().trim());
                    }
                }
            }
        });
        table.getInputMap().put(javax.swing.KeyStroke.getKeyStroke("meta C"), "copyRows");
        table.getInputMap().put(javax.swing.KeyStroke.getKeyStroke("ctrl C"), "copyRows");
        table.getActionMap().put("copyRows", new javax.swing.AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                copySelected();
            }
        });
        // Cmd/Ctrl+S 另存日志
        table.getInputMap().put(javax.swing.KeyStroke.getKeyStroke("meta S"), "saveLog");
        table.getInputMap().put(javax.swing.KeyStroke.getKeyStroke("ctrl S"), "saveLog");
        table.getActionMap().put("saveLog", new javax.swing.AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                exportLog();
            }
        });
    }

    // -------------------------------------------------------------- 查找实现
    /**
     * 在当前可见日志里查找关键字并刷新命中集合。
     *
     * @param reset 是否把当前命中重置到第一条
     */
    private void runSearch(boolean reset) {
        String q = searchField.getText();
        hits.clear();
        if (reset) {
            hitIndex = -1;
        }
        if (q == null || q.length() == 0) {
            searchCount.setText("");
            updateHitButtons();
            model.setHighlight(null);
            table.repaint();
            return;
        }
        java.util.regex.Pattern p = compileSearch(q);
        if (p == null) {
            searchCount.setText("正则无效");
            searchCount.setForeground(Theme.RED);
            updateHitButtons();
            return;
        }
        searchCount.setForeground(Theme.MUTED);
        for (int i = 0; i < model.getRowCount(); i++) {
            LogEntry e = model.at(i);
            if (e == null) {
                continue;
            }
            String hay = e.time + " " + e.pid + " " + e.tid + " " + e.levelChar()
                    + " " + e.tag + ": " + e.message;
            if (p.matcher(hay).find()) {
                hits.add(i);
            }
        }
        if (hits.isEmpty()) {
            searchCount.setText("无匹配");
            model.setHighlight(null);
        } else {
            if (hitIndex < 0 || hitIndex >= hits.size()) {
                hitIndex = 0;
            }
            searchCount.setText((hitIndex + 1) + "/" + hits.size());
            model.setHighlight(new java.util.HashSet<Integer>(hits));
            jumpToCurrentHit();
        }
        updateHitButtons();
        table.repaint();
    }

    /** 编译查找表达式：勾选正则时按正则处理，否则按字面量（忽略大小写）。 */
    private java.util.regex.Pattern compileSearch(String q) {
        try {
            if (regexCb.isSelected()) {
                return java.util.regex.Pattern.compile(q, java.util.regex.Pattern.CASE_INSENSITIVE);
            }
            return java.util.regex.Pattern.compile(
                    java.util.regex.Pattern.quote(q), java.util.regex.Pattern.CASE_INSENSITIVE);
        } catch (Exception e) {
            return null;
        }
    }

    private void stepHit(int delta) {
        if (hits.isEmpty()) {
            runSearch(true);
            return;
        }
        hitIndex = (hitIndex + delta + hits.size()) % hits.size();
        searchCount.setText((hitIndex + 1) + "/" + hits.size());
        jumpToCurrentHit();
        table.repaint();
    }

    private void jumpToCurrentHit() {
        if (hitIndex < 0 || hitIndex >= hits.size()) {
            return;
        }
        int row = hits.get(hitIndex);
        table.setRowSelectionInterval(row, row);
        java.awt.Rectangle rect = table.getCellRect(row, 0, true);
        table.scrollRectToVisible(rect);
    }

    private void updateHitButtons() {
        boolean has = !hits.isEmpty();
        prevHitBtn.setEnabled(has);
        nextHitBtn.setEnabled(has);
    }

    // ------------------------------------------------------------ 设备端包名
    /** 从设备读取已安装应用包名，填充包名下拉框。 */
    private void loadPackages() {
        final String adb = AdbRunner.findAdb();
        int i = deviceBox.getSelectedIndex();
        if (adb == null) {
            EnvironmentUi.ensureAdb(this, new Runnable() {
                public void run() {
                    loadPackages();
                }
            });
            return;
        }
        if (i < 0 || i >= devices.size()) {
            JOptionPane.showMessageDialog(this, "请先刷新并选择一台在线设备。", "提示",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        final AdbDevice dev = devices.get(i);
        final boolean thirdOnly = thirdPartyOnlyCb.isSelected();
        final String key = dev.serial + "|" + thirdOnly;
        List<String> cached = pkgCache.get(key);
        if (cached != null) {
            applyPackages(cached, dev, thirdOnly);
            return;
        }
        loadPkgBtn.setEnabled(false);
        summary.setText("正在读取 " + dev.title() + " 上的应用列表…");
        final String[] current = new String[]{""};
        new SwingWorker<List<String>, Void>() {
            @Override
            protected List<String> doInBackground() {
                List<String> pkgs = LogcatRunner.listPackages(adb, dev.serial, thirdOnly);
                // 前台应用查询也放到后台，避免自动加载时卡住界面
                current[0] = LogcatRunner.currentForegroundPackage(adb, dev.serial);
                return pkgs;
            }

            @Override
            protected void done() {
                loadPkgBtn.setEnabled(true);
                List<String> pkgs;
                try {
                    pkgs = get();
                } catch (Exception e) {
                    summary.setText("读取应用列表失败: " + e.getMessage());
                    return;
                }
                pkgCache.put(key, pkgs);
                applyPackages(pkgs, dev, thirdOnly);
                if (current[0] != null && current[0].length() > 0) {
                    summary.setText(summary.getText() + " · 当前前台应用: " + current[0]);
                }
            }
        }.execute();
    }

    private void applyPackages(List<String> pkgs, AdbDevice dev, boolean thirdOnly) {
        Object keep = packageBox.getEditor() != null
                ? packageBox.getEditor().getItem() : packageBox.getSelectedItem();
        String keepStr = keep == null ? "" : String.valueOf(keep);
        packageBox.removeAllItems();
        packageBox.addItem("");
        for (String p : pkgs) {
            packageBox.addItem(p);
        }
        // 保留用户已选包名；找不到则留空表示全部
        if (keepStr.length() > 0) {
            packageBox.setSelectedItem(keepStr);
        } else {
            packageBox.setSelectedIndex(0);
        }
        if (pkgs.isEmpty()) {
            summary.setText(thirdOnly ? "该设备没有第三方应用，可取消勾选后再读取"
                    : "该设备未返回任何应用包名");
        } else {
            summary.setText("已从 " + dev.title() + " 读取 " + pkgs.size() + " 个"
                    + (thirdOnly ? "第三方" : "") + "应用包名，可直接选择");
        }
        status("已读取 " + pkgs.size() + " 个应用包名");
        updatePkgComboHint();
    }

    private void updatePkgComboHint() {
        int i = deviceBox.getSelectedIndex();
        if (i < 0 || i >= devices.size()) {
            return;
        }
        String serial = devices.get(i).serial;
        boolean loaded = pkgCache.containsKey(serial + "|true") || pkgCache.containsKey(serial + "|false");
        if (!loaded && packageBox.getItemCount() <= 1) {
            summary.setText("点击「读取应用」可从设备加载已安装应用，直接挑选包名");
        }
    }

    /** 面板级快捷键：焦点不在表格上时也能 Cmd/Ctrl+S 另存。 */
    private void installPanelShortcuts() {
        javax.swing.InputMap im = getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        javax.swing.ActionMap am = getActionMap();
        im.put(javax.swing.KeyStroke.getKeyStroke("meta S"), "panelSaveLog");
        im.put(javax.swing.KeyStroke.getKeyStroke("ctrl S"), "panelSaveLog");
        am.put("panelSaveLog", new javax.swing.AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                exportLog();
            }
        });
    }

    private void refreshDevices() {
        final String adb = AdbRunner.findAdb();
        if (adb == null) {
            deviceBox.setModel(new DefaultComboBoxModel<String>(new String[]{"（未找到 adb）"}));
            summary.setText(AdbRunner.adbHint());
            updateButtons();
            if (isShowing()) {
                // 用户主动点「刷新设备」时才提供下载入口；启动阶段构造面板不弹窗
                EnvironmentUi.ensureAdb(this, new Runnable() {
                    public void run() {
                        refreshDevices();
                    }
                });
            }
            return;
        }
        everRefreshed = true;
        summary.setText("正在检测设备…");
        new SwingWorker<List<AdbDevice>, Void>() {
            @Override
            protected List<AdbDevice> doInBackground() {
                List<AdbDevice> list = new ArrayList<AdbDevice>();
                AdbRunner.DevicesResult dr = AdbRunner.devices(adb, null);
                if (dr.ok) {
                    for (AdbDevice d : dr.devices) {
                        if (d.online()) {
                            AdbRunner.fillDetails(adb, d);
                            list.add(d);
                        }
                    }
                }
                return list;
            }

            @Override
            protected void done() {
                try {
                    devices.clear();
                    devices.addAll(get());
                } catch (Exception ignored) {
                    // 检测失败时保持空列表
                }
                if (devices.isEmpty()) {
                    deviceBox.setModel(new DefaultComboBoxModel<String>(new String[]{"（无在线设备）"}));
                    summary.setText("未检测到在线设备：请连接手机、开启 USB 调试并授权本电脑。");
                } else {
                    DefaultComboBoxModel<String> m = new DefaultComboBoxModel<String>();
                    for (AdbDevice d : devices) {
                        m.addElement(d.title() + "  (" + d.serial + ")");
                    }
                    deviceBox.setModel(m);
                    deviceBox.setSelectedIndex(0);
                    summary.setText(devices.size() == 1
                            ? "仅 1 台在线设备，已自动选中"
                            : "检测到 " + devices.size() + " 台在线设备，可切换选择");
                }
                updateButtons();
                // 首次检测到设备时自动读取应用列表，避免「包名下拉框是空的」而无法筛选
                if (!devices.isEmpty() && packageBox.getItemCount() <= 1 && pkgCache.isEmpty()) {
                    loadPackages();
                }
            }
        }.execute();
    }

    private void startCapture() {
        if (runner != null && runner.running()) {
            return;
        }
        if (runner != null) {
            stopRunner(null);
        }
        if (AdbRunner.findAdb() == null) {
            EnvironmentUi.ensureAdb(this, new Runnable() {
                public void run() {
                    refreshDevices();
                    summary.setText("adb 已下载并配置，请选择设备后点击「开始采集」");
                }
            });
            return;
        }
        final String adb = AdbRunner.findAdb();
        int i = deviceBox.getSelectedIndex();
        if (i < 0 || i >= devices.size()) {
            JOptionPane.showMessageDialog(this, "没有可用的在线设备，请先点击「刷新设备」。", "提示",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        final AdbDevice dev = devices.get(i);
        final LogcatRunner.Filter filter = currentFilter();
        LogcatRunner.setCacheLimit(CACHE_LIMITS[cacheLimitBox.getSelectedIndex()]);
        model.clear();
        incoming.clear();
        pendingCount = 0;
        hits.clear();
        hitIndex = -1;
        searchCount.setText("");
        pauseBtn.setText("暂停");
        banner.setVisible(false);
        flushTimer.start();
        final LogcatRunner[] self = new LogcatRunner[1];
        final LogcatRunner r = new LogcatRunner(adb, dev.serial, filter, new LogcatRunner.Listener() {
            public void onEntry(final LogEntry entry) {
                // 只入队，不碰 Swing 组件：高频日志下每行一次 invokeLater 会灌满事件队列导致界面卡死
                incoming.add(entry);
            }

            public void onEnd(final String reason) {
                SwingUtilities.invokeLater(new Runnable() {
                    public void run() {
                        // 重新开始采集时旧会话的 onEnd 会晚到，不能覆盖新会话的状态
                        if (self[0] != runner) {
                            return;
                        }
                        flushTimer.stop();
                        drainIncoming();
                        updateCount();
                        summary.setText("采集结束：" + reason);
                        status("logcat " + reason);
                        if (runner != null) {
                            runner.close();
                            runner = null;
                        }
                        activeRunner = null;
                        pauseBtn.setText("暂停");
                        updateButtons();
                    }
                });
            }
        });
        self[0] = r;
        final String pkg = filter.packageName == null ? "" : filter.packageName.trim();
        if (pkg.length() > 0) {
            r.addPackagePids(pkg);
        }
        try {
            r.start();
            activeRunner = r;
            if (pkg.length() > 0) {
                // 应用可能在采集开始后才启动，后台定期补查 PID
                final LogcatRunner ref = r;
                Thread pidWatcher = new Thread(new Runnable() {
                    public void run() {
                        while (ref.running()) {
                            try {
                                Thread.sleep(3000);
                            } catch (InterruptedException e) {
                                return;
                            }
                            ref.addPackagePids(pkg);
                        }
                    }
                }, "appviewer-logcat-pid");
                pidWatcher.setDaemon(true);
                pidWatcher.start();
            }
            runner = r;
            summary.setText("正在采集 " + dev.title() + " 的日志 · 已清空设备历史缓冲 · 上限 "
                    + LogcatRunner.cacheLimit() + " 条 · 过滤: " + filter.describe());
            status("logcat 已开始采集（已清空设备历史日志）");
        } catch (Exception e) {
            summary.setText("启动 logcat 失败: " + e.getMessage());
            status("logcat 启动失败");
            JOptionPane.showMessageDialog(this, "启动 logcat 失败:\n" + e.getMessage(), "错误",
                    JOptionPane.ERROR_MESSAGE);
        }
        updateButtons();
    }

    private LogcatRunner.Filter currentFilter() {
        LogcatRunner.Filter f = new LogcatRunner.Filter();
        f.minLevel = Math.max(0, levelBox.getSelectedIndex());
        Object item = packageBox.getEditor() != null ? packageBox.getEditor().getItem() : packageBox.getSelectedItem();
        f.packageName = item == null ? "" : String.valueOf(item).trim();
        f.keyword = keywordField.getText().trim();
        return f;
    }

    /** 运行中修改级别/包名/关键字时，只重绘已缓存的日志（不重启 logcat）。 */
    private void applyFilterToView() {
        model.applyFilter(currentFilter());
        if (wrapCb.isSelected()) {
            table.syncHeights(0);
        }
        updateCount();
        // 视图变了，查找命中集合需要重算
        runSearch(false);
        if (runner != null) {
            String pkg = currentFilter().packageName;
            if (pkg.length() > 0) {
                runner.addPackagePids(pkg);
            }
        }
    }

    /** 在 EDT 上把采集线程积压的日志批量写入表格（一次事件，而不是每行一次）。 */
    private void drainIncoming() {
        if (incoming.isEmpty()) {
            return;
        }
        List<LogEntry> batch = new ArrayList<LogEntry>();
        LogEntry e;
        while (batch.size() < 5000 && (e = incoming.poll()) != null) {
            batch.add(e);
        }
        int added = model.addAll(batch);
        pendingCount += batch.size();
        if (wrapCb.isSelected()) {
            if (model.lastRemovedFromView() > 0) {
                table.syncHeights(0);
            } else if (added > 0) {
                table.syncHeights(model.getRowCount() - added);
            }
        }
        updateCount();
        // 有新行进入视图且处于查找状态时，增量补齐命中集合
        if (searchField.getText().length() > 0) {
            int removed = model.lastRemovedFromView();
            if (removed > 0) {
                shiftHits(removed);
            }
            if (added > 0) {
                extendHits(model.getRowCount() - added);
            }
        }
        // 自动尾行：只在没手动固定首行、也没在查找时跟随新日志
        if (autoScrollCb.isSelected() && searchField.getText().length() == 0) {
            scrollToEnd();
        }
    }

    /** 缓存裁剪后视图整体前移，命中下标同步左移。 */
    private void shiftHits(int removed) {
        if (hits.isEmpty() || removed <= 0) {
            return;
        }
        List<Integer> shifted = new ArrayList<Integer>(hits.size());
        for (Integer h : hits) {
            int v = h - removed;
            if (v >= 0) {
                shifted.add(v);
            }
        }
        hits.clear();
        hits.addAll(shifted);
        if (hitIndex >= hits.size()) {
            hitIndex = hits.size() - 1;
        }
        refreshHitState();
    }

    /** 只扫描新增的行，避免每 150ms 对全表做一次正则匹配。 */
    private void extendHits(int fromRow) {
        String q = searchField.getText();
        if (q == null || q.length() == 0) {
            return;
        }
        java.util.regex.Pattern p = compileSearch(q);
        if (p == null) {
            return;
        }
        for (int i = Math.max(0, fromRow); i < model.getRowCount(); i++) {
            LogEntry e = model.at(i);
            if (e == null) {
                continue;
            }
            String hay = e.time + " " + e.pid + " " + e.tid + " " + e.levelChar()
                    + " " + e.tag + ": " + e.message;
            if (p.matcher(hay).find()) {
                hits.add(i);
            }
        }
        refreshHitState();
    }

    private void refreshHitState() {
        if (hits.isEmpty()) {
            searchCount.setText("无匹配");
            model.setHighlight(null);
        } else {
            if (hitIndex < 0 || hitIndex >= hits.size()) {
                hitIndex = 0;
            }
            searchCount.setText((hitIndex + 1) + "/" + hits.size());
            model.setHighlight(new java.util.HashSet<Integer>(hits));
        }
        updateHitButtons();
        table.repaint();
    }

    private void togglePause() {
        if (runner == null) {
            return;
        }
        if (runner.paused()) {
            runner.resume();
            pauseBtn.setText("暂停");
            summary.setText("已继续采集 · 过滤: " + currentFilter().describe());
            status("logcat 已继续采集");
        } else {
            runner.pause();
            drainIncoming();
            pauseBtn.setText("继续");
            summary.setText("已暂停显示（暂停期间的日志不再写入表格，继续后显示新日志）");
            status("logcat 已暂停");
        }
        updateButtons();
    }

    /** 按消息列宽度计算每行可容纳的字符数，开/关自动换行。 */
    private void layoutWrap() {
        if (!wrapCb.isSelected()) {
            wrapChars = 0;
            model.setWrapChars(0);
            table.setRowHeight(19);
            table.revalidate();
            table.repaint();
            return;
        }
        int width = Math.max(120, table.getColumnModel().getColumn(5).getWidth() - 14);
        int charWidth = Math.max(5, table.getFontMetrics(Theme.MONO).charWidth('0'));
        wrapChars = Math.max(20, width / charWidth);
        model.setWrapChars(wrapChars);
        table.syncHeights(0);
        table.revalidate();
        table.repaint();
        scrollToEnd();
    }

    private void stopRunner(String reason) {
        flushTimer.stop();
        drainIncoming();
        if (runner != null) {
            runner.close();
            runner = null;
        }
        activeRunner = null;
        updateButtons();
        if (reason != null) {
            summary.setText(reason);
            status(reason);
        }
    }

    private void updateButtons() {
        boolean running = runner != null;
        startBtn.setEnabled(!running && deviceBox.getItemCount() > 0 && !devices.isEmpty());
        stopBtn.setEnabled(running);
        pauseBtn.setEnabled(running);
        if (!running) {
            pauseBtn.setText("暂停");
        }
        refreshBtn.setEnabled(!running);
        deviceBox.setEnabled(!running);
        saveBtn.setEnabled(model.getRowCount() > 0);
    }

    private void updateCount() {
        int shown = model.getRowCount();
        int total = model.total();
        StringBuilder sb = new StringBuilder("显示 ").append(shown);
        if (shown != total) {
            sb.append(" / 缓存 ").append(total);
        }
        sb.append(" 条");
        if (model.dropped() > 0) {
            sb.append(" · 已丢弃最旧 ").append(model.dropped());
        }
        if (pendingCount > 0) {
            sb.append(" · 新增 ").append(pendingCount);
        }
        countLabel.setText(sb.toString());
        saveBtn.setEnabled(shown > 0);
        if (model.dropped() > 0) {
            banner.setText("日志缓存已达上限 " + LogcatRunner.cacheLimit() + " 条，最旧的日志被丢弃（可在「缓存上限」中调整）");
            banner.setVisible(true);
        }
    }

    private void scrollToEnd() {
        int n = model.getRowCount();
        if (n > 0) {
            table.scrollRectToVisible(table.getCellRect(n - 1, 0, true));
        }
    }

    private void copySelected() {
        int[] rows = table.getSelectedRows();
        if (rows.length == 0) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < rows.length; i++) {
            if (i > 0) {
                sb.append('\n');
            }
            LogEntry e = model.at(rows[i]);
            if (e != null) {
                sb.append(e.formatted());
            }
        }
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(sb.toString()), null);
        status("已复制 " + rows.length + " 行日志");
    }

    /** 另存范围：当前筛选结果 / 全部缓存 / 仅选中行。 */
    private void exportLog() {
        final List<LogEntry> selected = new ArrayList<LogEntry>();
        int[] rows = table.getSelectedRows();
        for (int r : rows) {
            LogEntry e = model.at(r);
            if (e != null) {
                selected.add(e);
            }
        }
        int shown = model.getRowCount();
        int total = model.total();
        if (total == 0) {
            JOptionPane.showMessageDialog(this, "当前没有日志可保存。", "提示", JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        // 只有同时存在"被过滤掉的行"或"选中行"时才询问范围，避免多一次打扰
        List<LogEntry> picked;
        String scopeText;
        if (selected.size() > 0 || total != shown) {
            List<String> options = new ArrayList<String>();
            options.add("当前筛选结果 (" + shown + " 条)");
            options.add("全部缓存日志 (" + total + " 条)");
            if (selected.size() > 0) {
                options.add("仅选中行 (" + selected.size() + " 条)");
            }
            Object def = selected.size() > 0 ? options.get(2) : options.get(0);
            Object choice = JOptionPane.showInputDialog(this,
                    "选择要另存的内容：", "另存日志",
                    JOptionPane.QUESTION_MESSAGE, null, options.toArray(), def);
            if (choice == null) {
                return;
            }
            int idx = options.indexOf(String.valueOf(choice));
            if (idx == 2) {
                picked = selected;
                scopeText = "选中行 " + picked.size() + " 条";
            } else if (idx == 1) {
                picked = model.allEntries();
                scopeText = "全部缓存 " + picked.size() + " 条";
            } else {
                picked = model.visible();
                scopeText = "筛选结果 " + picked.size() + " 条";
            }
        } else {
            picked = model.visible();
            scopeText = "筛选结果 " + picked.size() + " 条";
        }
        if (picked.isEmpty()) {
            JOptionPane.showMessageDialog(this, "所选范围内没有日志。", "提示", JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("另存日志");
        chooser.setSelectedFile(new File(defaultLogFileName()));
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(
                "文本日志 (*.txt, *.log)", "txt", "log"));
        if (lastSaveDir != null) {
            chooser.setCurrentDirectory(lastSaveDir);
        }
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File out = chooser.getSelectedFile();
        String name = out.getName();
        if (name.indexOf('.') < 0) {
            out = new File(out.getParentFile(), name + ".txt");
        }
        if (out.exists()) {
            int r = JOptionPane.showConfirmDialog(this,
                    "文件已存在，是否覆盖？\n" + out.getAbsolutePath(), "确认覆盖",
                    JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (r != JOptionPane.YES_OPTION) {
                return;
            }
        }

        // 写文件放到后台线程，避免大日志阻塞界面
        final File target = out;
        final List<LogEntry> data = picked;
        final String scope = scopeText;
        final LogcatRunner.Filter f = currentFilter();
        final String device = deviceLabel();
        saveBtn.setEnabled(false);
        status("正在保存日志…");
        new SwingWorker<Integer, Void>() {
            @Override
            protected Integer doInBackground() throws Exception {
                Writer w = new OutputStreamWriter(new FileOutputStream(target), Charset.forName("UTF-8"));
                try {
                    w.write("# App Viewer logcat 导出\n");
                    w.write("# 时间: " + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT)
                            .format(new java.util.Date()) + "\n");
                    w.write("# 设备: " + device + "\n");
                    w.write("# 过滤: " + f.describe() + "\n");
                    w.write("# 范围: " + scope + "\n");
                    w.write("#\n");
                    int n = 0;
                    for (LogEntry e : data) {
                        if (e != null) {
                            w.write(e.formatted());
                            w.write('\n');
                            n++;
                        }
                    }
                    return n;
                } finally {
                    w.close();
                }
            }

            @Override
            protected void done() {
                saveBtn.setEnabled(true);
                try {
                    int n = get();
                    lastSaveDir = target.getParentFile();
                    summary.setText("已保存 " + n + " 条日志到 " + target.getAbsolutePath());
                    status("日志已另存");
                } catch (Exception ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    JOptionPane.showMessageDialog(LogcatPanel.this,
                            "保存失败: " + cause.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
                    status("日志保存失败");
                }
            }
        }.execute();
    }

    /** 形如 logcat-com.demo.app-20261126-143012.txt 的默认文件名。 */
    private String defaultLogFileName() {
        String pkg = currentFilter().packageName;
        StringBuilder sb = new StringBuilder("logcat-");
        if (pkg.length() > 0) {
            sb.append(pkg.replaceAll("[^A-Za-z0-9._-]", "_")).append('-');
        }
        sb.append(new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.ROOT)
                .format(new java.util.Date()));
        sb.append(".txt");
        return sb.toString();
    }

    private String deviceLabel() {
        int i = deviceBox.getSelectedIndex();
        if (i >= 0 && i < devices.size()) {
            return devices.get(i).title() + " (" + devices.get(i).serial + ")";
        }
        return "未选择";
    }

    private void addPackageOption(String pkg) {
        if (pkg == null || pkg.length() == 0) {
            return;
        }
        for (int i = 0; i < packageBox.getItemCount(); i++) {
            if (pkg.equals(packageBox.getItemAt(i))) {
                return;
            }
        }
        packageBox.addItem(pkg);
    }

    /** 无采集器时的纯文本包名匹配（与 LogcatRunner 的文本部分保持一致）。 */
    static boolean textMatch(String pkg, LogEntry e) {
        String hay = (e.tag + " " + e.message).toLowerCase(java.util.Locale.ROOT);
        String p = pkg.toLowerCase(java.util.Locale.ROOT);
        return hay.contains(p) || hay.contains(p + ":") || hay.contains(p + "/");
    }

    /** 分析出的包名自动出现在下拉框中，方便快速切换。 */
    public void registerPackage(String pkg) {
        addPackageOption(pkg);
    }

    private void status(String text) {
        if (statusListener != null) {
            statusListener.status(text);
        }
    }

    /** 自动换行开启时使用按行缓存的动态行高；关闭时保持固定行高。 */
    private final class WrapTable extends JTable {
        WrapTable(javax.swing.table.TableModel dataModel) {
            super(dataModel);
        }

        @Override
        public int getRowHeight(int row) {
            if (!model.wrapEnabled() || row < 0 || row >= getRowCount()) {
                return super.getRowHeight();
            }
            int h = model.heightAt(row);
            // JTable 的布局位置取自内部行高缓存，必须同步 setRowHeight 才能真正生效
            if (h > 0 && h != super.getRowHeight(row)) {
                super.setRowHeight(row, h);
            }
            return h;
        }

        /** 主动同步一段行高，保证滚动条与可见区域的坐标一致。 */
        void syncHeights(int fromRow) {
            if (!model.wrapEnabled()) {
                return;
            }
            int n = getRowCount();
            for (int i = Math.max(0, fromRow); i < n; i++) {
                int h = model.heightAt(i);
                if (h != super.getRowHeight(i)) {
                    super.setRowHeight(i, h);
                }
            }
        }
    }

    // ------------------------------------------------------------ table model
    private static final class LogTableModel extends AbstractTableModel {
        private static final String[] COLUMNS = {"时间", "PID", "TID", "级别", "Tag", "消息"};
        private final List<LogEntry> all = new ArrayList<LogEntry>();
        private final List<LogEntry> view = new ArrayList<LogEntry>();
        private LogcatRunner.Filter currentFilterCache = new LogcatRunner.Filter();
        private long dropped;
        /** 查找命中行（视图下标），null 表示无查找。 */
        private java.util.Set<Integer> highlight;
        /** 0 = 不换行；>0 表示自动换行时每行可容纳的字符数。 */
        private int wrapChars;
        /** 自动换行时的行高缓存（按视图下标）。 */
        private int[] rowHeights;
        /** 最近一次批量追加时，从视图头部被裁掉的行数（用于同步查找命中下标）。 */
        private int lastRemovedFromView;

        void setHighlight(java.util.Set<Integer> rows) {
            this.highlight = rows;
        }

        boolean isHighlighted(int viewRow) {
            return highlight != null && highlight.contains(viewRow);
        }

        /** 追加一条日志，返回进入视图的行数。 */
        int add(LogEntry e) {
            List<LogEntry> one = new ArrayList<LogEntry>(1);
            one.add(e);
            return addAll(one);
        }

        /**
         * 批量追加日志：只在末尾触发一次表格事件。
         * 高频日志下逐条 fireTableRowsInserted 会让 EDT 忙于重绘，界面表现为卡死。
         *
         * @return 本次进入当前视图的行数
         */
        int addAll(List<LogEntry> batch) {
            if (batch == null || batch.isEmpty()) {
                return 0;
            }
            all.addAll(batch);
            int visible = 0;
            for (LogEntry e : batch) {
                if (passes(e, currentFilterCache)) {
                    visible++;
                }
            }
            int overflow = all.size() - LogcatRunner.cacheLimit();
            lastRemovedFromView = 0;
            boolean trimmed = false;
            if (overflow > 0) {
                int removedVisible = 0;
                for (int i = 0; i < overflow; i++) {
                    if (passes(all.get(i), currentFilterCache)) {
                        removedVisible++;
                    }
                }
                all.subList(0, overflow).clear();
                dropped += overflow;
                lastRemovedFromView = removedVisible;
                trimmed = true;
            }
            if (trimmed) {
                // 缓存裁剪后重建视图，避免表格继续显示已丢弃的旧日志
                view.clear();
                for (LogEntry e : all) {
                    if (passes(e, currentFilterCache)) {
                        view.add(e);
                    }
                }
                rowHeights = null;
                fireTableDataChanged();
            } else {
                int from = view.size();
                for (LogEntry e : batch) {
                    if (passes(e, currentFilterCache)) {
                        view.add(e);
                    }
                }
                if (view.size() > from) {
                    fireTableRowsInserted(from, view.size() - 1);
                }
            }
            return visible;
        }

        int lastRemovedFromView() {
            return lastRemovedFromView;
        }

        void setWrapChars(int chars) {
            int v = Math.max(0, chars);
            if (v == wrapChars) {
                return;
            }
            wrapChars = v;
            rowHeights = null;
            fireTableDataChanged();
        }

        boolean wrapEnabled() {
            return wrapChars > 0;
        }

        /** 自动换行时的行高：按字符数估算折行数并缓存，避免每次布局都重算。 */
        int heightAt(int row) {
            if (wrapChars <= 0) {
                return 19;
            }
            if (row < 0) {
                return 19;
            }
            if (rowHeights == null || row >= rowHeights.length) {
                // 按块扩容，避免每追加一批日志就整体复制一次
                int cap = Math.max(view.size() + 65536, 65536);
                int[] grown = new int[cap];
                if (rowHeights != null) {
                    System.arraycopy(rowHeights, 0, grown, 0, rowHeights.length);
                }
                rowHeights = grown;
            }
            int cached = rowHeights[row];
            if (cached > 0) {
                return cached;
            }
            LogEntry e = view.get(row);
            int len = (e.tag == null ? 0 : e.tag.length() + 2)
                    + (e.message == null ? 0 : e.message.length()) + 16;
            int lines = Math.max(1, Math.min(10, (len + wrapChars - 1) / wrapChars));
            int h = Math.max(19, lines * 19);
            rowHeights[row] = h;
            return h;
        }

        /** 缓存上限调小后立即裁剪并刷新视图。 */
        int trimToLimit() {
            int overflow = all.size() - LogcatRunner.cacheLimit();
            if (overflow <= 0) {
                return 0;
            }
            int removedVisible = 0;
            for (int i = 0; i < overflow; i++) {
                if (passes(all.get(i), currentFilterCache)) {
                    removedVisible++;
                }
            }
            all.subList(0, overflow).clear();
            dropped += overflow;
            view.clear();
            for (LogEntry e : all) {
                if (passes(e, currentFilterCache)) {
                    view.add(e);
                }
            }
            rowHeights = null;
            fireTableDataChanged();
            return removedVisible;
        }

        boolean passes(LogEntry e, LogcatRunner.Filter f) {
            if (e.level < f.minLevel) {
                return false;
            }
            String pkg = f.packageName == null ? "" : f.packageName.trim();
            if (pkg.length() > 0) {
                LogcatRunner live = activeRunner;
                boolean ok = live != null ? live.matchesPackagePublic(pkg, e)
                        : textMatch(pkg, e);
                if (!ok) {
                    return false;
                }
            }
            String kw = f.keyword == null ? "" : f.keyword.trim();
            if (kw.length() > 0) {
                String hay = (e.tag + " " + e.message).toLowerCase(java.util.Locale.ROOT);
                if (!hay.contains(kw.toLowerCase(java.util.Locale.ROOT))) {
                    return false;
                }
            }
            return true;
        }

        void applyFilter(LogcatRunner.Filter f) {
            currentFilterCache = f;
            view.clear();
            for (LogEntry e : all) {
                if (passes(e, f)) {
                    view.add(e);
                }
            }
            rowHeights = null;
            fireTableDataChanged();
        }

        void clear() {
            all.clear();
            view.clear();
            dropped = 0;
            rowHeights = null;
            lastRemovedFromView = 0;
            fireTableDataChanged();
        }

        int total() {
            return all.size();
        }

        long dropped() {
            return dropped;
        }

        LogEntry at(int row) {
            return row >= 0 && row < view.size() ? view.get(row) : null;
        }

        /** 当前筛选下可见的日志（表格中显示的顺序）。 */
        List<LogEntry> visible() {
            return new ArrayList<LogEntry>(view);
        }

        /** 全部缓存日志（含被筛选条件隐藏的行）。 */
        List<LogEntry> allEntries() {
            return new ArrayList<LogEntry>(all);
        }

        @Override
        public int getRowCount() {
            return view.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int c) {
            return COLUMNS[c];
        }

        @Override
        public Object getValueAt(int row, int col) {
            LogEntry e = view.get(row);
            switch (col) {
                case 0:
                    return e.time;
                case 1:
                    return e.pid;
                case 2:
                    return e.tid;
                case 3:
                    return String.valueOf(e.levelChar());
                case 4:
                    return e.tag;
                default:
                    return e.message;
            }
        }
    }

    /** 按级别着色：错误红色、警告橙色、Info 绿色、Debug 蓝色。 */
    private static final class LogCellRenderer extends DefaultTableCellRenderer {
        /** 查找命中行的高亮底色。 */
        private static final Color HIT_BG = new Color(0xFEF3C7);
        private final Font bold = new Font(Font.MONOSPACED, Font.BOLD, 11);

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean selected,
                                                       boolean focused, int row, int col) {
            Object display = value;
            LogTableModel m = t.getModel() instanceof LogTableModel ? (LogTableModel) t.getModel() : null;
            if (col == 5 && value != null && m != null && m.wrapEnabled()) {
                int px = Math.max(80, t.getColumnModel().getColumn(col).getWidth() - 12);
                display = "<html><body style='width:" + px + "px'>"
                        + escapeHtml(value.toString()) + "</body></html>";
            }
            Component c = super.getTableCellRendererComponent(t, display, selected, focused, row, col);
            int modelRow = t.convertRowIndexToModel(row);
            LogEntry e = m == null ? null : m.at(modelRow);
            if (!selected) {
                if (e != null) {
                    c.setForeground(colorOf(e.level));
                } else {
                    c.setForeground(Theme.TEXT);
                }
                boolean hi = m != null && m.isHighlighted(modelRow);
                c.setBackground(hi ? HIT_BG : (row % 2 == 1 ? Theme.ALT : Theme.CARD));
            }
            setFont(col == 3 ? bold : Theme.MONO);
            // 自动换行时行高变大，内容从顶部开始排，避免时间/Tag 垂直居中显得错位
            setVerticalAlignment(m != null && m.wrapEnabled()
                    ? SwingConstants.TOP : SwingConstants.CENTER);
            setToolTipText(value == null ? null : value.toString());
            return c;
        }

        private static String escapeHtml(String s) {
            return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }

        private static Color colorOf(int level) {
            if (level >= LogEntry.ERROR) {
                return Theme.RED;
            }
            if (level == LogEntry.WARN) {
                return Theme.ORANGE;
            }
            if (level == LogEntry.INFO) {
                return new Color(0x15803D);
            }
            if (level == LogEntry.DEBUG) {
                return Theme.BLUE;
            }
            return Theme.MUTED;
        }
    }
}
