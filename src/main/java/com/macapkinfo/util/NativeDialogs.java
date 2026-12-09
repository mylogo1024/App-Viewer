package com.macapkinfo.util;

import javax.swing.JFileChooser;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.FileDialog;
import java.awt.Frame;
import java.awt.Window;
import java.io.File;
import java.io.FilenameFilter;
import java.util.Locale;

/**
 * 文件选择对话框。优先使用 AWT {@link FileDialog}（macOS / Windows 上就是系统原生弹窗），
 * 只有在拿不到 Frame 或原生对话框不可用时才退回 Swing 的 JFileChooser。
 */
public final class NativeDialogs {

    private static final String[] PACKAGE_EXTS = {"apk", "ipa", "apks", "xapk", "apkm", "aab", "zip", "jar"};
    private static final String DIR_MODE_KEY = "apple.awt.fileDialogForDirectories";

    private NativeDialogs() {
    }

    /** 选择 APK / 类 APK 包文件；用户取消返回 null。 */
    public static File openPackage(Component parent, String title, File startDir) {
        Frame owner = frameOf(parent);
        if (owner != null) {
            try {
                return openNative(owner, title, startDir);
            } catch (Throwable ignored) {
                // 原生对话框不可用（无图形环境 / 平台不支持）时退回 Swing 实现
            }
        }
        return openSwing(parent, title, startDir);
    }

    /** 选择单个文件（系统原生面板）；用户取消返回 null。 */
    public static File openFile(Component parent, String title, File startDir) {
        try {
            return showNative(parent, title, startDir, false);
        } catch (Throwable ignored) {
            JFileChooser chooser = new JFileChooser(startDir);
            chooser.setDialogTitle(title);
            chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
            return chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION
                    ? chooser.getSelectedFile() : null;
        }
    }

    /** 选择目录；macOS 用原生面板（可显示文件但只能选中目录），其它平台退回 Swing。 */
    public static File openDirectory(Component parent, String title, File startDir) {
        if (isMac()) {
            try {
                return showNative(parent, title, startDir, true);
            } catch (Throwable ignored) {
                // 原生目录面板不可用时退回 Swing
            }
        }
        JFileChooser chooser = new JFileChooser(startDir);
        chooser.setDialogTitle(title);
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        return chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION
                ? chooser.getSelectedFile() : null;
    }

    private static File showNative(Component parent, String title, File startDir, boolean directories) {
        String previous = null;
        if (directories) {
            previous = System.getProperty(DIR_MODE_KEY);
            System.setProperty(DIR_MODE_KEY, "true");
        }
        try {
            FileDialog dialog = newDialog(parent, title);
            if (startDir != null && startDir.isDirectory()) {
                dialog.setDirectory(startDir.getAbsolutePath());
            }
            dialog.setMultipleMode(false);
            dialog.setVisible(true);
            File result = null;
            File[] files = dialog.getFiles();
            if (files != null && files.length > 0) {
                result = files[0];
            } else if (dialog.getFile() != null) {
                result = new File(dialog.getDirectory(), dialog.getFile());
            }
            dialog.dispose();
            return result;
        } finally {
            if (directories) {
                if (previous == null) {
                    System.clearProperty(DIR_MODE_KEY);
                } else {
                    System.setProperty(DIR_MODE_KEY, previous);
                }
            }
        }
    }

    private static FileDialog newDialog(Component parent, String title) {
        Window window = parent == null ? null
                : (parent instanceof Window ? (Window) parent : SwingUtilities.getWindowAncestor(parent));
        if (window instanceof Frame) {
            return new FileDialog((Frame) window, title, FileDialog.LOAD);
        }
        if (window instanceof Dialog) {
            return new FileDialog((Dialog) window, title, FileDialog.LOAD);
        }
        return new FileDialog((Frame) null, title, FileDialog.LOAD);
    }

    private static boolean isMac() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
    }

    private static File openNative(Frame owner, String title, File startDir) {
        FileDialog dialog = new FileDialog(owner, title, FileDialog.LOAD);
        if (startDir != null && startDir.isDirectory()) {
            dialog.setDirectory(startDir.getAbsolutePath());
        }
        dialog.setMultipleMode(false);
        // macOS 原生面板会忽略该过滤器，Windows / Linux 上仍可用来屏蔽无关文件
        dialog.setFilenameFilter(new FilenameFilter() {
            public boolean accept(File dir, String name) {
                return isPackageName(name);
            }
        });
        dialog.setVisible(true);
        File result = null;
        File[] files = dialog.getFiles();
        if (files != null && files.length > 0) {
            result = files[0];
        } else if (dialog.getFile() != null) {
            result = new File(dialog.getDirectory(), dialog.getFile());
        }
        dialog.dispose();
        return result;
    }

    private static File openSwing(Component parent, String title, File startDir) {
        JFileChooser chooser = new JFileChooser(startDir);
        chooser.setDialogTitle(title);
        chooser.setFileFilter(new FileNameExtensionFilter(
                "APK / IPA / 类 APK 包 (*.apk, *.ipa, *.apks, *.xapk, *.apkm, *.aab, *.zip)", PACKAGE_EXTS));
        chooser.setAcceptAllFileFilterUsed(true);
        if (chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) {
            return chooser.getSelectedFile();
        }
        return null;
    }

    private static boolean isPackageName(String name) {
        if (name == null) {
            return false;
        }
        String n = name.toLowerCase(Locale.ROOT);
        for (String ext : PACKAGE_EXTS) {
            if (n.endsWith("." + ext)) {
                return true;
            }
        }
        return false;
    }

    private static Frame frameOf(Component c) {
        if (c instanceof Frame) {
            return (Frame) c;
        }
        Window w = c == null ? null : SwingUtilities.getWindowAncestor(c);
        return w instanceof Frame ? (Frame) w : null;
    }
}
