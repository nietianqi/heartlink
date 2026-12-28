package jp.heartlink.billing;

import jp.heartlink.common.*;

import java.time.LocalDateTime;
import java.util.*;

/** 测试用的支付服务：平时和模拟支付一样，另外可以模拟 Stripe 的自动续费、断线、没有回复。 */
public class FakeStripe extends MockProvider {
    /** auto：由服务商按期扣款；down：所有请求都失败；lose：付款请求没有回复，before 没有送到，after 已经扣款。 */
    public boolean auto, down;
    public String lose;
    public final Set<String> broken = new HashSet<>();
    public final Map<String, Target> remote = new LinkedHashMap<>();
    public final Map<String, Integer> refunds = new LinkedHashMap<>();
    public final Set<String> canceled = new HashSet<>();
    public Result renewal = NONE;
    private final Map<String, Result> orders = new HashMap<>();

    public FakeStripe(Db db, AppProps props) { super(db, props); }

    public void reset() { auto = down = false; lose = null; broken.clear(); remote.clear(); refunds.clear(); canceled.clear(); orders.clear(); renewal = NONE; }
    private void up() { if (down) throw new ApiException(502, "payment_provider", "支付服务暂时不可用，请稍后再试"); }
    private Result reply(String orderNo, java.util.function.Supplier<Result> f) {
        if ("before".equals(lose)) throw new ApiException(502, "payment_provider", "支付服务暂时不可用，请稍后再试");
        Result r = f.get();
        orders.put(orderNo, r);
        if ("after".equals(lose)) throw new ApiException(502, "payment_provider", "支付服务暂时不可用，请稍后再试");
        return r;
    }

    @Override public Result subscribe(Card c, String plan, int months, int price, String no) { return reply(no, () -> super.subscribe(c, plan, months, price, no)); }
    @Override public Result payOnce(Card c, int amount, String title, String no) {
        if (broken.contains(c.last4())) throw new IllegalStateException("测试：这张卡让程序出错");
        return reply(no, () -> super.payOnce(c, amount, title, no));
    }
    @Override public Result find(Card c, boolean sub, String no) { up(); return orders.getOrDefault(no, NONE); }
    @Override public void sync(Target t) { up(); remote.put(t.subscriptionId(), t); }
    @Override public void cancelNow(String sub) { up(); canceled.add(sub); }
    @Override public Result renewal(String sub, LocalDateTime end) { return renewal; }
    @Override public boolean autoCharges() { return auto; }
    @Override public String refund(String payment, int amount, String key) { up(); refunds.merge(payment, amount, Integer::sum); return super.refund(payment, amount, key); }
}
