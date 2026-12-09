package com.macapkinfo.ui;

import javax.swing.BorderFactory;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.UIManager;
import javax.swing.border.Border;
import javax.swing.border.CompoundBorder;
import javax.swing.border.TitledBorder;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

/** 界面配色、字体与常用组件样式。 */
public final class Theme {

    public static final Color BG = new Color(0xF3F5F8);
    public static final Color CARD = Color.WHITE;
    public static final Color ALT = new Color(0xFAFBFD);
    public static final Color BORDER = new Color(0xE2E8F0);
    public static final Color TEXT = new Color(0x1F2937);
    public static final Color MUTED = new Color(0x64748B);
    public static final Color PRIMARY = new Color(0x16A34A);
    public static final Color PRIMARY_DARK = new Color(0x12833B);
    public static final Color BLUE = new Color(0x2563EB);
    public static final Color ORANGE = new Color(0xB45309);
    public static final Color RED = new Color(0xDC2626);
    public static final Color CHIP_OFF = new Color(0xE9EDF2);

    public static final Font UI = new Font(Font.DIALOG, Font.PLAIN, 13);
    public static final Font UI_BOLD = new Font(Font.DIALOG, Font.BOLD, 13);
    public static final Font TITLE = new Font(Font.DIALOG, Font.BOLD, 17);
    public static final Font SMALL = new Font(Font.DIALOG, Font.PLAIN, 11);
    public static final Font SMALL_BOLD = new Font(Font.DIALOG, Font.BOLD, 11);
    public static final Font MONO = new Font(Font.MONOSPACED, Font.PLAIN, 11);

    private Theme() {
    }

    public static void install() {
        try {
            System.setProperty("apple.laf.useScreenMenuBar", "true");
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            // 使用默认 L&F
        }
        UIManager.put("OptionPane.messageFont", UI);
        UIManager.put("OptionPane.buttonFont", UI);
        UIManager.put("FileChooser.listFont", UI);
        UIManager.put("ToolTip.font", SMALL);
    }

    public static Border section(String title) {
        TitledBorder tb = BorderFactory.createTitledBorder(
                BorderFactory.createLineBorder(BORDER, 1), title,
                TitledBorder.LEFT, TitledBorder.TOP, SMALL_BOLD, new Color(0x334155));
        return new CompoundBorder(tb, BorderFactory.createEmptyBorder(4, 6, 8, 6));
    }

    public static JButton primary(String text) {
        JButton b = new JButton(text);
        b.setFont(UI_BOLD);
        b.setForeground(Color.WHITE);
        b.setBackground(PRIMARY);
        b.setOpaque(true);
        b.setFocusPainted(false);
        b.setBorder(BorderFactory.createEmptyBorder(7, 14, 7, 14));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return b;
    }

    public static JButton plain(String text) {
        JButton b = new JButton(text);
        b.setFont(UI);
        b.setForeground(TEXT);
        b.setBackground(CARD);
        b.setOpaque(true);
        b.setFocusPainted(false);
        b.setBorder(new CompoundBorder(
                BorderFactory.createLineBorder(BORDER, 1),
                BorderFactory.createEmptyBorder(6, 12, 6, 12)));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return b;
    }

    public static ImageIcon icon(byte[] data, int size) {
        if (data == null || data.length == 0) {
            return null;
        }
        try {
            BufferedImage src = com.macapkinfo.util.Images.decode(data);
            if (src == null) {
                return null;
            }
            int w = Math.max(1, src.getWidth());
            int h = Math.max(1, src.getHeight());
            double scale = Math.min((double) size / w, (double) size / h);
            int nw = Math.max(1, (int) (w * scale));
            int nh = Math.max(1, (int) (h * scale));
            BufferedImage dst = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = dst.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.drawImage(src, (size - nw) / 2, (size - nh) / 2, nw, nh, null);
            g.dispose();
            return new ImageIcon(dst);
        } catch (Exception e) {
            return null;
        }
    }
}
