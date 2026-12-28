package jp.heartlink.billing;

import jp.heartlink.auth.*;
import jp.heartlink.common.*;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api")
public class BillingController {
    private final Billing billing;
    private final PaymentProvider pay;
    private final Db db;
    private final Plans plans;
    private final AppProps props;

    public BillingController(Billing billing, PaymentProvider pay, Db db, Plans plans, AppProps props) { this.billing = billing; this.pay = pay; this.db = db; this.plans = plans; this.props = props; }

    private static Map<String, Object> card(PaymentProvider.Card c) { return c == null ? null : Json.map("brand", c.brand(), "last4", c.last4()); }
    private static Billing.Want want(Body b) {
        return new Billing.Want(b.oneOf("item", "VIP", "SVIP", "SUPER", "MM", "SINGLE", "EVENT", "MARRY"), b.has("months") ? b.num("months", "月数", 1, 6, true) : 1, b.has("qty") ? b.num("qty", "数量", 1, 100, true) : 1,
            b.has("contractId") ? (Long) b.id("contractId") : b.has("ref") ? (Long) b.id("ref") : null);
    }

    /** 会员管理：当前套餐、下次扣款日、订单。 */
    @GetMapping("/membership")
    public Object membership(Member me) {
        Row s = db.one("select id,plan,status,price,months,period_start,period_end,auto_renew,next_plan,next_months,left_at,grace_until from subscriptions where user_id=? and plan in ('VIP','SVIP') and status in ('active','grace') order by id desc limit 1", me.id());
        return Json.map("sub", s, "plan", plans.summary(me.id()), "card", card(billing.card(me.id())), "leave", billing.leaving(me.id()),
            "orders", db.list("select id,no,item,amount,status,paid_at,created_at,method_label,failure,refunded_amount from orders where user_id=? and status<>'pending' order by id desc limit 50", me.id()));
    }

    @PostMapping("/checkout/preview")
    public Object preview(Member me, @RequestBody Body b) {
        me.needBrowse();
        Billing.Quote q = billing.quote(me.id(), want(b));
        return Json.map("kind", q.kind(), "title", q.item(), "amount", q.amount(), "terms", q.terms(), "card", card(billing.card(me.id())));
    }

    @PostMapping("/checkout/pay")
    public Object pay(Member me, @RequestBody Body b) {
        me.needBrowse();
        ApiException.check(b.flag("agree"), "请先确认并同意《会员服务条款》");
        return billing.checkout(me.r, want(b), b.num("amount", "金额", 0, 10_000_000, true), b.text("requestKey", "请求编号", 64, true));
    }

    @PostMapping("/checkout/confirm") public Object confirm(Member me, @RequestBody Body b) { return billing.confirm(me.id(), b.id("orderId")); }

    @PostMapping("/card/setup") public Object setup(Member me) { var s = billing.startSetup(me.id(), props.baseUrl()); return Json.map("id", s.id(), "url", s.url()); }
    @PostMapping("/card/finish") public Object finish(Member me, @RequestBody Body b) { return billing.saveCard(me.id(), b.text("setup", "编号", 100, true)); }
    /** 只在模拟支付时可用：开发者选择一张测试卡。 */
    @PostMapping("/card/mock")
    public Object mock(Member me, @RequestBody Body b) {
        if (!pay.name().equals("mock")) throw ApiException.notFound();
        db.exec("update card_setups set return_to=concat('card:',?) where id=? and user_id=?", b.oneOf("last4", "4242", "0002", "0341"), b.text("setup", "编号", 100, true), me.id());
        return Json.map("ok", true);
    }

    @PostMapping("/membership/cancel") public Object cancel(Member me) { billing.cancel(me.id()); return membership(me); }
    @PostMapping("/membership/resume") public Object resume(Member me) { billing.resume(me.id()); return membership(me); }
    @PostMapping("/membership/downgrade") public Object downgrade(Member me, @RequestBody Body b) { billing.downgrade(me.id(), b.oneOf("to", "VIP", "SVIP")); return membership(me); }

    @PostMapping("/membership/months") public Object months(Member me, @RequestBody Body b) { billing.changeMonths(me.id(), b.num("months", "月数", 1, 6, true)); return membership(me); }
    /** 找到对象，提前结束 3 个月、6 个月会员。refund 是会员在确认画面看到的退款金额。 */
    @PostMapping("/membership/leave") public Object leave(Member me, @RequestBody Body b) { billing.leave(me.id(), b.num("refund", "退款金额", 1, 10_000_000, true)); return membership(me); }

    @GetMapping("/orders/{id}/receipt")
    public Object receipt(Member me, @PathVariable long id) {
        Row o = db.one("select * from orders where id=? and user_id=? and paid_at is not null", id, me.id());
        if (o == null) throw ApiException.notFound();
        return Json.map("text", billing.receiptText(o));
    }

    @Open @PostMapping("/pay/stripe/webhook")
    public Object webhook(@RequestBody String payload, @RequestHeader("Stripe-Signature") String sig) {
        if (!(pay instanceof StripeProvider s)) throw ApiException.notFound();
        PaymentProvider.Notice n = s.parse(payload, sig);
        if (n != null) billing.notice(n);
        return Json.map("received", true);
    }
}
