import java.security.*;
import java.security.interfaces.*;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;

/** 生成上线用的密钥。用法：java tools/Keys.java。输出只显示在屏幕上，请自己保存到密码管理工具。 */
public class Keys {
    public static void main(String[] a) throws Exception {
        byte[] s = new byte[32];
        new SecureRandom().nextBytes(s);
        System.out.println("APP_SECRET=" + Base64.getEncoder().encodeToString(s));
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair k = g.generateKeyPair();
        var w = ((ECPublicKey) k.getPublic()).getW();
        byte[] pub = new byte[65];
        pub[0] = 4;
        put(w.getAffineX().toByteArray(), pub, 1);
        put(w.getAffineY().toByteArray(), pub, 33);
        byte[] prv = new byte[32];
        put(((ECPrivateKey) k.getPrivate()).getS().toByteArray(), prv, 0);
        var u = Base64.getUrlEncoder().withoutPadding();
        System.out.println("VAPID_PUBLIC=" + u.encodeToString(pub));
        System.out.println("VAPID_PRIVATE=" + u.encodeToString(prv));
    }
    static void put(byte[] n, byte[] to, int at) {
        int len = Math.min(32, n.length);
        System.arraycopy(n, n.length - len, to, at + 32 - len, len);
    }
}
