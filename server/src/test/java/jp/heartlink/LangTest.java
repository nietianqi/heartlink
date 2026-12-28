package jp.heartlink;

import jp.heartlink.common.*;
import org.junit.jupiter.api.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** 界面语言：自动选择，以及日文界面里不会冒出中文。 */
class LangTest extends TestBase {
    private static final String UA = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) Safari/604.1";
    /** 访问一次公开页面，返回跳转地址；没有跳转返回空字符串。 */
    private static String go(String path, String accept, String... more) {
        var b = java.net.http.HttpRequest.newBuilder(java.net.URI.create(WEB + path)).header("User-Agent", UA);
        if (accept != null) b.header("Accept-Language", accept);
        for (int i = 0; i < more.length; i += 2) b.header(more[i], more[i + 1]);
        Res r = web().send(b);
        assertTrue(r.status() == 200 || r.status() == 302, path + " " + r.status());
        return r.headers().firstValue("location").orElse("");
    }

    @Test void 第一次打开按浏览器语言选() {
        assertEquals("/ja", go("/", "ja,en-US;q=0.9"));
        assertEquals("/ja", go("/", "en-US,en;q=0.9,ja;q=0.8,zh;q=0.7"), "看中文和日文谁在前");
        assertEquals("", go("/", "zh-CN,zh;q=0.9,ja;q=0.8"));
        assertEquals("", go("/", "zh-TW,zh-HK"), "繁体用户看中文版");
        assertEquals("", go("/", "en-US"), "都没有时用中文");
        assertEquals("", go("/", null));
        assertEquals("/pricing?utm_source=x", go("/ja/pricing?utm_source=x", "zh-CN"), "保留参数");
        assertEquals("", go("/areas/tokyo", "ja"), "没有对应版本的页面不跳");
        assertEquals("", go("/", ";;q=abc,,"), "写错的请求头不出错");
    }

    @Test void 自己选过的优先_站内点击不跳() {
        assertEquals("", go("/", "ja", "Cookie", "hl_lang=zh"));
        assertEquals("/ja", go("/", "zh-CN", "Cookie", "hl_lang=ja"));
        assertEquals("/ja", go("/", "ja", "Cookie", "hl_lang=xx"), "不认识的值当作没选过");
        assertEquals("", go("/pricing", "ja", "Referer", WEB + "/faq", "Sec-Fetch-Site", "same-origin"));
        assertEquals("/ja/pricing", go("/pricing", "ja", "Referer", "https://www.google.com/", "Sec-Fetch-Site", "cross-site"));
        var r = web().send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(WEB + "/pricing")).header("User-Agent", UA).header("Accept-Language", "ja").header("Referer", WEB + "/ja/pricing").header("Sec-Fetch-Site", "same-origin"));
        assertEquals(200, r.status());
        assertTrue(r.headers().firstValue("set-cookie").orElse("").startsWith("hl_lang=zh"), "点“中文”以后记住");
    }

    @Test void 搜索引擎不跳转_缓存按语言区分() {
        for (String bot : List.of("Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)", "Mozilla/5.0 (compatible; bingbot/2.0)", "Mozilla/5.0 (compatible; Baiduspider/2.0)")) {
            Res r = web().send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(WEB + "/")).header("User-Agent", bot).header("Accept-Language", "ja"));
            assertEquals(200, r.status());
        }
        Res r = web().send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(WEB + "/")).header("User-Agent", UA).header("Accept-Language", "ja"));
        String vary = String.join(",", r.headers().allValues("vary")).toLowerCase();
        assertTrue(vary.contains("accept-language") && vary.contains("cookie"));
        assertEquals("no-store", r.headers().firstValue("cache-control").orElse(""));
    }

    private Res ja(Http h, String method, String path, Object... kv) {
        return h.send(h.req(path).header("X-HL", "1").header("X-Lang", "ja").header("Content-Type", "application/json").method(method, kv.length == 0 && method.equals("GET") ? java.net.http.HttpRequest.BodyPublishers.noBody() : java.net.http.HttpRequest.BodyPublishers.ofString(Json.str(Json.map(kv)))));
    }

    @Test void 接口的提示和选项是日文_会员写的内容不变() {
        assertEquals("日本の携帯電話番号を入力してください（070・080・090で始まる11桁）", ja(web(), "POST", "/api/auth/otp", "channel", "sms", "target", "123").at("message"));
        Http m = member("子墨", "m", 32), w = member("小雨", "f", 29);
        db.exec("update profiles set bio='周末喜欢徒步和做饭。', occupation='会计', languages='[\"mandarin\",\"japanese\"]', years_in_japan=5, stay_plan='long' where user_id=?", w.id);
        m.get("/api/recs").ok();
        Res r = ja(m, "GET", "/api/members/" + w.id).ok();
        assertEquals("小雨", r.at("name"));
        assertEquals("周末喜欢徒步和做饭。", r.at("bio"));
        assertEquals("会计", r.at("occupation"));
        String f = r.at("fields").toString();
        assertTrue(f.contains("未婚、子どもなし"), f);
        assertTrue(f.contains("5年、"), f);
        assertFalse(f.contains("普通话"), f);
        assertEquals("ニックネームは2字以上で入力してください", ja(m, "PUT", "/api/profile", "nickname", "一").at("message"));
    }

    @Test void 通知按会员的界面语言发() {
        Http m = member("子墨", "m", 32), w = member("小雨", "f", 29);
        setEmail(m); setEmail(w);
        ja(m, "GET", "/api/me").ok();
        assertEquals("ja", db.one("select lang from users where id=?", m.id).str("lang"));
        long t = pair(w, m); // 日文用户最后点，通知照样各发各的语言
        assertEquals("マッチング成立", ja(m, "GET", "/api/notifications").ok().at("0.title"));
        assertEquals("配对成功", w.get("/api/notifications").ok().at("0.title"));
        w.post("/api/threads/" + t + "/dates", "at", clock.today().plusDays(2) + "T14:00", "kind", "coffee", "place", "上野駅");
        w.post("/api/threads/" + t + "/messages", "text", "你好").ok();
        w.post("/api/threads/" + t + "/dates", "at", clock.today().plusDays(2) + "T14:00", "kind", "coffee", "place", "上野駅").ok();
        String body = ja(m, "GET", "/api/threads/" + t).ok().at("messages").toString();
        assertTrue(body.contains("小雨さんからのお誘い：12月12日 14:00、カフェ、上野駅"), body);
        assertTrue(body.contains("你好"), "聊天内容不翻译");
        assertTrue(w.get("/api/threads/" + t).ok().toString().contains("小雨提议见面：12 月 12 日 14:00，喝咖啡，上野駅"));
    }

    @Test void 日文界面走一遍主要接口_没有缺少的翻译() {
        Lang.MISSING.clear();
        Http m = member("子墨", "m", 32), w = member("小雨", "f", 29), mm = staff("matchmaker");
        db.exec("update profiles set income='600_800', japanese='business', languages='[\"mandarin\"]', drinking='sometimes', accept_children='maybe', stay_plan='long', years_in_japan=5 where user_id>0");
        long t = pair(m, w);
        m.post("/api/threads/" + t + "/messages", "text", "你好").ok();
        long c = contract(m, mm);
        for (String p : List.of("/api/me", "/api/config", "/api/profile", "/api/recs", "/api/members/" + w.id, "/api/likes?tab=mutual", "/api/threads", "/api/threads/" + t, "/api/notifications", "/api/filters", "/api/certs", "/api/values", "/api/mm", "/api/mm/contracts/" + c, "/api/membership", "/api/safety", "/api/age", "/api/orders")) {
            Res r = ja(m, "GET", p);
            assertTrue(r.status() == 200 || r.status() == 404, p + " " + r.status());
        }
        billing(true);
        for (String item : List.of("VIP", "SVIP")) ja(w, "POST", "/api/checkout/preview", "item", item).ok();
        for (String x : List.of("/api/likes", "/api/values", "/api/threads/999", "/api/checkout/preview")) ja(m, "POST", x, "id", 1);
        Lang.MISSING.remove("想了解服务"); // 会员自己写的
        assertEquals(Set.of(), new TreeSet<>(Lang.MISSING));
    }

    private void on(String key, Object... kv) { Map<String, Object> m = new LinkedHashMap<>(cfg.map(key)); m.putAll(Json.map(kv)); cfg.set(key, m, null); }

    @Test void 日文界面走一遍活动_牵线_邀请_合作方_各种合同() {
        Lang.MISSING.clear();
        billing(true);
        for (String k : List.of("meetups", "partners", "trial", "target", "terms", "invite", "single")) on(k, "enabled", true);
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), mm = staff("matchmaker"), ops = staff("ops");
        for (Http h : List.of(a, b)) { ja(h, "GET", "/api/me").ok(); card(h, "4242"); }
        // 会员
        for (int n : List.of(1, 3, 6)) for (String item : List.of("VIP", "SVIP")) assertFalse(ja(a, "POST", "/api/checkout/preview", "item", item, "months", n).ok().toString().contains("日元"));
        buy(a, "VIP", "months", 3).ok();
        ja(a, "GET", "/api/membership").ok();
        ja(a, "POST", "/api/checkout/preview", "item", "SVIP").ok();
        ja(a, "POST", "/api/membership/months", "months", 1).ok();
        // 邀请
        assertEquals(400, ja(web(), "POST", "/api/invites/check", "code", "NOPE99").status());
        ops.post("/admin-api/gifts", "memberNo", db.one("select member_no from users where id=?", b.id).str("memberNo"), "days", 7, "note", "首发会员赠送");
        assertFalse(ja(b, "GET", "/api/invite").ok().toString().contains("首发会员赠送"));
        // 牵线
        a.get("/api/recs").ok();
        long s = ja(a, "POST", "/api/mm/singles", "to", b.id).ok().num("id");
        assertEquals("この会員への確認は、すでに仲人に頼んでいます", ja(a, "POST", "/api/mm/singles", "to", b.id).at("message"));
        mm.post("/admin-api/singles/" + s + "/ask", "intro", "Hello").ok();
        assertTrue(ja(b, "GET", "/api/notifications").ok().toString().contains("ある会員からの依頼で"));
        ja(b, "POST", "/api/mm/singles/" + s + "/reply", "accept", true).ok();
        assertTrue(ja(a, "POST", "/api/checkout/preview", "item", "SINGLE", "ref", s).ok().toString().contains("小雨さんとのお見合い"));
        buy(a, "SINGLE", "ref", s).ok();
        ja(b, "POST", "/api/mm/singles/" + s + "/cancel").ok();
        // 活动
        String day = clock.today().plusDays(10).toString();
        long m = ops.post("/admin-api/meetups", "title", "Tea", "body", "Tea", "pref", "东京都", "area", "上野", "place", "Cafe", "startAt", day + "T14:00", "endAt", day + "T16:00", "closeAt", day + "T10:00", "capM", 1, "capF", 5, "price", 3300).ok().num("id");
        ops.post("/admin-api/meetups/" + m + "/publish").ok();
        ja(a, "POST", "/api/meetups/" + m + "/join");
        assertTrue(ja(a, "POST", "/api/checkout/preview", "item", "EVENT", "ref", m).ok().toString().contains("男女同額"));
        buy(a, "EVENT", "ref", m).ok();
        for (String p : List.of("/api/meetups", "/api/meetups/" + m, "/api/meetups/" + m + "/people")) ja(a, "GET", p);
        ops.post("/admin-api/meetups/" + m + "/cancel", "why", "雨天");
        // 合作方
        ja(a, "GET", "/api/partners").ok();
        ja(a, "POST", "/api/partners/1/leads");
        // 三种合同
        for (String kind : List.of("trial", "target", "base")) {
            Http c = member("书恒", "m", 35);
            card(c, "4242");
            db.exec("insert into mm_consults(user_id,slot_at,mode,status,staff_id,created_at,done_at) values(?,?,'video','done',?,?,?)", c.id, clock.now(), mm.id, clock.now(), clock.now());
            long id = mm.post("/admin-api/mm/contracts", "userId", c.id, "kind", kind, "months", 3).ok().num("id");
            String doc = ja(c, "GET", "/api/mm/contracts/" + id).ok().toString();
            assertFalse(doc.contains("日元") || doc.contains("个月"), doc);
            c.post("/api/mm/contracts/" + id + "/accept", "electronic", true, "outline", true).ok();
            String t = ja(c, "POST", "/api/checkout/preview", "item", "MM", "contractId", id).ok().toString();
            assertFalse(t.contains("日元") || t.contains("个月"), t);
            if (!kind.equals("target")) continue;
            buy(c, "MM", "contractId", id).ok();
            mm.post("/admin-api/mm/clients/" + id + "/marriages", "kind", "agreed", "written", true, "on", clock.today().toString(), "partner", "Lin").ok();
            long w = ja(c, "GET", "/api/mm").ok().num("marriage.id");
            ja(c, "POST", "/api/mm/marriages/" + w, "yes", true).ok();
            t = ja(c, "POST", "/api/checkout/preview", "item", "MARRY", "ref", w).ok().toString();
            assertTrue(t.contains("成婚料") && !t.contains("日元"), t);
        }
        for (Http h : List.of(a, b)) assertFalse(ja(h, "GET", "/api/notifications").ok().toString().matches("(?s).*[们这给请还没].*"), "通知都是日文");
        Lang.MISSING.remove("雨天"); // 运营写的
        assertEquals(Set.of(), new TreeSet<>(Lang.MISSING));
    }

    /** 每一种通知都有日文。 */
    @Test void 通知模板都有日文() {
        Lang.MISSING.clear();
        jp.heartlink.notify.Notifier.templates().forEach(Lang::ja);
        assertEquals(Set.of(), new TreeSet<>(Lang.MISSING));
    }

    /** 词典本身：占位符两边一致，没有空的。 */
    @Test void 日文词典的占位符和中文一致() {
        for (String f : List.of("/ja.json", "/ja-server.json")) {
            Map<String, Object> d = Json.obj(new String(assertDoesNotThrow(() -> Lang.class.getResourceAsStream(f).readAllBytes()), java.nio.charset.StandardCharsets.UTF_8));
            assertTrue(d.size() > 400);
            d.forEach((zh, ja) -> {
                assertEquals(holes(zh), holes((String) ja), zh);
                assertFalse(((String) ja).isBlank(), zh);
            });
        }
    }
    private static List<String> holes(String s) { return java.util.regex.Pattern.compile("\\{[^{}]*}").matcher(s).results().map(x -> x.group()).sorted().toList(); }
}
