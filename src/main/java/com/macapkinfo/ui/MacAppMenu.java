package com.macapkinfo.ui;

import javax.swing.SwingUtilities;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Locale;

/**
 * macOS 原生应用菜单接入：把「关于」与「设置…」注册到系统菜单（JDK 9+ Desktop API）。
 *
 * <p>Java 8 或非 macOS 环境返回 false，由程序内菜单提供等价入口。</p>
 */
final class MacAppMenu {

    private MacAppMenu() {
    }

    /**
     * 注册原生「关于」与「设置…」处理器。
     *
     * @return 原生「设置…」是否注册成功；成功后系统应用菜单会在「关于」下方显示设置项（Cmd+,）。
     */
    static boolean install(final Runnable about, final Runnable settings) {
        if (!isMac() || about == null || settings == null) {
            return false;
        }
        try {
            Class<?> desktopType = Class.forName("java.awt.Desktop");
            Object desktop = desktopType.getMethod("getDesktop").invoke(null);
            if (desktop == null) {
                return false;
            }
            Class<?> actionType = Class.forName("java.awt.Desktop$Action");
            Method supported = desktopType.getMethod("isSupported", actionType);

            if (Boolean.TRUE.equals(supported.invoke(desktop, actionType.getField("APP_ABOUT").get(null)))) {
                Class<?> aboutType = Class.forName("java.awt.desktop.AboutHandler");
                desktopType.getMethod("setAboutHandler", aboutType)
                        .invoke(desktop, handler(aboutType, "handleAbout", about));
            }
            if (!Boolean.TRUE.equals(supported.invoke(desktop,
                    actionType.getField("APP_PREFERENCES").get(null)))) {
                return false;
            }
            Class<?> prefsType = Class.forName("java.awt.desktop.PreferencesHandler");
            desktopType.getMethod("setPreferencesHandler", prefsType)
                    .invoke(desktop, handler(prefsType, "handlePreferences", settings));
            return true;
        } catch (Throwable ignored) {
            // Java 8 / 无桌面环境：静默降级到程序内菜单
            return false;
        }
    }

    private static boolean isMac() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
    }

    private static Object handler(Class<?> type, final String methodName, final Runnable action) {
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                new InvocationHandler() {
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        if (methodName.equals(method.getName())) {
                            SwingUtilities.invokeLater(action);
                            return null;
                        }
                        String name = method.getName();
                        if ("toString".equals(name)) {
                            return "MacAppMenuHandler";
                        }
                        if ("hashCode".equals(name)) {
                            return System.identityHashCode(proxy);
                        }
                        if ("equals".equals(name)) {
                            return args != null && args.length == 1 && proxy == args[0];
                        }
                        return null;
                    }
                });
    }
}
