package jp.heartlink;

import jp.heartlink.common.*;
import org.junit.jupiter.api.*;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** 后台权限、退款、配置、红娘合同。 */
class AdminTest extends TestBase {

    @Test void 角色权限() {
        Map<String, Http> s = new LinkedHashMap<>();
        for (String r : List.of("reviewer", "matchmaker", "support", "ops", "finance", "admin")) s.put(r, staff(r));
        Object[][] rules = {
            {"/admin-api/dashboard", "reviewer,matchmaker,support,ops,finance,admin"}, {"/admin-api/reviews?kind=photo", "reviewer,admin"}, {"/admin-api/reports", "reviewer,admin"},
            {"/admin-api/members", "reviewer,support,ops,admin"}, {"/admin-api/support", "support,admin"}, {"/admin-api/mm/clients", "matchmaker,admin"}, {"/admin-api/mm/consults", "matchmaker,admin"}, {"/admin-api/mm/threads", "matchmaker,admin"},
            {"/admin-api/orders", "support,finance,ops,admin"}, {"/admin-api/orders/export?from=2026-12-01&to=2026-12-31", "finance,ops,admin"}, {"/admin-api/refunds", "support,finance,ops,admin"}, {"/admin-api/config", "ops,admin"},
            {"/admin-api/staff", "admin"}, {"/admin-api/audit", "admin"}, {"/admin-api/metrics", "ops,finance,admin"}, {"/admin-api/metrics/export", "ops,finance,admin"},
            {"/admin-api/singles", "matchmaker,admin"}, {"/admin-api/mm/kinds", "matchmaker,admin"}, {"/admin-api/invites", "ops,admin"}, {"/admin-api/meetups", "ops,admin"}, {"/admin-api/partners", "ops,admin"}};
        for (Object[] r : rules) s.forEach((role, h) -> assertEquals(List.of(((String) r[1]).split(",")).contains(role) ? 200 : 403, h.get((String) r[0]).status(), role + " " + r[0]));
        assertEquals(401, new Http(ADMIN).get("/admin-api/dashboard").status());
        assertTrue(s.get("admin").get("/admin-api/audit?q=导出".replace("导出", "%E5%AF%BC%E5%87%BA")).ok().num("total") >= 1, "导出有日志");
    }

    @Test void 后台登录() {
        Http h = staff("ops");
        String login = db.one("select login from staff").str("login");
        Http x = new Http(ADMIN);
        for (int i = 0; i < 5; i++) assertNotEquals(200, x.post("/admin-api/login", "login", login, "password", "wrong-password").status());
        assertNotEquals(200, x.post("/admin-api/login", "login", login, "password", "test-password").status(), "连续错误后锁定");
        h.get("/admin-api/me").ok();
        clock.advance(Duration.ofHours(13));
        assertEquals(401, h.get("/admin-api/me").status(), "12 小时后要重新登录");
        Http y = new Http(ADMIN);
        y.post("/admin-api/login", "login", login, "password", "test-password").ok();
        assertEquals(401, y.get("/admin-api/me").status(), "只有密码、没有两步验证时不能进入");
        assertNotEquals(200, y.post("/admin-api/totp", "code", "000000").status());
        y.post("/admin-api/logout").ok();
    }

    @Test void 审计日志不可改() {
        staff("ops");
        assertTrue(db.exists("select 1 from audit_logs"));
        assertThrows(Exception.class, () -> db.exec("update audit_logs set action='x'"));
        assertThrows(Exception.class, () -> db.exec("delete from audit_logs"));
    }

    @Test void 会员管理() {
        Http a = member("子墨", "m", 32), r = staff("reviewer"), s = staff("support");
        String no = "M-" + (10000 + a.id);
        for (String q : List.of(no, "09012340001", "%E5%AD%90%E5%A2%A8")) assertEquals(a.id, r.get("/admin-api/members?q=" + q).ok().num("items.0.id"), q);
        for (String st : List.of("verified", "restricted", "waitlist", "open")) r.get("/admin-api/members?status=" + st).ok();
        Res d = s.get("/admin-api/members/" + a.id).ok();
        assertFalse(d.toString().contains("9012340001"), "默认只显示掩码");
        assertEquals(400, s.post("/admin-api/members/" + a.id + "/contact", "reason", "看").status());
        assertEquals("+819012340001", s.post("/admin-api/members/" + a.id + "/contact", "reason", "会员来电核对身份").ok().at("phone"));
        assertTrue(db.exists("select 1 from audit_logs where action='查看联系方式' and target=?", no));
        assertEquals(400, s.post("/admin-api/members/" + a.id + "/correct", "gender", "m", "birthDate", "1994-01-01", "reason", "填错了").status(), "年龄确认后不能改");
        r.post("/admin-api/members/" + a.id + "/action", "action", "restrict", "note", "发送广告").ok();
        assertEquals(2, a.get("/api/me").num("restrict.level"));
        r.post("/admin-api/members/" + a.id + "/action", "action", "unrestrict", "note", "核实无误").ok();
        assertNull(a.get("/api/me").at("restrict"));
        r.post("/admin-api/members/" + a.id + "/action", "action", "reset", "note", "资料不实").ok();
        assertEquals("onboarding", a.get("/api/me").at("stage"));
        Http n = login(phone());
        register(n, "m", 30, "东京都").ok();
        long nid = db.num("select max(id) from users");
        s.post("/admin-api/members/" + nid + "/correct", "gender", "f", "birthDate", "1994-01-01", "reason", "本人来信更正").ok();
        assertEquals("f", n.get("/api/me").at("gender"));
    }

    @Test void 退款审批() {
        billing(true);
        Http a = member("子墨", "m", 32), s = staff("support"), f = staff("finance");
        card(a, "4242");
        buy(a, "VIP").ok();
        long oid = s.get("/admin-api/orders").ok().num("items.0.id");
        assertEquals(400, s.post("/admin-api/orders/" + oid + "/refund", "amount", 99999, "reason", "重复扣款").status());
        assertEquals(403, f.post("/admin-api/orders/" + oid + "/refund", "amount", 2980, "reason", "重复扣款").status());
        long rid = s.post("/admin-api/orders/" + oid + "/refund", "amount", 2980, "reason", "重复扣款", "revoke", true).ok().num("id");
        assertEquals(403, s.post("/admin-api/refunds/" + rid + "/decide", "action", "approve").status(), "客服不能审批");
        assertEquals("VIP", tier(a));
        f.post("/admin-api/refunds/" + rid + "/decide", "action", "approve").ok();
        assertEquals(409, f.post("/admin-api/refunds/" + rid + "/decide", "action", "approve").status());
        assertEquals("FREE", tier(a));
        assertEquals("refunded", f.get("/admin-api/refunds").at("0.status") == null ? "" : db.one("select status from orders").str("status"));
        String csv = new String(f.get("/admin-api/orders/export?from=2026-12-01&to=2026-12-31").ok().raw(), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(csv.contains("2980") && csv.contains("HL-20261210-"));
    }

    @Test void 配置() {
        Http o = staff("ops"), adm = staff("admin");
        Res c = o.get("/admin-api/config").ok();
        assertNotNull(c.at("values.prices.VIP"));
        assertEquals(400, o.put("/admin-api/config/prices", "value", Map.of("VIP", 3300)).status(), "要二次确认");
        assertEquals(400, o.put("/admin-api/config/prices", "value", Map.of("VIP", -1), "confirm", true).status());
        assertEquals(400, o.put("/admin-api/config/billing", "value", Map.of("enabled", true), "confirm", true).status(), "没填经营者信息不能开付费");
        assertEquals(400, o.put("/admin-api/config/openPrefs", "value", List.of("不存在"), "confirm", true).status());
        Map<String, Object> p = new HashMap<>(o.get("/admin-api/config").<Map<String, Object>>at("values.prices"));
        p.put("VIP", 3300);
        o.put("/admin-api/config/prices", "value", p, "confirm", true).ok();
        assertEquals(3300, web().get("/api/public").num("prices.VIP"));
        assertEquals("修改配置", db.one("select action from audit_logs order by id desc limit 1").str("action"));
        long id = adm.post("/admin-api/staff", "login", "newone", "name", "新人", "role", "support", "password", "long-enough-1").ok().num("id");
        adm.put("/admin-api/staff/" + id, "name", "新人", "role", "reviewer", "active", false).ok();
        assertEquals(400, adm.put("/admin-api/staff/" + adm.id, "name", "我", "role", "ops", "active", true).status());
    }

    @Test void 指标() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), o = staff("ops");
        pair(a, b);
        Res m = o.get("/admin-api/metrics?days=7").ok();
        assertEquals(7, m.size("daily"));
        assertEquals(1, m.num("daily.6.matches"));
        assertEquals(1, m.num("pool.m"));
        o.get("/admin-api/metrics?days=30&gender=f").ok();
        assertEquals(400, o.get("/admin-api/metrics?gender=x").status());
        for (Http h : List.of(staff("reviewer"), staff("matchmaker"), staff("support"), staff("finance"), staff("admin"), o)) h.get("/admin-api/dashboard").ok();
    }

    private long contract(Http client, Http mm, int months) {
        billing(true);
        long c = mm.post("/admin-api/mm/contracts", "userId", client.id, "months", months).ok().num("id");
        client.post("/api/mm/contracts/" + c + "/accept", "electronic", true, "outline", true).ok();
        card(client, "4242");
        buy(client, "MM", "contractId", c).ok();
        return c;
    }
    private void consulted(Http client, Http mm) {
        assertTrue(client.get("/api/mm/slots").ok().size("slots") != 0);
        client.post("/api/mm/consults", "slotAt", clock.today().plusDays(1) + "T14:00", "mode", "video", "message", "想了解").ok();
        long id = mm.get("/admin-api/mm/consults").ok().num("0.id");
        mm.post("/admin-api/mm/consults/" + id + "/confirm", "info", "https://meet.example.com/x").ok();
        mm.post("/admin-api/mm/consults/" + id + "/done", "note", "已说明").ok();
    }

    @Test void 红娘合同中途解约() {
        Http a = member("子墨", "m", 32), mm = staff("matchmaker"), fin = staff("finance");
        consulted(a, mm);
        long c = contract(a, mm, 3);
        assertTrue(a.get("/api/mm/contracts/" + c).ok().toString().contains("8"), "合同页说明冷静期");
        days(10); // 已过 8 天冷静期
        jobs.runAll();
        Res d = a.get("/api/mm/contracts/" + c).ok();
        assertEquals("midterm", d.at("settlement.kind"), d.at("settlement").toString());
        long refund = d.num("settlement.refund");
        assertTrue(refund > 0 && refund < 19800, "退款 " + refund);
        a.post("/api/mm/contracts/" + c + "/terminate").ok();
        assertEquals(refund, db.num("select amount from refunds"));
        assertEquals("requested", db.one("select status from refunds").str("status"), "由财务审批后退款");
        relogin(fin).post("/admin-api/refunds/" + db.num("select id from refunds") + "/decide", "action", "approve").ok();
        assertEquals(refund, db.num("select refunded_amount from orders"));
        assertEquals("FREE", tier(a));
    }

    @Test void 红娘工作台权限和暂停() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), mm = staff("matchmaker"), other = staff("matchmaker");
        consulted(a, mm);
        long c = contract(a, mm, 6);
        assertEquals(404, other.get("/admin-api/mm/clients/" + c).status(), "只能看自己负责的客户");
        assertEquals(1, mm.get("/admin-api/mm/clients").ok().size(""));
        mm.put("/admin-api/mm/clients/" + c, "wishes", "性格稳重", "dealbreakers", "吸烟", "criteria", Map.of("ageMin", 25, "ageMax", 35, "prefs", List.of("东京都"))).ok();
        assertEquals(1, mm.get("/admin-api/mm/clients/" + c + "/candidates").ok().size("items"));
        mm.get("/admin-api/mm/clients/" + c + "/candidates/" + b.id).ok();
        assertEquals(200, mm.get("/admin-api/mm/photos/" + db.num("select id from photos where user_id=?", b.id)).status());
        mm.post("/admin-api/mm/clients/" + c + "/log", "body", "电话沟通 20 分钟").ok();
        mm.post("/admin-api/mm/clients/" + c + "/message", "text", "你好，我是你的红娘。").ok();
        long t = a.get("/api/mm").ok().num("threadId");
        a.post("/api/threads/" + t + "/messages", "text", "你好林老师").ok();
        assertTrue(mm.get("/admin-api/mm/clients/" + c).ok().toString().contains("你好林老师"));
        mm.get("/admin-api/mm/threads").ok();
        mm.get("/admin-api/mm/threads/" + t).ok();
        assertEquals(404, other.get("/admin-api/mm/threads/" + t).status());
        mm.post("/admin-api/mm/threads/" + t, "text", "周末方便吗？").ok();
        days(9);
        jobs.runAll();
        mm = relogin(mm);
        mm.post("/admin-api/mm/clients/" + c + "/contract", "action", "pause").ok();
        assertEquals("paused", a.get("/api/mm/contracts/" + c).at("status"));
        LocalDateTime end = db.one("select end_at e from mm_contracts").time("e");
        days(20);
        jobs.runAll();
        mm = relogin(mm);
        mm.post("/admin-api/mm/clients/" + c + "/contract", "action", "resume").ok();
        assertEquals(end.plusDays(20).toLocalDate(), db.one("select end_at e from mm_contracts").time("e").toLocalDate(), "暂停的天数顺延");
    }

    @Test void 红娘推荐超时自动取消() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), mm = staff("matchmaker");
        consulted(a, mm);
        long c = contract(a, mm, 3);
        long r = mm.post("/admin-api/mm/clients/" + c + "/recs", "targetId", b.id, "reason", "两位都住在江东区，周末都喜欢徒步和做饭，结婚时间的想法也一致，性格上一静一动，很适合先见一面。").ok().num("id");
        days(8);
        jobs.runAll();
        assertNotEquals("wait_a", db.one("select status from mm_recs where id=?", r).str("status"), "7 天没回复自动结束");
        a.post("/api/mm/consults", "slotAt", clock.today().plusDays(1) + "T14:00", "mode", "video");
    }

    @Test void 举报处理的其他结果() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), r = staff("reviewer");
        pair(a, b);
        b.upload("/api/reports", "targetId", a.id, "reason", "harass", "detail", "说话不礼貌").ok();
        long id = r.get("/admin-api/reports?tab=open").ok().num("items.0.id");
        r.post("/admin-api/reports/" + id + "/decide", "decision", "warn", "note", "提醒注意语气").ok();
        assertTrue(notified(a.id, "sanction"));
        assertEquals(1, r.get("/admin-api/reports?tab=closed").ok().size("items"));
        assertEquals(404, b.get("/api/members/999999").status());
        assertNotEquals(200, b.upload("/api/reports", "targetId", b.id, "reason", "other").status());
    }
}
