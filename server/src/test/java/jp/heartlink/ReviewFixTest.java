package jp.heartlink;

import jp.heartlink.common.*;
import jp.heartlink.notify.Realtime;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;

import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 复查代码时发现并修正的问题。 */
class ReviewFixTest extends TestBase {
    @Autowired Realtime realtime;
    private static final String WHY = "两位都住在江东区，周末都喜欢徒步和做饭，结婚时间的想法也一致，性格上一静一动，很适合先见一面。";

    @Test void 约好见面后对方不能来要通知() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), mm = staff("matchmaker");
        long c = contract(a, mm), rec = mm.post("/admin-api/mm/clients/" + c + "/recs", "targetId", b.id, "reason", WHY).ok().num("id");
        a.post("/api/mm/recs/" + rec + "/reply", "accept", true).ok();
        b.post("/api/mm/recs/" + rec + "/reply", "accept", true).ok();
        mm.post("/admin-api/mm/recs/" + rec + "/meet", "at", "2026-12-13T14:00", "place", "新宿某咖啡馆").ok();
        b.post("/api/blocks", "userId", a.id).ok();
        assertTrue(notified(a.id, "mm_canceled"), "对方屏蔽了自己，也要知道见面取消了");
        String text = db.one("select body from notifications where user_id=? and type='mm_canceled'", a.id).str("body");
        assertFalse(text.contains("屏蔽"), "不说明是被屏蔽");
        assertFalse(notified(b.id, "mm_canceled"));
        assertTrue(db.exists("select 1 from mm_logs where contract_id=? and body like '%推荐已取消%'", c), "红娘的服务记录里能看到");
    }

    @Test void 人工限制不会被后来的举报提前解除() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), r = staff("reviewer");
        pair(a, b);
        r.post("/admin-api/members/" + a.id + "/action", "action", "restrict", "note", "骚扰").ok();
        b.upload("/api/reports", "targetId", b.id == 0 ? 0 : a.id, "reason", "fraud").ok();
        assertNull(db.one("select restrict_until from users where id=?", a.id).time("restrictUntil"), "高风险举报：一直限制到审核结束");
        long id = db.num("select max(id) from reports");
        r.post("/admin-api/reports/" + id + "/decide", "decision", "dismiss", "note", "没有证据").ok();
        Row u = db.one("select restrict_level, restrict_until, restrict_reason from users where id=?", a.id);
        assertEquals(2, u.i("restrictLevel"));
        assertEquals(T0.plusDays(7), u.time("restrictUntil"));
        assertEquals("骚扰", u.str("restrictReason"));
    }

    @Test void 大家同时打开推荐不会出错() throws Exception {
        List<Http> all = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) { all.add(member("男" + i, "m", 30 + i % 3)); all.add(member("女" + i, "f", 29 + i % 3)); }
        for (int round = 0; round < 3; round++) { // 互为候选人的人同时生成当天的推荐
            db.exec("delete from recs");
            var gate = new java.util.concurrent.CountDownLatch(1);
            try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var jobs = all.stream().map(h -> pool.submit(() -> { gate.await(); return h.get("/api/recs"); })).toList();
                gate.countDown();
                for (var j : jobs) j.get().ok();
            }
            assertEquals(all.size() * 8L, db.num("select count(*) from recs"), "每个人都看到 8 位异性");
        }
    }

    @Test void 手机切到后台后算离线() throws Exception {
        Http a = member("子墨", "m", 32);
        WebSocket ws = a.c.newWebSocketBuilder().buildAsync(URI.create(WEB.replace("http", "ws") + "/ws"), new WebSocket.Listener() {}).join();
        wait(true, a.id);
        ws.sendText("away", true).join();
        wait(false, a.id);
        ws.sendText("ping", true).join();
        wait(true, a.id);
        ws.abort();
        wait(false, a.id);
    }
    private void wait(boolean on, long id) throws InterruptedException {
        for (int i = 0; i < 60 && realtime.isOnline(id) != on; i++) Thread.sleep(50);
        assertEquals(on, realtime.isOnline(id));
    }

    @Test void 驳回原因在后台配置() {
        Http a = submitted("m", 32), r = staff("reviewer"), o = staff("ops");
        o.put("/admin-api/config/rejects", "confirm", true, "value", Json.map("photo", List.of("照片太暗"), "profile", List.of("含联系方式"), "age", List.of("反光"))).ok();
        assertEquals(400, o.put("/admin-api/config/rejects", "confirm", true, "value", Json.map("photo", List.of(), "profile", List.of("x"), "age", List.of("x"))).status(), "不能清空");
        long id = r.get("/admin-api/reviews?kind=photo").ok().num("items.0.id");
        assertEquals("照片太暗", r.get("/admin-api/reviews/" + id).ok().at("reasons.0"));
        assertEquals(400, r.post("/admin-api/reviews/" + id + "/decide", "action", "reject", "reasons", List.of("看不清脸")).status(), "已经不在选项里");
        r.post("/admin-api/reviews/" + id + "/decide", "action", "reject", "reasons", List.of("照片太暗")).ok();
        assertEquals("照片太暗", a.get("/api/me").ok().at("progress.photos.rejected.reasons.0"));
    }

    @Test void 指标分性别() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), c = member("大伟", "m", 33), o = staff("ops");
        long t = pair(a, b);
        c.get("/api/recs").ok();
        c.post("/api/likes", "to", b.id).ok();
        b.post("/api/threads/" + t + "/messages", "text", "你好").ok();
        assertEquals("1/2", rate(o, "m", "配对率"), "男方发出 2 次喜欢，配对 1 次");
        assertEquals("1/1", rate(o, "f", "配对率"));
        assertEquals("0/1", rate(o, "m", "开聊率"));
        assertEquals("1/1", rate(o, "f", "开聊率"), "女方先开口");
        assertEquals("1/3", rate(o, "", "配对率"));
    }
    private String rate(Http o, String g, String name) {
        Res m = o.get("/admin-api/metrics?days=7&gender=" + g).ok();
        for (int i = 0; i < m.size("metrics"); i++) if (name.equals(m.at("metrics." + i + ".name"))) return m.num("metrics." + i + ".num") + "/" + m.num("metrics." + i + ".den");
        return null;
    }

    @Test void 健康检查和不存在的接口() {
        assertEquals(true, web().get("/api/health").ok().at("ok"));
        assertEquals(404, web().get("/api/no-such-thing").status());
        assertEquals(404, web().post("/api/no-such-thing").status());
        assertEquals(400, member("子墨", "m", 32).put("/api/photos/order", "ids", List.of("a")).status());
    }
}
