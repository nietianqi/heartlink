package jp.heartlink.common;

import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/** 加密、摘要、随机数。主密钥派生出三把独立的钥匙：字段、证件图像、摘要。 */
@Component
public class Crypto {
    private static final SecureRandom RND = new SecureRandom();
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder D64 = Base64.getUrlDecoder();
    private final byte[] field, idImage, hash;

    public Crypto(AppProps p) {
        byte[] master;
        if (p.secret() == null || p.secret().isBlank()) {
            if (p.prod()) throw new IllegalStateException("生产环境必须设置 APP_SECRET（32 字节随机数的 base64）");
            LoggerFactory.getLogger(Crypto.class).warn("APP_SECRET 未设置，使用开发用固定密钥，仅限本地开发");
            master = sha256("heartlink-dev-only".getBytes(StandardCharsets.UTF_8));
        } else {
            master = Base64.getDecoder().decode(p.secret());
            if (master.length != 32) throw new IllegalStateException("APP_SECRET 必须是 32 字节的 base64");
        }
        field = hmac(master, "field".getBytes());
        idImage = hmac(master, "id-image".getBytes());
        hash = hmac(master, "hash".getBytes());
    }

    static byte[] sha256(byte[] b) {
        try { return MessageDigest.getInstance("SHA-256").digest(b); } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    public static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key, "HmacSHA256"));
            return m.doFinal(data);
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    public String hash(String kind, String value) { return B64.encodeToString(hmac(hash, (kind + ":" + value).getBytes(StandardCharsets.UTF_8))); }

    private static byte[] seal(byte[] key, byte[] plain) {
        try {
            byte[] iv = bytes(12);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(plain), out = Arrays.copyOf(iv, 12 + ct.length);
            System.arraycopy(ct, 0, out, 12, ct.length);
            return out;
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    private static byte[] open(byte[] key, byte[] sealed) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, sealed, 0, 12));
            return c.doFinal(sealed, 12, sealed.length - 12);
        } catch (GeneralSecurityException e) { throw new IllegalStateException("解密失败", e); }
    }

    public String enc(String s) { return s == null ? null : B64.encodeToString(seal(field, s.getBytes(StandardCharsets.UTF_8))); }
    public String dec(String s) { return s == null ? null : new String(open(field, D64.decode(s)), StandardCharsets.UTF_8); }
    public byte[] encFile(byte[] b, boolean idDoc) { return seal(idDoc ? idImage : field, b); }
    public byte[] decFile(byte[] b, boolean idDoc) { return open(idDoc ? idImage : field, b); }

    public static byte[] bytes(int n) { byte[] b = new byte[n]; RND.nextBytes(b); return b; }
    public static String token() { return B64.encodeToString(bytes(32)); }
    public static String hex(int n) { return java.util.HexFormat.of().formatHex(bytes(n)); }
    public static int random(int below) { return RND.nextInt(below); }
    public static String digits(int n) { StringBuilder b = new StringBuilder(); for (int i = 0; i < n; i++) b.append(RND.nextInt(10)); return b.toString(); }

    // ---- 后台账号密码与两步验证
    public static String passHash(String pass) {
        byte[] salt = bytes(16);
        return "pbkdf2$" + B64.encodeToString(salt) + "$" + B64.encodeToString(pbkdf2(pass, salt));
    }

    public static boolean passOk(String pass, String stored) {
        String[] p = stored.split("\\$");
        return MessageDigest.isEqual(pbkdf2(pass, D64.decode(p[1])), D64.decode(p[2]));
    }

    private static byte[] pbkdf2(String pass, byte[] salt) {
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(new PBEKeySpec(pass.toCharArray(), salt, 210_000, 256)).getEncoded();
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    private static final String B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    public static String totpSecret() {
        StringBuilder b = new StringBuilder();
        for (byte x : bytes(32)) b.append(B32.charAt(x & 31));
        return b.toString();
    }

    public static String totp(String secret, long epochSeconds) {
        byte[] key = new byte[secret.length() * 5 / 8];
        int buf = 0, bits = 0, n = 0;
        for (char c : secret.toCharArray()) {
            buf = buf << 5 | B32.indexOf(c);
            bits += 5;
            if (bits >= 8) { key[n++] = (byte) (buf >> (bits - 8)); bits -= 8; }
        }
        try {
            Mac m = Mac.getInstance("HmacSHA1");
            m.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] h = m.doFinal(java.nio.ByteBuffer.allocate(8).putLong(epochSeconds / 30).array());
            int o = h[h.length - 1] & 15;
            int v = (h[o] & 0x7f) << 24 | (h[o + 1] & 0xff) << 16 | (h[o + 2] & 0xff) << 8 | (h[o + 3] & 0xff);
            return String.format("%06d", v % 1_000_000);
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    public static boolean totpOk(String secret, String code) {
        long t = System.currentTimeMillis() / 1000;
        for (int d = -1; d <= 1; d++) if (totp(secret, t + d * 30L).equals(code)) return true;
        return false;
    }
}
