package jp.heartlink;

import org.junit.jupiter.api.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** 资格证明、价值观问答、约见面。 */
class TrustTest extends TestBase {
    private Res cert(Http h, String kind, String doc) { return h.upload("/api/certs", "kind", kind, "docType", doc, "files", jpg, "idImage", jpg); }
    private String status(Http h, int i) { return h.get("/api/certs").ok().at("items." + i + ".status"); }

    @Test void 单身证明从提交到显示标识() {
        Http m = member("子墨", "m", 32), w = member("小雨", "f", 29), a = staff("reviewer");
        assertEquals(400, cert(m, "single", "diploma").status(), "种类要对应");
        cert(m, "single", "dokushin").ok();
        assertEquals(409, cert(m, "single", "dokushin").status(), "审核中不能重复提交");
        assertEquals("reviewing", status(m, 0));

        Res q = a.get("/admin-api/reviews?kind=cert").ok();
        long id = q.num("items.0.id");
        assertEquals(1, q.num("stats.cert"));
        Res d = a.get("/admin-api/certs/" + id).ok();
        assertEquals("未婚", d.at("claimLabel"));
        assertEquals(200, a.get("/admin-api/certs/" + id + "/0").status());
        assertEquals(200, a.get("/admin-api/certs/" + id + "/1").status());
        assertEquals(404, a.get("/admin-api/certs/" + id + "/2").status());
        assertEquals(403, staff("support").get("/admin-api/certs/" + id + "/1").status(), "只有审核员能看");
        assertEquals(1, a.get("/admin-api/dashboard").ok().<List<Map<String, Object>>>at("todo").stream().filter(x -> x.get("label").equals("待审证明")).findFirst().map(x -> ((Number) x.get("count")).intValue()).orElse(-1));

        String url = "/admin-api/certs/" + id + "/decide", today = clock.today().toString();
        assertEquals(400, a.post(url, "action", "approve", "issuedOn", today, "match", false).status(), "要确认内容一致");
        assertEquals(409, a.post(url, "action", "approve", "issuedOn", clock.today().minusMonths(4).toString(), "match", true).status(), "超过 3 个月");
        assertEquals(409, a.post(url, "action", "approve", "issuedOn", clock.today().plusDays(1).toString(), "match", true).status());
        a.post(url, "action", "approve", "issuedOn", today, "match", true).ok();
        assertEquals(409, a.post(url, "action", "reject", "reason", "x").status());
        assertEquals(404, a.get("/admin-api/certs/" + id + "/1").status(), "处理完就看不到图片");
        assertTrue(notified(m.id, "cert_ok"));
        w.get("/api/recs").ok();
        assertTrue(w.get("/api/members/" + m.id).ok().at("badges").toString().contains("单身证明"));

        // 满一年标识消失；改了婚史也要重新提交
        db.exec("update users set single_on=? where id=?", clock.today().minusDays(366), m.id);
        assertEquals("none", status(m, 0));
        db.exec("update users set single_on=? where id=?", clock.today(), m.id);
        assertEquals("approved", status(m, 0));
        m.put("/api/profile", "marriage", "divorced").ok();
        assertEquals("none", status(m, 0));
        assertFalse(w.get("/api/members/" + m.id).ok().at("badges").toString().contains("单身证明"));
    }

    @Test void 证明被驳回后可以重交_连续三次要等一天() {
        Http m = member("子墨", "m", 32), a = staff("reviewer");
        db.exec("update profiles set income='600_800' where user_id=?", m.id);
        for (int i = 0; i < 3; i++) {
            cert(m, "income", "gensen").ok();
            a.post("/admin-api/certs/" + db.num("select max(id) from certs") + "/decide", "action", "reject", "reason", "照片模糊或没有拍全").ok();
            assertEquals("rejected", status(m, 2));
        }
        assertEquals("review_cooldown", cert(m, "income", "gensen").code());
        days(2);
        cert(m, "income", "gensen").ok();
        // 图片到期删除，结果保留
        a = relogin(a);
        a.post("/admin-api/certs/" + db.num("select max(id) from certs") + "/decide", "action", "approve", "issuedOn", clock.today().toString(), "match", true).ok();
        assertTrue(db.exists("select 1 from users where id=? and income_verified=1", m.id));
        days(40);
        jobs.runAll();
        assertEquals(0, db.num("select count(*) from certs where images_deleted_at is null"));
        assertEquals(4, db.num("select count(*) from certs"));
    }

    @Test void 没做年龄确认或没填资料不能提交证明() {
        Http n = submitted("m", 30);
        assertEquals("need_age", cert(n, "single", "dokushin").code());
        Http m = member("子墨", "m", 32);
        assertEquals(409, cert(m, "income", "gensen").status(), "没有填写年收入");
    }

    @Test void 价值观合拍度只露出相同的答案() {
        Http m = member("子墨", "m", 32), w = member("小雨", "f", 29);
        String[][] same = {{"live", "japan"}, {"kids", "yes"}, {"money", "joint"}, {"chores", "half"}, {"holiday", "out"}};
        for (String[] x : same) { m.put("/api/values", "id", x[0], "a", x[1]).ok(); w.put("/api/values", "id", x[0], "a", x[1]).ok(); }
        w.get("/api/recs").ok();
        assertNull(w.get("/api/members/" + m.id).ok().at("values"), "共同答过的不到 6 题不显示");
        m.put("/api/values", "id", "conflict", "a", "now").ok();
        w.put("/api/values", "id", "conflict", "a", "write").ok();
        Res r = w.get("/api/members/" + m.id).ok();
        assertEquals(89, r.num("values.percent")); // (2+2+2+1+1) / 9
        assertEquals(5, r.size("values.same"));
        assertEquals("[有矛盾时怎么办]", r.at("values.talk").toString());
        assertFalse(r.toString().contains("当天说清楚"), "不透露对方选了什么");
        assertEquals(400, m.put("/api/values", "id", "kids", "a", "japan").status());
        assertEquals(5, m.put("/api/values", "id", "live", "a", null).ok().num("done"), "可以清除");
        // 推荐里也有，并且会影响理由
        for (Object c : (List<?>) w.get("/api/recs").ok().at("cards")) assertTrue(((Map<?, ?>) c).containsKey("values"));
    }

    @Test void 双方都想见面才会告诉两个人() {
        Http m = member("子墨", "m", 32), w = member("小雨", "f", 29);
        long t = pair(m, w);
        m.post("/api/threads/" + t + "/meet", "want", true).ok();
        assertFalse(notified(w.id, "meet_both"));
        assertFalse(w.get("/api/threads/" + t).ok().toString().contains("想见面"), "只有一方点了时，对方看不出来");
        assertEquals(false, w.get("/api/threads/" + t).ok().at("meet.both"));
        m.post("/api/threads/" + t + "/meet", "want", false).ok();
        m.post("/api/threads/" + t + "/meet", "want", true).ok();
        assertEquals(true, w.post("/api/threads/" + t + "/meet", "want", true).ok().at("both"));
        assertTrue(notified(m.id, "meet_both"), "后点的人当场就看到了，只通知先点的人");
        assertEquals(400, m.post("/api/threads/" + t + "/meet", "want", false).status());
        assertEquals(404, member("路人", "m", 30).post("/api/threads/" + t + "/meet", "want", true).status());
    }

    @Test void 约时间地点_同意_提醒_见面后的感受() {
        Http m = member("子墨", "m", 32), w = member("小雨", "f", 29);
        long t = pair(m, w);
        String at = clock.today().plusDays(2) + "T14:00", url = "/api/threads/" + t + "/dates";
        assertEquals(409, m.post(url, "at", at, "kind", "coffee", "place", "上野站的咖啡店").status(), "要先聊几句");
        m.post("/api/threads/" + t + "/messages", "text", "你好").ok();
        assertEquals("risky_text", m.post(url, "at", at, "kind", "coffee", "place", "加我微信 abc12345").code());
        assertEquals(400, m.post(url, "at", clock.today() + "T10:30", "kind", "coffee", "place", "上野站").status(), "太近");
        m.post(url, "at", at, "kind", "coffee", "place", "上野站的咖啡店").ok();
        assertEquals(409, w.post(url, "at", at, "kind", "meal", "place", "银座站").status(), "同时只有一个");
        long id = w.get("/api/threads/" + t).ok().num("meet.plan.id");
        assertEquals(409, m.post("/api/dates/" + id + "/reply", "yes", true).status(), "自己不能替对方同意");
        w.post("/api/dates/" + id + "/reply", "yes", true).ok();
        assertTrue(notified(m.id, "date_yes"));
        assertEquals("accepted", m.get("/api/threads/" + t).ok().at("meet.plan.status"));
        assertEquals(400, m.post("/api/dates/" + id + "/feedback", "v", "again").status(), "见面前不能填");

        days(1);
        jobs.runAll();
        assertFalse(notified(m.id, "date_remind"), "前一天 18:00 才提醒");
        clock.advance(java.time.Duration.ofHours(8));
        jobs.runAll();
        jobs.runAll();
        assertEquals(2, db.num("select count(*) from notifications where type='date_remind'"), "每人只提醒一次");
        days(2);
        jobs.runAll();
        assertTrue(notified(w.id, "date_after"));
        w.post("/api/dates/" + id + "/feedback", "v", "again").ok();
        assertNull(w.get("/api/threads/" + t).ok().at("meet.plan"), "填完就收起");
        assertFalse(m.get("/api/threads/" + t).ok().toString().contains("again"), "对方看不到");
    }

    @Test void 解除配对时取消约定并告诉对方() {
        Http m = member("子墨", "m", 32), w = member("小雨", "f", 29);
        long t = pair(m, w);
        m.post("/api/threads/" + t + "/messages", "text", "你好").ok();
        m.post("/api/threads/" + t + "/dates", "at", clock.today().plusDays(2) + "T14:00", "kind", "walk", "place", "代代木公园").ok();
        w.post("/api/dates/" + db.num("select max(id) from date_plans") + "/reply", "yes", true).ok();
        w.post("/api/threads/" + t + "/unmatch").ok();
        assertEquals("canceled", db.one("select status from date_plans").str("status"));
        assertTrue(notified(m.id, "date_end"));
        assertFalse(db.one("select body from notifications where user_id=? and type='date_end'", m.id).str("body").contains("小雨"), "不说是谁、为什么");
    }

    @Test void 按证明筛选() {
        Http m = member("子墨", "m", 32), w1 = member("小雨", "f", 29), w2 = member("若宁", "f", 30);
        db.exec("update users set single_on=? where id=?", clock.today().minusDays(5), w1.id);
        db.exec("update users set edu_verified=1 where id=?", w2.id);
        List<Object> base = List.of("ageMin", 20, "ageMax", 50, "prefs", List.of(), "certs");
        for (Object[] x : new Object[][]{{List.of(), 2}, {List.of("single"), 1}, {List.of("education"), 1}, {List.of("single", "education"), 0}}) {
            List<Object> q = new ArrayList<>(base);
            q.add(x[0]);
            assertEquals(((Integer) x[1]).longValue(), m.post("/api/filters/count", q.toArray()).ok().num("count"), x[0].toString());
        }
        assertEquals(400, m.post("/api/filters/count", "ageMin", 20, "ageMax", 50, "certs", List.of("rich")).status());
    }
}
