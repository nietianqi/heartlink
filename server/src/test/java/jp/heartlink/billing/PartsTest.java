package jp.heartlink.billing;

import jp.heartlink.common.*;
import jp.heartlink.seed.Seed;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.time.LocalDateTime;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

/** 不需要数据库的部分：两步验证、密码、水印、Stripe 通知签名、扣款日。 */
class PartsTest {
    @Test void 两步验证码与RFC6238一致() {
        String secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
        assertEquals("287082", Crypto.totp(secret, 59));
        assertEquals("081804", Crypto.totp(secret, 1111111109L));
        assertEquals("005924", Crypto.totp(secret, 1234567890L));
    }

    @Test void 密码摘要() {
        String h = Crypto.passHash("correct horse");
        assertTrue(Crypto.passOk("correct horse", h));
        assertFalse(Crypto.passOk("wrong", h));
        assertNotEquals(h, Crypto.passHash("correct horse"));
    }

    @Test void 水印压缩后仍能读出会员编号() {
        for (int id : new int[]{1, 12345, 987654321}) {
            BufferedImage im = Images.watermark(Images.fit(Seed.portrait(id % 2 == 0, id % 100), 1080, 1440), id);
            assertEquals(id, Images.readWatermark(Images.decode(Images.jpeg(im, 0.86))));
        }
    }

    @Test void 月底扣款日对齐() {
        LocalDateTime t = LocalDateTime.of(2027, 1, 31, 9, 0);
        LocalDateTime feb = Plans.addMonths(t, 1, 31);
        assertEquals(LocalDateTime.of(2027, 2, 28, 9, 0), feb);
        assertEquals(LocalDateTime.of(2027, 3, 31, 9, 0), Plans.addMonths(feb, 1, 31));
    }

    private final StripeProvider stripe = new StripeProvider(new AppProps("dev", 1, "http://localhost", "http://localhost", "", "", "", "", false, 1, "", null, null, new AppProps.Pay("stripe", "sk_test_unit", "pk_test_unit", "whsec_unit", "prod_unit")));

    private static String sign(String body, String secret) {
        long t = System.currentTimeMillis() / 1000;
        return "t=" + t + ",v1=" + HexFormat.of().formatHex(Crypto.hmac(secret.getBytes(), (t + "." + body).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
    private static String event(String type, String object) {
        return "{\"id\":\"evt_1\",\"object\":\"event\",\"api_version\":\"2020-08-27\",\"type\":\"" + type + "\",\"data\":{\"object\":" + object + "}}";
    }

    @Test void Stripe通知() {
        String pi = event("payment_intent.succeeded", "{\"id\":\"pi_1\",\"object\":\"payment_intent\",\"amount\":600,\"metadata\":{\"order\":\"HL-1\"}}");
        PaymentProvider.Notice n = stripe.parse(pi, sign(pi, "whsec_unit"));
        assertEquals("paid", n.kind());
        assertEquals("HL-1", n.orderNo());
        assertEquals("pi_1", n.paymentId());
        assertThrows(ApiException.class, () -> stripe.parse(pi, sign(pi, "whsec_other")), "签名不对时拒绝");
        assertThrows(ApiException.class, () -> stripe.parse(pi.replace("600", "1"), sign(pi, "whsec_unit")), "内容被改时拒绝");

        String renew = event("invoice.payment_failed", "{\"id\":\"in_1\",\"object\":\"invoice\",\"billing_reason\":\"subscription_cycle\",\"amount_due\":2980,\"parent\":{\"subscription_details\":{\"subscription\":\"sub_1\"}}}");
        PaymentProvider.Notice f = stripe.parse(renew, sign(renew, "whsec_unit"));
        assertEquals("failed", f.kind());
        assertEquals("sub_1", f.subscriptionId());
        String other = event("customer.created", "{\"id\":\"cus_1\",\"object\":\"customer\"}");
        assertNull(stripe.parse(other, sign(other, "whsec_unit")));
    }
}
