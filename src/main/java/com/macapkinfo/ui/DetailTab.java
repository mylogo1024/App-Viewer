package com.macapkinfo.ui;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.RowFilter;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableColumn;
import javax.swing.table.TableRowSorter;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** 可筛选的详情标签页：由若干带标题的键值表 / 数据表 / 说明文本组成。 */
public class DetailTab extends JPanel {

    private final Body body = new Body();
    private final List<JTable> tables = new ArrayList<JTable>();
    private final JTextField filter;
    private final JScrollPane scroll;

    public DetailTab(boolean filterable) {
        super(new BorderLayout(0, 8));
        setBackground(Theme.BG);
        setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        body.setBackground(Theme.BG);
        scroll = new JScrollPane(body);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setBackground(Theme.BG);
        scroll.getViewport().setBackground(Theme.BG);
        scroll.getVerticalScrollBar().setUnitIncrement(20);
        scroll.getHorizontalScrollBar().setUnitIncrement(20);
        add(scroll, BorderLayout.CENTER);

        if (filterable) {
            JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
            top.setBackground(Theme.BG);
            JLabel l = new JLabel("筛选:");
            l.setFont(Theme.SMALL_BOLD);
            l.setForeground(Theme.MUTED);
            filter = new JTextField(22);
            filter.setFont(Theme.UI);
            filter.setToolTipText("对所有表格按关键字过滤（不区分大小写），支持 Ctrl/Cmd+C 复制选中行");
            JButton clear = Theme.plain("清除");
            clear.setFont(Theme.SMALL);
            top.add(l);
            top.add(filter);
            top.add(clear);
            add(top, BorderLayout.NORTH);
            filter.getDocument().addDocumentListener(new DocumentListener() {
                public void insertUpdate(DocumentEvent e) {
                    applyFilter();
                }

                public void removeUpdate(DocumentEvent e) {
                    applyFilter();
                }

                public void changedUpdate(DocumentEvent e) {
                    applyFilter();
                }
            });
            clear.addActionListener(new ActionListener() {
                public void actionPerformed(ActionEvent e) {
                    filter.setText("");
                }
            });
        } else {
            filter = null;
        }
    }

    @Override
    public void addNotify() {
        super.addNotify();
        // 首次显示时 Swing 可能把长页面滚动到某个表格位置，这里统一复位到顶部。
        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                scroll.getViewport().setViewPosition(new java.awt.Point(0, 0));
            }
        });
    }

    public void addKeyValue(String title, Map<String, String> kv) {
        DefaultTableModel model = new DefaultTableModel(new Object[0][2], new String[]{"项目", "内容"}) {
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        if (kv == null || kv.isEmpty()) {
            model.addRow(new Object[]{"（无）", ""});
        } else {
            for (Map.Entry<String, String> e : kv.entrySet()) {
                model.addRow(new Object[]{e.getKey(), oneLine(e.getValue())});
            }
        }
        JTable t = makeTable(model, false);
        t.setTableHeader(null);
        TableColumn c0 = t.getColumnModel().getColumn(0);
        c0.setPreferredWidth(190);
        c0.setMaxWidth(240);
        t.getColumnModel().getColumn(1).setPreferredWidth(560);
        JPanel p = wrap(title, t, false);
        addSection(p);
    }

    public void addTable(String title, String[] headers, List<String[]> rows, int[] widths) {
        DefaultTableModel model = new DefaultTableModel(new Object[0][headers.length], headers) {
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        for (String[] r : rows) {
            Object[] o = new Object[headers.length];
            for (int i = 0; i < headers.length; i++) {
                o[i] = oneLine(i < r.length ? r[i] : "");
            }
            model.addRow(o);
        }
        if (rows.isEmpty()) {
            Object[] o = new Object[headers.length];
            o[0] = "（无）";
            model.addRow(o);
        }
        JTable t = makeTable(model, true);
        for (int i = 0; i < widths.length && i < headers.length; i++) {
            t.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }
        addSection(wrap(title, t, true));
    }

    /** 顶部自定义卡片（如概览里的图标 / 应用名 / 版本行），样式与其它分区保持一致。 */
    public void addBlock(JPanel p) {
        p.setBackground(Theme.CARD);
        p.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER, 1),
                BorderFactory.createEmptyBorder(12, 14, 12, 14)));
        addSection(p);
    }

    public void addText(String title, String text) {
        JTextArea area = new JTextArea(text);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(Theme.UI);
        area.setForeground(Theme.TEXT);
        area.setBackground(Theme.CARD);
        area.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(Theme.CARD);
        p.setBorder(Theme.section(title));
        p.add(area, BorderLayout.CENTER);
        addSection(p);
    }

    public void seal() {
        body.add(Box.createVerticalStrut(14));
        body.add(Box.createVerticalGlue());
        revalidate();
    }

    public void clear() {
        body.removeAll();
        tables.clear();
        body.revalidate();
        body.repaint();
    }

    private JPanel wrap(String title, JTable table, boolean header) {
        JPanel holder = new JPanel(new BorderLayout());
        holder.setBackground(Theme.CARD);
        if (header) {
            JTableHeader h = table.getTableHeader();
            h.setFont(Theme.SMALL_BOLD);
            h.setBackground(new Color(0xF1F5F9));
            h.setForeground(new Color(0x334155));
            h.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.BORDER));
            h.setReorderingAllowed(false);
            holder.add(h, BorderLayout.NORTH);
        }
        holder.add(table, BorderLayout.CENTER);
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(Theme.CARD);
        p.setBorder(Theme.section(title));
        p.add(holder, BorderLayout.CENTER);
        return p;
    }

    private void addSection(JPanel p) {
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        body.add(p);
        body.add(Box.createVerticalStrut(10));
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, Math.max(40, p.getPreferredSize().height)));
    }

    private JTable makeTable(DefaultTableModel model, boolean withHeader) {
        final JTable t = new JTable(model);
        t.setFont(Theme.UI);
        t.setForeground(Theme.TEXT);
        t.setBackground(Theme.CARD);
        t.setRowHeight(26);
        t.setShowHorizontalLines(true);
        t.setShowVerticalLines(false);
        t.setGridColor(new Color(0xEEF2F6));
        t.setIntercellSpacing(new Dimension(0, 0));
        t.setSelectionBackground(new Color(0xDCEBFF));
        t.setSelectionForeground(Theme.TEXT);
        t.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        t.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        t.setFillsViewportHeight(false);
        t.setBorder(BorderFactory.createEmptyBorder());
        TableRowSorter<DefaultTableModel> sorter = new TableRowSorter<DefaultTableModel>(model);
        t.setRowSorter(sorter);
        DefaultTableCellRenderer renderer = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                          boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                if (!isSelected) {
                    setBackground(row % 2 == 0 ? Theme.CARD : Theme.ALT);
                }
                setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));
                setToolTipText(value == null ? null : String.valueOf(value));
                if (column == 0 && String.valueOf(value).contains("（无）")) {
                    setForeground(Theme.MUTED);
                } else {
                    setForeground(Theme.TEXT);
                }
                return this;
            }
        };
        renderer.setHorizontalAlignment(SwingConstants.LEFT);
        t.setDefaultRenderer(Object.class, renderer);
        t.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                int mask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMask();
                if (e.getKeyCode() == KeyEvent.VK_C && (e.getModifiersEx() & mask) != 0) {
                    copyRows(t);
                }
            }
        });
        t.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_C,
                Toolkit.getDefaultToolkit().getMenuShortcutKeyMask()), "copyTable");
        tables.add(t);
        return t;
    }

    private void copyRows(JTable t) {
        int[] rows = t.getSelectedRows();
        if (rows.length == 0) {
            rows = new int[t.getRowCount()];
            for (int i = 0; i < rows.length; i++) {
                rows[i] = i;
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int r : rows) {
            for (int c = 0; c < t.getColumnCount(); c++) {
                if (c > 0) {
                    sb.append('\t');
                }
                Object v = t.getValueAt(r, c);
                sb.append(v == null ? "" : v.toString());
            }
            sb.append('\n');
        }
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(sb.toString()), null);
        } catch (Exception ignored) {
            // 无剪贴板权限时忽略
        }
    }

    private void applyFilter() {
        if (filter == null) {
            return;
        }
        String q = filter.getText().trim();
        for (JTable t : tables) {
            @SuppressWarnings("unchecked")
            TableRowSorter<DefaultTableModel> sorter = (TableRowSorter<DefaultTableModel>) t.getRowSorter();
            if (sorter == null) {
                continue;
            }
            if (q.length() == 0) {
                sorter.setRowFilter(null);
            } else {
                try {
                    sorter.setRowFilter(RowFilter.regexFilter("(?i)" + Pattern.quote(q)));
                } catch (Exception e) {
                    sorter.setRowFilter(null);
                }
            }
        }
    }

    private static String oneLine(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\r", " ").replace("\n", " ").trim();
    }

    private static final class Body extends JPanel implements Scrollable {
        Body() {
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        }

        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 20;
        }

        public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return Math.max(20, visibleRect.height - 20);
        }

        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }
}
