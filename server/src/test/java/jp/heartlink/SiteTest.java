package jp.heartlink;

import jakarta.servlet.http.Cookie;
import jp.heartlink.common.*;
import jp.heartlink.site.Site;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.*;

import javax.imageio.ImageIO;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** 公开页面：给搜索引擎和未注册的访客看的内容。这里检查每一页，新增页面不用改测试。 */
@SuppressWarnings("unchecked")
class SiteTest extends TestBase {
    @Autowired Site site;
    @Autowired AppProps props;
    @Autowired Events events;
    @Autowired jp.heartlink.member.Stories stories;
    private static final Path PUBLIC = Path.of("../web/public");

    private static String body(Res r) { return new String(r.raw(), StandardCharsets.UTF_8); }
    private static List<String> all(String re, String s) { return Pattern.compile(re, Pattern.DOTALL).matcher(s).results().map(m -> m.group(1)).toList(); }
    private static String one(String re, String s) { List<String> l = all(re, s); assertEquals(1, l.size(), re + " 应该正好出现一次"); return l.getFirst(); }
    private static String header(Res r, String k) { return r.headers().firstValue(k).orElse(""); }
    private static String plain(String html) { return html.replaceAll("<[^>]+>", "").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replaceAll("\\s+", ""); }

    @Test void 每个公开页面都符合收录要求() throws Exception {
        Http h = web();
        Map<String, String> html = new LinkedHashMap<>();
        for (Site.Page p : site.pages()) html.put(p.url(), body(h.get(p.url()).ok()));
        assertTrue(html.size() >= 47, "中文 33 页、日文 14 页，实际 " + html.size());
        Set<String> titles = new HashSet<>(), descs = new HashSet<>();
        List<String> bad = new ArrayList<>();
        for (Site.Page p : site.pages()) {
            String s = html.get(p.url()), u = p.url();
            String title = one("<title>(.*?)</title>", s), desc = one("<meta name=\"description\" content=\"(.*?)\">", s);
            if (!titles.add(title)) bad.add(u + " 标题重复：" + title);
            if (!descs.add(desc)) bad.add(u + " 简介重复");
            if (title.length() < 8 || title.length() > 48) bad.add(u + " 标题长度 " + title.length());
            if (!p.type().equals("legal") && (desc.length() < 40 || desc.length() > 125)) bad.add(u + " 简介长度 " + desc.length());
            if (all("<h1>(.*?)</h1>", s).size() != 1) bad.add(u + " 一级标题不是 1 个");
            if (!one("<link rel=\"canonical\" href=\"(.*?)\">", s).equals(WEB + u)) bad.add(u + " 规范地址不对");
            if (!one("<html lang=\"(.*?)\">", s).equals(p.lang().equals("ja") ? "ja" : "zh-Hans")) bad.add(u + " 语言标记不对");
            if (s.contains("{{") || Pattern.compile("\\bnull\\b|undefined").matcher(s).find()) bad.add(u + " 有没替换的内容");
            if (!s.contains(p.lang().equals("ja") ? "18歳未満" : "未满 18 岁禁止使用")) bad.add(u + " 没有 18 岁提示"); // 交友类广告的法定要求
            // 语言版本要互相指向，否则搜索引擎会忽略
            for (String alt : all("<link rel=\"alternate\" hreflang=\"[^\"]+\" href=\"(.*?)\">", s)) {
                String to = alt.substring(WEB.length());
                if (!html.containsKey(to) || !html.get(to).contains("href=\"" + WEB + u + "\">")) bad.add(u + " 的语言版本 " + to + " 没有指回来");
            }
            // 站内链接、锚点、图片都要存在
            for (String a : new TreeSet<>(all("<a [^>]*?href=\"(.*?)\"", s))) {
                if (a.startsWith("http")) { if (!a.startsWith("https://")) bad.add(u + " 外部链接不是 https：" + a); continue; }
                if (a.startsWith("mailto:")) continue;
                if (a.startsWith("#")) { if (!s.contains("id=\"" + a.substring(1) + "\"")) bad.add(u + " 没有锚点 " + a); continue; }
                String to = a.replaceAll("[?#].*", "");
                if (!html.containsKey(to) && !site.isApp(to)) bad.add(u + " 的链接打不开：" + a);
            }
            for (String img : all("(<img [^>]*>)", s)) {
                Path f = PUBLIC.resolve(one("src=\"/(.*?)\"", img));
                if (!Files.isRegularFile(f)) bad.add(u + " 缺少图片 " + f);
                if (!img.matches(".* alt=\"[^\"]{8,}\".*") || !img.matches(".* width=\"\\d+\" height=\"\\d+\".*")) bad.add(u + " 图片没有说明或尺寸：" + img);
            }
            Path og = PUBLIC.resolve(one("<meta property=\"og:image\" content=\"(.*?)\">", s).substring(WEB.length() + 1));
            if (!Files.isRegularFile(og)) bad.add(u + " 缺少分享图 " + og + "，请运行 npm run images");
            else { var im = ImageIO.read(og.toFile()); if (im.getWidth() != 1200 || im.getHeight() != 630) bad.add(og + " 尺寸不是 1200×630"); }
            // 结构化数据：能解析，而且和页面上看到的内容一致
            Map<String, Object> ld = Json.obj(one("<script type=\"application/ld\\+json\">(.*?)</script>", s));
            String text = plain(s.replaceAll("(?s)<(script|style).*?</\\1>", ""));
            for (Map<String, Object> g : (List<Map<String, Object>>) ld.get("@graph")) {
                if (g.containsKey("aggregateRating") || g.containsKey("review")) bad.add(u + " 不能有虚构的评分");
                if ("FAQPage".equals(g.get("@type"))) for (Map<String, Object> x : (List<Map<String, Object>>) g.get("mainEntity")) {
                    String an = plain((String) ((Map<String, Object>) x.get("acceptedAnswer")).get("text"));
                    if (!text.contains(plain((String) x.get("name"))) || !text.contains(an)) bad.add(u + " 结构化数据里的问答和页面不一致：" + x.get("name"));
                }
            }
            if (p.type().equals("article") && s.contains("［")) bad.add(u + " 引用标记没有转换");
        }
        // 每篇文章底部推荐 3 篇，合起来要覆盖全部文章，不能总是同样几篇
        Set<String> articles = new TreeSet<>(), linked = new TreeSet<>();
        for (Site.Page p : site.pages()) if (p.type().equals("article") && p.lang().equals("zh")) {
            List<String> more = all("href=\"(/articles/[^\"]+)\"", one("<h2 class=\"more\">.*?<ul class=\"links\">(.*?)</ul>", html.get(p.url())));
            if (more.size() != 3 || more.contains(p.url())) bad.add(p.url() + " 底部推荐不对：" + more);
            articles.add(p.url()); linked.addAll(more);
        }
        assertEquals(articles, linked);
        assertEquals(articles, new TreeSet<>(all("href=\"(/articles/[^\"]+)\"", main(html.get("/articles")))), "新文章要放进 articles.html 的分组里");
        // 每篇文章至少在两个其他页面的正文里有链接。菜单、页脚、底部推荐和文章列表不算
        for (Site.Page p : site.pages()) if (p.type().equals("article")) {
            List<String> from = html.keySet().stream().filter(u -> !u.equals(p.url()) && !u.equals("/articles") && main(html.get(u)).contains("href=\"" + p.url() + "\"")).toList();
            if (from.size() < 2) bad.add(p.url() + " 在正文里被链接的次数太少：" + from);
        }
        assertEquals(List.of(), bad);
    }

    /** 正文部分，不含文章底部的推荐。 */
    private static String main(String html) { return one("<main id=\"main\">(.*?)</main>", html).replaceAll("(?s)<h2 class=\"more\">.*", ""); }

    @Test void 订阅源列出全部文章() throws Exception {
        Http h = web();
        Res r = h.get("/feed.xml").ok();
        assertTrue(header(r, "Content-Type").startsWith("application/atom+xml"));
        var doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new java.io.ByteArrayInputStream(r.raw())); // 必须是合法的 XML
        assertEquals("feed", doc.getDocumentElement().getTagName());
        String s = body(r);
        assertEquals(site.pages().stream().filter(p -> p.type().equals("article")).map(p -> WEB + p.url()).collect(Collectors.toSet()), new HashSet<>(all("<entry[^>]*>.*?<id>(.*?)</id>", s)));
        assertTrue(body(h.get("/").ok()).contains("type=\"application/atom+xml\""));
    }

    @Test void 站点地图和抓取规则() {
        Http h = web();
        String map = body(h.get("/sitemap.xml").ok());
        assertEquals(site.pages().stream().map(p -> WEB + p.url()).collect(Collectors.toSet()), new HashSet<>(all("<loc>(.*?)</loc>", map)));
        assertEquals(site.pages().size(), all("<lastmod>(\\d{4}-\\d\\d-\\d\\d)</lastmod>", map).size());
        assertEquals("User-agent: *\nDisallow: /\n", body(h.get("/robots.txt").ok()), "测试环境不让抓取");
        assertTrue(body(new Http(ADMIN).get("/robots.txt").ok()).contains("Disallow: /\n"), "管理后台不允许抓取");
        assertTrue(header(new Http(ADMIN).get("/"), "X-Robots-Tag").contains("noindex"));
    }

    @Test void 地址跳转和不存在的页面() {
        Http h = web();
        Res r = h.get("/pricing/?from=x");
        assertEquals(301, r.status());
        assertEquals("/pricing?from=x", header(r, "Location"));
        for (String p : List.of("/nope", "/ja/areas", "/assets/none.js", "/wp-login.php/", "/pricing/a")) {
            Res n = h.get(p);
            assertEquals(404, n.status(), p);
            assertEquals("", header(n, "Location"), "不能变成任意跳转");
            assertTrue(header(n, "X-Robots-Tag").contains("noindex"), p);
            assertTrue(body(n).contains("<h1>"), "404 页面有内容可看");
        }
        assertEquals(405, h.post("/pricing").status());
        Res a = h.get("/pricing");
        assertEquals(304, h.send(h.req("/pricing").header("If-None-Match", header(a, "ETag"))).status(), "内容没变时不重复下载");
    }

    @Test void 登录后首页进入App() {
        Http h = web(), m = member("子墨", "m", 32);
        assertTrue(body(h.get("/").ok()).contains("<h1>"));
        assertTrue(header(h.get("/"), "Vary").toLowerCase().contains("cookie"));
        Assumptions.assumeTrue(Files.isRegularFile(Path.of("../web/dist/index.html")), "前端还没有打包");
        for (Res r : List.of(m.get("/"), h.get("/?source=pwa"), h.get("/login/sms"), h.get("/index.html"))) {
            assertTrue(body(r.ok()).contains("id=\"root\""));
            assertTrue(header(r, "X-Robots-Tag").contains("noindex"), "App 外壳不收录");
            assertEquals("1", header(r, "X-Shell"));
        }
        assertEquals("", header(m.get("/pricing"), "X-Shell"), "登录后仍能看公开页面");
    }

    @Test void 前端的每个路由服务器都认识() throws Exception {
        List<String> miss = new ArrayList<>();
        for (String p : all("<Route path=\"(/.*?)\"", Files.readString(Path.of("../web/src/main.tsx")))) {
            String u = p.replace("/login/:channel", "/login/sms").replace("/contact/:channel", "/contact/sms").replace(":code", "ABC234").replace(":item", "VIP").replace(":id", "1");
            if (!site.isApp(u)) miss.add(p);
        }
        assertEquals(List.of(), miss, "main.tsx 新增页面后，要加到 Site.APP，否则刷新会显示 404");
        assertFalse(site.isApp("/nope"));
    }

    @Test void 价格和开放地区跟着后台配置() {
        Http h = web();
        String before = body(h.get("/pricing").ok());
        Map<String, Object> prices = new HashMap<>(cfg.map("prices"));
        assertTrue(before.contains(jp.heartlink.billing.Billing.yen(((Number) prices.get("VIP")).intValue()) + " 日元"));
        prices.put("VIP", 3456);
        cfg.set("prices", prices, null);
        assertTrue(body(h.get("/pricing").ok()).contains("3,456 日元"));
        assertTrue(body(h.get("/ja/pricing").ok()).contains("3,456円"));
        billing(false);
        assertTrue(body(h.get("/pricing").ok()).contains("内测"), "没有开始收费时要说明");
        billing(true);
        assertFalse(body(h.get("/pricing").ok()).contains("内测"));
    }

    @Test void 只有正式环境允许收录() throws Exception {
        assertFalse(site.indexable());
        assertTrue(header(web().get("/"), "X-Robots-Tag").contains("noindex"));
        Site prod = make("prod", "auto");
        MockHttpServletResponse r = call(prod, "/pricing");
        assertNull(r.getHeader("X-Robots-Tag"));
        String s = r.getContentAsString();
        assertTrue(s.contains("<link rel=\"canonical\" href=\"https://heartlink.example/pricing\">"));
        assertTrue(s.contains("index,follow"));
        String home = call(prod, "/").getContentAsString();
        for (String x : List.of("google-site-verification\" content=\"g-code", "msvalidate.01\" content=\"b-code", "baidu-site-verification\" content=\"d-code")) assertTrue(home.contains(x), x);
        String robots = call(prod, "/robots.txt").getContentAsString();
        assertTrue(robots.contains("Sitemap: https://heartlink.example/sitemap.xml") && !robots.contains("Disallow: /\n"), robots);
        assertEquals("abcdef1234567890", call(prod, "/abcdef1234567890.txt").getContentAsString(), "IndexNow 用来确认网站归属");
        assertTrue(call(make("prod", "false"), "/").getHeader("X-Robots-Tag").contains("noindex"), "公开前可以手动关闭收录");
    }
    private Site make(String env, String index) throws Exception {
        return new Site(db, clock, cfg, new AppProps(env, 1, "https://heartlink.example/", "", "", "", "", "", false, 1, "", null, null, null, new AppProps.Seo(index, "g-code", "b-code", "d-code", "abcdef1234567890")), events, stories);
    }
    private static MockHttpServletResponse call(Site s, String path) throws Exception {
        MockHttpServletResponse r = new MockHttpServletResponse();
        assertTrue(s.serve(path, new MockHttpServletRequest("GET", path), r));
        return r;
    }

    @Test void 统计访问来源但不统计爬虫() {
        view("/articles/romance-scam", "https://www.google.co.jp/", "Mozilla/5.0 Chrome/140");
        view("/articles/romance-scam", "https://www.baidu.com/s", "Mozilla/5.0 Chrome/140");
        view("/articles/romance-scam", "https://chatgpt.com/", "Mozilla/5.0 Chrome/140");
        view("/articles/romance-scam", null, "Mozilla/5.0 (compatible; Googlebot/2.1)");
        view("/", null, "Mozilla/5.0 iPhone MicroMessenger");
        MockHttpServletRequest in = new MockHttpServletRequest("GET", "/");
        in.addHeader("User-Agent", "Mozilla/5.0");
        in.setCookies(new Cookie("hl_sid", "x"));
        site.viewed("/", in); // 会员打开 App 不算访问官网
        Http h = web();
        String phone = phone(), code = h.post("/api/auth/otp", "channel", "sms", "target", phone).ok().at("devCode");
        h.post("/api/auth/verify", "channel", "sms", "target", phone, "code", code, "from", "/articles/romance-scam").ok();
        String p2 = phone(), c2 = h.post("/api/auth/otp", "channel", "sms", "target", p2).ok().at("devCode");
        web().post("/api/auth/verify", "channel", "sms", "target", p2, "code", c2, "from", "/<script>").ok(); // 不认识的来源不记录
        Res r = staff("ops").get("/admin-api/metrics/site?days=7").ok();
        assertEquals("/articles/romance-scam", r.at("pages.0.path"));
        assertEquals(3, r.num("pages.0.views"));
        assertEquals(2, r.num("pages.0.search"));
        assertEquals(1, r.num("pages.0.registered"));
        assertEquals(2, r.size("pages"), "只有文章和首页");
        assertFalse(db.exists("select 1 from events where json_search(props,'one','%script%') is not null"));
        assertEquals(1, db.num("select count(*) from events where name='view_welcome'"));
    }
    private void view(String path, String ref, String ua) {
        MockHttpServletRequest q = new MockHttpServletRequest("GET", path);
        q.addHeader("User-Agent", ua);
        if (ref != null) q.addHeader("Referer", ref);
        site.viewed(path, q);
    }
}
