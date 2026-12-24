package jp.heartlink.billing;

import jp.heartlink.common.*;

import java.time.LocalDateTime;

/** 模拟支付：只用于开发和测试，不会真正扣款。卡片：4242 正常、0002 拒付、0341 首次成功但续费失败。 */
public class MockProvider implements PaymentProvider {
    private final Db db;
    private final AppProps props;
    public MockProvider(Db db, AppProps props) {
        if (props.prod()) throw new IllegalStateException("生产环境不能使用模拟支付，请设置 PAY_PROVIDER=stripe");
        this.db = db;
        this.props = props;
    }

    @Override public String name() { return "mock"; }
    @Override public Setup startSetup(long userId, String customerId, String returnUrl) {
        String id = "mock_cs_" + Crypto.hex(8);
        return new Setup(id, "/dev/card?setup=" + id);
    }
    /** 开发页面选好测试卡后，把卡号后 4 位记在 return_to 前面。 */
    @Override public Card finishSetup(String setupId) {
        Row r = db.one("select return_to from card_setups where id=?", setupId);
        String s = r == null ? "" : r.str("returnTo");
        if (!s.startsWith("card:")) return null;
        String last4 = s.substring(5, 9);
        return new Card("mock_cus", "mock_pm_" + last4, "Visa（测试）", last4);
    }
    private static Result charge(Card c, boolean renewal, String sub) {
        String m = c.methodId();
        if (m.endsWith("0002") || renewal && m.endsWith("0341")) return Result.failed("发卡行拒绝了这笔付款，请换一张卡或联系发卡行");
        return Result.paid("mock_pi_" + Crypto.hex(10), sub);
    }
    @Override public Result subscribe(Card card, String plan, int price, String orderNo) { return charge(card, false, "mock_sub_" + Crypto.hex(8)); }
    @Override public Result payOnce(Card card, int amount, String title, String orderNo) { return charge(card, title.startsWith("renew"), null); }
    @Override public Result check(String paymentId, String subscriptionId) { return paymentId == null ? Result.failed("没有找到付款记录") : Result.paid(paymentId, subscriptionId); }
    @Override public void changePrice(String subscriptionId, String plan, int price) {}
    @Override public void setAutoRenew(String subscriptionId, boolean on) {}
    @Override public void cancelNow(String subscriptionId) {}
    @Override public void pause(String subscriptionId) {}
    @Override public void unpause(String subscriptionId, LocalDateTime nextCharge) {}
    @Override public Result retry(String subscriptionId, Card card, int amount, String orderNo) { return charge(card, true, subscriptionId); }
    @Override public Result renewal(String subscriptionId, LocalDateTime periodEnd) { return new Result("none", null, null, null, null); }
    @Override public boolean autoCharges() { return false; }
    @Override public String refund(String paymentId, int amount, String key) { return "mock_re_" + Crypto.hex(8); }
}
