package com.macapkinfo.parse;

import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * 轻量 plist 解析器（无第三方依赖）。
 * 支持二进制 plist（bplist00，iOS 的 Info.plist 常见）与 XML plist（embedded.mobileprovision 内嵌）。
 */
public final class Plist {

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Charset UTF16BE = Charset.forName("UTF-16BE");

    private Plist() {
    }

    /** 解析 plist 数据；失败返回 null。 */
    public static Object parse(byte[] data) {
        if (data == null || data.length < 8) {
            return null;
        }
        Object binary = parseBinary(data);
        if (binary != null) {
            return binary;
        }
        return parseXml(data);
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asDict(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> asList(Object o) {
        return o instanceof List ? (List<Object>) o : null;
    }

    public static String str(Map<String, Object> m, String key) {
        if (m == null) {
            return "";
        }
        Object v = m.get(key);
        return v == null ? "" : String.valueOf(v);
    }

    // --------------------------------------------------------------- binary
    private static Object parseBinary(byte[] d) {
        if (d.length < 40) {
            return null;
        }
        if (d[0] != 'b' || d[1] != 'p' || d[2] != 'l' || d[3] != 'i' || d[4] != 's' || d[5] != 't') {
            return null;
        }
        try {
            int trailer = d.length - 32;
            int offsetSize = d[trailer + 6] & 0xFF;
            int refSize = d[trailer + 7] & 0xFF;
            long numObjects = readLong(d, trailer + 8, 8);
            long topObject = readLong(d, trailer + 16, 8);
            long offsetTable = readLong(d, trailer + 24, 8);
            if (offsetSize < 1 || offsetSize > 8 || refSize < 1 || refSize > 8) {
                return null;
            }
            if (numObjects <= 0 || numObjects > 5000000L || topObject < 0 || topObject >= numObjects) {
                return null;
            }
            if (offsetTable < 8 || offsetTable >= d.length) {
                return null;
            }
            int n = (int) numObjects;
            long[] offsets = new long[n];
            for (int i = 0; i < n; i++) {
                long at = offsetTable + (long) i * offsetSize;
                if (at + offsetSize > d.length) {
                    return null;
                }
                offsets[i] = readLong(d, (int) at, offsetSize);
            }
            return readObject(d, offsets, refSize, topObject, new HashMap<Long, Object>(), 0);
        } catch (Exception e) {
            return null;
        }
    }

    private static Object readObject(byte[] d, long[] offsets, int refSize, long ref,
                                     Map<Long, Object> cache, int depth) {
        if (depth > 100 || ref < 0 || ref >= offsets.length) {
            return null;
        }
        Object done = cache.get(Long.valueOf(ref));
        if (done != null) {
            return done;
        }
        int off = (int) offsets[(int) ref];
        if (off < 0 || off >= d.length) {
            return null;
        }
        int marker = d[off] & 0xFF;
        int type = marker >>> 4;
        int info = marker & 0x0F;
        Cur c = new Cur(d, off + 1);
        switch (type) {
            case 0x0:
                if (info == 0x8) {
                    return Boolean.FALSE;
                }
                if (info == 0x9) {
                    return Boolean.TRUE;
                }
                return null;
            case 0x1: {
                int len = 1 << info;
                if (len > 8) {
                    return null;
                }
                Long v = Long.valueOf(c.read(len));
                cache.put(Long.valueOf(ref), v);
                return v;
            }
            case 0x2: {
                int len = 1 << info;
                if (len == 4) {
                    Float f = Float.valueOf(Float.intBitsToFloat((int) c.read(4)));
                    cache.put(Long.valueOf(ref), f);
                    return f;
                }
                if (len == 8) {
                    Double v = Double.valueOf(Double.longBitsToDouble(c.read(8)));
                    cache.put(Long.valueOf(ref), v);
                    return v;
                }
                return null;
            }
            case 0x3: {
                double seconds = Double.longBitsToDouble(c.read(8));
                Date date = new Date((long) ((seconds + 978307200d) * 1000d));
                cache.put(Long.valueOf(ref), date);
                return date;
            }
            case 0x4: {
                int len = c.count(info);
                byte[] b = new byte[Math.max(0, Math.min(len, c.d.length - c.pos))];
                System.arraycopy(c.d, c.pos, b, 0, b.length);
                cache.put(Long.valueOf(ref), b);
                return b;
            }
            case 0x5: {
                int len = c.count(info);
                String s = new String(c.d, c.pos, Math.max(0, Math.min(len, c.d.length - c.pos)), UTF8);
                cache.put(Long.valueOf(ref), s);
                return s;
            }
            case 0x6: {
                int len = c.count(info);
                int bytes = Math.max(0, Math.min(len * 2, c.d.length - c.pos));
                String s = new String(c.d, c.pos, bytes, UTF16BE);
                cache.put(Long.valueOf(ref), s);
                return s;
            }
            case 0x8: {
                int len = info + 1;
                Long v = Long.valueOf(c.read(len));
                cache.put(Long.valueOf(ref), v);
                return v;
            }
            case 0xA:
            case 0xC: {
                int count = c.count(info);
                List<Object> list = new ArrayList<Object>();
                cache.put(Long.valueOf(ref), list);
                long[] refs = new long[count];
                for (int i = 0; i < count; i++) {
                    refs[i] = c.read(refSize);
                }
                for (int i = 0; i < count; i++) {
                    list.add(readObject(d, offsets, refSize, refs[i], cache, depth + 1));
                }
                return list;
            }
            case 0xD: {
                int count = c.count(info);
                long[] keyRefs = new long[count];
                long[] valRefs = new long[count];
                for (int i = 0; i < count; i++) {
                    keyRefs[i] = c.read(refSize);
                }
                for (int i = 0; i < count; i++) {
                    valRefs[i] = c.read(refSize);
                }
                Map<String, Object> map = new LinkedHashMap<String, Object>();
                cache.put(Long.valueOf(ref), map);
                for (int i = 0; i < count; i++) {
                    Object key = readObject(d, offsets, refSize, keyRefs[i], cache, depth + 1);
                    Object val = readObject(d, offsets, refSize, valRefs[i], cache, depth + 1);
                    if (key != null) {
                        map.put(String.valueOf(key), val);
                    }
                }
                return map;
            }
            default:
                return null;
        }
    }

    private static long readLong(byte[] d, int off, int len) {
        long v = 0;
        for (int i = 0; i < len; i++) {
            v = (v << 8) | (d[off + i] & 0xFFL);
        }
        return v;
    }

    private static final class Cur {
        final byte[] d;
        int pos;

        Cur(byte[] d, int pos) {
            this.d = d;
            this.pos = pos;
        }

        long read(int len) {
            if (pos + len > d.length) {
                throw new IllegalStateException("plist 越界");
            }
            long v = readLong(d, pos, len);
            pos += len;
            return v;
        }

        int count(int info) {
            if (info != 0xF) {
                return info;
            }
            int marker = d[pos++] & 0xFF;
            if ((marker >>> 4) != 0x1) {
                throw new IllegalStateException("plist 长度编码非法");
            }
            int len = 1 << (marker & 0x0F);
            long v = read(len);
            return (int) Math.min(Integer.MAX_VALUE, v);
        }
    }

    // ------------------------------------------------------------------ xml
    private static Object parseXml(byte[] data) {
        String text;
        try {
            text = new String(data, UTF8);
        } catch (Exception e) {
            return null;
        }
        int start = text.indexOf("<?xml");
        if (start < 0) {
            start = text.indexOf("<plist");
        }
        if (start < 0) {
            return null;
        }
        int end = text.indexOf("</plist>", start);
        if (end > 0) {
            text = text.substring(start, end + 8);
        } else {
            text = text.substring(start);
        }
        try {
            return new Xml(text).parse();
        } catch (Exception e) {
            return null;
        }
    }

    private static final class Token {
        static final int START = 1;
        static final int END = 2;
        static final int TEXT = 3;
        final int kind;
        final String name;
        final boolean selfClose;
        final String text;

        Token(int kind, String name, boolean selfClose, String text) {
            this.kind = kind;
            this.name = name;
            this.selfClose = selfClose;
            this.text = text;
        }
    }

    private static final class Xml {
        private final List<Token> tokens = new ArrayList<Token>();
        private int index;

        Xml(String s) {
            tokenize(s);
        }

        Object parse() {
            Object v = value();
            // plist 根节点是 <plist><dict…/></plist>，上面返回的就是内部 dict
            return v;
        }

        private Object value() {
            Token t = nextMeaningful();
            if (t == null || t.kind != Token.START) {
                return null;
            }
            if ("plist".equals(t.name)) {
                return value();
            }
            if ("dict".equals(t.name)) {
                Map<String, Object> map = new LinkedHashMap<String, Object>();
                while (true) {
                    Token k = nextMeaningful();
                    if (k == null) {
                        break;
                    }
                    if (k.kind == Token.END && "dict".equals(k.name)) {
                        break;
                    }
                    if (k.kind != Token.START || !"key".equals(k.name)) {
                        continue;
                    }
                    String key = textUntilEnd("key");
                    Object v = value();
                    map.put(key, v);
                }
                return map;
            }
            if ("array".equals(t.name)) {
                List<Object> list = new ArrayList<Object>();
                while (true) {
                    Token k = nextMeaningful();
                    if (k == null) {
                        break;
                    }
                    if (k.kind == Token.END && "array".equals(k.name)) {
                        break;
                    }
                    index--;
                    list.add(value());
                }
                return list;
            }
            if (t.selfClose) {
                return simple(t.name, "");
            }
            return simple(t.name, textUntilEnd(t.name));
        }

        private String textUntilEnd(String name) {
            StringBuilder sb = new StringBuilder();
            while (true) {
                Token t = next();
                if (t == null) {
                    break;
                }
                if (t.kind == Token.TEXT) {
                    sb.append(t.text);
                } else if (t.kind == Token.END && name.equals(t.name)) {
                    break;
                }
            }
            return sb.toString();
        }

        private Token next() {
            return index < tokens.size() ? tokens.get(index++) : null;
        }

        private Token nextMeaningful() {
            Token t = next();
            while (t != null && t.kind == Token.TEXT && t.text.trim().length() == 0) {
                t = next();
            }
            return t;
        }

        private void tokenize(String s) {
            int i = 0;
            int n = s.length();
            while (i < n) {
                int lt = s.indexOf('<', i);
                if (lt < 0) {
                    addText(s.substring(i));
                    break;
                }
                if (lt > i) {
                    addText(s.substring(i, lt));
                }
                if (s.startsWith("<!--", lt)) {
                    int e = s.indexOf("-->", lt);
                    i = e < 0 ? n : e + 3;
                    continue;
                }
                if (s.startsWith("<?", lt)) {
                    int e = s.indexOf("?>", lt);
                    i = e < 0 ? n : e + 2;
                    continue;
                }
                if (s.startsWith("<!", lt)) {
                    int e = s.indexOf('>', lt);
                    i = e < 0 ? n : e + 1;
                    continue;
                }
                int gt = s.indexOf('>', lt);
                if (gt < 0) {
                    break;
                }
                String raw = s.substring(lt + 1, gt).trim();
                boolean end = raw.startsWith("/");
                if (end) {
                    raw = raw.substring(1).trim();
                }
                boolean self = raw.endsWith("/");
                if (self) {
                    raw = raw.substring(0, raw.length() - 1).trim();
                }
                int sp = raw.indexOf(' ');
                String name = sp < 0 ? raw : raw.substring(0, sp);
                if (name.length() > 0) {
                    tokens.add(new Token(end ? Token.END : Token.START, name, self, ""));
                }
                i = gt + 1;
            }
        }

        private void addText(String raw) {
            if (raw.length() > 0) {
                tokens.add(new Token(Token.TEXT, "", false, raw));
            }
        }
    }

    private static Object simple(String name, String body) {
        String v = body == null ? "" : body.trim();
        if ("string".equals(name) || "key".equals(name)) {
            return unescape(body);
        }
        if ("integer".equals(name)) {
            try {
                String s = v;
                if (s.startsWith("0x") || s.startsWith("0X")) {
                    return Long.valueOf(Long.parseLong(s.substring(2), 16));
                }
                return Long.valueOf(Long.parseLong(s));
            } catch (Exception e) {
                return Long.valueOf(0);
            }
        }
        if ("real".equals(name)) {
            try {
                return Double.valueOf(Double.parseDouble(v));
            } catch (Exception e) {
                return Double.valueOf(0);
            }
        }
        if ("true".equals(name)) {
            return Boolean.TRUE;
        }
        if ("false".equals(name)) {
            return Boolean.FALSE;
        }
        if ("data".equals(name)) {
            try {
                return java.util.Base64.getMimeDecoder().decode(v.replaceAll("\\s", ""));
            } catch (Exception e) {
                return new byte[0];
            }
        }
        if ("date".equals(name)) {
            return parseDate(v);
        }
        return unescape(body);
    }

    private static Date parseDate(String v) {
        String s = v.trim();
        String[] patterns = {"yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss"};
        for (String p : patterns) {
            try {
                SimpleDateFormat f = new SimpleDateFormat(p, Locale.ROOT);
                f.setTimeZone(TimeZone.getTimeZone("UTC"));
                return f.parse(s);
            } catch (Exception ignored) {
                // 尝试下一种格式
            }
        }
        return null;
    }

    private static String unescape(String s) {
        if (s == null || s.indexOf('&') < 0) {
            return s == null ? "" : s;
        }
        StringBuilder sb = new StringBuilder(s.length());
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c != '&') {
                sb.append(c);
                i++;
                continue;
            }
            int semi = s.indexOf(';', i);
            if (semi < 0) {
                sb.append(c);
                i++;
                continue;
            }
            String ent = s.substring(i + 1, semi);
            if ("amp".equals(ent)) {
                sb.append('&');
            } else if ("lt".equals(ent)) {
                sb.append('<');
            } else if ("gt".equals(ent)) {
                sb.append('>');
            } else if ("quot".equals(ent)) {
                sb.append('"');
            } else if ("apos".equals(ent)) {
                sb.append('\'');
            } else if (ent.startsWith("#x") || ent.startsWith("#X")) {
                try {
                    sb.append((char) Integer.parseInt(ent.substring(2), 16));
                } catch (Exception e) {
                    sb.append('&').append(ent).append(';');
                }
            } else if (ent.startsWith("#")) {
                try {
                    sb.append((char) Integer.parseInt(ent.substring(1)));
                } catch (Exception e) {
                    sb.append('&').append(ent).append(';');
                }
            } else {
                sb.append('&').append(ent).append(';');
            }
            i = semi + 1;
        }
        return sb.toString();
    }
}
