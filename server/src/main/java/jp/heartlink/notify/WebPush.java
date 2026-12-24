package jp.heartlink.notify;

import jp.heartlink.common.AppProps;
import jp.heartlink.common.Crypto;
import jp.heartlink.common.Json;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.*;
import java.security.spec.*;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;

/** Web Push：VAPID 签名（RFC 8292）+ aes128gcm 内容加密（RFC 8291），只用 JDK 自带的加密库。 */
@Component
public class WebPush {
    private static final Base64.Encoder E = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder D = Base64.getUrlDecoder();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final AppProps.Push cfg;

    public WebPush(AppProps p) { this.cfg = p.push(); }

    public boolean enabled() { return cfg.publicKey() != null && !cfg.publicKey().isBlank(); }
    public String publicKey() { return enabled() ? cfg.publicKey() : null; }

    /** 返回 HTTP 状态码；404/410 表示订阅已失效，应删除。 */
    public int send(String endpoint, String p256dh, String auth, String payload) throws Exception {
        byte[] body = encrypt(payload.getBytes(StandardCharsets.UTF_8), D.decode(p256dh), D.decode(auth), newPair(), Crypto.bytes(16));
        URI u = URI.create(endpoint);
        var q = HttpRequest.newBuilder(u).timeout(Duration.ofSeconds(10))
            .header("TTL", "86400").header("Content-Encoding", "aes128gcm").header("Content-Type", "application/octet-stream")
            .header("Authorization", "vapid t=" + jwt(u.getScheme() + "://" + u.getAuthority()) + ", k=" + cfg.publicKey())
            .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
        return http.send(q, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private String jwt(String aud) throws GeneralSecurityException {
        String h = E.encodeToString("{\"typ\":\"JWT\",\"alg\":\"ES256\"}".getBytes());
        String c = E.encodeToString(Json.str(Json.map("aud", aud, "exp", System.currentTimeMillis() / 1000 + 12 * 3600, "sub", cfg.subject())).getBytes(StandardCharsets.UTF_8));
        Signature s = Signature.getInstance("SHA256withECDSAinP1363Format");
        s.initSign(privateKey(D.decode(cfg.privateKey())));
        s.update((h + "." + c).getBytes());
        return h + "." + c + "." + E.encodeToString(s.sign());
    }

    static ECParameterSpec p256() throws GeneralSecurityException {
        AlgorithmParameters a = AlgorithmParameters.getInstance("EC");
        a.init(new ECGenParameterSpec("secp256r1"));
        return a.getParameterSpec(ECParameterSpec.class);
    }
    public static KeyPair newPair() throws GeneralSecurityException {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }
    static PrivateKey privateKey(byte[] d) throws GeneralSecurityException { return KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(new BigInteger(1, d), p256())); }
    static ECPublicKey publicKey(byte[] raw) throws GeneralSecurityException {
        return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(
            new ECPoint(new BigInteger(1, Arrays.copyOfRange(raw, 1, 33)), new BigInteger(1, Arrays.copyOfRange(raw, 33, 65))), p256()));
    }
    private static byte[] fix(BigInteger n) {
        byte[] b = n.toByteArray(), o = new byte[32];
        int len = Math.min(b.length, 32);
        System.arraycopy(b, b.length - len, o, 32 - len, len);
        return o;
    }
    public static byte[] raw(ECPublicKey k) { return ByteBuffer.allocate(65).put((byte) 4).put(fix(k.getW().getAffineX())).put(fix(k.getW().getAffineY())).array(); }
    public static byte[] raw(ECPrivateKey k) { return fix(k.getS()); }

    private static byte[] cat(byte[]... a) {
        ByteBuffer b = ByteBuffer.allocate(Arrays.stream(a).mapToInt(x -> x.length).sum());
        for (byte[] x : a) b.put(x);
        return b.array();
    }
    private static byte[] hkdf(byte[] salt, byte[] ikm, byte[] info, int len) { return Arrays.copyOf(Crypto.hmac(Crypto.hmac(salt, ikm), cat(info, new byte[]{1})), len); }

    static byte[] encrypt(byte[] plain, byte[] uaPub, byte[] auth, KeyPair as, byte[] salt) throws GeneralSecurityException {
        byte[] asPub = raw((ECPublicKey) as.getPublic());
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(as.getPrivate());
        ka.doPhase(publicKey(uaPub), true);
        byte[] ikm = hkdf(auth, ka.generateSecret(), cat("WebPush: info\0".getBytes(), uaPub, asPub), 32);
        byte[] key = hkdf(salt, ikm, "Content-Encoding: aes128gcm\0".getBytes(), 16), nonce = hkdf(salt, ikm, "Content-Encoding: nonce\0".getBytes(), 12);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        return cat(salt, ByteBuffer.allocate(4).putInt(4096).array(), new byte[]{65}, asPub, c.doFinal(cat(plain, new byte[]{2})));
    }
}
