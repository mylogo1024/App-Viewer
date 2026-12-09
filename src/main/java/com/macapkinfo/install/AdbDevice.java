package com.macapkinfo.install;

import java.util.Locale;

/** 一台通过 adb 连接（或已识别但未授权/离线）的设备。 */
public final class AdbDevice {

    public String serial = "";
    public String state = "";
    public String product = "";
    public String model = "";
    public String device = "";
    public String transportId = "";
    public String manufacturer = "";
    public String brand = "";
    public String androidVersion = "";
    public String sdk = "";
    public String abi = "";
    public String abiList = "";
    public String buildId = "";
    public String fingerprint = "";

    public boolean online() {
        return "device".equalsIgnoreCase(state);
    }

    public boolean isEmulator() {
        return serial.toLowerCase(Locale.ROOT).startsWith("emulator-");
    }

    public String title() {
        if (model.length() > 0) {
            return model;
        }
        if (device.length() > 0) {
            return device;
        }
        if (product.length() > 0) {
            return product;
        }
        return serial;
    }

    public String stateText() {
        if (online()) {
            return "在线 (device)";
        }
        if ("unauthorized".equalsIgnoreCase(state)) {
            return "未授权 (请在设备上允许 USB 调试)";
        }
        if ("offline".equalsIgnoreCase(state)) {
            return "离线 (offline)";
        }
        if (state.toLowerCase(Locale.ROOT).contains("permission")) {
            return "无权限 (检查 udev 规则 / 驱动)";
        }
        return state.length() > 0 ? state : "未知状态";
    }

    public String summaryLine() {
        StringBuilder sb = new StringBuilder();
        sb.append(title());
        if (manufacturer.length() > 0 && !manufacturer.equalsIgnoreCase(title())) {
            sb.append(" · ").append(manufacturer);
        }
        if (androidVersion.length() > 0) {
            sb.append(" · Android ").append(androidVersion);
        }
        if (sdk.length() > 0) {
            sb.append(" / API ").append(sdk);
        }
        if (abi.length() > 0) {
            sb.append(" · ").append(abi);
        }
        sb.append(" · ").append(stateText());
        return sb.toString();
    }
}
