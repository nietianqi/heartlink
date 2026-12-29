package jp.heartlink;

import jp.heartlink.common.*;
import jp.heartlink.site.Site;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** 认真交往、照片隐私、幸福故事。 */
class SteadyTest extends TestBase {
    @Autowired Site site;
    static final String BODY = "第一次聊天是从周末爬山说起的，见面约在上野的咖啡馆。后来我们把住在哪里、要不要孩子、过年回谁家都谈清楚了，才决定认真在一起。谢谢当时愿意先开口的自己，也谢谢对方。";

    private static String html(Res r) { return new String(r.raw(), StandardCharsets.UTF_8); }
    private Res steady(Http h, long thread, String action, Object... kv) {
        List<Object> l = new ArrayList<>(List.of("action", action));
        l.addAll(Arrays.asList(kv));
        return h.post("/api/threads/" + thread + "/steady", l.toArray());
    }
    private void talk(Http a, Http b, long t) {
        a.post("/api/threads/" + t + "/messages", "text", "你好，很高兴认识你").ok();
        b.post("/api/threads/" + t + "/messages", "text", "你好，周末一般做什么？").ok();
    }
    private long together(Http a, Http b) {
        long t = pair(a, b);
        talk(a, b, t);
        steady(a, t, "ask").ok();
        steady(b, t, "yes").ok();
        return t;
    }
    private Res write(Http h, Object... more) {
        List<Object> l = new ArrayList<>(List.of("names", "L 和 M", "title", "从一次爬山聊起", "body", BODY, "showPref", true, "agree", true));
        l.addAll(Arrays.asList(more));
        return h.post("/api/story", l.toArray());
    }

    // ---------------------------------------------------------------- 认真交往
    @Test void 双方确认后开始认真交往_都不再出现在推荐里() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), c = member("若宁", "f", 30);
        long t = pair(a, b);
        assertEquals("none", a.get("/api/threads/" + t).ok().at("steady.state"));
        assertEquals(409, steady(a, t, "ask").status(), "还没有互相聊过");
        talk(a, b, t);
        steady(a, t, "ask").ok();
        assertEquals("mine", a.get("/api/threads/" + t).ok().at("steady.state"));
        assertEquals("asked", b.get("/api/threads/" + t).ok().at("steady.state"));
        assertTrue(notified(b.id, "steady_ask"));
        assertEquals(409, steady(a, t, "yes").status(), "不能替对方答应");
        assertEquals(409, steady(b, t, "ask").status());
        steady(b, t, "no").ok();
        assertTrue(notified(a.id, "steady_wait"));
        assertEquals("none", a.get("/api/threads/" + t).ok().at("steady.state"));
        steady(a, t, "ask").ok();
        steady(a, t, "cancel").ok();
        assertEquals(409, steady(b, t, "yes").status(), "已经收回");
        steady(a, t, "ask").ok();
        steady(b, t, "yes").ok();
        assertTrue(notified(a.id, "steady_yes"));
        Res recs = a.get("/api/recs").ok();
        assertEquals("小雨", recs.at("steady.name"));
        assertEquals(1, recs.num("steady.days"));
        assertEquals(0, recs.size("cards"));
        assertEquals(true, a.get("/api/me").ok().at("steady"));
        // 别人看不到，也不能再喜欢别人
        assertEquals(404, c.get("/api/members/" + a.id).status());
        jobs.runAll();
        assertFalse(db.exists("select 1 from recs where user_id=? and target_id=?", c.id, a.id));
        assertEquals("steady", a.post("/api/likes", "to", c.id).code());
        a.get("/api/members/" + b.id).ok();
        talk(a, b, t);
    }

    @Test void 可以同时结束和其他人的对话_结束后恢复推荐() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), c = member("若宁", "f", 30), d = member("景行", "m", 33);
        long t = pair(a, b), ac = pair(a, c), bd = pair(d, b);
        talk(a, b, t);
        assertEquals(1, a.get("/api/threads/" + t).ok().num("steady.others"));
        steady(a, t, "ask", "clear", true).ok();
        assertEquals(1, db.num("select count(*) from matches where status='active' and (a_id=? or b_id=?) and (a_id=? or b_id=?)", a.id, a.id, c.id, c.id), "对方同意之前不结束");
        steady(b, t, "yes", "clear", false).ok();
        assertFalse(db.exists("select 1 from matches where status='active' and (a_id=? or b_id=?) and (a_id=? or b_id=?)", a.id, a.id, c.id, c.id));
        assertNotEquals(200, c.post("/api/threads/" + ac + "/messages", "text", "在吗").status());
        b.post("/api/threads/" + bd + "/messages", "text", "还可以聊").ok(); // 没有勾选的一方保留原来的对话
        a.post("/api/steady/end").ok();
        assertTrue(notified(b.id, "steady_end"));
        assertFalse(notified(a.id, "steady_end"));
        assertNull(a.get("/api/recs").ok().at("steady"));
        assertEquals("none", a.get("/api/threads/" + t).ok().at("steady.state"), "可以继续聊，也可以再次确定");
        assertEquals(409, a.post("/api/steady/end").status());
        talk(a, b, t);
        steady(b, t, "ask").ok();
        steady(a, t, "yes").ok();
        assertEquals(1, a.get("/api/recs").ok().num("steady.days"), "重新计算天数");
    }

    @Test void 解除配对_屏蔽和注销时交往状态跟着结束() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29);
        long t = together(a, b);
        a.post("/api/threads/" + t + "/unmatch").ok();
        assertNull(db.one("select steady_match_id from users where id=?", b.id).get("steadyMatchId"));
        assertTrue(notified(b.id, "steady_end"));
        assertFalse(notified(a.id, "steady_end"), "自己解除的不用再通知自己");
        Http c = member("若宁", "f", 30), d = member("景行", "m", 33);
        together(d, c);
        c.post("/api/blocks", "userId", d.id).ok();
        assertNull(db.one("select steady_match_id from users where id=?", d.id).get("steadyMatchId"));
        // 注销：对方不会突然重新出现在推荐里
        Http e = member("青禾", "f", 28), f = member("家齐", "m", 31);
        together(f, e);
        db.exec("update users set status='pending_delete', delete_requested_at=? where id=?", clock.now().minusDays(8), e.id);
        jobs.runAll();
        Row r = db.one("select steady_match_id,paused from users where id=?", f.id);
        assertNull(r.get("steadyMatchId"));
        assertTrue(r.bool("paused"));
        assertTrue(notified(f.id, "steady_gone"));
    }

    @Test void 交往期间定期问候() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29);
        together(a, b);
        clock.advance(java.time.Duration.ofHours(3)); // 每天 12 点以后问候
        days(29);
        jobs.runAll();
        assertFalse(notified(a.id, "steady_check"));
        days(1);
        jobs.runAll();
        jobs.runAll();
        assertEquals(1, db.num("select count(*) from notifications where user_id=? and type='steady_check'", a.id));
        assertEquals(1, db.num("select count(*) from notifications where user_id=? and type='steady_check'", b.id));
    }

    @Test void 看板统计每一步的人数_各地区人数和注销原因() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), c = member("若宁", "f", 30);
        together(a, b);
        pair(member("景行", "m", 33), c);
        Http x = member("家齐", "m", 31);
        db.exec("update users set status='pending_delete', delete_requested_at=?, delete_reasons='[\"few\",\"busy\"]' where id=?", clock.now(), x.id);
        Http y = member("青禾", "f", 28);
        db.exec("update users set status='pending_delete', delete_requested_at=?, delete_reasons='[\"few\"]' where id=?", clock.now().minusDays(8), y.id);
        jobs.runAll();
        Http ops = staff("ops");
        Res r = ops.get("/admin-api/metrics?days=30").ok();
        Map<String, Object> n = new HashMap<>();
        for (Object o : (List<?>) r.at("funnel")) { Map<?, ?> m = (Map<?, ?>) o; n.put((String) m.get("name"), ((Number) m.get("n")).intValue()); }
        assertEquals(Map.of("注册", 5, "完成认证", 5, "有过配对", 4, "聊过天", 2, "约好见面", 0, "认真交往", 2), n);
        assertEquals("东京都", r.at("areas.0.pref"));
        assertEquals(1, r.num("areas.0.m"), "认真交往和等待注销的人不算");
        assertEquals(1, r.num("areas.0.f"));
        assertEquals(4, r.size("areas"), "已开放但还没有会员的地区也列出来");
        assertEquals("few", r.at("leave.0.k"));
        assertEquals(2, r.num("leave.0.n"), "删除资料以后，只留下原因的次数");
        assertEquals(1, ops.get("/admin-api/metrics?days=30&gender=f").ok().size("leave"));
        String csv = html(ops.get("/admin-api/metrics/export?days=30").ok());
        assertTrue(csv.contains("认真交往,2") && csv.contains("\"神奈川县\",0,0,0,0"));
    }

    // ---------------------------------------------------------------- 照片隐私
    @Test void 第一张以外的照片可以设成配对后才能看() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29);
        long first = db.num("select id from photos where user_id=?", b.id);
        long second = db.insert("insert into photos(user_id,pos,status,file_key,phash,width,height,checks,reasons,created_at) select user_id,1,'approved',file_key,phash,width,height,'{}','[]',created_at from photos where id=?", first);
        a.get("/api/recs").ok();
        a.get("/api/photos/" + second + "/card").ok();
        assertEquals(2, a.get("/api/members/" + b.id).ok().size("photos"));
        assertEquals(400, b.put("/api/settings", "photos", "none").status());
        b.put("/api/settings", "photos", "matched").ok();
        assertEquals("matched", b.get("/api/me").ok().at("settings.photos"));
        Res p = a.get("/api/members/" + b.id).ok();
        assertEquals(1, p.size("photos"));
        assertEquals(1, p.num("morePhotos"));
        a.get("/api/photos/" + first + "/card").ok();
        assertEquals(404, a.get("/api/photos/" + second + "/card").status(), "直接输入地址也看不到");
        b.get("/api/photos/" + second + "/card").ok();
        pair(a, b);
        a.get("/api/photos/" + second + "/card").ok();
        assertEquals(2, a.get("/api/members/" + b.id).ok().size("photos"));
    }

    // ---------------------------------------------------------------- 幸福故事
    @Test void 故事要双方同意并审核后才公开_可以随时撤下() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), c = member("若宁", "f", 30), ops = staff("ops"), h = web();
        assertEquals(404, h.get("/stories").status(), "没有真实故事时，页面不存在");
        assertFalse(html(h.get("/").ok()).contains("/stories"));
        assertFalse(html(h.get("/sitemap.xml").ok()).contains("/stories"));
        assertEquals(409, write(a).status(), "还没有认真交往");
        together(a, b);
        assertEquals(409, write(a).status(), "还没有满 30 天");
        days(30);
        ops = relogin(ops);
        assertEquals(true, a.get("/api/story").ok().at("can"));
        assertEquals("risky_text", write(a, "body", BODY + "想聊的加我微信 abc12345").code());
        assertEquals(400, write(a, "agree", false).status());
        write(a).ok();
        assertTrue(notified(b.id, "story_ask"));
        assertEquals(409, write(b).status(), "对方已经写了一篇");
        long id = a.get("/api/story").ok().num("story.id");
        assertEquals(409, ops.post("/admin-api/stories/" + id + "/decide", "action", "publish").status(), "对方还没有同意，工作人员也不能公开");
        assertEquals(404, c.post("/api/story/" + id + "/reply", "yes", true).status());
        assertEquals(404, a.post("/api/story/" + id + "/reply", "yes", true).status(), "不能替对方同意");
        b.post("/api/story/" + id + "/reply", "yes", true).ok();
        assertEquals(404, h.get("/stories").status(), "还没有审核");
        ops.post("/admin-api/stories/" + id + "/decide", "action", "reject", "reason", "请不要写咖啡馆的名字").ok();
        assertTrue(notified(a.id, "story_reject"));
        write(a, "title", "<b>从爬山聊起</b>").ok();
        assertEquals("asking", b.get("/api/story").ok().at("story.status"), "改过以后要重新同意");
        b.post("/api/story/" + id + "/reply", "yes", true).ok();
        ops.post("/admin-api/stories/" + id + "/decide", "action", "publish").ok();
        String s = html(h.get("/stories").ok());
        assertTrue(s.contains("L 和 M（东京都）") && s.contains("&lt;b&gt;从爬山聊起") && !s.contains("<b>从爬山"), "会员写的内容要转义");
        assertFalse(s.contains("子墨") || s.contains("小雨"), "不显示昵称");
        assertFalse(s.contains("rel=\"alternate\" hreflang=\"ja\""), "没有日文故事时，不指向不存在的日文页");
        assertEquals(404, h.get("/ja/stories").status());
        assertTrue(html(h.get("/").ok()).contains("href=\"/stories\""));
        assertTrue(html(h.get("/sitemap.xml").ok()).contains("/stories</loc>"));
        assertTrue(site.pages().stream().anyMatch(p -> p.path().equals("/stories")));
        assertEquals(404, c.post("/api/story/" + id + "/withdraw").status());
        b.post("/api/story/" + id + "/withdraw").ok();
        assertTrue(notified(a.id, "story_off"));
        assertEquals(404, h.get("/stories").status(), "撤下后马上消失");
        write(b).ok(); // 撤下后可以重新写
    }

    @Test void 对方不同意就不公开_分开后故事一起撤下() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), h = web();
        together(a, b);
        days(30);
        Http ops = staff("ops");
        write(a).ok();
        long id = a.get("/api/story").ok().num("story.id");
        b.post("/api/story/" + id + "/reply", "yes", false).ok();
        assertTrue(notified(a.id, "story_no"));
        assertNull(a.get("/api/story").ok().at("story"));
        write(a).ok();
        id = a.get("/api/story").ok().num("story.id");
        b.post("/api/story/" + id + "/reply", "yes", true).ok();
        ops.post("/admin-api/stories/" + id + "/decide", "action", "publish").ok();
        h.get("/stories").ok();
        a.post("/api/steady/end").ok();
        assertEquals("withdrawn", db.one("select status from stories where id=?", id).str("status"));
        assertEquals(404, h.get("/stories").status());
        assertEquals(403, staff("support").get("/admin-api/stories").status());
    }
}
