package jp.heartlink;

import jp.heartlink.billing.*;
import jp.heartlink.common.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** 和支付服务商之间会出的问题：断线、没有回复、多扣、在对方后台取消、欠费。 */
class BillingTest extends TestBase {
    @Autowired Billing billing;
    private int ev;

    private Row sub(Http h) { return db.one("select * from subscriptions where user_id=? order by id desc limit 1", h.id); }
    private PaymentProvider.Target remote(Http h) { return stripe.remote.get(sub(h).str("providerId")); }
    private void notice(String kind, String sub, String payment, int amount) { billing.notice(new PaymentProvider.Notice("evt_" + ++ev, "test", kind, null, sub, payment, amount, null, null)); }
    private Http vip() {
        billing(true);
        Http a = member("子墨", "m", 32);
        card(a, "4242");
        assertEquals("paid", buy(a, "VIP").ok().at("status"));
        return a;
    }

    @Test void 换卡后续费用新卡() {
        Http a = vip();
        card(a, "0341");
        assertEquals("mock_pm_0341", remote(a).methodId());
        assertTrue(remote(a).renew());
    }

    @Test void 支付服务连不上时先保存再重试() {
        Http a = vip();
        stripe.down = true;
        a.post("/api/membership/cancel").ok();
        assertEquals(false, a.get("/api/membership").at("sub.autoRenew"));
        assertNull(remote(a), "还没有通知到");
        clock.advance(Duration.ofMinutes(3));
        jobs.runAll();
        assertEquals(2, sub(a).i("syncTries"));
        stripe.down = false;
        clock.advance(Duration.ofMinutes(5));
        jobs.runAll();
        assertFalse(remote(a).renew(), "恢复后自动补上，不会继续扣款");
        assertFalse(sub(a).has("syncDue"));
        // 升级、降级、恢复续费都会带上最新的价格
        a.post("/api/membership/resume").ok();
        buy(a, "SVIP").ok();
        assertEquals("SVIP 5980 true", remote(a).plan() + " " + remote(a).price() + " " + remote(a).renew());
        a.post("/api/membership/downgrade", "to", "VIP").ok();
        assertEquals("VIP 2980", remote(a).plan() + " " + remote(a).price());
    }

    @Test void 付款没有回复但已经扣款() {
        billing(true);
        Http a = member("子墨", "m", 32);
        card(a, "4242");
        stripe.lose = "after";
        assertEquals("paid", buy(a, "VIP").ok().at("status"), "按订单号查到已经付款");
        assertEquals("VIP", tier(a));
    }

    @Test void 付款结果一时查不到() {
        billing(true);
        Http a = member("子墨", "m", 32);
        card(a, "4242");
        stripe.lose = "after";
        stripe.down = true;
        Res r = buy(a, "VIP").ok();
        assertEquals("pending", r.at("status"), "不能当作失败");
        assertEquals(409, buy(a, "VIP").status(), "结果没有确认前不能再付一次");
        clock.advance(Duration.ofMinutes(5));
        jobs.runAll();
        assertEquals("FREE", tier(a));
        assertEquals(502, buy(a, "VIP").status(), "仍然查不到时也不能再付");
        stripe.down = false;
        assertEquals("paid", a.post("/api/checkout/confirm", "orderId", r.num("orderId")).ok().at("status"));
        assertEquals("VIP", tier(a));
        assertEquals(1, db.num("select count(*) from subscriptions"));
    }

    @Test void 付款请求没有送到() {
        billing(true);
        Http a = member("子墨", "m", 32);
        card(a, "4242");
        stripe.lose = "before";
        assertEquals("pending", buy(a, "VIP").ok().at("status"), "刚发出时还不能下结论");
        clock.advance(Duration.ofMinutes(3));
        jobs.runAll();
        assertEquals("failed", db.one("select status from orders").str("status"));
        assertTrue(notified(a.id, "pay_closed"));
        stripe.lose = null;
        assertEquals("paid", buy(a, "VIP").ok().at("status"));
    }

    @Test void 重复付款自动退回() {
        billing(true);
        Http a = member("子墨", "m", 32);
        card(a, "0002");
        assertEquals("failed", buy(a, "VIP").ok().at("status"));
        String no = db.one("select no from orders").str("no");
        card(a, "4242");
        buy(a, "VIP").ok();
        // 第一笔其实在银行那边迟到成功了
        billing.notice(new PaymentProvider.Notice("evt_late", "test", "paid", no, "sub_late", "pi_late", 2980, null, null));
        assertEquals(2980, stripe.refunds.get("pi_late"));
        assertTrue(stripe.remote.get("sub_late").ended(), "多出来的订阅要取消，否则每个月都会扣两次");
        assertEquals("refunded", db.one("select status from orders where no=?", no).str("status"));
        assertEquals(1, db.num("select count(*) from subscriptions where status='active'"));
        assertEquals("VIP", tier(a));
        // 会员结束后又扣了一期，同样退回
        String sid = sub(a).str("providerId").equals("sub_late") ? db.one("select provider_id from subscriptions where status='active'").str("providerId") : sub(a).str("providerId");
        a.post("/api/membership/cancel").ok();
        clock.setFixed(LocalDateTime.of(2027, 1, 10, 10, 30));
        jobs.runAll();
        assertEquals("FREE", tier(a));
        notice("paid", sid, "pi_after", 2980);
        assertEquals(2980, stripe.refunds.get("pi_after"));
        assertEquals("FREE", tier(a));
    }

    @Test void 在服务商后台取消() {
        stripe.auto = true;
        Http a = vip();
        notice("canceled", sub(a).str("providerId"), null, 0);
        assertEquals("VIP", tier(a), "已付的当期保留");
        assertEquals(false, a.get("/api/membership").at("sub.autoRenew"));
        clock.setFixed(LocalDateTime.of(2027, 1, 10, 10, 30));
        jobs.runAll();
        assertEquals("FREE", tier(a));
        // 通知丢失时，到期后主动查到
        Http b = member("小雨", "f", 29);
        card(b, "4242");
        buy(b, "VIP").ok();
        stripe.renewal = new PaymentProvider.Result("canceled", null, null, null, null);
        clock.setFixed(LocalDateTime.of(2027, 2, 10, 14, 0));
        jobs.runAll();
        assertEquals("FREE", tier(b));
    }

    @Test void 一条出错不影响其他会员() {
        billing(true);
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29);
        card(a, "0341");
        buy(a, "VIP").ok();
        card(b, "4242");
        buy(b, "VIP").ok();
        stripe.broken.add("0341");
        clock.setFixed(LocalDateTime.of(2027, 1, 10, 10, 30));
        jobs.runAll();
        assertEquals(2, sub(b).i("periodNo"), "前面的会员出错，后面的照常续费");
        assertEquals(1, sub(a).i("periodNo"));
    }

    @Test void 封禁后不再续费() {
        Http a = vip(), admin = staff("reviewer");
        admin.post("/admin-api/members/" + a.id + "/action", "action", "ban", "note", "诈骗").ok();
        assertFalse(sub(a).bool("autoRenew"));
        assertFalse(remote(a).renew());
    }

    @Test void 红娘合同付满月数后不再扣款() {
        stripe.auto = true;
        Http a = member("子墨", "m", 32), mm = staff("matchmaker");
        contract(a, mm);
        String sid = sub(a).str("providerId");
        assertTrue(remote(a).renew());
        clock.setFixed(LocalDateTime.of(2027, 1, 10, 10, 1));
        notice("paid", sid, "pi_2", 19800);
        assertTrue(remote(a).renew(), "还有第 3 个月");
        clock.setFixed(LocalDateTime.of(2027, 2, 10, 10, 1));
        notice("paid", sid, "pi_3", 19800);
        assertFalse(remote(a).renew(), "最后一个月开始时就通知服务商到期停止");
        clock.setFixed(LocalDateTime.of(2027, 3, 10, 9, 59));
        notice("paid", sid, "pi_4", 19800);
        assertEquals(19800, stripe.refunds.get("pi_4"), "多扣的一期退回");
        assertEquals(3, sub(a).i("periodNo"));
        clock.setFixed(LocalDateTime.of(2027, 3, 10, 10, 1));
        jobs.runAll();
        assertEquals("ended", db.one("select status from mm_contracts").str("status"));
        assertFalse(notified(a.id, "mm_unpaid"));
    }

    @Test void 红娘合同欠费暂停后补交() {
        Http a = member("子墨", "m", 32), mm = staff("matchmaker");
        long c = contract(a, mm);
        card(a, "0341");
        clock.setFixed(LocalDateTime.of(2027, 1, 10, 10, 30));
        jobs.runAll();
        assertEquals("grace", sub(a).str("status"));
        clock.setFixed(LocalDateTime.of(2027, 1, 13, 10, 0));
        jobs.runAll();
        assertEquals("paused", db.one("select status from mm_contracts").str("status"), "没有付款就不能继续服务");
        assertTrue(notified(a.id, "mm_unpaid"));
        assertEquals("FREE", tier(a));
        assertEquals(true, a.get("/api/mm").ok().at("contract.unpaid"));
        mm = relogin(mm);
        assertEquals(409, mm.post("/admin-api/mm/clients/" + c + "/contract", "action", "resume").status(), "红娘不能绕过付款直接恢复");
        card(a, "4242");
        clock.setFixed(LocalDateTime.of(2027, 1, 15, 10, 0));
        Res p = a.post("/api/checkout/preview", "item", "MM", "contractId", c).ok();
        assertTrue(p.at("title").toString().contains("第 2 个月"), p.toString());
        assertEquals("paid", buy(a, "MM", "contractId", c).ok().at("status"));
        Row k = db.one("select * from mm_contracts");
        assertEquals("serving", k.str("status"));
        assertEquals(LocalDateTime.of(2027, 3, 12, 10, 0), k.time("endAt"), "暂停的 2 天顺延");
        assertEquals(2, sub(a).i("periodNo"));
        assertEquals("VIP", tier(a));
        assertEquals(404, a.post("/api/checkout/preview", "item", "MM", "contractId", c).status(), "付过以后不能再付");
        clock.setFixed(LocalDateTime.of(2027, 2, 15, 10, 30));
        jobs.runAll();
        assertEquals(3, sub(a).i("periodNo"));
        clock.setFixed(LocalDateTime.of(2027, 3, 15, 10, 30));
        jobs.runAll();
        assertEquals("ended", db.one("select status from mm_contracts").str("status"));
        assertEquals(3, db.num("select count(*) from orders where status='paid'"), "一共只付 3 次");
    }

    @Test void 事务提交后的操作互不影响() {
        AtomicInteger n = new AtomicInteger();
        db.run(() -> {
            Db.afterCommit(() -> { throw new IllegalStateException("测试：第一件失败"); });
            Db.afterCommit(() -> db.run(() -> Db.afterCommit(n::incrementAndGet)));
            db.run(() -> Db.afterCommit(n::incrementAndGet));
            assertEquals(0, n.get(), "提交前不执行");
        });
        assertEquals(2, n.get());
        assertThrows(ApiException.class, () -> db.run(() -> { Db.afterCommit(n::incrementAndGet); throw ApiException.notFound(); }));
        assertEquals(2, n.get(), "回滚时不执行");
        assertEquals(1, Db.each("测试", List.of(new Row(), new Row()), r -> { if (n.incrementAndGet() == 3) throw new IllegalStateException("测试"); }));
    }
}
