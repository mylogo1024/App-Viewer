package com.macapkinfo.parse;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** 常见 Android 权限的中文说明与风险分级（用于权限清单）。 */
public final class PermissionCatalog {

    private static final Map<String, String> DESC = new HashMap<String, String>();
    private static final Set<String> DANGEROUS = new HashSet<String>();
    private static final Set<String> SPECIAL = new HashSet<String>();
    private static final Set<String> NORMAL = new HashSet<String>();
    private static final Set<String> PRIVILEGED = new HashSet<String>();

    static {
        put("android.permission.INTERNET", "访问互联网", NORMAL);
        put("android.permission.ACCESS_NETWORK_STATE", "查看网络状态", NORMAL);
        put("android.permission.ACCESS_WIFI_STATE", "查看 Wi-Fi 状态", NORMAL);
        put("android.permission.CHANGE_WIFI_STATE", "更改 Wi-Fi 状态", NORMAL);
        put("android.permission.CHANGE_NETWORK_STATE", "更改网络连接", NORMAL);
        put("android.permission.WAKE_LOCK", "防止设备休眠", NORMAL);
        put("android.permission.VIBRATE", "使用振动", NORMAL);
        put("android.permission.RECEIVE_BOOT_COMPLETED", "开机自启动", NORMAL);
        put("android.permission.FOREGROUND_SERVICE", "运行前台服务", NORMAL);
        put("android.permission.FOREGROUND_SERVICE_SPECIAL_USE", "特殊用途前台服务", NORMAL);
        put("android.permission.GET_ACCOUNTS", "获取设备帐号列表", DANGEROUS);
        put("android.permission.READ_SYNC_SETTINGS", "读取同步设置", NORMAL);
        put("android.permission.WRITE_SYNC_SETTINGS", "修改同步设置", NORMAL);
        put("android.permission.BLUETOOTH", "蓝牙（旧）", NORMAL);
        put("android.permission.BLUETOOTH_ADMIN", "蓝牙管理（旧）", NORMAL);
        put("android.permission.NFC", "使用 NFC", NORMAL);
        put("android.permission.FLASHLIGHT", "使用闪光灯", NORMAL);
        put("android.permission.EXPAND_STATUS_BAR", "展开状态栏", NORMAL);
        put("android.permission.REORDER_TASKS", "调整任务顺序", NORMAL);
        put("android.permission.DISABLE_KEYGUARD", "禁用锁屏", NORMAL);
        put("android.permission.MODIFY_AUDIO_SETTINGS", "修改声音设置", NORMAL);
        put("android.permission.READ_EXTERNAL_STORAGE", "读取外部存储", DANGEROUS);
        put("android.permission.WRITE_EXTERNAL_STORAGE", "写入外部存储", DANGEROUS);
        put("android.permission.MANAGE_EXTERNAL_STORAGE", "管理所有文件（高敏感）", SPECIAL);
        put("android.permission.READ_MEDIA_IMAGES", "读取图片", DANGEROUS);
        put("android.permission.READ_MEDIA_VIDEO", "读取视频", DANGEROUS);
        put("android.permission.READ_MEDIA_AUDIO", "读取音频", DANGEROUS);
        put("android.permission.READ_MEDIA_VISUAL_USER_SELECTED", "读取用户选择的图片/视频", DANGEROUS);
        put("android.permission.ACCESS_MEDIA_LOCATION", "读取媒体位置信息", DANGEROUS);
        put("android.permission.CAMERA", "使用摄像头", DANGEROUS);
        put("android.permission.RECORD_AUDIO", "录音", DANGEROUS);
        put("android.permission.READ_CALENDAR", "读取日历", DANGEROUS);
        put("android.permission.WRITE_CALENDAR", "写入日历", DANGEROUS);
        put("android.permission.READ_CONTACTS", "读取通讯录", DANGEROUS);
        put("android.permission.WRITE_CONTACTS", "写入通讯录", DANGEROUS);
        put("android.permission.ACCESS_FINE_LOCATION", "精确位置", DANGEROUS);
        put("android.permission.ACCESS_COARSE_LOCATION", "粗略位置", DANGEROUS);
        put("android.permission.ACCESS_BACKGROUND_LOCATION", "后台位置", DANGEROUS);
        put("android.permission.READ_PHONE_STATE", "读取设备/通话状态与 IMEI", DANGEROUS);
        put("android.permission.READ_PHONE_NUMBERS", "读取本机号码", DANGEROUS);
        put("android.permission.CALL_PHONE", "直接拨打电话", DANGEROUS);
        put("android.permission.ANSWER_PHONE_CALLS", "接听电话", DANGEROUS);
        put("android.permission.ADD_VOICEMAIL", "添加语音信箱", DANGEROUS);
        put("android.permission.USE_SIP", "使用 SIP 通话", DANGEROUS);
        put("android.permission.READ_CALL_LOG", "读取通话记录", DANGEROUS);
        put("android.permission.WRITE_CALL_LOG", "写入通话记录", DANGEROUS);
        put("android.permission.PROCESS_OUTGOING_CALLS", "监听去电", DANGEROUS);
        put("android.permission.READ_SMS", "读取短信", DANGEROUS);
        put("android.permission.SEND_SMS", "发送短信", DANGEROUS);
        put("android.permission.RECEIVE_SMS", "接收短信", DANGEROUS);
        put("android.permission.RECEIVE_MMS", "接收彩信", DANGEROUS);
        put("android.permission.RECEIVE_WAP_PUSH", "接收 WAP Push", DANGEROUS);
        put("android.permission.BODY_SENSORS", "访问身体传感器", DANGEROUS);
        put("android.permission.BODY_SENSORS_BACKGROUND", "后台访问身体传感器", DANGEROUS);
        put("android.permission.ACTIVITY_RECOGNITION", "识别身体活动", DANGEROUS);
        put("android.permission.BLUETOOTH_SCAN", "扫描附近蓝牙设备", DANGEROUS);
        put("android.permission.BLUETOOTH_CONNECT", "连接蓝牙设备", DANGEROUS);
        put("android.permission.BLUETOOTH_ADVERTISE", "蓝牙广播", DANGEROUS);
        put("android.permission.NEARBY_WIFI", "扫描附近 Wi-Fi", DANGEROUS);
        put("android.permission.POST_NOTIFICATIONS", "发送通知", DANGEROUS);
        put("android.permission.READ_VOICEMAIL", "读取语音信箱", DANGEROUS);
        put("android.permission.WRITE_VOICEMAIL", "写入语音信箱", DANGEROUS);
        put("android.permission.QUERY_ALL_PACKAGES", "查询所有已安装应用（高敏感）", SPECIAL);
        put("android.permission.PACKAGE_USAGE_STATS", "查看应用使用情况（高敏感）", SPECIAL);
        put("android.permission.SYSTEM_ALERT_WINDOW", "悬浮窗覆盖其他应用", SPECIAL);
        put("android.permission.WRITE_SETTINGS", "修改系统设置", SPECIAL);
        put("android.permission.REQUEST_INSTALL_PACKAGES", "请求安装未知来源 APK", SPECIAL);
        put("android.permission.REQUEST_DELETE_PACKAGES", "请求卸载应用", SPECIAL);
        put("android.permission.SCHEDULE_EXACT_ALARM", "精确闹钟", SPECIAL);
        put("android.permission.ACCESS_NOTIFICATION_POLICY", "访问勿扰策略", SPECIAL);
        put("android.permission.BIND_ACCESSIBILITY_SERVICE", "绑定无障碍服务（可读取屏幕）", SPECIAL);
        put("android.permission.BIND_NOTIFICATION_LISTENER_SERVICE", "读取所有通知内容", SPECIAL);
        put("android.permission.READ_LOGS", "读取系统日志", PRIVILEGED);
        put("android.permission.INSTALL_PACKAGES", "静默安装应用（系统签名权限）", PRIVILEGED);
        put("android.permission.DELETE_PACKAGES", "静默卸载应用（系统签名权限）", PRIVILEGED);
        put("android.permission.GET_TASKS", "获取运行中的任务（已废弃）", PRIVILEGED);
        put("android.permission.ACCESS_MOCK_LOCATION", "模拟位置（开发者选项）", PRIVILEGED);
        put("android.permission.DUMP", "获取系统转储信息", PRIVILEGED);
        put("android.permission.WRITE_SECURE_SETTINGS", "写入安全设置", PRIVILEGED);
        put("android.permission.MOUNT_UNMOUNT_FILESYSTEMS", "挂载/卸载文件系统", PRIVILEGED);
        put("android.permission.READ_PRIVILEGED_PHONE_STATE", "读取特权设备标识", PRIVILEGED);
        put("com.android.vending.CHECK_LICENSE", "Google Play 许可证校验", NORMAL);
        put("com.google.android.c2dm.permission.RECEIVE", "接收 Google 云推送", NORMAL);
        put("com.google.android.finsky.permission.BIND_GET_INSTALL_REFERRER_SERVICE", "读取 Play 安装来源引荐", NORMAL);
    }

    private static void put(String name, String desc, Set<String> group) {
        DESC.put(name, desc);
        group.add(name);
    }

    private PermissionCatalog() {
    }

    public static String describe(String permission) {
        String d = DESC.get(permission);
        return d == null ? "" : d;
    }

    public static String risk(String permission) {
        if (DANGEROUS.contains(permission)) {
            return "危险权限";
        }
        if (SPECIAL.contains(permission)) {
            return "特殊/高敏感";
        }
        if (PRIVILEGED.contains(permission)) {
            return "系统/特权";
        }
        if (NORMAL.contains(permission)) {
            return "普通权限";
        }
        return "未知/自定义";
    }
}
