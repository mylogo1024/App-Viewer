package com.macapkinfo.parse;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/**
 * 极简 VectorDrawable 渲染器：解析 {@code <vector>} 的 viewport / width / height，
 * 把每个 {@code <path>} 的 pathData（SVG 路径语法子集）转换为 Path2D 后按 fillColor / strokeColor 绘制。
 * 支持 M L H V C S Q T A Z 及相对命令，足够覆盖 Android 图标向量图。
 */
public final class VectorRenderer {

    private VectorRenderer() {
    }

    public static final class Layer {
        public double viewportWidth = 24;
        public double viewportHeight = 24;
        public final List<Draw> draws = new ArrayList<Draw>();
    }

    private static final class Draw {
        Path2D path;
        int fillColor = 0;
        int strokeColor = 0;
        float strokeWidth;
    }

    public static boolean isVector(AxmlParser.Node root) {
        return root != null && "vector".equals(root.name);
    }

    /** 渲染到 viewport 边长为 size 的正方形位图；无法解析时返回 null。 */
    public static BufferedImage render(AxmlParser.Node root, int size, ArscParser arsc) {
        if (!isVector(root)) {
            return null;
        }
        Layer layer = new Layer();
        AxmlParser.Attr vw = root.attr("viewportWidth");
        AxmlParser.Attr vh = root.attr("viewportHeight");
        try {
            if (vw != null) {
                layer.viewportWidth = Double.parseDouble(value(vw));
            }
            if (vh != null) {
                layer.viewportHeight = Double.parseDouble(value(vh));
            }
        } catch (NumberFormatException ignored) {
        }
        if (layer.viewportWidth <= 0 || layer.viewportHeight <= 0) {
            return null;
        }
        collect(root, layer, arsc);
        if (layer.draws.isEmpty()) {
            return null;
        }
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        double scale = size / layer.viewportWidth;
        double scaleY = size / layer.viewportHeight;
        g.setTransform(new AffineTransform(scale, 0, 0, scaleY, 0, 0));
        for (Draw d : layer.draws) {
            if (d.path == null) {
                continue;
            }
            if (d.fillColor != 0) {
                g.setColor(new Color(d.fillColor, true));
                g.fill(d.path);
            }
            if (d.strokeColor != 0 && d.strokeWidth > 0) {
                g.setStroke(new BasicStroke(d.strokeWidth, BasicStroke.CAP_BUTT,
                        BasicStroke.JOIN_MITER, 4.0f));
                g.setColor(new Color(d.strokeColor, true));
                g.draw(d.path);
            }
        }
        g.dispose();
        return out;
    }

    private static void collect(AxmlParser.Node node, Layer layer, ArscParser arsc) {
        if ("path".equals(node.name)) {
            Draw d = new Draw();
            AxmlParser.Attr pd = node.attr("pathData");
            if (pd == null) {
                return;
            }
            try {
                d.path = parsePathData(value(pd));
            } catch (Exception ignored) {
                return;
            }
            if (d.path == null) {
                return;
            }
            d.fillColor = colorAttr(node, "fillColor", arsc);
            d.strokeColor = colorAttr(node, "strokeColor", arsc);
            AxmlParser.Attr sw = node.attr("strokeWidth");
            if (sw != null) {
                try {
                    d.strokeWidth = Float.parseFloat(value(sw));
                } catch (NumberFormatException ignored) {
                }
            }
            layer.draws.add(d);
        } else {
            for (AxmlParser.Node c : node.children) {
                collect(c, layer, arsc);
            }
        }
    }

    private static String value(AxmlParser.Attr a) {
        if (a == null) {
            return "";
        }
        return a.resolved != null && a.resolved.length() > 0
                ? a.resolved : (a.value == null ? "" : a.value);
    }

    private static int colorAttr(AxmlParser.Node node, String name, ArscParser arsc) {
        AxmlParser.Attr a = node.attr(name);
        if (a == null) {
            return 0;
        }
        String v = value(a);
        if (a.isReference() && arsc != null) {
            String resolved = colorFromArsc(arsc, a.data);
            if (resolved != null) {
                v = resolved;
            }
        }
        if (v == null || !v.startsWith("#")) {
            return 0;
        }
        try {
            String hex = v.substring(1);
            long n = Long.parseLong(hex, 16);
            if (hex.length() <= 6) {
                return (int) (0xFF000000L | n);
            }
            return (int) n;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String colorFromArsc(ArscParser arsc, int resId) {
        for (ArscParser.Value v : arsc.candidates(resId)) {
            if (v.value != null && v.value.trim().startsWith("#")) {
                return v.value.trim();
            }
        }
        return null;
    }

    /** SVG path 语法 → Path2D（支持 M L H V C S Q T A Z 大小写）。 */
    static Path2D parsePathData(String s) {
        Path2D p = new Path2D.Double();
        int i = 0;
        int n = s.length();
        char cmd = 0;
        double cx = 0;
        double cy = 0;
        double lastCx = 0;
        double lastCy = 0;
        double lastQx = 0;
        double lastQy = 0;
        boolean started = false;
        while (i < n) {
            skipSep(s, i);
            char c = s.charAt(i);
            if (isCmd(c)) {
                cmd = c;
                i++;
                if (c == 'Z' || c == 'z') {
                    if (started) {
                        p.closePath();
                    }
                    started = false;
                    continue;
                }
            } else if (cmd == 0) {
                i++;
                continue;
            }
            i = skipSep(s, i);
            int start = i;
            double x1 = 0;
            double y1 = 0;
            double x2 = 0;
            double y2 = 0;
            double x3 = 0;
            double y3 = 0;
            switch (cmd) {
                case 'M':
                    if (!num(s, i)) {
                        break;
                    }
                    x1 = numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    y1 = numAt(s, i);
                    i = skipNum(s, i);
                    p.moveTo(x1, y1);
                    cx = x1;
                    cy = y1;
                    started = true;
                    cmd = 'L';
                    break;
                case 'm':
                    if (!num(s, i)) {
                        break;
                    }
                    x1 = cx + numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    y1 = cy + numAt(s, i);
                    i = skipNum(s, i);
                    p.moveTo(x1, y1);
                    cx = x1;
                    cy = y1;
                    started = true;
                    cmd = 'l';
                    break;
                case 'L':
                    if (!num(s, i)) {
                        break;
                    }
                    x1 = numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    y1 = numAt(s, i);
                    i = skipNum(s, i);
                    p.lineTo(x1, y1);
                    cx = x1;
                    cy = y1;
                    break;
                case 'l':
                    if (!num(s, i)) {
                        break;
                    }
                    x1 = cx + numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    y1 = cy + numAt(s, i);
                    i = skipNum(s, i);
                    p.lineTo(x1, y1);
                    cx = x1;
                    cy = y1;
                    break;
                case 'H':
                    if (!num(s, i)) {
                        break;
                    }
                    cx = numAt(s, i);
                    i = skipNum(s, i);
                    p.lineTo(cx, cy);
                    break;
                case 'h':
                    if (!num(s, i)) {
                        break;
                    }
                    cx += numAt(s, i);
                    i = skipNum(s, i);
                    p.lineTo(cx, cy);
                    break;
                case 'V':
                    if (!num(s, i)) {
                        break;
                    }
                    cy = numAt(s, i);
                    i = skipNum(s, i);
                    p.lineTo(cx, cy);
                    break;
                case 'v':
                    if (!num(s, i)) {
                        break;
                    }
                    cy += numAt(s, i);
                    i = skipNum(s, i);
                    p.lineTo(cx, cy);
                    break;
                case 'C':
                    if (!num(s, i)) {
                        break;
                    }
                    x1 = numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    y1 = numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    x2 = numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    y2 = numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    x3 = numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    y3 = numAt(s, i);
                    i = skipNum(s, i);
                    p.curveTo(x1, y1, x2, y2, x3, y3);
                    lastCx = x2;
                    lastCy = y2;
                    cx = x3;
                    cy = y3;
                    break;
                case 'c':
                    if (!num(s, i)) {
                        break;
                    }
                    x1 = cx + numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    y1 = cy + numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    x2 = cx + numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    y2 = cy + numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    x3 = cx + numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    y3 = cy + numAt(s, i);
                    i = skipNum(s, i);
                    p.curveTo(x1, y1, x2, y2, x3, y3);
                    lastCx = x2;
                    lastCy = y2;
                    cx = x3;
                    cy = y3;
                    break;
                case 'S':
                case 's':
                    if (!num(s, i)) {
                        break;
                    }
                    boolean absS = cmd == 'S';
                    x1 = absS ? 2 * cx - lastCx : cx + (cx - lastCx);
                    y1 = absS ? 2 * cy - lastCy : cy + (cy - lastCy);
                    i = skipSep(s, i);
                    x2 = absS ? numAt(s, i) : cx + numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    y2 = absS ? numAt(s, i) : cy + numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    x3 = absS ? numAt(s, i) : cx + numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    y3 = absS ? numAt(s, i) : cy + numAt(s, i);
                    i = skipNum(s, i);
                    p.curveTo(x1, y1, x2, y2, x3, y3);
                    lastCx = x2;
                    lastCy = y2;
                    cx = x3;
                    cy = y3;
                    break;
                case 'Q':
                case 'q':
                    if (!num(s, i)) {
                        break;
                    }
                    boolean absQ = cmd == 'Q';
                    x1 = absQ ? numAt(s, i) : cx + numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    y1 = absQ ? numAt(s, i) : cy + numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    x2 = absQ ? numAt(s, i) : cx + numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    y2 = absQ ? numAt(s, i) : cy + numAt(s, i);
                    i = skipNum(s, i);
                    p.quadTo(x1, y1, x2, y2);
                    lastQx = x1;
                    lastQy = y1;
                    cx = x2;
                    cy = y2;
                    break;
                case 'T':
                case 't':
                    if (!num(s, i)) {
                        break;
                    }
                    boolean absT = cmd == 'T';
                    x1 = 2 * cx - lastQx;
                    y1 = 2 * cy - lastQy;
                    x2 = absT ? numAt(s, i) : cx + numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    y2 = absT ? numAt(s, i) : cy + numAt(s, i);
                    i = skipNum(s, i);
                    p.quadTo(x1, y1, x2, y2);
                    lastQx = x1;
                    lastQy = y1;
                    cx = x2;
                    cy = y2;
                    break;
                case 'A':
                case 'a': {
                    if (!num(s, i)) {
                        break;
                    }
                    double rx = numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    double ry = numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    double rot = numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    int large = (int) numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    int sweep = (int) numAt(s, i);
                    i = skipNum(s, i);
                    i = skipSep(s, i);
                    boolean absA = cmd == 'A';
                    double ex = absA ? numAt(s, i) : cx + numAt(s, i);
                    i = skipNum(s, i);
                    double ey = absA ? numAt(s, i) : cy + numAt(s, i);
                    i = skipNum(s, i);
                    appendArc(p, cx, cy, rx, ry, rot, large == 1, sweep == 1, ex, ey);
                    cx = ex;
                    cy = ey;
                    break;
                }
                default:
                    // 未知命令：跳过一个数字，避免死循环
                    if (num(s, i)) {
                        i = skipNum(s, i);
                    } else {
                        i++;
                    }
                    break;
            }
            if (i == start && !num(s, i)) {
                // 该命令没有更多参数，等待下一个命令字符
                int j = i;
                while (j < n && !isCmd(s.charAt(j))) {
                    j++;
                }
                if (j == i) {
                    break;
                }
                i = j;
            }
        }
        return p;
    }

    /** 近似 SVG 椭圆弧：按 16 段贝塞尔拟合，够图标精度。 */
    private static void appendArc(Path2D p, double x0, double y0, double rx, double ry,
                                  double rotDeg, boolean large, boolean sweep,
                                  double ex, double eyAbs) {
        double th = Math.toRadians(rotDeg);
        double cos = Math.cos(th);
        double sin = Math.sin(th);
        double dx2 = (x0 - ex) / 2;
        double dy2 = (y0 - eyAbs) / 2;
        double x1p = cos * dx2 + sin * dy2;
        double y1p = -sin * dx2 + cos * dy2;
        double rxs = Math.abs(rx);
        double rys = Math.abs(ry);
        double lambda = x1p * x1p / (rxs * rxs) + y1p * y1p / (rys * rys);
        if (lambda > 1) {
            double sq = Math.sqrt(lambda);
            rxs *= sq;
            rys *= sq;
        }
        double sign = (large != sweep) ? 1 : -1;
        double num = rxs * rxs * rys * rys - rxs * rxs * y1p * y1p - rys * rys * x1p * x1p;
        double den = rxs * rxs * y1p * y1p + rys * rys * x1p * x1p;
        double co = den == 0 ? 0 : sign * Math.sqrt(Math.max(0, num / den));
        double cxp = co * rxs * y1p / rys;
        double cyp = -co * rys * x1p / rxs;
        double cx0 = cos * cxp - sin * cyp + (x0 + ex) / 2;
        double cy0 = sin * cxp + cos * cyp + (y0 + eyAbs) / 2;
        double ang = Math.atan2((y1p - cyp) / rys, (x1p - cxp) / rxs);
        double delta = Math.atan2((-y1p - cyp) / rys, (-x1p - cxp) / rxs) - ang;
        if (!sweep && delta > 0) {
            delta -= 2 * Math.PI;
        } else if (sweep && delta < 0) {
            delta += 2 * Math.PI;
        }
        int seg = Math.max(2, (int) Math.ceil(Math.abs(delta) / (Math.PI / 8)));
        double d = delta / seg;
        double t = 4.0 / 3.0 * Math.tan(d / 4);
        double prevX = x0;
        double prevY = y0;
        double prevAng = ang;
        for (int k = 0; k < seg; k++) {
            double nextAng = prevAng + d;
            double px = Math.cos(prevAng);
            double py = Math.sin(prevAng);
            double qx = Math.cos(nextAng);
            double qy = Math.sin(nextAng);
            double c1x = cx0 + rxs * (px - t * py);
            double c1y = cy0 + rys * (py + t * px);
            double c2x = cx0 + rxs * (qx + t * qy);
            double c2y = cy0 + rys * (qy - t * qx);
            double nx = cx0 + rxs * qx;
            double ny = cy0 + rys * qy;
            p.curveTo(c1x, c1y, c2x, c2y, nx, ny);
            prevAng = nextAng;
            prevX = nx;
            prevY = ny;
        }
    }

    private static boolean isCmd(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    private static boolean isSep(char c) {
        return c == ' ' || c == ',' || c == '\t' || c == '\n' || c == '\r';
    }

    private static int skipSep(String s, int i) {
        while (i < s.length() && isSep(s.charAt(i))) {
            i++;
        }
        return i;
    }

    private static boolean num(String s, int i) {
        return i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '-'
                || s.charAt(i) == '+' || s.charAt(i) == '.');
    }

    private static double numAt(String s, int i) {
        int start = i;
        int n = s.length();
        if (i < n && (s.charAt(i) == '-' || s.charAt(i) == '+')) {
            i++;
        }
        while (i < n && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) {
            i++;
        }
        // 科学计数法
        if (i < n && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
            int save = i;
            i++;
            if (i < n && (s.charAt(i) == '-' || s.charAt(i) == '+')) {
                i++;
            }
            boolean digit = false;
            while (i < n && Character.isDigit(s.charAt(i))) {
                i++;
                digit = true;
            }
            if (!digit) {
                i = save;
            }
        }
        try {
            return Double.parseDouble(s.substring(start, i));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static int skipNum(String s, int i) {
        int n = s.length();
        if (i < n && (s.charAt(i) == '-' || s.charAt(i) == '+')) {
            i++;
        }
        while (i < n && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) {
            i++;
        }
        if (i < n && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
            int save = i;
            i++;
            if (i < n && (s.charAt(i) == '-' || s.charAt(i) == '+')) {
                i++;
            }
            boolean digit = false;
            while (i < n && Character.isDigit(s.charAt(i))) {
                i++;
                digit = true;
            }
            if (!digit) {
                i = save;
            }
        }
        return i;
    }
}
