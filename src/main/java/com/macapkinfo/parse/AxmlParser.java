package com.macapkinfo.parse;

import com.macapkinfo.util.Binary;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Stack;

/** 解析 Android 二进制 XML（AXML），并兼容明文 XML 形式的 AndroidManifest.xml。 */
public final class AxmlParser {

    public static final int TYPE_NULL = 0x00;
    public static final int TYPE_REFERENCE = 0x01;
    public static final int TYPE_ATTRIBUTE = 0x02;
    public static final int TYPE_STRING = 0x03;
    public static final int TYPE_INT_DEC = 0x10;
    public static final int TYPE_INT_HEX = 0x11;
    public static final int TYPE_INT_BOOLEAN = 0x12;

    private static final int RES_XML_TYPE = 0x0003;
    private static final int RES_STRING_POOL_TYPE = 0x0001;
    private static final int RES_XML_RESOURCE_MAP_TYPE = 0x0180;
    private static final int RES_XML_START_ELEMENT_TYPE = 0x0102;
    private static final int RES_XML_END_ELEMENT_TYPE = 0x0103;
    private static final int RES_XML_CDATA_TYPE = 0x0104;

    public final List<String> strings = new ArrayList<String>();
    public final List<Integer> resourceIds = new ArrayList<Integer>();
    public final List<Node> flat = new ArrayList<Node>();
    public Node root;

    private AxmlParser() {
    }

    public static final class Attr {
        public String ns = "";
        public String name = "";
        public String raw = "";
        public int type;
        public int data;
        public String value = "";
        public String resolved = "";

        public boolean isReference() {
            return type == TYPE_REFERENCE && data != 0;
        }
    }

    public static final class Node {
        public String ns = "";
        public String name = "";
        public String text = "";
        public int line;
        public final LinkedHashMap<String, Attr> attrs = new LinkedHashMap<String, Attr>();
        public final List<Node> children = new ArrayList<Node>();
        public Node parent;

        public Attr attr(String name) {
            return attrs.get(name);
        }

        public String val(String name) {
            Attr a = attrs.get(name);
            if (a == null) {
                return null;
            }
            return a.resolved.length() > 0 ? a.resolved : a.value;
        }

        public int ref(String name) {
            Attr a = attrs.get(name);
            return a != null && a.isReference() ? a.data : 0;
        }

        public Node child(String name) {
            for (Node c : children) {
                if (c.name.equals(name)) {
                    return c;
                }
            }
            return null;
        }

        public List<Node> children(String name) {
            List<Node> out = new ArrayList<Node>();
            for (Node c : children) {
                if (c.name.equals(name)) {
                    out.add(c);
                }
            }
            return out;
        }

        public List<Node> descendants(String name) {
            List<Node> out = new ArrayList<Node>();
            collect(name, out);
            return out;
        }

        private void collect(String name, List<Node> out) {
            for (Node c : children) {
                if (c.name.equals(name)) {
                    out.add(c);
                }
                c.collect(name, out);
            }
        }
    }

    public String str(int index) {
        if (index < 0 || index >= strings.size()) {
            return "";
        }
        return strings.get(index);
    }

    /** 自动识别二进制 AXML / 明文 XML。 */
    public static AxmlParser parseAny(byte[] data) throws IOException {
        if (data.length >= 2 && (data[0] & 0xFF) == 0x03 && (data[1] & 0xFF) == 0x00) {
            return parse(data);
        }
        if (data.length > 0 && (data[0] == '<' || (data[0] & 0xFF) == 0xEF)) {
            return parsePlainXml(data);
        }
        throw new IOException("AndroidManifest.xml 既不是二进制 AXML 也不是明文 XML（AAB 使用 Protobuf 格式）");
    }

    public static AxmlParser parse(byte[] b) throws IOException {
        if (b.length < 8 || Binary.u16(b, 0) != RES_XML_TYPE) {
            throw new IOException("不是二进制 AndroidManifest.xml");
        }
        AxmlParser p = new AxmlParser();
        int limit = Math.min(b.length, Math.max(8, Binary.u32(b, 4)));
        int pos = Binary.u16(b, 2);
        if (pos < 8 || pos > limit) {
            pos = 8;
        }
        Stack<Node> stack = new Stack<Node>();
        while (pos + 8 <= limit) {
            int type = Binary.u16(b, pos);
            int headerSize = Binary.u16(b, pos + 2);
            int chunkSize = Binary.u32(b, pos + 4);
            if (chunkSize < 8 || headerSize < 8 || pos + chunkSize > limit) {
                break;
            }
            int end = pos + chunkSize;
            switch (type) {
                case RES_STRING_POOL_TYPE:
                    Binary.StringPool pool = Binary.stringPool(b, pos);
                    p.strings.addAll(pool.strings);
                    break;
                case RES_XML_RESOURCE_MAP_TYPE:
                    int count = (chunkSize - headerSize) / 4;
                    for (int i = 0; i < count; i++) {
                        p.resourceIds.add(Integer.valueOf(Binary.u32(b, pos + headerSize + i * 4)));
                    }
                    break;
                case RES_XML_START_ELEMENT_TYPE:
                    Node n = p.readStartElement(b, pos, headerSize, end);
                    if (stack.isEmpty()) {
                        if (p.root == null) {
                            p.root = n;
                        }
                    } else {
                        n.parent = stack.peek();
                        stack.peek().children.add(n);
                    }
                    stack.push(n);
                    p.flat.add(n);
                    break;
                case RES_XML_END_ELEMENT_TYPE:
                    if (!stack.isEmpty()) {
                        stack.pop();
                    }
                    break;
                case RES_XML_CDATA_TYPE:
                    if (!stack.isEmpty() && pos + headerSize + 4 <= end) {
                        int dataIdx = Binary.u32(b, pos + headerSize);
                        stack.peek().text += p.str(dataIdx);
                    }
                    break;
                default:
                    break;
            }
            pos = end;
        }
        if (p.root == null) {
            throw new IOException("AXML 中没有找到根元素");
        }
        return p;
    }

    private Node readStartElement(byte[] b, int pos, int headerSize, int end) {
        Node n = new Node();
        int ext = pos + headerSize;
        if (ext + 16 > end) {
            return n;
        }
        n.line = Binary.u32(b, pos + 8);
        n.ns = str(Binary.u32(b, ext));
        n.name = str(Binary.u32(b, ext + 4));
        int attrStart = Binary.u16(b, ext + 8);
        int attrSize = Binary.u16(b, ext + 10);
        int attrCount = Binary.u16(b, ext + 12);
        if (attrStart == 0) {
            attrStart = 20;
        }
        if (attrSize < 20) {
            attrSize = 20;
        }
        int base = ext + attrStart;
        for (int i = 0; i < attrCount; i++) {
            int a = base + i * attrSize;
            if (a + 20 > end || a + 20 > b.length) {
                break;
            }
            Attr at = new Attr();
            at.ns = str(Binary.u32(b, a));
            at.name = str(Binary.u32(b, a + 4));
            int rawIdx = Binary.u32(b, a + 8);
            at.type = Binary.u8(b, a + 15);
            at.data = Binary.u32(b, a + 16);
            if (rawIdx != -1) {
                at.raw = str(rawIdx);
            }
            at.value = decode(at, rawIdx);
            if (at.name.length() > 0) {
                n.attrs.put(at.name, at);
            }
        }
        return n;
    }

    private String decode(Attr a, int rawIdx) {
        if (rawIdx != -1 && a.raw.length() > 0) {
            return a.raw;
        }
        switch (a.type) {
            case TYPE_NULL:
                return "@null";
            case TYPE_REFERENCE:
                return "@0x" + Binary.hex(a.data);
            case TYPE_ATTRIBUTE:
                return "?0x" + Binary.hex(a.data);
            case TYPE_STRING:
                return str(a.data);
            case TYPE_INT_DEC:
                return Integer.toString(a.data);
            case TYPE_INT_HEX:
                return "0x" + Integer.toHexString(a.data);
            case TYPE_INT_BOOLEAN:
                return a.data != 0 ? "true" : "false";
            case 0x04: // float
                return Float.toString(Float.intBitsToFloat(a.data));
            case 0x1c:
            case 0x1d:
            case 0x1e:
            case 0x1f:
                return "#" + String.format("%08x", a.data);
            default:
                return "0x" + Integer.toHexString(a.data);
        }
    }

    /** 明文 XML（源码目录中的 AndroidManifest.xml）。 */
    public static AxmlParser parsePlainXml(byte[] data) throws IOException {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(false);
            trySet(f, XMLConstants.FEATURE_SECURE_PROCESSING, true);
            trySet(f, "http://apache.org/xml/features/disallow-doctype-decl", true);
            trySet(f, "http://xml.org/sax/features/external-general-entities", false);
            trySet(f, "http://xml.org/sax/features/external-parameter-entities", false);
            DocumentBuilder builder = f.newDocumentBuilder();
            org.w3c.dom.Document doc = builder.parse(new ByteArrayInputStream(data));
            AxmlParser p = new AxmlParser();
            p.root = fromElement(doc.getDocumentElement());
            p.flatten(p.root);
            return p;
        } catch (Exception e) {
            throw new IOException("明文 XML 解析失败: " + e.getMessage(), e);
        }
    }

    private static void trySet(DocumentBuilderFactory f, String name, boolean value) {
        try {
            f.setFeature(name, value);
        } catch (Exception ignored) {
            // 不同 JDK 的 XML 实现支持程度不同，忽略
        }
    }

    private static String localName(String s) {
        int c = s.indexOf(':');
        return c >= 0 ? s.substring(c + 1) : s;
    }

    private static Node fromElement(org.w3c.dom.Element e) {
        Node n = new Node();
        n.name = localName(e.getTagName());
        org.w3c.dom.NamedNodeMap map = e.getAttributes();
        for (int i = 0; i < map.getLength(); i++) {
            org.w3c.dom.Node a = map.item(i);
            String key = localName(a.getNodeName());
            if (key.equals("xmlns") || key.startsWith("xmlns:")) {
                continue;
            }
            if (!n.attrs.containsKey(key)) {
                Attr at = new Attr();
                at.name = key;
                at.value = a.getNodeValue();
                at.type = TYPE_STRING;
                n.attrs.put(key, at);
            }
        }
        org.w3c.dom.NodeList children = e.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            org.w3c.dom.Node c = children.item(i);
            if (c instanceof org.w3c.dom.Element) {
                Node child = fromElement((org.w3c.dom.Element) c);
                child.parent = n;
                n.children.add(child);
            } else if (c.getNodeType() == org.w3c.dom.Node.TEXT_NODE) {
                n.text += c.getNodeValue();
            }
        }
        return n;
    }

    private void flatten(Node n) {
        flat.add(n);
        for (Node c : n.children) {
            flatten(c);
        }
    }
}
