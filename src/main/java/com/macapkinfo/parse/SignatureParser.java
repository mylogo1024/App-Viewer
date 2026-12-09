package com.macapkinfo.parse;

import com.macapkinfo.model.ApkInfo;
import com.macapkinfo.util.Binary;
import com.macapkinfo.util.Digests;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.DSAPublicKey;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.PublicKey;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** v1(JAR) + v2/v3/v3.1(APK Signing Block) + v4(.idsig) 证书与指纹解析。 */
public final class SignatureParser {

    private SignatureParser() {
    }

    public static void parseAll(ApkInfo info, File apk, ZipFile zip, SigningBlock.Result block) {
        parseV1(info, zip);
        parseBlock(info, block);
        detectV4(info, apk);
        finish(info, block);
    }

    // ------------------------------------------------------------------ v1
    private static void parseV1(ApkInfo info, ZipFile zip) {
        List<String> sigFiles = new ArrayList<String>();
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            String n = e.getName();
            String up = n.toUpperCase(Locale.ROOT);
            if (up.startsWith("META-INF/") && !e.isDirectory()) {
                info.signing.metaInf.add(n);
                if (up.endsWith(".RSA") || up.endsWith(".DSA") || up.endsWith(".EC")) {
                    sigFiles.add(n);
                }
            }
        }
        info.signing.v1 = !sigFiles.isEmpty();
        for (String name : sigFiles) {
            ZipEntry e = zip.getEntry(name);
            if (e == null || e.getSize() > 8L * 1024 * 1024) {
                continue;
            }
            ApkInfo.Signer signer = new ApkInfo.Signer();
            signer.scheme = "v1 (JAR 签名)";
            signer.source = name;
            byte[] data = readEntry(zip, e);
            if (data == null) {
                continue;
            }
            List<X509Certificate> certs = certificates(data);
            for (X509Certificate c : certs) {
                signer.certs.add(toCert(c, name));
            }
            if (!signer.certs.isEmpty()) {
                info.signing.signers.add(signer);
            } else {
                info.notes.add("META-INF/" + name + " 中未能解析出 X.509 证书");
            }
        }
    }

    static List<X509Certificate> certificates(byte[] pkcs7OrDer) {
        List<X509Certificate> out = new ArrayList<X509Certificate>();
        try {
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            Collection<? extends Certificate> col = cf.generateCertificates(new ByteArrayInputStream(pkcs7OrDer));
            for (Certificate c : col) {
                if (c instanceof X509Certificate) {
                    out.add((X509Certificate) c);
                }
            }
        } catch (Exception ignored) {
            // 有些 .RSA 直接是单个 DER 证书
        }
        if (out.isEmpty()) {
            try {
                CertificateFactory cf = CertificateFactory.getInstance("X.509");
                Certificate c = cf.generateCertificate(new ByteArrayInputStream(pkcs7OrDer));
                if (c instanceof X509Certificate) {
                    out.add((X509Certificate) c);
                }
            } catch (Exception ignored) {
                // 不是 X.509 证书
            }
        }
        return out;
    }

    static ApkInfo.Cert toCert(X509Certificate x, String source) {
        ApkInfo.Cert c = new ApkInfo.Cert();
        byte[] enc;
        try {
            enc = x.getEncoded();
        } catch (Exception e) {
            enc = new byte[0];
        }
        c.md5 = Digests.md5(enc);
        c.sha1 = Digests.sha1(enc);
        c.sha256 = Digests.sha256(enc);
        c.subject = x.getSubjectX500Principal().getName();
        c.issuer = x.getIssuerX500Principal().getName();
        try {
            c.serial = x.getSerialNumber().toString(16).toUpperCase(Locale.ROOT);
        } catch (Exception e) {
            c.serial = "";
        }
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        c.notBefore = fmt.format(x.getNotBefore()) + " UTC";
        c.notAfter = fmt.format(x.getNotAfter()) + " UTC";
        c.sigAlg = x.getSigAlgName();
        c.version = "v" + x.getVersion();
        PublicKey pk = x.getPublicKey();
        if (pk != null) {
            int bits = -1;
            try {
                if (pk instanceof RSAPublicKey) {
                    bits = ((RSAPublicKey) pk).getModulus().bitLength();
                } else if (pk instanceof ECPublicKey) {
                    bits = ((ECPublicKey) pk).getParams().getCurve().getField().getFieldSize();
                } else if (pk instanceof DSAPublicKey) {
                    bits = ((DSAPublicKey) pk).getParams().getP().bitLength();
                }
            } catch (Exception ignored) {
                // 忽略
            }
            c.pubKey = pk.getAlgorithm() + (bits > 0 ? " / " + bits + " bit" : "");
        }
        c.source = source;
        return c;
    }

    // --------------------------------------------------- v2 / v3 / v3.1
    private static void parseBlock(ApkInfo info, SigningBlock.Result block) {
        if (block == null || !block.present) {
            return;
        }
        info.signing.signingBlockOffset = block.blockOffset;
        info.signing.centralDirOffset = block.centralDirOffset;
        for (Long id : block.ids()) {
            info.signing.blockIds.add("0x" + Long.toHexString(id.longValue()) + " — " + SigningBlock.nameOf(id.longValue()));
        }
        byte[] v2 = block.value(SigningBlock.V2);
        byte[] v3 = block.value(SigningBlock.V3);
        byte[] v31 = block.value(SigningBlock.V31);
        if (v2 != null) {
            info.signing.v2 = true;
            parseSigners(info, v2, "v2", "APK Signing Block 0x7109871a", false);
        }
        if (v3 != null) {
            info.signing.v3 = true;
            parseSigners(info, v3, "v3", "APK Signing Block 0xf05368c0", true);
        }
        if (v31 != null) {
            info.signing.v31 = true;
            parseSigners(info, v31, "v3.1", "APK Signing Block 0x1b93ad61", true);
        }
    }

    private static void parseSigners(ApkInfo info, byte[] value, String scheme, String source, boolean hasSdkRange) {
        try {
            Reader outer = new Reader(value);
            byte[] seq = outer.lp();
            Reader s = new Reader(seq);
            while (s.remaining() >= 4) {
                byte[] signerBytes = s.lp();
                if (signerBytes.length < 8) {
                    break;
                }
                ApkInfo.Signer signer = new ApkInfo.Signer();
                signer.scheme = scheme;
                signer.source = source;
                Reader sr = new Reader(signerBytes);
                byte[] signedData = sr.lp();
                if (hasSdkRange && sr.remaining() >= 8) {
                    signer.minSdk = sr.u32();
                    signer.maxSdk = sr.u32();
                }
                Reader sd = new Reader(signedData);
                sd.lp(); // digests
                byte[] certSeq = sd.lp();
                byte[] attrs = sd.lp();
                Reader cs = new Reader(certSeq);
                while (cs.remaining() >= 4) {
                    byte[] der = cs.lp();
                    if (der.length == 0) {
                        break;
                    }
                    List<X509Certificate> cc = certificates(der);
                    if (!cc.isEmpty()) {
                        signer.certs.add(toCert(cc.get(0), source));
                    }
                }
                inspectAttributes(info, attrs, scheme);
                if (!signer.certs.isEmpty()) {
                    info.signing.signers.add(signer);
                }
            }
        } catch (Exception e) {
            info.notes.add(scheme + " 签名者结构解析不完整: " + e.getMessage());
        }
    }

    private static void inspectAttributes(ApkInfo info, byte[] attrs, String scheme) {
        try {
            Reader a = new Reader(attrs);
            while (a.remaining() >= 8) {
                int len = a.u32();
                if (len < 4 || len > a.remaining()) {
                    break;
                }
                int id = a.u32();
                long uid = Binary.unsigned(id);
                if (uid == SigningBlock.PROOF_OF_ROTATION_ATTR) {
                    info.signing.details.add(scheme + " 包含签名密钥轮换历史 (Proof-of-rotation struct)");
                } else if (uid == SigningBlock.STRIPPING_PROTECTION_ATTR) {
                    info.signing.details.add(scheme + " 包含剥离保护属性 (STRIPPING_PROTECTION)");
                }
                a.skip(len - 4);
            }
        } catch (Exception ignored) {
            // 属性为可选信息
        }
    }

    // ------------------------------------------------------------------ v4
    private static void detectV4(ApkInfo info, File apk) {
        String path = apk.getAbsolutePath();
        List<File> candidates = new ArrayList<File>();
        candidates.add(new File(path + ".idsig"));
        if (path.toLowerCase(Locale.ROOT).endsWith(".apk")) {
            candidates.add(new File(path.substring(0, path.length() - 4) + ".idsig"));
        }
        candidates.add(new File(apk.getParentFile(), apk.getName() + ".idsig"));
        for (File f : candidates) {
            if (f.isFile() && f.length() > 0) {
                info.signing.v4 = true;
                info.signing.v4Evidence = f.getAbsolutePath() + " (" + Digests.humanSize(f.length()) + ")";
                break;
            }
        }
    }

    // --------------------------------------------------------------- summary
    private static void finish(ApkInfo info, SigningBlock.Result block) {
        String v1Evidence = info.signing.v1 ? joinNames(info.signing.metaInf, ".RSA/.DSA/.EC")
                : "未发现 META-INF/*.RSA|*.DSA|*.EC";
        info.schemeRows.add(schemeRow("v1 (JAR 签名)", info.signing.v1, "全版本", v1Evidence));
        info.schemeRows.add(schemeRow("v2", info.signing.v2, "Android 7.0 / API 24",
                info.signing.v2 ? "APK Signing Block 0x7109871a, " + countSigners(info, "v2") + " 个签名者" : "签名块中无 0x7109871a"));
        info.schemeRows.add(schemeRow("v3", info.signing.v3, "Android 9.0 / API 28",
                info.signing.v3 ? "APK Signing Block 0xf05368c0, " + countSigners(info, "v3") + " 个签名者" : "签名块中无 0xf05368c0"));
        info.schemeRows.add(schemeRow("v3.1", info.signing.v31, "Android 13 / API 33",
                info.signing.v31 ? "APK Signing Block 0x1b93ad61, " + countSigners(info, "v3.1") + " 个签名者" : "签名块中无 0x1b93ad61"));
        info.schemeRows.add(schemeRow("v4 (fs-verity)", info.signing.v4, "Android 11 / API 30",
                info.signing.v4 ? "外部 .idsig: " + info.signing.v4Evidence
                        : "未发现同名 .idsig 文件（v4 签名数据独立存放于 APK 之外）"));

        if (block != null) {
            info.signing.details.add(0, "签名块: " + block.message
                    + (block.present ? "，偏移 0x" + Long.toHexString(block.blockOffset)
                    + "，中央目录偏移 0x" + Long.toHexString(block.centralDirOffset) : ""));
        }
        if (!info.signing.metaInf.isEmpty()) {
            info.signing.details.add("META-INF 文件 (" + info.signing.metaInf.size() + "): "
                    + joinAll(info.signing.metaInf));
        }
        if (!info.signing.blockIds.isEmpty()) {
            info.signing.details.add("签名块扩展: " + joinAll(info.signing.blockIds));
        }
        if (info.signing.v31) {
            info.notes.add("v3.1 支持按 Android SDK 版本定向签名与密钥轮换（Android 13+）");
        }

        Set<String> fp = new LinkedHashSet<String>();
        for (ApkInfo.Signer s : info.signing.signers) {
            if (!s.certs.isEmpty()) {
                fp.add(s.certs.get(0).sha256);
            }
        }
        info.signing.details.add("跨方案主证书 SHA-256 去重后共 " + fp.size() + " 个");
        if (fp.size() > 1) {
            info.warnings.add("不同签名方案使用了不同的主证书，请核对是否为官方包（也可能是正常的密钥轮换）");
        }
        if (!info.signing.v1 && !info.signing.v2 && !info.signing.v3 && !info.signing.v31) {
            info.warnings.add("未检测到 v1/v2/v3 签名，该 APK 无法直接安装");
        } else if (info.signing.v1 && !info.signing.v2 && !info.signing.v3 && !info.signing.v31) {
            info.warnings.add("仅使用 v1 (JAR) 签名，存在 Janus 漏洞 (CVE-2017-13156) 风险，且无法防篡改校验整个 APK");
        } else if (!info.signing.v1) {
            info.notes.add("未启用 v1 签名，Android 7.0 (API 24) 以下系统无法安装");
        }
    }

    private static String[] schemeRow(String name, boolean enabled, String minAndroid, String evidence) {
        return new String[]{name, enabled ? "已启用" : "未启用", minAndroid, evidence};
    }

    private static int countSigners(ApkInfo info, String scheme) {
        int n = 0;
        for (ApkInfo.Signer s : info.signing.signers) {
            if (s.scheme.equals(scheme)) {
                n++;
            }
        }
        return n;
    }

    private static String joinNames(List<String> all, String hint) {
        List<String> out = new ArrayList<String>();
        for (String s : all) {
            String up = s.toUpperCase(Locale.ROOT);
            if (up.endsWith(".RSA") || up.endsWith(".DSA") || up.endsWith(".EC") || up.endsWith(".SF")) {
                out.add(s);
            }
        }
        return out.isEmpty() ? hint : joinAll(out);
    }

    private static String joinAll(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(s);
        }
        return sb.toString();
    }

    private static byte[] readEntry(ZipFile zip, ZipEntry e) {
        java.io.InputStream in = null;
        try {
            in = zip.getInputStream(e);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (Exception ex) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /** 读取 uint32 长度前缀的字节串。 */
    private static final class Reader {
        private final byte[] b;
        private int pos;

        Reader(byte[] b) {
            this.b = b;
        }

        int remaining() {
            return b.length - pos;
        }

        int u32() throws IOException {
            if (pos + 4 > b.length) {
                throw new IOException("长度字段越界");
            }
            int v = Binary.u32(b, pos);
            pos += 4;
            return v;
        }

        byte[] lp() throws IOException {
            int len = u32();
            if (len < 0 || len > remaining()) {
                throw new IOException("长度前缀非法: " + len);
            }
            byte[] out = Arrays.copyOfRange(b, pos, pos + len);
            pos += len;
            return out;
        }

        void skip(int n) throws IOException {
            if (n < 0 || n > remaining()) {
                throw new IOException("跳过长度非法: " + n);
            }
            pos += n;
        }
    }
}
