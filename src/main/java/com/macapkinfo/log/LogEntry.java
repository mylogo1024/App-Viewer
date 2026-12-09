package com.macapkinfo.log;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 一条 logcat 日志（已解析为结构化字段，便于按级别 / 包名 / 关键字过滤与着色）。 */
public final class LogEntry {

    /** 日志级别，按 Android 约定从低到高。 */
    public static final char[] LEVELS = {'V', 'D', 'I', 'W', 'E', 'F', 'A'};

    public static final int VERBOSE = 0;
    public static final int DEBUG = 1;
    public static final int INFO = 2;
    public static final int WARN = 3;
    public static final int ERROR = 4;
    public static final int FATAL = 5;
    public static final int ASSERT = 6;

    public String time = "";
    public String pid = "";
    public String tid = "";
    public int level = VERBOSE;
    public String tag = "";
    public String message = "";
    /** 形如 "ActivityManager" 或 "包名/线程" 的原始来源字段（日志行中级别字符之后的部分）。 */
    public String raw = "";
    /** 是否为多行日志的续行（无时间 / PID / 级别前缀）。 */
    public boolean continuation;
    /** 是否为 "--------- beginning of xxx" 这类缓冲区分隔行。 */
    public boolean bufferMarker;

    private static final String LONG_DATE = "MM-dd HH:mm:ss.SSS";

    /**
     * 解析 logcat 线程时间输出：
     * <pre>01-02 03:04:05.678  1234  1300 I ActivityManager: Start proc 1234 for com.foo</pre>
     * 也兼容不带日期的 "03:04:05.678"、带年份的 "2024-01-02 ..." 以及无 PID 的简化行。
     */
    public static LogEntry parse(String line) {
        LogEntry e = new LogEntry();
        e.raw = line == null ? "" : line;
        if (line == null) {
            return e;
        }
        String s = line.replace("\r", "");
        // 多行日志的续行：以空白开头且不含线程时间前缀，原样保留缩进
        boolean continuation = s.length() > 0 && (s.charAt(0) == ' ' || s.charAt(0) == '\t')
                && !s.trim().matches("^\\d{2}-\\d{2}\\s.*");
        if (continuation) {
            e.time = "";
            e.tag = "";
            e.message = s;
            e.continuation = true;
            return e;
        }
        s = s.trim();
        int len = s.length();
        if (len == 0) {
            return e;
        }
        // logcat 的缓冲区分隔行（"--------- beginning of main"）不是日志，单独标记，界面据此跳过
        if (s.startsWith("--------- beginning of")) {
            e.bufferMarker = true;
            e.message = s;
            e.time = "";
            return e;
        }
        // 按空白切词，逐段识别：时间 → PID+TID → 级别 → Tag: Message
        List<String> tokens = new ArrayList<String>();
        int[] starts = new int[1];
        int pos = 0;
        while (pos < len) {
            String t = nextToken(s, pos, starts);
            if (t.length() == 0) {
                break;
            }
            tokens.add(t);
            pos = starts[0];
        }
        int i = 0;
        // 1) 时间：threadtime 为 "01-02 03:04:05.678"，可能是 2 个 token；
        //    兼容单个 "03:04:05.678" 与带年份的 "2024-01-02 03:04:05.678"
        if (i < tokens.size() && isTimeToken(tokens.get(i))) {
            if (i + 1 < tokens.size() && isTimeToken(tokens.get(i + 1))) {
                e.time = tokens.get(i) + " " + tokens.get(i + 1);
                i += 2;
            } else {
                e.time = tokens.get(i);
                i++;
            }
        } else {
            e.time = new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(new Date());
        }
        // 2) PID / TID（纯数字）
        if (i + 1 < tokens.size() && isDigits(tokens.get(i)) && isDigits(tokens.get(i + 1))) {
            e.pid = tokens.get(i);
            e.tid = tokens.get(i + 1);
            i += 2;
        } else if (i < tokens.size() && isDigits(tokens.get(i))) {
            e.pid = tokens.get(i);
            i++;
        }
        // 3) 级别单字符
        if (i < tokens.size() && tokens.get(i).length() == 1 && levelOf(tokens.get(i).charAt(0)) >= 0) {
            e.level = levelOf(tokens.get(i).charAt(0));
            i++;
        }
        // 4) 剩余部分为 "Tag: message"，从原始行中还原以保留消息内的空格
        if (i >= tokens.size()) {
            return e;
        }
        int tagStart = indexOfToken(s, tokens, i);
        int colon = s.indexOf(':', tagStart);
        if (colon < 0) {
            e.tag = s.substring(tagStart).trim();
            return e;
        }
        e.tag = s.substring(tagStart, colon).trim();
        String msg = colon + 1 < len ? s.substring(colon + 1) : "";
        e.message = msg.startsWith(" ") ? msg.substring(1) : msg;
        return e;
    }

    /** 时间片段：03:04:05.678 / 01-02 / 2024-01-02 等。 */
    private static boolean isTimeToken(String t) {
        return t.matches("\\d{2}-\\d{2}")
                || t.matches("\\d{4}-\\d{2}-\\d{2}")
                || t.matches("\\d{2}:\\d{2}:\\d{2}\\.\\d+")
                || t.matches("\\d{2}:\\d{2}:\\d{2}");
    }

    /** 计算第 i 个 token 在原始行中的起始下标（用于保住消息中的连续空格）。 */
    private static int indexOfToken(String s, List<String> tokens, int i) {
        int pos = 0;
        for (int k = 0; k < i; k++) {
            int found = s.indexOf(tokens.get(k), pos);
            if (found < 0) {
                return pos;
            }
            pos = found + tokens.get(k).length();
        }
        while (pos < s.length() && s.charAt(pos) == ' ') {
            pos++;
        }
        return pos;
    }

    private static String nextToken(String s, int from, int[] out) {
        int i = from;
        while (i < s.length() && s.charAt(i) == ' ') {
            i++;
        }
        int start = i;
        while (i < s.length() && s.charAt(i) != ' ') {
            i++;
        }
        out[0] = i;
        return start < i ? s.substring(start, i) : "";
    }

    private static boolean isDigits(String s) {
        if (s == null || s.length() == 0) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static int levelOf(char c) {
        switch (Character.toUpperCase(c)) {
            case 'V':
                return VERBOSE;
            case 'D':
                return DEBUG;
            case 'I':
                return INFO;
            case 'W':
                return WARN;
            case 'E':
                return ERROR;
            case 'F':
                return FATAL;
            case 'A':
                return ASSERT;
            default:
                return -1;
        }
    }

    public char levelChar() {
        return LEVELS[Math.max(0, Math.min(LEVELS.length - 1, level))];
    }

    /** 与 Android Studio logcat 一致的列式排版；续行按原样输出以保持堆栈缩进。 */
    public String formatted() {
        if (continuation) {
            return message;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(time);
        sb.append(' ');
        sb.append(pad(pid, 6));
        sb.append(' ');
        sb.append(pad(tid, 6));
        sb.append(' ');
        sb.append(levelChar());
        sb.append(' ');
        sb.append(tag);
        sb.append(": ");
        sb.append(message);
        return sb.toString();
    }

    private static String pad(String s, int w) {
        StringBuilder sb = new StringBuilder(s == null ? "" : s);
        while (sb.length() < w) {
            sb.insert(0, ' ');
        }
        return sb.toString();
    }
}
