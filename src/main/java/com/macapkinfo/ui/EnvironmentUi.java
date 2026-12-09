package com.macapkinfo.ui;

import com.macapkinfo.install.AdbRunner;
import com.macapkinfo.util.EnvironmentManager;

import javax.swing.JOptionPane;
import javax.swing.ProgressMonitor;
import javax.swing.SwingWorker;
import java.awt.Component;
import java.util.Collections;
import java.util.List;

/** 依赖环境下载的进度窗口，供启动提示与设置界面共用。 */
final class EnvironmentUi {

    interface Callback {
        void done(EnvironmentManager.Result result, Exception error);
    }

    private EnvironmentUi() {
    }

    /**
     * 需要 adb 的功能（安装 / 实时日志）在缺少 adb 时给出「立即下载」入口，
     * 下载配置完成后执行 {@code onReady}，避免用户被引导到设置里手动折腾。
     */
    static void ensureAdb(Component parent, final Runnable onReady) {
        if (AdbRunner.findAdb() != null) {
            onReady.run();
            return;
        }
        Object[] options = {"立即下载并配置", "取消"};
        int choice = JOptionPane.showOptionDialog(parent,
                "当前功能需要 adb（Android 调试工具），本机还没有可用的 adb。\n\n"
                        + "点击「立即下载并配置」会自动下载到本软件私有目录并直接使用，\n"
                        + "无需安装 Android SDK，也无需配置 PATH。",
                "缺少 adb", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE,
                null, options, options[0]);
        if (choice != 0) {
            return;
        }
        download(parent, Collections.singletonList(EnvironmentManager.Tool.ADB),
                "正在下载 adb", new Callback() {
                    public void done(EnvironmentManager.Result result, Exception error) {
                        if (error != null || result == null || !result.ok) {
                            String msg = error != null ? error.getMessage()
                                    : (result == null ? "下载失败" : result.message);
                            JOptionPane.showMessageDialog(parent,
                                    "adb 下载失败：" + msg + "\n\n可在「设置 → 依赖环境」中重试或手动指定路径。",
                                    "下载失败", JOptionPane.WARNING_MESSAGE);
                            return;
                        }
                        onReady.run();
                    }
                });
    }

    /** 在后台下载缺失组件，进度窗口挂在 {@code parent} 上，避免被模态设置窗口挡住。 */
    static void download(Component parent, List<EnvironmentManager.Tool> tools,
                         String title, final Callback callback) {
        final ProgressMonitor monitor = new ProgressMonitor(parent, title, "准备…", 0, 100);
        monitor.setMillisToDecideToPopup(0);
        monitor.setMillisToPopup(0);
        new SwingWorker<EnvironmentManager.Result, String>() {
            @Override
            protected EnvironmentManager.Result doInBackground() {
                return EnvironmentManager.download(tools, new EnvironmentManager.Progress() {
                    public void on(String message, int percent) {
                        publish(message + "|" + percent);
                    }

                    public boolean canceled() {
                        return monitor.isCanceled();
                    }
                });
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
                    callback.done(get(), null);
                } catch (Exception e) {
                    callback.done(null, e);
                }
            }
        }.execute();
    }
}
