package jp.heartlink;

import jp.heartlink.common.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** 方案 v1.1 的增长和收费功能：邀请、多月会员、单次牵线、附言、合作方。 */
class GrowthTest extends TestBase {
    void set(String key, Object... kv) { Map<String, Object> m = new LinkedHashMap<>(cfg.map(key)); m.putAll(Json.map(kv)); cfg.set(key, m, null); }

    // ---------------------------------------------------------------- 邀请
    @Test void 邀请的朋友完成认证后双方各得7天VIP() {
        billing(true);
        Http a = member("子墨", "m", 32), ops = staff("ops"), rv = staff("reviewer");
        String code = a.get("/api/invite").ok().at("code");
        assertEquals(6, code.length());
        assertEquals(code, a.get("/api/invite").ok().at("code"), "邀请码不变");
        Http b = login(phone());
        assertEquals(400, b.post("/api/invites/check", "code", "XXXXXX").status());
        assertEquals(7, b.post("/api/invites/check", "code", code.toLowerCase()).ok().num("days"));
        b.post("/api/auth/register", "adult", true, "single", true, "resident", true, "gender", "f", "birthDate", clock.today().minusYears(29).toString(), "pref", "东京都", "city", "江东区", "invite", " " + code.toLowerCase() + " ").ok();
        b.id = b.get("/api/me").ok().num("id");
        assertEquals(1, a.get("/api/invite").ok().num("joined"));
        assertEquals("FREE", tier(a), "朋友还没有完成认证");
        // 只有资料通过、还没有年龄确认时不发
        b.put("/api/profile", "nickname", "小雨", "height", 165, "marriage", "single", "hasChildren", "no", "education", "bachelor", "marryWhen", "1_2y", "smoking", "no", "tags", List.of("徒步", "做饭", "电影"), "idealAgeMin", 25, "idealAgeMax", 45, "idealPrefs", List.of("东京都")).ok();
        b.upload("/api/photos", "file", jpg).ok();
        b.post("/api/profile/submit").ok();
        for (String k : List.of("photo", "profile")) rv.post("/admin-api/reviews/" + rv.get("/admin-api/reviews?kind=" + k).ok().num("items.0.id") + "/decide", "action", "approve").ok();
        assertEquals("FREE", tier(a));
        db.exec("insert into age_checks(user_id,doc_type,attempt,front_key,selfie_key,status,needs_supervisor,created_at) values(?,'license',1,'a','b','reviewing',0,?)", b.id, clock.now());
        rv.post("/admin-api/age-checks/" + db.num("select max(id) from age_checks") + "/decide", "action", "approve", "birthOnDoc", clock.today().minusYears(29).toString(), "docNo", "X123", "liveMatch", true).ok();
        assertEquals("VIP", tier(a));
        assertEquals("VIP", tier(b));
        assertTrue(notified(a.id, "vip_gift") && notified(b.id, "vip_gift"));
        assertEquals(1, db.num("select count(*) from vip_gifts where user_id=?", a.id));
        days(8);
        assertEquals("FREE", tier(a), "7 天后恢复免费");
        assertEquals(1, relogin(ops).get("/admin-api/invites").ok().num("members.verified"));
    }

    @Test void 邀请制内测必须有码_名额用完就不能用() {
        set("invite", "required", true);
        Http ops = staff("ops");
        assertEquals(400, register(login(phone()), "m", 30, "东京都").status(), "没有邀请码不能注册");
        String code = ops.post("/admin-api/invites", "note", "东京内测", "maxUses", 1, "code", "tokyo-2026").ok().at("codes.0.code");
        assertEquals("TOKYO2026", code);
        Object[] f = {"adult", true, "single", true, "resident", true, "gender", "m", "birthDate", "1995-01-01", "pref", "东京都", "city", "江东区", "invite", code};
        login(phone()).post("/api/auth/register", f).ok();
        Http late = login(phone());
        assertEquals(409, late.post("/api/auth/register", f).status());
        assertNull(db.one("select gender from users order by id desc limit 1").get("gender"), "没有用上码，也没有注册成功");
        ops.post("/admin-api/invites", "note", "第二批", "maxUses", 5).ok();
        assertEquals(409, ops.post("/admin-api/invites", "note", "重复", "maxUses", 5, "code", code).status());
    }

    @Test void 赠送的VIP接在付费会员后面_内测期不计时() {
        Http a = member("子墨", "m", 32), ops = staff("ops");
        ops.post("/admin-api/gifts", "to", "one", "memberNo", "M-" + (10000 + a.id), "days", 30, "note", "内测感谢").ok();
        assertTrue(db.exists("select 1 from vip_gifts where user_id=? and ends_at is null", a.id), "内测免费期间不计时");
        days(20);
        billing(true);
        jobs.runAll();
        assertEquals("VIP", tier(a));
        days(29);
        assertEquals("VIP", tier(a), "从正式收费开始算 30 天");
        // 期间付费：剩下的赠送天数留到付费会员结束后
        card(a, "4242");
        buy(a, "VIP").ok();
        a.post("/api/membership/cancel").ok();
        assertTrue(db.exists("select 1 from vip_gifts where user_id=? and ends_at is null and hours between 1 and 24", a.id));
        ops = relogin(ops);
        assertEquals(400, ops.post("/admin-api/gifts", "to", "all", "days", 30, "note", "首发").status(), "送给全部人要确认");
        assertEquals(1, ops.post("/admin-api/gifts", "to", "all", "days", 30, "note", "首发", "confirm", true).ok().num("count"));
        assertEquals(0, ops.post("/admin-api/gifts", "to", "all", "days", 30, "note", "首发", "confirm", true).ok().num("count"), "同一批不会重复送");
    }

    // ---------------------------------------------------------------- 多月会员
    @Test void 三个月会员到期前7天提醒_续费仍按3个月() {
        billing(true);
        Http a = member("子墨", "m", 32);
        setEmail(a);
        card(a, "4242");
        assertEquals(7500, a.post("/api/checkout/preview", "item", "VIP", "months", 3).ok().num("amount"));
        assertEquals(400, a.post("/api/checkout/preview", "item", "VIP", "months", 12).status(), "没有 12 个月");
        assertEquals("paid", buy(a, "VIP", "months", 3).ok().at("status"));
        assertEquals(3, a.get("/api/membership").ok().num("sub.months"));
        stay();
        clock.setFixed(T0.plusMonths(3).minusDays(8));
        jobs.runAll();
        assertNull(mail(a.id, "renew_reminder"));
        days(1);
        jobs.runAll();
        assertTrue(mail(a.id, "renew_reminder").contains("7,500"), "提前 7 天提醒，写明金额");
        a.post("/api/membership/months", "months", 1).ok();
        clock.setFixed(T0.plusMonths(3).plusHours(1));
        jobs.runAll();
        Row o = db.one("select * from orders where user_id=? and kind='renew'", a.id);
        assertEquals(2980, o.i("amount"), "下一期改成了按月");
        assertEquals(1, a.get("/api/membership").ok().num("sub.months"));
    }

    @Test void 找到对象提前离开_退回没开始的月份() {
        billing(true);
        Http a = member("子墨", "m", 32);
        card(a, "4242");
        buy(a, "VIP", "months", 6).ok();
        stay();
        clock.setFixed(T0.plusMonths(1).plusDays(10)); // 第 2 个月
        Res m = a.get("/api/membership").ok();
        assertEquals(12900 * 4 / 6, m.num("leave.refund"));
        assertEquals(409, a.post("/api/membership/leave", "refund", 1).status(), "金额和看到的不一样时要重新确认");
        a.post("/api/membership/leave", "refund", 8600).ok();
        assertEquals(8600, db.num("select refunded_amount from orders where user_id=? and kind='subscribe'", a.id));
        assertEquals("VIP", tier(a), "这个月可以用完");
        assertTrue((boolean) a.get("/api/me").ok().at("paused"), "不再推荐给别人");
        assertEquals(409, a.post("/api/membership/resume").status(), "已经退了款，到期前不能恢复续费");
        assertEquals(409, a.post("/api/checkout/preview", "item", "SVIP").status(), "也不能按没退款的价格升级");
        clock.setFixed(T0.plusMonths(2).plusHours(2));
        jobs.runAll();
        assertEquals("FREE", tier(a));
        assertEquals(1, db.num("select count(*) from orders where user_id=?", a.id), "没有再扣款");
        assertEquals(7500, a.post("/api/checkout/preview", "item", "VIP", "months", 3).ok().num("amount"), "到期后可以重新购买");
    }

    // ---------------------------------------------------------------- 单次牵线
    private long ask(Http a, Http b) { a.get("/api/recs").ok(); return a.post("/api/mm/singles", "to", b.id, "message", "想认识对方").ok().num("id"); }

    @Test void 对方同意后才付款_见面后回访() {
        billing(true);
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), mm = staff("matchmaker");
        a.get("/api/recs").ok();
        assertEquals(5500, a.get("/api/members/" + b.id).ok().num("single.price"));
        long id = ask(a, b);
        assertEquals(409, a.post("/api/mm/singles", "to", b.id).status(), "不能重复发起");
        assertEquals(0, b.get("/api/mm").ok().size("singles"), "红娘没问之前，对方不知道");
        assertEquals(409, a.post("/api/checkout/preview", "item", "SINGLE", "ref", id).status(), "对方没同意不能付款");
        assertEquals(1, mm.get("/admin-api/singles").ok().size("items"));
        assertEquals(409, mm.post("/admin-api/singles/" + id + "/message", "side", "b", "text", "你好").status());
        mm.post("/admin-api/singles/" + id + "/ask", "intro", "子墨是工程师，想认真认识你。", "minutes", 20).ok();
        assertTrue(notified(b.id, "single_ask"));
        assertEquals("子墨是工程师，想认真认识你。", b.get("/api/mm").ok().at("singles.0.text"));
        assertEquals(a.id, b.get("/api/mm").ok().num("singles.0.peer.id"), "能看到对方的资料");
        assertEquals(200, b.get("/api/members/" + a.id).status());
        b.post("/api/mm/singles/" + id + "/reply", "accept", true).ok();
        assertTrue(notified(a.id, "single_agreed"));
        assertEquals(404, b.post("/api/checkout/preview", "item", "SINGLE", "ref", id).status(), "对方不用付款");
        card(a, "4242");
        assertEquals("paid", buy(a, "SINGLE", "ref", id).ok().at("status"));
        assertEquals("arranging", db.one("select status from mm_singles where id=?", id).str("status"));
        mm.post("/admin-api/singles/" + id + "/meet", "at", clock.today().plusDays(3) + "T14:00", "place", "上野某咖啡馆", "minutes", 15).ok();
        assertEquals("上野某咖啡馆", b.get("/api/mm").ok().at("singles.0.place"));
        assertEquals("单次牵线见面", mm.get("/admin-api/dashboard").ok().at("soon.0.kind"), "工作台能看到接下来的见面");
        clock.setFixed(T0.plusDays(2).withHour(18));
        jobs.runAll();
        assertTrue(notified(a.id, "mm_remind") && notified(b.id, "mm_remind"));
        days(2);
        jobs.runAll();
        mm = relogin(mm);
        mm.post("/admin-api/singles/" + id + "/result", "result", "continue", "note", "双方愿意继续了解").ok();
        assertEquals("reviewed", a.get("/api/mm").ok().at("singles.0.status"));
        assertEquals(35, db.num("select sum(minutes) from mm_logs where single_id=?", id));
        Res r = staff("ops").get("/admin-api/metrics?days=30").ok();
        for (Object x : (List<?>) r.at("metrics")) if (((Map<?, ?>) x).get("name").toString().matches("单次牵线成功率|牵线见面后继续的比例")) assertEquals(100.0, ((Number) ((Map<?, ?>) x).get("rate")).doubleValue(), x.toString());
        assertTrue(r.toString().contains("脱单人数") && r.toString().contains("体验转签约率"));
    }

    @Test void 拒绝不收费_对方取消全额退款_自己取消看时间() {
        billing(true);
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), c = member("若宁", "f", 30), d = member("南乔", "f", 31), mm = staff("matchmaker");
        card(a, "4242");
        long x = ask(a, b);
        mm.post("/admin-api/singles/" + x + "/ask", "intro", "介绍").ok();
        b.post("/api/mm/singles/" + x + "/reply", "accept", false, "reason", "age").ok();
        assertTrue(notified(a.id, "single_declined"));
        assertFalse(a.get("/api/mm").ok().toString().contains("年龄不合适"), "不把对方的原因告诉发起人");
        assertEquals(0, db.num("select count(*) from orders"));
        assertEquals(409, a.post("/api/mm/singles", "to", b.id).status(), "90 天内不再问同一个人");
        // 对方取消
        long y = ask(a, c);
        mm.post("/admin-api/singles/" + y + "/ask", "intro", "介绍").ok();
        c.post("/api/mm/singles/" + y + "/reply", "accept", true).ok();
        buy(a, "SINGLE", "ref", y).ok();
        mm.post("/admin-api/singles/" + y + "/meet", "at", clock.today().plusDays(5) + "T14:00", "place", "上野").ok();
        c.post("/api/mm/singles/" + y + "/cancel").ok();
        assertEquals("refunded", db.one("select status from orders where kind='single' and ref_id=?", y).str("status"));
        assertTrue((boolean) a.get("/api/mm").ok().at("singles.0.refunded"));
        assertEquals(409, a.post("/api/mm/singles", "to", c.id).status(), "对方取消过的，90 天内也不再问");
        // 自己取消：定了时间就不退
        long z = ask(a, d);
        mm.post("/admin-api/singles/" + z + "/ask", "intro", "介绍").ok();
        d.post("/api/mm/singles/" + z + "/reply", "accept", true).ok();
        buy(a, "SINGLE", "ref", z).ok();
        mm.post("/admin-api/singles/" + z + "/meet", "at", clock.today().plusDays(5) + "T14:00", "place", "上野").ok();
        a.post("/api/mm/singles/" + z + "/cancel").ok();
        assertEquals("paid", db.one("select status from orders where kind='single' and ref_id=?", z).str("status"));
        assertTrue(notified(d.id, "single_canceled"));
    }

    @Test void 对方不回复或发起人不付款会过期_屏蔽时停止() {
        billing(true);
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), c = member("若宁", "f", 30), d = member("南乔", "f", 31), e = member("清越", "f", 30), mm = staff("matchmaker");
        long x = ask(a, b), y = ask(a, c), z = ask(a, d);
        assertEquals("最多同时请红娘问 3 位，等有结果后再来", a.post("/api/mm/singles", "to", e.id).at("message"));
        for (long i : List.of(x, y, z)) mm.post("/admin-api/singles/" + i + "/ask", "intro", "介绍").ok();
        c.post("/api/mm/singles/" + y + "/reply", "accept", true).ok();
        d.post("/api/blocks", "userId", a.id).ok();
        assertEquals("canceled", db.one("select status from mm_singles where id=?", z).str("status"));
        days(4);
        jobs.runAll();
        assertEquals("expired", db.one("select status from mm_singles where id=?", x).str("status"));
        assertEquals("expired", db.one("select status from mm_singles where id=?", y).str("status"));
        assertTrue(notified(c.id, "single_canceled"), "同意过的一方会收到通知");
    }

    @Test void 内测期免费_名额有限() {
        set("single", "freeTotal", 1);
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), c = member("若宁", "f", 30), mm = staff("matchmaker");
        a.get("/api/recs").ok();
        assertEquals(0, a.get("/api/members/" + b.id).ok().num("single.price"));
        long id = ask(a, b);
        assertEquals("内测期的免费名额已经用完", a.get("/api/members/" + c.id).ok().at("single.blocked"));
        mm.post("/admin-api/singles/" + id + "/ask", "intro", "介绍").ok();
        b.post("/api/mm/singles/" + id + "/reply", "accept", true).ok();
        assertEquals("arranging", a.get("/api/mm").ok().at("singles.0.status"), "不用付款，直接安排");
        Http mm2 = staff("matchmaker");
        assertEquals(404, mm2.get("/admin-api/singles/" + id).status(), "别的红娘看不到");
    }

    // ---------------------------------------------------------------- 附言
    @Test void 超级喜欢附的话审核通过后对方才看到() {
        set("super", "note", true);
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), rv = staff("reviewer");
        db.exec("insert into super_packs(user_id,qty,created_at,expires_at) values(?,3,?,?)", a.id, clock.now(), clock.now().plusDays(90));
        a.get("/api/recs").ok();
        assertEquals(400, a.post("/api/likes", "to", b.id, "note", "你好").status(), "普通喜欢不能附话");
        assertEquals(400, a.post("/api/likes", "to", b.id, "super", true, "note", "加我微信 abc12345").status());
        a.post("/api/likes", "to", b.id, "super", true, "note", "你拍的上野公园很好看").ok();
        assertNull(b.get("/api/likes").ok().at("items.0.note"));
        assertEquals("pending", a.get("/api/likes?tab=sent").ok().at("items.0.noteStatus"));
        long id = rv.get("/admin-api/reviews?kind=note").ok().num("items.0.id");
        assertEquals("你拍的上野公园很好看", rv.get("/admin-api/reviews/" + id).ok().at("payload.note"));
        rv.post("/admin-api/reviews/" + id + "/decide", "action", "approve").ok();
        assertEquals("你拍的上野公园很好看", b.get("/api/likes").ok().at("items.0.note"));
        assertTrue(notified(b.id, "super_note"));
        assertFalse(notified(a.id, "profile_ok"), "不当作资料审核");
    }

    // ---------------------------------------------------------------- 合作方
    @Test void 合作方须标明_同意后才转交联系方式() {
        Http a = member("子墨", "m", 32), ops = staff("ops");
        assertEquals(404, a.get("/api/partners").status(), "没打开时看不到");
        cfg.set("partners", Json.map("enabled", true), null);
        assertEquals(400, ops.post("/admin-api/partners", "name", "测试事务所", "kind", "visa", "label", "none", "intro", "代办签证").status(), "必须标明广告或合作");
        assertEquals(400, ops.post("/admin-api/partners", "name", "测试事务所", "kind", "visa", "label", "ad", "intro", "代办签证", "url", "javascript:alert(1)").status());
        long id = ops.post("/admin-api/partners", "name", "测试事务所", "kind", "visa", "label", "ad", "intro", "代办签证", "monthlyFee", 30000, "active", true).ok().num("items.0.id");
        Res l = a.get("/api/partners").ok();
        assertEquals("ad", l.at("items.0.label"));
        assertFalse(l.toString().contains("30000"), "合作费不给会员看");
        assertEquals(400, a.post("/api/partners/" + id + "/leads", "name", "陈", "contact", "090").status(), "没勾同意");
        a.post("/api/partners/" + id + "/leads", "name", "陈", "contact", "090-1111-2222", "consent", true).ok();
        assertEquals(409, a.post("/api/partners/" + id + "/leads", "name", "陈", "contact", "090-1111-2222", "consent", true).status());
        assertFalse(db.one("select contact_enc from partner_leads").str("contactEnc").contains("1111"), "加密保存");
        assertFalse(ops.get("/admin-api/partners").ok().toString().contains("1111"));
        long lead = ops.get("/admin-api/partners").ok().num("leads.0.id");
        assertEquals("090-1111-2222", ops.get("/admin-api/partners/leads/" + lead).ok().at("contact"));
        ops.post("/admin-api/partners/leads/" + lead, "status", "sent").ok();
        assertEquals(409, ops.post("/admin-api/partners/leads/" + lead, "status", "sent").status());
    }

    @Test void 新配置的取值检查() {
        Http ops = staff("ops");
        Map<String, Object> s = new LinkedHashMap<>(cfg.map("single"));
        s.put("price", 10);
        assertEquals(400, ops.put("/admin-api/config/single", "value", s, "confirm", true).status(), "低于 50 日元");
        s.put("price", 4800);
        s.put("replyDays", 0);
        assertEquals(400, ops.put("/admin-api/config/single", "value", s, "confirm", true).status());
        s.put("replyDays", 5);
        ops.put("/admin-api/config/single", "value", s, "confirm", true).ok();
        assertEquals(4800, cfg.i("single.price"));
    }

    @Test void 见面以后对方屏蔽_不算取消() {
        billing(true);
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), mm = staff("matchmaker");
        card(a, "4242");
        long id = ask(a, b);
        mm.post("/admin-api/singles/" + id + "/ask", "intro", "介绍").ok();
        b.post("/api/mm/singles/" + id + "/reply", "accept", true).ok();
        buy(a, "SINGLE", "ref", id).ok();
        mm.post("/admin-api/singles/" + id + "/meet", "at", clock.today() + "T14:00", "place", "上野").ok();
        clock.setFixed(T0.withHour(14).withMinute(5));
        b.post("/api/blocks", "userId", a.id).ok();
        assertEquals("paid", db.one("select status from orders").str("status"));
        jobs.runAll();
        assertEquals("met", db.one("select status from mm_singles").str("status"));
    }
}
