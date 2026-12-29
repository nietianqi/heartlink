package jp.heartlink.billing;

import jp.heartlink.common.*;
import jp.heartlink.notify.Notifier;
import org.slf4j.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.*;
import org.springframework.stereotype.Component;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** 购买、开通、续费、宽限期、升级降级、取消、退款。扣款都在数据库事务之外进行，结果用订单状态保证只生效一次。 */
@Component
public class Billing {
    /** 红娘合同付款成功：第一次付款时合同生效，补交欠费时恢复服务。 */
    public record ContractPaid(long contractId, long orderId) {}
    /** 红娘合同还没到期，但续费失败或订阅被取消，服务应暂停。 */
    public record ContractUnpaid(long contractId) {}
    private static final Logger log = LoggerFactory.getLogger(Billing.class);
    static final int GRACE_DAYS = 3;
    public static final DateTimeFormatter YMD = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日"), MD = DateTimeFormatter.ofPattern("M 月 d 日");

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
    private final ObjectProvider<Shop> shops;

    public Billing(Db db, AppClock clock, Cfg cfg, Plans plans, PaymentProvider pay, Notifier notifier, Events events, ApplicationEventPublisher bus, ObjectProvider<Shop> shops) {
        this.db = db; this.clock = clock; this.cfg = cfg; this.plans = plans; this.pay = pay; this.notifier = notifier; this.events = events; this.bus = bus; this.shops = shops;
    }

    public static String yen(int n) { return String.format("%,d", n); }

    public PaymentProvider.Card card(long userId) {
        Row r = db.one("select * from payment_methods where user_id=? and provider=?", userId, pay.name());
        return r == null ? null : new PaymentProvider.Card(r.str("customerId"), r.str("methodId"), r.str("brand"), r.str("last4"));
    }

    // ---------------------------------------------------------------- 最终确认画面
    /** 要买的东西：kind 为 subscribe、upgrade、super、mm，或 Shop 的类型。amount 是这次要付的金额，price 是每期的价格，months 是一期几个月。 */
    public record Quote(String kind, String item, String plan, int months, int qty, int amount, int price, Row sub, Row contract, List<Map<String, Object>> terms) {}
    /** 要买什么。months 只用于会员；ref 是合同、牵线、活动等的编号。 */
    public record Want(String item, int months, int qty, Long ref) {}

    public static Map<String, Object> term(String k, String v) { return Json.map("k", k, "v", v); }
    public Map<String, Object> cardTerm() { return term("付款方式", "信用卡（由 " + (pay.name().equals("stripe") ? "Stripe" : "模拟支付") + " 处理，本公司不保存卡号）"); }
    private Shop shop(String by) { return shops.stream().filter(x -> x.item().equals(by) || x.kind().equals(by)).findFirst().orElse(null); }

    /** 会员一期的价格。1 个月的价格是 prices.VIP，3 个月是 prices.VIP3。 */
    private int price(String plan, int months) { return cfg.i("prices." + plan + (months == 1 ? "" : months)); }
    private void needMonths(int months) {
        ApiException.check(months == 1 || months == 3 || months == 6, "月数无效");
        ApiException.check(months == 1 || cfg.b("terms.enabled"), "现在只能按月购买");
    }
    private static String every(int months) { return months == 1 ? "每月" : "每 " + months + " 个月"; }

    public Quote quote(long userId, Want w) {
        String item = w.item;
        int qty = w.qty;
        Long contractId = w.ref;
        if (!cfg.b("billing.enabled")) throw new ApiException(403, "billing_off", "内测期间免费使用，还不能购买");
        LocalDateTime now = clock.now();
        Row sub = db.one("select * from subscriptions where user_id=? and plan in ('VIP','SVIP') and status in ('active','grace') order by id desc limit 1", userId);
        switch (item) {
            case "VIP", "SVIP" -> {
                if (item.equals("VIP") && db.exists("select 1 from subscriptions where user_id=? and plan='MM' and status in ('active','grace')", userId)) throw ApiException.conflict("你的红娘服务已包含 VIP 权益，不用另外购买");
                if (sub != null) {
                    if (sub.str("status").equals("grace")) throw ApiException.conflict("上一次续费没有扣款成功，请先更新付款方式");
                    if (sub.has("leftAt")) throw left(sub);
                    if (sub.str("plan").equals("SVIP") || sub.str("plan").equals(item)) throw ApiException.conflict(sub.bool("autoRenew") ? "你已经是 " + sub.str("plan") + " 会员了" : "你的 " + sub.str("plan") + " 还没到期，可以在会员管理中恢复自动续费");
                    int sm = sub.i("months"), price = price(item, sm); // 升级时保持原来的月数
                    long total = Duration.between(sub.time("periodStart"), sub.time("periodEnd")).toSeconds(), left = Math.max(0, Duration.between(now, sub.time("periodEnd")).toSeconds());
                    int diff = (int) ((price - sub.i("price")) * left / total);
                    if (diff < 50) diff = 0; // 低于支付服务商最低金额时不收差价
                    return new Quote("upgrade", "HeartLink SVIP（由 VIP 升级）", "SVIP", sm, 1, diff, price, sub, null, List.of(
                        term("商品", "SVIP 会员服务（由 VIP 升级）"),
                        term("价格", "本期差价 " + yen(diff) + " 日元（含税）；从 " + sub.time("periodEnd").format(YMD) + " 起" + every(sm) + " " + yen(price) + " 日元（含税）"),
                        term("付款时间", "现在支付差价；之后每个付费周期开始时自动扣款"),
                        term("开始时间", "付款成功后立即升级"),
                        term("合同期间", "本期到 " + sub.time("periodEnd").format(YMD) + "，到期后" + every(sm) + "自动续订，直到你取消"),
                        term("如何取消", "在“我的 › 设置 › 会员管理”随时取消自动续费，取消后可以用到当期结束"),
                        term("退款", "数字服务付款后原则上不退款；重复扣款或因系统故障无法使用时全额退款"),
                        cardTerm()));
                }
                int m = w.months;
                needMonths(m);
                int price = price(item, m);
                LocalDateTime end = Plans.addMonths(now, m, now.getDayOfMonth());
                if (m > 1) return new Quote("subscribe", "HeartLink " + item + " " + m + " 个月", item, m, 1, price, price, null, null, List.of(
                    term("商品", item + " 会员服务 " + m + " 个月"),
                    term("价格", yen(price) + " 日元（含税），平均每月 " + yen((int) Math.round(price / (double) m)) + " 日元"),
                    term("付款时间", "现在支付 " + m + " 个月；下一次扣款是 " + end.format(YMD) + "，之后每 " + m + " 个月一次。扣款前 " + cfg.i("terms.remindDays") + " 天会提醒你"),
                    term("开始时间", "付款成功后立即开通"),
                    term("合同期间", m + " 个月（到 " + end.format(YMD) + "），到期后每 " + m + " 个月自动续订，直到你取消"),
                    term("如何取消", "在“我的 › 设置 › 会员管理”随时取消自动续费，取消后可以用到当期结束，不再扣款"),
                    term("退款", "找到对象提前离开时，退回还没有开始的月份；其他情况原则上不退款。重复扣款或因系统故障无法使用时全额退款"),
                    cardTerm()));
                return new Quote("subscribe", "HeartLink " + item + " 1 个月", item, 1, 1, price, price, null, null, List.of(
                    term("商品", item + " 会员服务 1 个月"),
                    term("价格", yen(price) + " 日元（含税）"),
                    term("付款时间", "现在支付第 1 个月；之后每月 " + now.getDayOfMonth() + " 日自动扣款" + (now.getDayOfMonth() > 28 ? "（当月没有这一天时在月末）" : "")),
                    term("开始时间", "付款成功后立即开通"),
                    term("合同期间", "1 个月（到 " + Plans.addMonths(now, 1, now.getDayOfMonth()).format(YMD) + "），到期后每月自动续订，直到你取消"),
                    term("如何取消", "在“我的 › 设置 › 会员管理”随时取消自动续费，取消后可以用到当期结束，不再扣款"),
                    term("退款", "数字服务付款后原则上不退款；重复扣款或因系统故障无法使用时全额退款"),
                    cardTerm()));
            }
            case "SUPER" -> {
                ApiException.check(cfg.b("super.enabled"), "超级喜欢单次购买还没有开放");
                int max = cfg.i("super.dailyMax"), left = max - plans.used(userId, "super_buy", plans.dayKey());
                ApiException.check(qty >= 1 && qty <= max, "数量应在 1–" + max + " 之间");
                if (qty > left) throw ApiException.conflict("每天最多购买 " + max + " 次，今天还可以买 " + Math.max(0, left) + " 次");
                int amount = qty * cfg.i("super.price");
                LocalDateTime until = now.plusDays(cfg.i("super.validDays"));
                return new Quote("super", "超级喜欢 " + qty + " 次", null, 0, qty, amount, amount, null, null, List.of(
                    term("商品", "超级喜欢 " + qty + " 次"),
                    term("价格", yen(amount) + " 日元（含税）"),
                    term("付款时间", "现在一次性支付，不会自动续费"),
                    term("开始时间", "付款成功后立即可用"),
                    term("有效期", "到 " + until.format(YMD) + "（购买后 " + cfg.i("super.validDays") + " 天），过期未用的失效"),
                    term("如何取消", "单次购买，没有自动续费"),
                    term("退款", "没有送达的不计次；付款后原则上不退款，重复扣款或系统故障时全额退款"),
                    cardTerm()));
            }
            case "MM" -> {
                Row c = db.one("select c.*, s.name staff_name from mm_contracts c join staff s on s.id=c.staff_id where c.id=? and c.user_id=?", contractId, userId);
                if (c != null && unpaid(c)) return resumeQuote(c, now);
                if (c == null || !c.str("status").equals("offered")) throw ApiException.notFound();
                if (!c.has("outlineAt") || !c.has("eConsentAt")) throw ApiException.conflict("请先同意电子交付，并阅读概要书面");
                int fee = c.i("monthlyFee"), m = c.i("months");
                String name = mmName(c);
                if (m == 1) return new Quote("mm", name + " 1 个月", "MM", 1, 1, fee, fee, null, c, List.of(
                    term("商品", name + " 1 个月，负责红娘：" + c.str("staffName")),
                    term("价格", yen(fee) + " 日元（含税）"),
                    term("付款时间", "现在一次性支付，到期不会自动续约，也不再扣款"),
                    term("开始时间", "付款成功后立即开始，含 VIP 权益"),
                    term("合同期间", now.format(YMD) + " 至 " + Plans.addMonths(now, 1, now.getDayOfMonth()).format(YMD)),
                    term("如何取消", "可随时中途解约，按合同书面的约定结算"),
                    term("退款", "中途解约时退还未提供服务的费用，扣除法定上限以内的解约金"),
                    cardTerm()));
                return new Quote("mm", "红娘服务（" + m + " 个月合同，第 1 个月）", "MM", 1, 1, fee, fee, null, c, List.of(
                    term("商品", name + " " + m + " 个月，负责红娘：" + c.str("staffName")),
                    term("价格", "每月 " + yen(fee) + " 日元，" + m + " 个月合计 " + yen(c.i("total")) + " 日元（含税）" + (c.i("successFee") > 0 ? "。成婚后另付成婚费 " + yen(c.i("successFee")) + " 日元（含税）" : "")),
                    term("付款时间", "现在支付第 1 个月；之后每月 " + now.getDayOfMonth() + " 日扣款，共 " + m + " 次，不会自动续约"),
                    term("开始时间", "付款成功后立即开始，含 VIP 权益"),
                    term("合同期间", now.format(YMD) + " 至 " + Plans.addMonths(now, m, now.getDayOfMonth()).format(YMD)),
                    term("如何取消", c.bool("special") ? "收到合同书面之日起 8 天内可以无条件解约并全额退款；之后可随时中途解约，按合同书面的约定结算" : "可随时中途解约，按合同书面的约定结算"),
                    term("退款", "中途解约时退还未提供服务的费用，扣除法定上限以内的解约金"),
                    cardTerm()));
            }
            default -> {
                Shop shop = shop(item);
                if (shop == null || w.ref == null) throw ApiException.bad("商品无效");
                Shop.Goods g = shop.quote(userId, w.ref);
                return new Quote(shop.kind(), g.title(), null, 0, 1, g.amount(), g.amount(), null, null, g.terms());
            }
        }
    }
    /** 合同对应的商品名称。 */
    public static String mmName(Row contract) { return switch (contract.str("kind")) { case "trial" -> "红娘体验"; case "target" -> "定向寻偶"; default -> "基础红娘服务"; }; }

    /** 合同因为没有扣到款而暂停：没有生效中的订阅，也还有没付的月份。 */
    public boolean unpaid(Row contract) {
        return contract.str("status").equals("paused") && !db.exists("select 1 from subscriptions where contract_id=? and status in ('active','grace')", contract.lng("id")) && paidMonths(contract.lng("id")) < contract.i("months");
    }
    private int paidMonths(long contractId) { return (int) db.num("select coalesce(max(period_no),0) from subscriptions where contract_id=?", contractId); }

    private Quote resumeQuote(Row c, LocalDateTime now) {
        int fee = c.i("monthlyFee"), m = c.i("months"), n = paidMonths(c.lng("id")) + 1, left = m - n;
        LocalDateTime end = c.time("endAt").plus(Duration.between(c.time("pausedAt"), now));
        return new Quote("mm", "红娘服务（第 " + n + " 个月，恢复服务）", "MM", 1, 1, fee, fee, null, c, List.of(
            term("商品", mmName(c) + "第 " + n + " 个月（合同共 " + m + " 个月），负责红娘：" + c.str("staffName")),
            term("价格", yen(fee) + " 日元（含税）"),
            term("付款时间", left == 0 ? "现在支付最后 1 个月，之后不再扣款" : "现在支付第 " + n + " 个月；之后每月 " + now.getDayOfMonth() + " 日扣款，还有 " + left + " 次，不会自动续约"),
            term("开始时间", "付款成功后立即恢复服务，含 VIP 权益"),
            term("合同期间", "到 " + end.format(YMD) + "（按暂停的天数顺延）"),
            term("如何取消", "可随时中途解约，按合同书面的约定结算"),
            term("退款", "中途解约时退还未提供服务的费用，扣除法定上限以内的解约金"),
            cardTerm()));
    }

    // ---------------------------------------------------------------- 付款
    public Map<String, Object> checkout(Row user, Want w, int seenAmount, String requestKey) {
        long uid = user.lng("id");
        Row again = db.one("select * from orders where user_id=? and request_key=?", uid, requestKey);
        if (again != null) return outcome(again, null); // 重复点击或网络重试：返回第一次的结果
        for (Row o : db.list("select * from orders where user_id=? and status='pending' and created_at<=?", uid, clock.now().minusMinutes(2))) finish(o); // 先弄清上一笔的结果，避免付两次
        Quote q = quote(uid, w);
        if (q.amount != seenAmount) throw new ApiException(409, "price_changed", "金额有变化，请重新确认");
        PaymentProvider.Card card = card(uid);
        if (card == null) throw new ApiException(400, "need_card", "请先添加付款方式");
        LocalDateTime now = clock.now();
        long oid = db.tx(() -> {
            db.one("select id from users where id=? for update", uid);
            if (db.exists("select 1 from orders where user_id=? and status='pending'", uid)) throw ApiException.conflict("上一笔付款还在处理，请稍等片刻");
            quote(uid, w); // 拿到锁后再确认一次还能买
            Long subId = q.sub == null ? null : q.sub.lng("id");
            long id = db.insert("insert into orders(no,user_id,member_no,kind,item,plan,qty,amount,status,subscription_id,ref_id,provider,method_label,terms,request_key,created_at) values(?,?,?,?,?,?,?,?,'pending',?,?,?,?,?,?,?)",
                Crypto.hex(16), uid, user.str("memberNo"), q.kind, q.item, q.plan, q.qty, q.amount, subId, w.ref, pay.name(), card.brand() + " ****" + card.last4(),
                Json.str(Json.map("terms", q.terms, "agreedAt", now, "contractId", w.ref, "price", q.price, "months", q.months)), requestKey, now);
            db.exec("update orders set no=? where id=?", "HL-" + now.format(DateTimeFormatter.BASIC_ISO_DATE).substring(0, 8) + "-%06d".formatted(id), id);
            return id;
        });
        events.log("checkout_confirmed", uid, user.str("gender"), "item", w.item, "amount", q.amount);
        Row o = db.one("select * from orders where id=?", oid);
        PaymentProvider.Result r;
        try {
            r = q.amount == 0 ? PaymentProvider.Result.paid(null, null)
                : q.kind.equals("subscribe") || q.kind.equals("mm") ? pay.subscribe(card, q.plan, q.months, q.price, o.str("no")) : pay.payOnce(card, q.amount, q.item, o.str("no"));
        } catch (ApiException e) {
            // 没有得到回复不等于没有付款：先按订单号查询，查不到结果时保持“处理中”，由前端和定时任务继续确认
            log.warn("订单 {} 付款请求没有得到回复，改为查询结果", o.str("no"));
            try { r = ask(o); } catch (ApiException x) { r = PaymentProvider.NONE; }
        }
        return settle(o, r);
    }

    /** 向服务商查询一笔待付款订单；none 表示还不能下结论。 */
    private PaymentProvider.Result ask(Row o) {
        Object sub = o.obj("terms").get("providerSub");
        if (o.has("providerPaymentId")) return pay.check(o.str("providerPaymentId"), sub == null ? null : sub.toString());
        PaymentProvider.Card c = card(o.lng("userId"));
        PaymentProvider.Result r = c == null ? PaymentProvider.NONE : pay.find(c, Set.of("subscribe", "mm").contains(o.str("kind")), o.str("no"));
        if (!r.status().equals("none") || o.time("createdAt").isAfter(clock.now().minusMinutes(2))) return r;
        return PaymentProvider.Result.failed("支付服务没有收到这笔付款，没有扣款，请重新支付");
    }

    /** 给一笔拖了很久的订单下结论：已付款就开通，否则关闭并取消服务商那边的订阅。服务商连不上时抛出异常，下次再处理。 */
    private void finish(Row o) {
        PaymentProvider.Result r = ask(o);
        if (r.status().equals("paid")) { settle(o, r); return; }
        Object sub = r.subscriptionId() != null ? r.subscriptionId() : o.obj("terms").get("providerSub");
        if (sub != null) pay.cancelNow(sub.toString());
        db.exec("update orders set status='failed', failure=? where id=? and status='pending'", r.status().equals("failed") && r.failure() != null ? r.failure() : "没有完成付款", o.lng("id"));
        if (!o.has("providerPaymentId")) notifier.send(o.lng("userId"), "pay_closed", "/membership", "no", o.str("no")); // 当时没有告诉会员结果的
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
        return settle(o, ask(o));
    }

    /** 付款成功后开通权益。同一订单无论被调用几次只生效一次。 */
    void fulfil(long orderId, String providerSub) {
        LocalDateTime now = clock.now();
        db.run(() -> {
            if (db.exec("update orders set status='paid', paid_at=?, failure=null where id=? and status in ('pending','failed')", now, orderId) == 0) return;
            Row o = db.one("select * from orders where id=?", orderId);
            long uid = o.lng("userId");
            db.one("select id from users where id=? for update", uid);
            int price = ((Number) o.obj("terms").get("price")).intValue();
            String why = null; // 付了款但已经不能开通的原因
            switch (o.str("kind")) {
                case "subscribe" -> {
                    if (db.exists("select 1 from subscriptions where user_id=? and plan in ('VIP','SVIP') and status in ('active','grace')", uid)) why = "已经是会员，这笔是重复付款";
                    long sid = activate(o, "VIP".equals(o.str("plan")) ? "VIP" : "SVIP", o.obj("terms").get("months") instanceof Number m && m.intValue() > 0 ? m.intValue() : 1, price, providerSub, null, 1, now);
                    if (why != null) end(db.one("select * from subscriptions where id=?", sid), "refunded");
                }
                case "mm" -> {
                    long cid = ((Number) o.obj("terms").get("contractId")).longValue();
                    Row c = db.one("select * from mm_contracts where id=? for update", cid);
                    if (!c.str("status").equals("offered") && !unpaid(c)) why = "合同已撤回或已经付过款";
                    long sid = activate(o, "MM", 1, price, providerSub, why == null ? cid : null, why == null ? paidMonths(cid) + 1 : 1, now);
                    if (why != null) { end(db.one("select * from subscriptions where id=?", sid), "refunded"); break; }
                    // 红娘服务含 VIP 权益，原来的 VIP 不再续费，避免重复付费
                    for (Row s : db.list("select * from subscriptions where user_id=? and plan='VIP' and status='active' and auto_renew=1", uid)) stopRenew(s);
                    bus.publishEvent(new ContractPaid(cid, orderId));
                }
                case "upgrade" -> {
                    if (db.exec("update subscriptions set plan='SVIP', price=?, next_plan=null, next_months=null, auto_renew=1, canceled_at=null where id=? and status='active'", price, o.lng("subscriptionId")) == 0) why = "会员已经到期，没有升级";
                    else touch(o.lng("subscriptionId"));
                }
                case "super" -> {
                    db.insert("insert into super_packs(user_id,qty,order_id,created_at,expires_at) values(?,?,?,?,?)", uid, o.i("qty"), orderId, now, now.plusDays(cfg.i("super.validDays")));
                    for (int i = 0; i < o.i("qty"); i++) plans.take(uid, "super_buy", plans.dayKey(), -1);
                }
                case "renew" -> { /* 在 renewed 里处理 */ }
                default -> why = shop(o.str("kind")).deliver(o, o.lng("refId"));
            }
            if (why != null) { giveBack(o, why); return; }
            receipt(o);
            events.log("payment_succeeded", uid, null, "kind", o.str("kind"), "amount", o.i("amount"));
        });
    }

    private long activate(Row o, String plan, int months, int price, String providerSub, Long contractId, int periodNo, LocalDateTime now) {
        long sid = db.insert("insert into subscriptions(user_id,plan,status,price,months,period_no,period_start,period_end,anchor_day,contract_id,provider,provider_id,created_at) values(?,?,'active',?,?,?,?,?,?,?,?,?,?)",
            o.lng("userId"), plan, price, months, periodNo, now, Plans.addMonths(now, months, now.getDayOfMonth()), now.getDayOfMonth(), contractId, pay.name(), providerSub, now);
        db.exec("update orders set subscription_id=? where id=?", sid, o.lng("id"));
        plans.holdGifts(o.lng("userId")); // 赠送的 VIP 停止计时，付费会员结束后再用
        if (contractId != null) touch(sid); // 只剩 1 个月的合同，付款后就要告诉服务商到期不再扣款
        return sid;
    }

    /** 按规则应该全额退回的（对方取消见面、活动取消、无条件解约等）：自动退款，不用审批。须在事务里调用。已经有退款在处理的，等那一笔有结果后再退剩下的。 */
    public void giveBack(long orderId, String why) {
        Row o = db.one("select * from orders where id=? for update", orderId);
        if (o == null) return;
        if (o.str("status").equals("paid")) giveBack(o, why);
        else if (o.str("status").equals("refunding") && !db.exists("select 1 from refunds where order_id=? and status in ('requested','failed') and requested_by is null and amount>=?", orderId, o.i("amount") - o.i("refundedAmount")))
            db.exec("update orders set give_back=? where id=?", why, orderId);
    }
    /** 一笔退款有结果后：如果这个订单本来就该全额退，把剩下的也退掉。须在事务里调用。 */
    private void giveRest(long orderId) {
        Row o = db.one("select * from orders where id=? for update", orderId);
        if (!o.has("giveBack")) return;
        db.exec("update orders set give_back=null where id=?", orderId);
        if (o.str("status").equals("paid")) giveBack(o, o.str("giveBack"));
    }

    /** 不该收的钱：自动全额退回。服务商退款失败时留在后台的退款列表里，由财务重试。 */
    private void giveBack(Row o, String why) { giveBack(o, o.i("amount") - o.i("refundedAmount"), why); }
    private void giveBack(Row o, int amount, String why) {
        if (amount <= 0) return;
        long rid = requestRefund(o.lng("id"), amount, why, false, null);
        log.warn("订单 {} 自动退款：{}", o.str("no"), why);
        Db.afterCommit(() -> decideRefund(rid, true, "系统自动退款", null));
    }

    // ---------------------------------------------------------------- 和支付服务商保持一致
    /** 订阅有改动：记下待同步，提交后马上同步一次；失败时由定时任务重试。须在事务里调用。 */
    private void touch(long subId) {
        if (db.exec("update subscriptions set sync_due=?, sync_no=sync_no+1, sync_tries=0 where id=? and provider_id is not null", clock.now(), subId) == 1) Db.afterCommit(() -> sync(subId));
    }

    void sync(long subId) {
        for (int i = 0; i < 3; i++) { // 同步期间又有改动时，用最新状态再来一次
            Row s = db.one("select s.*, c.months contract_months, c.status contract_status, m.method_id from subscriptions s left join mm_contracts c on c.id=s.contract_id left join payment_methods m on m.user_id=s.user_id and m.provider=s.provider where s.id=? and s.sync_due is not null", subId);
            if (s == null || !s.str("provider").equals(pay.name())) return;
            try {
                pay.sync(new PaymentProvider.Target(s.str("providerId"), s.str("methodId"), nextPlan(s), nextMonths(s), nextPrice(s), s.bool("autoRenew") && !lastMonth(s),
                    !Set.of("active", "grace").contains(s.str("status")), "paused".equals(s.str("contractStatus")), s.time("periodEnd")));
            } catch (RuntimeException e) {
                int n = s.i("syncTries") + 1;
                db.exec("update subscriptions set sync_tries=?, sync_due=? where id=? and sync_no=?", n, clock.now().plusMinutes(Math.min(360, 1L << Math.min(n, 9))), subId, s.i("syncNo"));
                log.error("{}订阅 #{} 第 {} 次同步到支付服务商失败", n >= 5 ? "[告警] " : "", subId, n, e);
                return;
            }
            if (db.exec("update subscriptions set sync_due=null, sync_tries=0 where id=? and sync_no=?", subId, s.i("syncNo")) == 1) return;
        }
    }

    /** 红娘合同的最后一个月，之后不再扣款。s 里要有合同的月数 contract_months。 */
    private static boolean lastMonth(Row s) { return s.str("plan").equals("MM") && s.has("contractMonths") && s.i("periodNo") >= s.i("contractMonths"); }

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
        touch(s.lng("id"));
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
        if (s.has("leftAt")) throw left(s);
        if (db.exists("select 1 from subscriptions where user_id=? and plan='MM' and status in ('active','grace')", userId) && s.str("plan").equals("VIP")) throw ApiException.conflict("你的红娘服务已包含 VIP 权益，不用续费");
        db.run(() -> {
            db.exec("update subscriptions set auto_renew=1, canceled_at=null where id=?", s.lng("id"));
            touch(s.lng("id"));
        });
    }

    /** SVIP 降为 VIP：当期结束后生效。to 为 SVIP 时撤销降级。 */
    public void downgrade(long userId, String to) {
        Row s = current(userId);
        ApiException.check(s.str("plan").equals("SVIP"), "只有 SVIP 可以降级");
        db.run(() -> {
            db.exec("update subscriptions set next_plan=? where id=?", to.equals("VIP") ? "VIP" : null, s.lng("id"));
            touch(s.lng("id"));
        });
    }

    /** 下一期改成几个月；和现在一样时撤销更改。 */
    public void changeMonths(long userId, int months) {
        Row s = current(userId);
        needMonths(months);
        if (!s.str("status").equals("active") || !s.bool("autoRenew")) throw ApiException.conflict("请先恢复自动续费，再更改下一期的月数");
        db.run(() -> {
            db.exec("update subscriptions set next_months=? where id=?", months == s.i("months") ? null : months, s.lng("id"));
            touch(s.lng("id"));
        });
    }

    /** 找到对象提前离开：退回还没有开始的月份，已经开始的这个月可以用完。没有可退的月份时 refund 为 0。 */
    private Map<String, Object> leaving(Row s) {
        int m = s.i("months"), started = Plans.monthIndex(s, clock.now()) + 1;
        return Json.map("months", m, "started", started, "refund", (int) ((long) s.i("price") * (m - started) / m), "until", Plans.addMonths(s.time("periodStart"), started, s.i("anchorDay")));
    }
    /** 会员管理页用：现在离开能退多少；不适用时返回 null。 */
    public Map<String, Object> leaving(long userId) {
        Row s = db.one("select * from subscriptions where user_id=? and plan in ('VIP','SVIP') and status='active' and months>1 and left_at is null order by id desc limit 1", userId);
        if (s == null || leftBefore(userId)) return null;
        Map<String, Object> l = leaving(s);
        return (int) l.get("refund") > 0 ? l : null;
    }
    /** 已经提前离开、退过款的会员：到期前不能续费或升级，否则会按没退款的价格计算。 */
    private static ApiException left(Row sub) { return ApiException.conflict("你已经提前结束会员，" + sub.time("periodEnd").format(YMD) + " 到期后可以重新购买"); }
    private boolean leftBefore(long userId) { return db.exists("select 1 from subscriptions where user_id=? and left_at>?", userId, clock.now().minusMonths(cfg.i("terms.leaveMonths"))); }

    public void leave(long userId, int seenRefund) {
        db.run(() -> {
            db.one("select id from users where id=? for update", userId);
            Row s = current(userId);
            if (!s.str("status").equals("active") || s.i("months") < 2 || s.has("leftAt")) throw ApiException.conflict("现在的会员没有可以退回的月份");
            if (leftBefore(userId)) throw ApiException.conflict("最近 " + cfg.i("terms.leaveMonths") + " 个月里已经退过一次，不能再提前结束");
            Map<String, Object> l = leaving(s);
            int left = (int) l.get("refund"), gone = s.i("months") - (int) l.get("started");
            if (left <= 0) throw ApiException.conflict("现在的会员没有可以退回的月份");
            if (left != seenRefund) throw new ApiException(409, "price_changed", "金额有变化，请重新确认");
            List<Row> orders = db.list("select * from orders where subscription_id=? and kind in ('subscribe','renew','upgrade') and status in ('paid','refunding') and paid_at>=? order by id desc", s.lng("id"), s.time("periodStart").minusHours(1));
            if (orders.stream().anyMatch(o -> o.str("status").equals("refunding"))) throw ApiException.conflict("有一笔退款正在处理，请稍后再试");
            db.exec("update subscriptions set period_end=?, auto_renew=0, next_plan=null, next_months=null, canceled_at=?, left_at=? where id=?", l.get("until"), clock.now(), clock.now(), s.lng("id"));
            touch(s.lng("id"));
            db.exec("update users set paused=1 where id=?", userId); // 已经找到对象，不再推荐给别人
            for (Row o : orders) {
                int amt = Math.min(left, o.i("amount") - o.i("refundedAmount"));
                giveBack(o, amt, "找到对象提前离开，退回还没有开始的 " + gone + " 个月");
                left -= Math.max(0, amt);
            }
            events.log("sub_left", userId, null, "plan", s.str("plan"), "months", s.i("months"), "started", l.get("started"));
        });
    }

    /** 封禁账号时停止后续扣款：当期已付的部分不变，宽限期内的立即结束。 */
    public void stopAll(long userId) {
        for (Row s : db.list("select * from subscriptions where user_id=? and (status='active' and auto_renew=1 or status='grace')", userId)) {
            if (s.str("status").equals("grace")) expire(s);
            else stopRenew(s);
        }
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
        // 之后的续费都用新卡扣款
        db.run(() -> db.ids("select id from subscriptions where user_id=? and status='active'", userId).forEach(this::touch));
        String msg = null;
        for (Row s : db.list("select * from subscriptions where user_id=? and status='grace'", userId)) {
            int amount = nextPrice(s);
            PaymentProvider.Result r;
            try { r = pay.retry(s.str("providerId"), c, amount, "retry-" + s.lng("id") + "-" + s.i("periodNo") + "-" + c.methodId()); }
            catch (ApiException e) { msg = "新卡已保存，但补扣没有完成，请稍后再试"; continue; }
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
    private static String nextPlan(Row s) { return s.has("nextPlan") ? s.str("nextPlan") : s.str("plan"); }
    private static int nextMonths(Row s) { return s.has("nextMonths") ? s.i("nextMonths") : s.i("months"); }
    private int nextPrice(Row s) { return s.has("nextPlan") || s.has("nextMonths") ? price(nextPlan(s), nextMonths(s)) : s.i("price"); }

    /** 一期续费成功（定时任务、Webhook、换卡补扣共用）。 */
    void renewed(long subId, String paymentId, int amount) {
        LocalDateTime now = clock.now();
        db.run(() -> {
            Row s = db.one("select s.*, c.months contract_months from subscriptions s left join mm_contracts c on c.id=s.contract_id where s.id=? for update of s", subId);
            if (s == null) return;
            if (paymentId != null && db.exists("select 1 from orders where provider=? and provider_payment_id=?", pay.name(), paymentId)) return; // 重复通知
            String plan = nextPlan(s);
            int months = nextMonths(s);
            Row u = db.one("select member_no from users where id=?", s.lng("userId")), c = db.one("select brand,last4 from payment_methods where user_id=?", s.lng("userId"));
            long oid = db.insert("insert into orders(no,user_id,member_no,kind,item,plan,amount,status,subscription_id,provider,provider_payment_id,method_label,created_at,paid_at) values(?,?,?,'renew',?,?,?,'paid',?,?,?,?,?,?)",
                Crypto.hex(16), s.lng("userId"), u.str("memberNo"), plan.equals("MM") ? "红娘服务（第 " + (s.i("periodNo") + 1) + " 个月）" : "HeartLink " + plan + " " + months + " 个月（自动续费）", plan, amount, subId, pay.name(), paymentId, c == null ? null : c.str("brand") + " ****" + c.str("last4"), now, now);
            db.exec("update orders set no=? where id=?", "HL-" + now.format(DateTimeFormatter.BASIC_ISO_DATE).substring(0, 8) + "-%06d".formatted(oid), oid);
            Row o = db.one("select * from orders where id=?", oid);
            // 订阅已经结束，或红娘合同的月份已经付完，服务商却又扣了一次：退回
            boolean over = !Set.of("active", "grace").contains(s.str("status"));
            if (over || lastMonth(s)) { giveBack(o, over ? "订阅已结束，多扣的一期" : "合同月份已付完，多扣的一期"); touch(subId); return; }
            db.exec("update subscriptions set status='active', plan=?, price=?, months=?, next_plan=null, next_months=null, period_no=period_no+1, period_start=period_end, period_end=?, grace_until=null, grace_noticed_on=null where id=?",
                plan, amount, months, Plans.addMonths(s.time("periodEnd"), months, s.i("anchorDay")), subId);
            if (s.str("plan").equals("MM")) touch(subId);
            receipt(o);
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
        touch(s.lng("id"));
        if (!status.equals("refunded") && !s.str("plan").equals("MM")) notifier.send(s.lng("userId"), "sub_ended", "/plans", "plan", s.str("plan"));
    }

    /** 到期或没有扣到款而结束。红娘合同还没付完时，通知红娘模块暂停服务。 */
    private void expire(Row s) {
        end(s, "ended");
        if (s.str("plan").equals("MM") && s.i("periodNo") < db.num("select months from mm_contracts where id=?", s.lng("contractId"))) bus.publishEvent(new ContractUnpaid(s.lng("contractId")));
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
        Db.each("同步订阅", db.list("select id from subscriptions where sync_due<=? order by sync_due limit 100", now), s -> sync(s.lng("id")));
        Db.each("订阅到期处理", db.list("select s.*, c.months contract_months from subscriptions s left join mm_contracts c on c.id=s.contract_id where s.status='active' and s.period_end<=? and coalesce(c.status,'')<>'paused'", now), s -> due(s, now));
        Db.each("宽限期结束", db.list("select * from subscriptions where status='grace' and grace_until<=?", now), s -> db.run(() -> expire(s)));
        remindGrace();
        for (Row s : db.list("select * from subscriptions where status='active' and auto_renew=1 and plan<>'MM' and period_end>? and period_end<=if(coalesce(next_months,months)>1 or months>1,?,?) and (reminded_for is null or reminded_for<>period_end)", now, now.plusDays(cfg.i("terms.remindDays")), now.plusDays(3)))
            if (db.exec("update subscriptions set reminded_for=period_end where id=?", s.lng("id")) == 1)
                notifier.send(s.lng("userId"), "renew_reminder", "/membership", "plan", nextPlan(s), "date", s.time("periodEnd").format(MD), "amount", yen(nextPrice(s)));
        // 3 个月、6 个月会员关闭了自动续费的，到期前也告诉一声
        for (Row s : db.list("select * from subscriptions where status='active' and auto_renew=0 and left_at is null and plan<>'MM' and months>1 and period_end>? and period_end<=? and (reminded_for is null or reminded_for<>period_end)", now, now.plusDays(cfg.i("terms.remindDays"))))
            if (db.exec("update subscriptions set reminded_for=period_end where id=?", s.lng("id")) == 1) notifier.send(s.lng("userId"), "sub_expiring", "/plans", "plan", s.str("plan"), "date", s.time("periodEnd").format(MD));
        plans.startGifts();
    }

    private void due(Row s, LocalDateTime now) {
        if (!s.bool("autoRenew") || lastMonth(s)) { db.run(() -> expire(s)); return; }
        int amount = nextPrice(s);
        if (!pay.autoCharges()) {
            PaymentProvider.Card c = card(s.lng("userId"));
            PaymentProvider.Result r = c == null ? PaymentProvider.Result.failed("没有付款方式") : pay.payOnce(c, amount, "renew " + s.str("plan"), "renew-" + s.lng("id") + "-" + s.i("periodNo"));
            if (r.status().equals("paid")) renewed(s.lng("id"), r.paymentId(), amount);
            else renewFailed(s.lng("id"), r.failure());
        } else if (s.time("periodEnd").isBefore(now.minusHours(3))) {
            // 正常情况下由 Webhook 处理；超过 3 小时没有通知时主动查询
            PaymentProvider.Result r = pay.renewal(s.str("providerId"), s.time("periodEnd"));
            switch (r.status()) {
                case "paid" -> renewed(s.lng("id"), r.paymentId(), amount);
                case "failed" -> renewFailed(s.lng("id"), r.failure());
                case "canceled" -> db.run(() -> expire(s));
                default -> { /* 还没有结果 */ }
            }
        }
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
                case "canceled" -> {
                    if (!Set.of("active", "grace").contains(s.str("status"))) return;
                    if (!s.time("periodEnd").isAfter(clock.now().plusHours(1))) { expire(s); return; }
                    // 在服务商后台被取消：已付的当期保留，到期后不再续费
                    log.warn("订阅 #{} 在支付服务商那边被取消", s.lng("id"));
                    db.exec("update subscriptions set auto_renew=0, canceled_at=coalesce(canceled_at,?) where id=?", clock.now(), s.lng("id"));
                }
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
        Row r = db.one("select r.*, o.provider_payment_id, o.user_id, o.no, o.subscription_id, o.ref_id, o.kind order_kind, o.amount order_amount, o.refunded_amount from refunds r join orders o on o.id=r.order_id where r.id=?", refundId);
        if (r == null) throw ApiException.notFound();
        if (!Set.of("requested", "failed").contains(r.str("status"))) throw ApiException.conflict("这笔退款已经处理过了");
        if (staffId != null && staffId.equals(r.lngOrNull("requestedBy"))) throw ApiException.forbidden("退款申请人不能自己审批");
        if (!ok) {
            db.run(() -> {
                if (db.exec("update refunds set status='rejected',decided_by=?,decided_at=?,decide_note=? where id=? and status in ('requested','failed')", staffId, now, note, refundId) == 0) return;
                db.exec("update orders set status='paid' where id=?", r.lng("orderId"));
                giveRest(r.lng("orderId"));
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
            Shop shop = shop(r.str("orderKind"));
            if (shop != null) shop.refunded(db.one("select * from orders where id=?", r.lng("orderId")), r.lng("refId"), full, r.bool("revokeRights"));
            notifier.send(r.lng("userId"), "refunded", "/membership", "no", r.str("no"), "amount", yen(r.i("amount")));
            giveRest(r.lng("orderId"));
        });
    }

    /** 红娘合同暂停与恢复：暂停期间不扣款，恢复后下次扣款日顺延。 */
    public void pauseContract(long contractId, LocalDateTime since) {
        for (Row s : db.list("select * from subscriptions where contract_id=? and status='active'", contractId)) {
            if (since != null) {
                LocalDateTime end = s.time("periodEnd").plus(Duration.between(since, clock.now()));
                db.exec("update subscriptions set period_end=?, anchor_day=? where id=?", end, end.getDayOfMonth(), s.lng("id"));
            }
            touch(s.lng("id"));
        }
    }

    /** 没有结论的订单：付款请求没有得到回复的，2 分钟后开始查；本人验证没有完成的，等 30 分钟，仍未付款就关闭。 */
    public void closeStale() {
        LocalDateTime now = clock.now();
        Db.each("确认付款结果", db.list("select * from orders where status='pending' and (created_at<=? or provider_payment_id is null and created_at<=?)", now.minusMinutes(30), now.minusMinutes(2)), this::finish);
    }

    /** 合同解约时立即停止扣款和权益。 */
    public void endContractSub(long contractId, boolean refunded) {
        for (Row s : db.list("select * from subscriptions where contract_id=? and status in ('active','grace')", contractId)) end(s, refunded ? "refunded" : "ended");
    }
}
