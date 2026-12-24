package jp.heartlink;

import jp.heartlink.common.*;
import org.junit.jupiter.api.*;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** 验收场景以外的会员端流程。 */
class FlowTest extends TestBase {
    private Http a, b;

    private void two() { a = member("子墨", "m", 32); b = member("小雨", "f", 29); }

    @Test void 公开接口和登录保护() {
        Http h = web();
        Res p = h.get("/api/public").ok();
        assertEquals(List.of("东京都", "神奈川县", "埼玉县", "千叶县"), p.at("openPrefs"));
        h.post("/api/welcome").ok();
        assertEquals(false, h.get("/api/me").at("login"));
        for (String u : List.of("/api/recs", "/api/threads", "/api/membership", "/api/mm", "/api/profile")) assertEquals(401, h.get(u).status(), u);
        assertEquals(403, h.send(h.req("/api/auth/logout").POST(java.net.http.HttpRequest.BodyPublishers.noBody())).status(), "没有自定义请求头的写操作被拒绝（防跨站请求）");
        assertEquals(404, h.get("/admin-api/me").status(), "会员端口上没有后台接口");
        assertEquals(404, new Http(ADMIN).get("/api/public").status(), "后台端口上没有会员接口");
        assertTrue(p.headers().firstValue("content-security-policy").isPresent());
        assertEquals("nosniff", p.headers().firstValue("x-content-type-options").orElse(""));
    }

    @Test void 验证码限流和邮箱登录() {
        Http h = web();
        String code = h.post("/api/auth/otp", "channel", "email", "target", "Test@Example.com").ok().at("devCode");
        assertEquals(429, h.post("/api/auth/otp", "channel", "email", "target", "test@example.com").status(), "60 秒内不能重发");
        assertEquals("new", h.post("/api/auth/verify", "channel", "email", "target", "test@example.com", "code", code).ok().at("state"));
        assertEquals(400, h.post("/api/auth/otp", "channel", "sms", "target", "123").status());
        assertEquals(400, h.post("/api/auth/otp", "channel", "sms", "target", "0312345678").status(), "固定电话不能收短信");
        register(h, "f", 17, "东京都");
        assertEquals("declare", h.get("/api/me").at("stage"), "未满 18 岁不能注册");
        h.post("/api/auth/logout").ok();
        assertEquals(false, h.get("/api/me").at("login"));
    }

    @Test void 中断后继续注册() {
        String p = phone();
        Http h = login(p);
        register(h, "m", 30, "东京都").ok();
        h.put("/api/profile", "nickname", "半途").ok();
        clock.advance(Duration.ofMinutes(2));
        Http again = login(p);
        assertEquals("onboarding", again.get("/api/me").at("stage"));
        assertEquals("半途", again.get("/api/profile").ok().at("draft.nickname") == null ? again.get("/api/profile").at("nickname") : again.get("/api/profile").at("draft.nickname"));
        assertNotEquals(200, again.post("/api/profile/submit").status(), "必填项不全不能提交");
        assertNotEquals(200, h.put("/api/profile", "nickname", "加我微信abc123456").status(), "昵称里不能有联系方式");
    }

    @Test void 推荐筛选和撤销() {
        two();
        Http c = member("若宁", "f", 41);
        assertEquals(2, a.get("/api/recs").ok().size("cards"));
        assertEquals(20, a.get("/api/filters").ok().num("ageMin"));
        assertEquals(1, a.post("/api/filters/count", "ageMin", 20, "ageMax", 35, "prefs", List.of()).ok().num("count"));
        a.put("/api/filters", "ageMin", 20, "ageMax", 35, "prefs", List.of("东京都"), "education", List.of("bachelor")).ok();
        assertEquals(35, a.get("/api/filters").num("ageMax"));
        assertEquals(400, a.put("/api/filters", "ageMin", 40, "ageMax", 30).status());
        a.post("/api/skips", "to", b.id).ok();
        a.post("/api/skips/undo").ok();
        assertTrue(Json.str(a.get("/api/recs").ok().at("cards")).contains("小雨"));
        assertEquals(200, a.get("/api/members/" + c.id).status());
        long photo = db.num("select id from photos where user_id=?", b.id);
        assertEquals(200, a.get("/api/photos/" + photo + "/full").status());
        assertEquals(401, web().get("/api/photos/" + photo + "/full").status(), "没登录看不到照片");
    }

    @Test void 双向条件() {
        two();
        db.exec("update profiles set ideal_age_min=20, ideal_age_max=25 where user_id=?", b.id); // 小雨只想找 20–25 岁
        assertEquals(0, a.get("/api/recs").ok().size("cards"), "对方的年龄条件不符合时不推荐");
        db.exec("update profiles set ideal_age_max=50 where user_id=?", b.id);
        clock.setFixed(T0.plusDays(1));
        assertEquals(1, a.get("/api/recs").ok().size("cards"));
    }

    @Test void 喜欢列表和模糊头像() {
        billing(true);
        two();
        b.get("/api/recs").ok();
        b.post("/api/likes", "to", a.id).ok();
        Res got = a.get("/api/likes?tab=got").ok();
        assertFalse(got.toString().contains("小雨"), "免费会员看不到是谁");
        String token = got.at("items.0.blur");
        if (token == null) token = got.at("items.0.token");
        assertNotNull(token, got.toString());
        assertEquals(200, a.get(token.startsWith("/") ? token : "/api/likes/blur/" + token).status());
        card(a, "4242");
        buy(a, "VIP").ok();
        assertTrue(a.get("/api/likes?tab=got").ok().toString().contains("小雨"), "VIP 可以看到");
        for (String t : List.of("sent", "mutual", "visitors")) for (Http h : List.of(a, b)) assertTrue(List.of(200, 403).contains(h.get("/api/likes?tab=" + t).status()), t);
        assertEquals(1, b.get("/api/likes?tab=sent").ok().size("items"));
    }

    @Test void 喜欢30天过期() {
        two();
        b.get("/api/recs").ok();
        b.post("/api/likes", "to", a.id).ok();
        days(29);
        jobs.runAll();
        assertTrue(db.exists("select 1 from likes where status='active'"));
        days(2);
        jobs.runAll();
        assertFalse(db.exists("select 1 from likes where status='active'"));
    }

    @Test void 超级喜欢和聊天规则() {
        billing(true);
        cfg.set("super", Json.map("enabled", true, "price", 200, "validDays", 90, "dailyMax", 10), null);
        two();
        a.get("/api/recs").ok();
        assertEquals("need_super", a.post("/api/likes", "to", b.id, "super", true).code());
        card(a, "4242");
        Res o = buy(a, "SUPER", "qty", 3).ok();
        assertEquals("paid", o.at("status"));
        assertEquals(600, db.num("select amount from orders"));
        a.post("/api/likes", "to", b.id, "super", true).ok();
        assertEquals(2, a.get("/api/me").num("plan.supersLeft"));
        b.get("/api/recs").ok();
        long t = b.post("/api/likes", "to", a.id).ok().num("match.threadId");
        a.post("/api/matches/" + b.get("/api/threads").num("fresh.0.matchId") + "/seen");
        assertEquals("contact_early", a.post("/api/threads/" + t + "/messages", "text", "加我微信 abc12345").code(), "双方各发满条数前不能发联系方式");
        assertEquals(400, a.post("/api/threads/" + t + "/messages", "text", "  ").status());
        a.post("/api/threads/" + t + "/messages", "text", "你好").ok();
        Res l = b.get("/api/threads").ok();
        assertEquals("你好", l.at("list.0.preview") == null ? l.at("list.0.last") : l.at("list.0.preview"), l.toString());
        assertEquals(1, b.get("/api/me").num("unread.messages"));
        long mid = b.get("/api/threads/" + t).ok().num("messages.0.id");
        b.post("/api/threads/" + t + "/read", "upto", mid).ok();
        assertEquals(0, b.get("/api/me").num("unread.messages"));
        b.post("/api/threads/" + t + "/mark", "safetySeen", true, "riskAck", mid).ok();
        assertEquals(0, b.get("/api/threads/" + t + "?after=" + mid).ok().size("messages"));
        Http x = member("路人", "m", 30);
        assertEquals(404, x.get("/api/threads/" + t).status(), "别人的对话打不开");
        b.del("/api/threads/" + t).ok();
        assertEquals(0, b.get("/api/threads").size("list"));
        a.post("/api/threads/" + t + "/messages", "text", "还在吗").ok();
        assertEquals(1, b.get("/api/threads").size("list"), "有新消息时重新出现");
        a.post("/api/threads/" + t + "/unmatch").ok();
        assertEquals("ended", b.get("/api/threads/" + t).code());
    }

    @Test void 七天后发安全提示() {
        two();
        long t = pair(a, b);
        a.post("/api/threads/" + t + "/messages", "text", "你好").ok();
        days(8);
        jobs.runAll();
        assertTrue(Json.str(b.get("/api/threads/" + t).ok().at("messages")).contains("system"));
    }

    @Test void 升级降级和恢复() {
        billing(true);
        two();
        card(a, "4242");
        buy(a, "VIP").ok();
        days(10);
        Res up = a.post("/api/checkout/preview", "item", "SVIP").ok();
        assertEquals(3000L * 21 / 31, up.num("amount"), "差价按剩余天数计算");
        assertEquals("paid", buy(a, "SVIP").ok().at("status"));
        assertEquals("SVIP", tier(a));
        a.put("/api/settings", "stealth", true, "travelPref", "神奈川县").ok();
        a.post("/api/membership/downgrade", "to", "VIP").ok();
        assertEquals("SVIP", tier(a), "降级从下一期开始");
        clock.setFixed(LocalDateTime.of(2027, 1, 10, 10, 5));
        jobs.runAll();
        assertEquals("VIP", tier(a));
        assertEquals(2980, db.num("select amount from orders where kind='renew'"));
        a.post("/api/membership/cancel").ok();
        a.post("/api/membership/resume").ok();
        assertEquals(true, a.get("/api/membership").ok().at("sub.autoRenew"));
        long oid = db.num("select max(id) from orders");
        assertEquals(200, a.get("/api/orders/" + oid + "/receipt").status());
        assertEquals(404, b.get("/api/orders/" + oid + "/receipt").status(), "别人的收据打不开");
        assertEquals("need_svip", b.put("/api/settings", "stealth", true).code());
    }

    @Test void 月底扣款日() {
        billing(true);
        clock.setFixed(LocalDateTime.of(2027, 1, 31, 12, 0));
        a = member("子墨", "m", 32);
        card(a, "4242");
        buy(a, "VIP").ok();
        for (LocalDateTime t : List.of(LocalDateTime.of(2027, 2, 28, 12, 1), LocalDateTime.of(2027, 3, 31, 12, 1))) { clock.setFixed(t); jobs.runAll(); }
        assertEquals(LocalDateTime.of(2027, 4, 30, 12, 0), db.one("select period_end e from subscriptions").time("e"));
        assertEquals(3, db.num("select count(*) from orders where status='paid'"));
    }

    @Test void 设置屏蔽和通知() {
        two();
        a.put("/api/settings", "visibility", "liked", "notify", Map.of("promo", true)).ok();
        assertEquals(true, a.get("/api/me").at("settings.notify.promo"));
        assertEquals(0, b.get("/api/recs").ok().size("cards"), "只让我喜欢的人看到我");
        a.put("/api/settings", "visibility", "all").ok();
        assertEquals(1, a.post("/api/settings/companies", "name", "株式会社 Example").ok().size(""));
        String key = a.get("/api/settings/companies").at("0.key");
        assertEquals(0, a.del("/api/settings/companies/" + key).ok().size(""));
        String code = a.post("/api/contact/otp", "channel", "email", "target", "me@example.com").ok().at("devCode");
        a.post("/api/contact", "channel", "email", "target", "me@example.com", "code", code).ok();
        assertNotNull(a.get("/api/me").at("email"));
        a.post("/api/account/pause", "paused", true).ok();
        clock.setFixed(T0.plusDays(1));
        assertEquals(0, b.get("/api/recs").ok().size("cards"), "暂停后不再被推荐");
        a.post("/api/account/pause", "paused", false).ok();
        a.post("/api/blocks", "userId", b.id).ok();
        long id = a.get("/api/blocks").ok().num("0.id");
        a.del("/api/blocks/" + id).ok();
        assertEquals(0, a.get("/api/blocks").size(""));
        a.post("/api/push/subscribe", "endpoint", "https://fcm.googleapis.com/fcm/send/x", "p256dh", "k", "auth", "a").ok();
        assertEquals(400, a.post("/api/push/subscribe", "endpoint", "https://evil.example/x", "p256dh", "k", "auth", "a").status());
        assertEquals(400, a.post("/api/push/subscribe", "endpoint", "https://127.0.0.1/x", "p256dh", "k", "auth", "a").status());
        a.post("/api/push/unsubscribe", "endpoint", "https://fcm.googleapis.com/fcm/send/x").ok();
        a.post("/api/track", "name", "install_prompt");
        a.get("/api/notifications").ok();
        a.get("/api/account/delete-check").ok();
    }

    @Test void 修改资料后旧版保留到审核通过() {
        two();
        Http r = staff("reviewer");
        b.get("/api/recs").ok();
        a.put("/api/profile", "bio", "平时在公司做开发，周末喜欢爬山，也喜欢安静地看书，希望认识一个认真、有耐心的人，慢慢了解。").ok();
        assertFalse(b.get("/api/members/" + a.id).ok().toString().contains("安静地看书"));
        long id = r.get("/admin-api/reviews?kind=profile").ok().num("items.0.id");
        r.get("/admin-api/reviews/" + id).ok();
        r.post("/admin-api/reviews/" + id + "/decide", "action", "approve").ok();
        assertTrue(b.get("/api/members/" + a.id).ok().toString().contains("安静地看书"));
        a.upload("/api/photos", "file", jpg).ok();
        List<Map<String, Object>> ph = a.get("/api/profile").ok().at("photos");
        assertEquals(2, ph.size());
        a.put("/api/photos/order", "ids", List.of(ph.get(1).get("id"), ph.get(0).get("id"))).ok();
        a.del("/api/photos/" + ph.get(1).get("id")).ok();
        assertEquals(400, a.upload("/api/photos", "file", "不是图片".getBytes()).status());
    }

    @Test void 候补自动放行() {
        Http h = login(phone());
        register(h, "f", 28, "大阪府").ok();
        cfg.set("openPrefs", List.of("东京都", "大阪府"), null);
        jobs.runAll();
        assertEquals("onboarding", h.post("/api/auth/resume").ok().at("state"));
        assertEquals("onboarding", h.get("/api/me").at("stage"));
        assertTrue(notified(db.num("select id from users"), "waitlist_open"), Json.str(db.list("select type from notifications")));
    }

    @Test void 封禁后申诉() {
        two();
        Http r = staff("reviewer"), r2 = staff("reviewer");
        String p = "0901234" + "%04d".formatted(1);
        r.post("/admin-api/members/" + a.id + "/action", "action", "ban", "note", "冒用他人照片", "blockIds", false, "notifyPeers", false).ok();
        clock.advance(Duration.ofMinutes(2));
        Http again = login(p);
        assertEquals("banned", again.get("/api/me").at("stage"));
        again.post("/api/appeal", "text", "照片是我本人的").ok();
        assertNotEquals(200, again.post("/api/appeal", "text", "再申诉一次").status(), "只能申诉一次");
        long rid = r2.get("/admin-api/reports?tab=appeal").ok().num("items.0.id");
        assertNotEquals(200, r.post("/admin-api/reports/" + rid + "/appeal", "result", "revoke", "note", "自己复核").status(), "原处理人不能复核");
        r2.post("/admin-api/reports/" + rid + "/appeal", "result", "revoke", "note", "核对后确认是本人").ok();
        assertNotEquals("banned", again.get("/api/me").at("stage"), "撤销封禁后，申诉时的登录直接恢复正常");
        clock.advance(Duration.ofMinutes(2));
        assertEquals("active", login(p).get("/api/me").at("stage"), "撤销后恢复");
    }

    @Test void 客服会话() {
        a = member("子墨", "m", 32);
        Http s = staff("support");
        long t = a.post("/api/support").ok().num("threadId");
        a.post("/api/threads/" + t + "/messages", "text", "怎么改出生日期？").ok();
        assertEquals(t, s.get("/admin-api/support").ok().num("0.id"));
        assertTrue(s.get("/admin-api/support/" + t).ok().toString().contains("怎么改出生日期"));
        s.post("/admin-api/support/" + t, "text", "请告诉我正确的日期。").ok();
        assertTrue(a.get("/api/threads/" + t).ok().toString().contains("请告诉我正确的日期"));
    }
}
