package jp.heartlink.billing;

import jp.heartlink.common.*;
import jp.heartlink.notify.Notifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.*;
import org.springframework.stereotype.Component;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** 购买、开通、续费、宽限期、升级降级、取消、退款。扣款都在数据库事务之外进行，结果用订单状态保证只生效一次。 */
@Component
public class Billing {
    public record ContractPaid(long contractId, long orderId) {}
    static final int GRACE_DAYS = 3;
    private static final DateTimeFormatter YMD = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日"), MD = DateTimeFormatter.ofPattern("M 月 d 日");

    @Configuration
    static class Providers {
        @Bean PaymentProvider paymentProvider(AppProps p, Db db) { return "stripe".equals(p.pay().provider()) ? new StripeProvider(p) : new MockProvider(db, p); }
    }

    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Plans plans;
    private final PaymentProvider pay;
    private final Notifier notifier;
    private final Events events;
    private final ApplicationEventPublisher bus;

    public Billing(Db db, AppClock clock, Cfg cfg, Plans plans, PaymentProvider pay, Notifier notifier, Events events, ApplicationEventPublisher bus) {
        this.db = db; this.clock = clock; this.cfg = cfg; this.plans = plans; this.pay = pay; this.notifier = notifier; this.events = events; this.bus = bus;
    }

    public static String yen(int n) { return String.format("%,d", n); }

    public PaymentProvider.Card card(long userId) {
        Row r = db.one("select * from payment_methods where user_id=? and provider=?", userId, pay.name());
        return r == null ? null : new PaymentProvider.Card(r.str("customerId"), r.str("methodId"), r.str("brand"), r.str("last4"));
    }

    // ---------------------------------------------------------------- 最终确认画面
    /** 要买的东西：kind 为 subscribe、upgrade、super、mm。amount 是这次要付的金额。 */
    public record Quote(String kind, String item, String plan, int qty, int amount, int price, Row sub, Row contract, List<Map<String, Object>> terms) {}

    private static Map<String, Object> term(String k, String v) { return Json.map("k", k, "v", v); }

    public Quote quote(long userId, String item, int qty, Long contractId) {
        if (!cfg.b("billing.enabled")) throw new ApiException(403, "billing_off", "内测期间免费使用，还不能购买");
        LocalDateTime now = clock.now();
        Row sub = db.one("select * from subscriptions where user_id=? and plan in ('VIP','SVIP') and status in ('active','grace') order by id desc limit 1", userId);
        String cardLine = "信用卡（由 " + (pay.name().equals("stripe") ? "Stripe" : "模拟支付") + " 处理，本公司不保存卡号）";
        switch (item) {
            case "VIP", "SVIP" -> {
                int price = cfg.i("prices." + item);
                if (item.equals("VIP") && db.exists("select 1 from subscriptions where user_id=? and plan='MM' and status in ('active','grace')", userId)) throw ApiException.conflict("你的红娘服务已包含 VIP 权益，不用另外购买");
                if (sub != null) {
                    if (sub.str("status").equals("grace")) throw ApiException.conflict("上一次续费没有扣款成功，请先更新付款方式");
                    if (sub.str("plan").equals("SVIP") || sub.str("plan").equals(item)) throw ApiException.conflict(sub.bool("autoRenew") ? "你已经是 " + sub.str("plan") + " 会员了" : "你的 " + sub.str("plan") + " 还没到期，可以在会员管理中恢复自动续费");
                    long total = Duration.between(sub.time("periodStart"), sub.time("periodEnd")).toSeconds(), left = Math.max(0, Duration.between(now, sub.time("periodEnd")).toSeconds());
                    int diff = (int) ((price - sub.i("price")) * left / total);
                    if (diff < 50) diff = 0; // 低于支付服务商最低金额时不收差价
                    return new Quote("upgrade", "HeartLink SVIP（由 VIP 升级）", "SVIP", 1, diff, price, sub, null, List.of(
                        term("商品", "SVIP 会员服务（由 VIP 升级）"),
                        term("价格", "本期差价 " + yen(diff) + " 日元（含税）；从 " + sub.time("periodEnd").format(YMD) + " 起每月 " + yen(price) + " 日元（含税）"),
                        term("付款时间", "现在支付差价；之后每个付费周期开始时自动扣款"),
                        term("开始时间", "付款成功后立即升级"),
                        term("合同期间", "本期到 " + sub.time("periodEnd").format(YMD) + "，到期后每月自动续订，直到你取消"),
                        term("如何取消", "在“我的 › 设置 › 会员管理”随时取消自动续费，取消后可以用到当期结束"),
                        term("退款", "数字服务付款后原则上不退款；重复扣款或因系统故障无法使用时全额退款"),
                        term("付款方式", cardLine)));
                }
                return new Quote("subscribe", "HeartLink " + item + " 1 个月", item, 1, price, price, null, null, List.of(
                    term("商品", item + " 会员服务 1 个月"),
                    term("价格", yen(price) + " 日元（含税）"),
                    term("付款时间", "现在支付第 1 个月；之后每月 " + now.getDayOfMonth() + " 日自动扣款" + (now.getDayOfMonth() > 28 ? "（当月没有这一天时在月末）" : "")),
                    term("开始时间", "付款成功后立即开通"),
                    term("合同期间", "1 个月（到 " + Plans.addMonths(now, 1, now.getDayOfMonth()).format(YMD) + "），到期后每月自动续订，直到你取消"),
                    term("如何取消", "在“我的 › 设置 › 会员管理”随时取消自动续费，取消后可以用到当期结束，不再扣款"),
                    term("退款", "数字服务付款后原则上不退款；重复扣款或因系统故障无法使用时全额退款"),
                    term("付款方式", cardLine)));
            }
            case "SUPER" -> {
                ApiException.check(cfg.b("super.enabled"), "超级喜欢单次购买还没有开放");
                int max = cfg.i("super.dailyMax"), left = max - plans.used(userId, "super_buy", plans.dayKey());
                ApiException.check(qty >= 1 && qty <= max, "数量应在 1–" + max + " 之间");
                if (qty > left) throw ApiException.conflict("每天最多购买 " + max + " 次，今天还可以买 " + Math.max(0, left) + " 次");
                int amount = qty * cfg.i("super.price");
                LocalDateTime until = now.plusDays(cfg.i("super.validDays"));
                return new Quote("super", "超级喜欢 " + qty + " 次", null, qty, amount, amount, null, null, List.of(
                    term("商品", "超级喜欢 " + qty + " 次"),
                    term("价格", yen(amount) + " 日元（含税）"),
                    term("付款时间", "现在一次性支付，不会自动续费"),
                    term("开始时间", "付款成功后立即可用"),
                    term("有效期", "到 " + until.format(YMD) + "（购买后 " + cfg.i("super.validDays") + " 天），过期未用的失效"),
                    term("如何取消", "单次购买，没有自动续费"),
                    term("退款", "没有送达的不计次；付款后原则上不退款，重复扣款或系统故障时全额退款"),
                    term("付款方式", cardLine)));
            }
            case "MM" -> {
                Row c = db.one("select c.*, s.name staff_name from mm_contracts c join staff s on s.id=c.staff_id where c.id=? and c.user_id=?", contractId, userId);
                if (c == null || !c.str("status").equals("offered")) throw ApiException.notFound();
                if (!c.has("outlineAt") || !c.has("eConsentAt")) throw ApiException.conflict("请先同意电子交付，并阅读概要书面");
                int fee = c.i("monthlyFee"), m = c.i("months");
                return new Quote("mm", "红娘服务（" + m + " 个月合同，第 1 个月）", "MM", 1, fee, fee, null, c, List.of(
                    term("商品", "基础红娘服务 " + m + " 个月，负责红娘：" + c.str("staffName")),
                    term("价格", "每月 " + yen(fee) + " 日元，" + m + " 个月合计 " + yen(c.i("total")) + " 日元（含税）"),
                    term("付款时间", "现在支付第 1 个月；之后每月 " + now.getDayOfMonth() + " 日扣款，共 " + m + " 次，不会自动续约"),
                    term("开始时间", "付款成功后立即开始，含 VIP 权益"),
                    term("合同期间", now.format(YMD) + " 至 " + Plans.addMonths(now, m, now.getDayOfMonth()).format(YMD)),
                    term("如何取消", c.bool("special") ? "收到合同书面之日起 8 天内可以无条件解约并全额退款；之后可随时中途解约，按合同书面的约定结算" : "可随时中途解约，按合同书面的约定结算"),
                    term("退款", "中途解约时退还未提供服务的费用，扣除法定上限以内的解约金"),
                    term("付款方式", cardLine)));
            }
            default -> throw ApiException.bad("商品无效");
        }
    }

    // ---------------------------------------------------------------- 付款
    public Map<String, Object> checkout(Row user, String item, int qty, Long contractId, int seenAmount, String requestKey) {
        long uid = user.lng("id");
        Row again = db.one("select * from orders where user_id=? and request_key=?", uid, requestKey);
        if (again != null) return outcome(again, null); // 重复点击或网络重试：返回第一次的结果
        Quote q = quote(uid, item, qty, contractId);
        if (q.amount != seenAmount) throw new ApiException(409, "price_changed", "金额有变化，请重新确认");
        PaymentProvider.Card card = card(uid);
        if (card == null) throw new ApiException(400, "need_card", "请先添加付款方式");
        LocalDateTime now = clock.now();
        long oid = db.tx(() -> {
            db.one("select id from users where id=? for update", uid);
            if (db.exists("select 1 from orders where user_id=? and status='pending' and created_at>?", uid, now.minusMinutes(2))) throw ApiException.conflict("上一笔付款还在处理，请稍等片刻");
            quote(uid, item, qty, contractId); // 拿到锁后再确认一次还能买
            Long subId = q.sub == null ? null : q.sub.lng("id");
            long id = db.insert("insert into orders(no,user_id,member_no,kind,item,plan,qty,amount,status,subscription_id,provider,method_label,terms,request_key,created_at) values(?,?,?,?,?,?,?,?,'pending',?,?,?,?,?,?)",
                Crypto.hex(16), uid, user.str("memberNo"), q.kind, q.item, q.plan, q.qty, q.amount, subId, pay.name(), card.brand() + " ****" + card.last4(),
                Json.str(Json.map("terms", q.terms, "agreedAt", now, "contractId", contractId, "price", q.price)), requestKey, now);
            db.exec("update orders set no=? where id=?", "HL-" + now.format(DateTimeFormatter.BASIC_ISO_DATE).substring(0, 8) + "-%06d".formatted(id), id);
            return id;
        });
        events.log("checkout_confirmed", uid, user.str("gender"), "item", item, "amount", q.amount);
        Row o = db.one("select * from orders where id=?", oid);
        PaymentProvider.Result r;
        try {
            r = q.amount == 0 ? PaymentProvider.Result.paid(null, null)
                : q.kind.equals("subscribe") || q.kind.equals("mm") ? pay.subscribe(card, q.plan, q.price, o.str("no")) : pay.payOnce(card, q.amount, q.item, o.str("no"));
        } catch (ApiException e) {
            db.exec("update orders set status='failed', failure=? where id=? and status='pending'", e.getMessage(), oid);
            throw e;
        }
        return settle(o, r);
    }

    private Map<String, Object> settle(Row o, PaymentProvider.Result r) {
        long id = o.lng("id");
        if (r.paymentId() != null) db.exec("update orders set provider_payment_id=? where id=?", r.paymentId(), id);
        if (r.subscriptionId() != null) db.exec("update orders set terms=json_set(terms,'$.providerSub',?) where id=?", r.subscriptionId(), id);
        if (r.status().equals("paid")) fulfil(id, r.subscriptionId());
        else if (r.status().equals("failed")) {
            db.exec("update orders set status='failed', failure=? where id=? and status='pending'", r.failure(), id);
            events.log("payment_failed", o.lng("userId"), null);
        }
        return outcome(db.one("select * from orders where id=?", id), r.clientSecret());
    }

    private Map<String, Object> outcome(Row o, String clientSecret) {
        return Json.map("orderId", o.lng("id"), "no", o.str("no"), "status", o.str("status"), "message", o.str("failure"), "clientSecret", clientSecret, "kind", o.str("kind"), "plan", o.str("plan"));
    }

    /** 本人验证（3D Secure）结束后由前端调用；Webhook 也会走到同一个 fulfil。 */
    public Map<String, Object> confirm(long userId, long orderId) {
        Row o = db.one("select * from orders where id=? and user_id=?", orderId, userId);
        if (o == null) throw ApiException.notFound();
        if (!o.str("status").equals("pending")) return outcome(o, null);
        Object sub = o.obj("terms").get("providerSub");
        return settle(o, pay.check(o.str("providerPaymentId"), sub == null ? null : sub.toString()));
    }

    /** 付款成功后开通权益。同一订单无论被调用几次只生效一次。 */
    void fulfil(long orderId, String providerSub) {
        LocalDateTime now = clock.now();
        db.run(() -> {
            if (db.exec("update orders set status='paid', paid_at=?, failure=null where id=? and status in ('pending','failed')", now, orderId) == 0) return;
            Row o = db.one("select * from orders where id=?", orderId);
            long uid = o.lng("userId");
            int price = ((Number) o.obj("terms").get("price")).intValue();
            switch (o.str("kind")) {
                case "subscribe" -> activate(o, "VIP".equals(o.str("plan")) ? "VIP" : "SVIP", price, providerSub, null, now);
                case "mm" -> {
                    long cid = ((Number) o.obj("terms").get("contractId")).longValue();
                    activate(o, "MM", price, providerSub, cid, now);
                    // 红娘服务含 VIP 权益，原来的 VIP 不再续费，避免重复付费
                    for (Row s : db.list("select * from subscriptions where user_id=? and plan='VIP' and status='active' and auto_renew=1", uid)) stopRenew(s);
                    bus.publishEvent(new ContractPaid(cid, orderId));
                }
                case "upgrade" -> {
                    db.exec("update subscriptions set plan='SVIP', price=?, next_plan=null, auto_renew=1, canceled_at=null where id=?", price, o.lng("subscriptionId"));
                    Row s = db.one("select * from subscriptions where id=?", o.lng("subscriptionId"));
                    if (s.has("providerId")) Db.afterCommit(() -> { pay.changePrice(s.str("providerId"), "SVIP", price); pay.setAutoRenew(s.str("providerId"), true); });
                }
                case "super" -> {
                    db.insert("insert into super_packs(user_id,qty,order_id,created_at,expires_at) values(?,?,?,?,?)", uid, o.i("qty"), orderId, now, now.plusDays(cfg.i("super.validDays")));
                    for (int i = 0; i < o.i("qty"); i++) plans.take(uid, "super_buy", plans.dayKey(), -1);
                }
                default -> { /* 续费订单在 renewed 里处理 */ }
            }
            receipt(o);
            events.log("payment_succeeded", uid, null, "kind", o.str("kind"), "amount", o.i("amount"));
        });
    }

    private void activate(Row o, String plan, int price, String providerSub, Long contractId, LocalDateTime now) {
        long sid = db.insert("insert into subscriptions(user_id,plan,status,price,period_start,period_end,anchor_day,contract_id,provider,provider_id,created_at) values(?,?,'active',?,?,?,?,?,?,?,?)",
            o.lng("userId"), plan, price, now, Plans.addMonths(now, 1, now.getDayOfMonth()), now.getDayOfMonth(), contractId, pay.name(), providerSub, now);
        db.exec("update orders set subscription_id=? where id=?", sid, o.lng("id"));
    }

    public String receiptText(Row o) {
        int tax = o.i("amount") - (int) Math.round(o.i("amount") / 1.1);
        String seller = cfg.s("seller.name"), inv = cfg.s("seller.invoiceNo");
        return "订单号：" + o.str("no") + "\n商品：" + o.str("item") + "\n金额：" + yen(o.i("amount")) + " 日元（含税，10% 对象，其中消费税 " + yen(tax) + " 日元）\n付款日期：" + (o.has("paidAt") ? o.time("paidAt") : clock.now()).format(YMD)
            + "\n付款方式：" + o.str("methodLabel") + "\n销售主体：" + (seller.isEmpty() ? "（尚未登记）" : seller) + (inv.isEmpty() ? "" : "\n登记号：" + inv);
    }
    private void receipt(Row o) { if (o.i("amount") > 0) notifier.send(o.lng("userId"), "receipt", "/membership", "text", receiptText(db.one("select * from orders where id=?", o.lng("id")))); }

    // ---------------------------------------------------------------- 会员管理
    private void stopRenew(Row s) {
        db.exec("update subscriptions set auto_renew=0, canceled_at=? where id=?", clock.now(), s.lng("id"));
        if (s.has("providerId")) Db.afterCommit(() -> pay.setAutoRenew(s.str("providerId"), false));
    }

    private Row current(long userId) {
        Row s = db.one("select * from subscriptions where user_id=? and plan in ('VIP','SVIP') and status in ('active','grace') order by id desc limit 1", userId);
        if (s == null) throw ApiException.conflict("没有生效中的会员订阅");
        return s;
    }

    /** 取消自动续费：当期结束前权益不变；宽限期内取消则立即结束。 */
    public void cancel(long userId) {
        Row s = current(userId);
        if (!s.bool("autoRenew")) return;
        db.run(() -> {
            if (s.str("status").equals("grace")) end(s, "ended");
            else stopRenew(s);
        });
        events.log("subscription_canceled", userId, null, "plan", s.str("plan"));
    }

    public void resume(long userId) {
        Row s = current(userId);
        if (s.bool("autoRenew")) return;
        if (db.exists("select 1 from subscriptions where user_id=? and plan='MM' and status in ('active','grace')", userId) && s.str("plan").equals("VIP")) throw ApiException.conflict("你的红娘服务已包含 VIP 权益，不用续费");
        db.run(() -> {
            db.exec("update subscriptions set auto_renew=1, canceled_at=null where id=?", s.lng("id"));
            if (s.has("providerId")) Db.afterCommit(() -> pay.setAutoRenew(s.str("providerId"), true));
        });
    }

    /** SVIP 降为 VIP：当期结束后生效。to 为 SVIP 时撤销降级。 */
    public void downgrade(long userId, String to) {
        Row s = current(userId);
        ApiException.check(s.str("plan").equals("SVIP"), "只有 SVIP 可以降级");
        int price = to.equals("VIP") ? cfg.i("prices.VIP") : s.i("price");
        db.run(() -> {
            db.exec("update subscriptions set next_plan=? where id=?", to.equals("VIP") ? "VIP" : null, s.lng("id"));
            if (s.has("providerId")) Db.afterCommit(() -> pay.changePrice(s.str("providerId"), to, price));
        });
    }

    /** 保存新卡；如果正在宽限期，马上用新卡补扣。 */
    public Map<String, Object> saveCard(long userId, String setupId) {
        Row st = db.one("select * from card_setups where id=? and user_id=?", setupId, userId);
        if (st == null) throw ApiException.notFound();
        PaymentProvider.Card c = pay.finishSetup(setupId);
        if (c == null) throw ApiException.conflict("还没有完成付款方式的添加");
        db.exec("insert into payment_methods(user_id,provider,customer_id,method_id,brand,last4,updated_at) values(?,?,?,?,?,?,?) on duplicate key update provider=values(provider),customer_id=values(customer_id),method_id=values(method_id),brand=values(brand),last4=values(last4),updated_at=values(updated_at)",
            userId, pay.name(), c.customerId(), c.methodId(), c.brand(), c.last4(), clock.now());
        db.exec("update card_setups set done=1 where id=?", setupId);
        String msg = null;
        for (Row s : db.list("select * from subscriptions where user_id=? and status='grace'", userId)) {
            int amount = nextPrice(s);
            PaymentProvider.Result r = pay.retry(s.str("providerId"), c, amount, "retry-" + s.lng("id") + "-" + s.i("periodNo") + "-" + c.methodId());
            if (r.status().equals("paid")) renewed(s.lng("id"), r.paymentId(), amount);
            else msg = r.failure();
        }
        return Json.map("card", Json.map("brand", c.brand(), "last4", c.last4()), "retryFailure", msg);
    }

    public PaymentProvider.Setup startSetup(long userId, String baseUrl) {
        PaymentProvider.Card c = card(userId);
        PaymentProvider.Setup s = pay.startSetup(userId, c == null ? null : c.customerId(), baseUrl + "/card/return");
        db.exec("insert into card_setups(id,user_id,provider,return_to,created_at) values(?,?,?,'',?)", s.id(), userId, pay.name(), clock.now());
        return s;
    }

    // ---------------------------------------------------------------- 续费与到期
    private int nextPrice(Row s) { return s.has("nextPlan") ? cfg.i("prices." + s.str("nextPlan")) : s.i("price"); }

    /** 一期续费成功（定时任务、Webhook、换卡补扣共用）。 */
    void renewed(long subId, String paymentId, int amount) {
        LocalDateTime now = clock.now();
        db.run(() -> {
            Row s = db.one("select * from subscriptions where id=? for update", subId);
            if (s == null || !Set.of("active", "grace").contains(s.str("status"))) return;
            if (paymentId != null && db.exists("select 1 from orders where provider=? and provider_payment_id=?", pay.name(), paymentId)) return; // 重复通知
            String plan = s.has("nextPlan") ? s.str("nextPlan") : s.str("plan");
            Row u = db.one("select member_no from users where id=?", s.lng("userId")), c = db.one("select brand,last4 from payment_methods where user_id=?", s.lng("userId"));
            long oid = db.insert("insert into orders(no,user_id,member_no,kind,item,plan,amount,status,subscription_id,provider,provider_payment_id,method_label,created_at,paid_at) values(?,?,?,'renew',?,?,?,'paid',?,?,?,?,?,?)",
                Crypto.hex(16), s.lng("userId"), u.str("memberNo"), plan.equals("MM") ? "红娘服务（第 " + (s.i("periodNo") + 1) + " 个月）" : "HeartLink " + plan + " 1 个月（自动续费）", plan, amount, subId, pay.name(), paymentId, c == null ? null : c.str("brand") + " ****" + c.str("last4"), now, now);
            db.exec("update orders set no=? where id=?", "HL-" + now.format(DateTimeFormatter.BASIC_ISO_DATE).substring(0, 8) + "-%06d".formatted(oid), oid);
            db.exec("update subscriptions set status='active', plan=?, price=?, next_plan=null, period_no=period_no+1, period_start=period_end, period_end=?, grace_until=null, grace_noticed_on=null where id=?",
                plan, amount, Plans.addMonths(s.time("periodEnd"), 1, s.i("anchorDay")), subId);
            receipt(db.one("select * from orders where id=?", oid));
            events.log("payment_succeeded", s.lng("userId"), null, "kind", "renew", "amount", amount);
        });
    }

    /** 续费失败：进入 3 天宽限期，权益保留。 */
    void renewFailed(long subId, String why) {
        db.run(() -> {
            Row s = db.one("select * from subscriptions where id=? for update", subId);
            if (s == null || !s.str("status").equals("active")) return;
            db.exec("update subscriptions set status='grace', grace_until=? where id=?", s.time("periodEnd").plusDays(GRACE_DAYS), subId);
            events.log("renew_failed", s.lng("userId"), null, "why", why);
        });
        remindGrace();
    }

    private void end(Row s, String status) {
        db.exec("update subscriptions set status=?, auto_renew=0, ended_at=? where id=? and status in ('active','grace')", status, clock.now(), s.lng("id"));
        if (s.has("providerId")) Db.afterCommit(() -> pay.cancelNow(s.str("providerId")));
        if (!status.equals("refunded") && !s.str("plan").equals("MM")) notifier.send(s.lng("userId"), "sub_ended", "/plans", "plan", s.str("plan"));
    }

    /** 宽限期内每天提醒一次。 */
    int remindGrace() {
        int n = 0;
        for (Row s : db.list("select * from subscriptions where status='grace' and grace_until>? and (grace_noticed_on is null or grace_noticed_on<?)", clock.now(), clock.today()))
            if (db.exec("update subscriptions set grace_noticed_on=? where id=? and (grace_noticed_on is null or grace_noticed_on<?)", clock.today(), s.lng("id"), clock.today()) == 1) {
                notifier.send(s.lng("userId"), "pay_failed", "/membership", "date", s.time("graceUntil").format(MD));
                n++;
            }
        return n;
    }

    /** 定时任务（每 10 分钟）：到期处理、扣款、宽限期结束、续费提醒。 */
    public void tick() {
        LocalDateTime now = clock.now();
        for (Row s : db.list("select s.*, c.months from subscriptions s left join mm_contracts c on c.id=s.contract_id where s.status='active' and s.period_end<=? and coalesce(c.status,'')<>'paused'", now)) {
            boolean last = s.str("plan").equals("MM") && s.i("periodNo") >= s.i("months");
            if (!s.bool("autoRenew") || last) { db.run(() -> end(s, "ended")); continue; }
            int amount = nextPrice(s);
            if (!pay.autoCharges()) {
                PaymentProvider.Card c = card(s.lng("userId"));
                PaymentProvider.Result r = c == null ? PaymentProvider.Result.failed("没有付款方式") : pay.payOnce(c, amount, "renew " + s.str("plan"), "renew-" + s.lng("id") + "-" + s.i("periodNo"));
                if (r.status().equals("paid")) renewed(s.lng("id"), r.paymentId(), amount);
                else renewFailed(s.lng("id"), r.failure());
            } else if (s.time("periodEnd").isBefore(now.minusHours(3))) {
                // 正常情况下由 Webhook 处理；超过 3 小时没有通知时主动查询
                PaymentProvider.Result r = pay.renewal(s.str("providerId"), s.time("periodEnd"));
                if (r.status().equals("paid")) renewed(s.lng("id"), r.paymentId(), amount);
                else if (r.status().equals("failed")) renewFailed(s.lng("id"), r.failure());
            }
        }
        for (Row s : db.list("select * from subscriptions where status='grace' and grace_until<=?", now)) db.run(() -> end(s, "ended"));
        remindGrace();
        for (Row s : db.list("select * from subscriptions where status='active' and auto_renew=1 and plan<>'MM' and period_end>? and period_end<=? and (reminded_for is null or reminded_for<>period_end)", now, now.plusDays(3)))
            if (db.exec("update subscriptions set reminded_for=period_end where id=?", s.lng("id")) == 1)
                notifier.send(s.lng("userId"), "renew_reminder", "/membership", "plan", s.has("nextPlan") ? s.str("nextPlan") : s.str("plan"), "date", s.time("periodEnd").format(MD), "amount", yen(nextPrice(s)));
    }

    // ---------------------------------------------------------------- 支付服务商通知
    public void notice(PaymentProvider.Notice n) {
        db.run(() -> {
            if (db.exec("insert ignore into provider_events(provider,event_id,type,received_at) values(?,?,?,?)", pay.name(), n.id(), n.type(), clock.now()) == 0) return; // 已处理过
            if (n.orderNo() != null) {
                Row o = db.one("select id, terms from orders where no=?", n.orderNo());
                if (o == null) return;
                if (n.kind().equals("paid")) {
                    if (n.paymentId() != null) db.exec("update orders set provider_payment_id=coalesce(provider_payment_id,?) where id=?", n.paymentId(), o.lng("id"));
                    fulfil(o.lng("id"), n.subscriptionId());
                }
                return;
            }
            Row s = n.subscriptionId() == null ? null : db.one("select * from subscriptions where provider=? and provider_id=?", pay.name(), n.subscriptionId());
            if (s == null) return;
            switch (n.kind()) {
                case "paid" -> renewed(s.lng("id"), n.paymentId(), n.amount());
                case "failed" -> renewFailed(s.lng("id"), n.failure());
                case "canceled" -> { if (Set.of("active", "grace").contains(s.str("status")) && !s.time("periodEnd").isAfter(clock.now().plusHours(1))) end(s, "ended"); }
                default -> { /* 不处理 */ }
            }
        });
    }

    // ---------------------------------------------------------------- 退款
    /** 客服提交，等待财务审批。 */
    public long requestRefund(long orderId, int amount, String reason, boolean revoke, Long staffId) {
        return db.tx(() -> {
            Row o = db.one("select * from orders where id=? for update", orderId);
            if (o == null) throw ApiException.notFound();
            if (!o.str("status").equals("paid")) throw ApiException.conflict("只有已付款的订单可以退款");
            ApiException.check(amount > 0 && amount <= o.i("amount") - o.i("refundedAmount"), "退款金额不能超过未退的 " + yen(o.i("amount") - o.i("refundedAmount")) + " 日元");
            db.exec("update orders set status='refunding' where id=?", orderId);
            return db.insert("insert into refunds(order_id,amount,reason,revoke_rights,status,requested_by,requested_at) values(?,?,?,?,'requested',?,?)", orderId, amount, reason, revoke, staffId, clock.now());
        });
    }

    public void decideRefund(long refundId, boolean ok, String note, Long staffId) {
        LocalDateTime now = clock.now();
        Row r = db.one("select r.*, o.provider_payment_id, o.user_id, o.no, o.subscription_id, o.kind order_kind, o.amount order_amount, o.refunded_amount from refunds r join orders o on o.id=r.order_id where r.id=?", refundId);
        if (r == null) throw ApiException.notFound();
        if (!Set.of("requested", "failed").contains(r.str("status"))) throw ApiException.conflict("这笔退款已经处理过了");
        if (staffId != null && staffId.equals(r.lngOrNull("requestedBy"))) throw ApiException.forbidden("退款申请人不能自己审批");
        if (!ok) {
            db.run(() -> {
                db.exec("update refunds set status='rejected',decided_by=?,decided_at=?,decide_note=? where id=?", staffId, now, note, refundId);
                db.exec("update orders set status='paid' where id=?", r.lng("orderId"));
            });
            return;
        }
        String ref;
        try { ref = pay.refund(r.str("providerPaymentId"), r.i("amount"), "refund-" + refundId); }
        catch (ApiException e) {
            db.exec("update refunds set status='failed',decide_note=? where id=?", e.getMessage(), refundId);
            throw e;
        }
        db.run(() -> {
            if (db.exec("update refunds set status='done',decided_by=?,decided_at=?,decide_note=?,provider_refund_id=? where id=? and status in ('requested','failed')", staffId, now, note, ref, refundId) == 0) return;
            boolean full = r.i("refundedAmount") + r.i("amount") >= r.i("orderAmount");
            db.exec("update orders set refunded_amount=refunded_amount+?, status=? where id=?", r.i("amount"), full ? "refunded" : "paid", r.lng("orderId"));
            if (r.bool("revokeRights")) {
                Row s = r.has("subscriptionId") ? db.one("select * from subscriptions where id=?", r.lng("subscriptionId")) : null;
                if (s != null) end(s, "refunded");
                db.exec("update super_packs set used=qty where order_id=?", r.lng("orderId"));
            }
            notifier.send(r.lng("userId"), "refunded", "/membership", "no", r.str("no"), "amount", yen(r.i("amount")));
        });
    }

    /** 红娘合同暂停与恢复：暂停期间不扣款，恢复后下次扣款日顺延。 */
    public void pauseContract(long contractId, LocalDateTime since) {
        for (Row s : db.list("select * from subscriptions where contract_id=? and status='active'", contractId)) {
            if (since == null) { Db.afterCommit(() -> pay.pause(s.str("providerId"))); continue; }
            LocalDateTime end = s.time("periodEnd").plus(Duration.between(since, clock.now()));
            db.exec("update subscriptions set period_end=?, anchor_day=? where id=?", end, end.getDayOfMonth(), s.lng("id"));
            Db.afterCommit(() -> pay.unpause(s.str("providerId"), end));
        }
    }

    /** 本人验证没有完成的订单：30 分钟后再查一次，仍未付款就关闭。 */
    public void closeStale() {
        for (Row o : db.list("select * from orders where status='pending' and created_at<=?", clock.now().minusMinutes(30))) {
            Object sub = o.obj("terms").get("providerSub");
            PaymentProvider.Result r = pay.check(o.str("providerPaymentId"), sub == null ? null : sub.toString());
            if (r.status().equals("paid")) { settle(o, r); continue; }
            db.exec("update orders set status='failed', failure='没有完成付款' where id=? and status='pending'", o.lng("id"));
            if (sub != null) pay.cancelNow(sub.toString());
        }
    }

    /** 合同解约时立即停止扣款和权益。 */
    public void endContractSub(long contractId, boolean refunded) {
        for (Row s : db.list("select * from subscriptions where contract_id=? and status in ('active','grace')", contractId)) end(s, refunded ? "refunded" : "ended");
    }
}
