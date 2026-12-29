package jp.heartlink.site;

import jakarta.servlet.http.*;
import jp.heartlink.common.*;
import jp.heartlink.member.Stories;
import org.slf4j.*;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.regex.*;
import java.util.stream.Collectors;

/**
 * 不登录就能看的公开页面。由服务器直接输出完整的 HTML，搜索引擎和微信、LINE 的链接预览不用运行脚本就能读到全部内容。
 * 正文在 resources/site/<语言>/*.html，法务条款在 shared/legal.json；价格、次数、开放地区、运营公司信息取自后台配置。
 */
@Component
@SuppressWarnings("unchecked")
public class Site {
    private static final Logger log = LoggerFactory.getLogger(Site.class);

    /** App 自己的页面（需要登录或只在 App 里有意义），不收录。和 web/src/main.tsx 的路由保持一致，SiteTest 会核对。 */
    static final Pattern APP = Pattern.compile("/(login/(sms|email)|onboarding|progress|age|u/\\d+|filters|likes|chat(/\\d+)?|support|plans|checkout/\\w+|membership|card/return|dev/card"
        + "|mm(/book|/rec/\\d+|/contract/\\d+|/single/\\d+)?|story|invite(/[A-Za-z0-9-]+)?|events(/\\d+(/people)?)?|partners|me(/edit)?|certs|values|notices|settings(/companies|/blocks|/delete|/contact/\\w+)?|install|safety(/appeal)?)");
    private static final Pattern BOT = Pattern.compile("(?i)bot|crawl|spider|slurp|preview|fetch|headless|lighthouse|monitor|python|curl|wget|java|go-http|facebookexternalhit|^$");
    private static final Pattern IF = Pattern.compile("\\{\\{if (\\w+)}}(.*?)(?:\\{\\{else}}(.*?))?\\{\\{end}}", Pattern.DOTALL);
    private static final Pattern VAR = Pattern.compile("\\{\\{([^{}]+)}}");
    private static final Pattern QA = Pattern.compile("<section class=\"qa\"><h3>(.*?)</h3>(.*?)</section>", Pattern.DOTALL);
    private static final Pattern H2 = Pattern.compile("<h2>(.*?)</h2>");
    private static final List<String> LEGAL = List.of("terms", "privacy", "membership-terms", "law", "guide", "community");

    /** 一个公开页面。path 不含语言前缀，同一个 path 的中文版和日文版互为对应页面。 */
    public record Page(String lang, String path, String type, String title, String desc, String h1, String name, String lead, String parent, String published, String checked, int order, String body) {
        public String url() { return lang.equals("zh") ? path : path.equals("/") ? "/ja" : "/ja" + path; }
        boolean ja() { return lang.equals("ja"); }
        String code() { return ja() ? "ja" : "zh-Hans"; }
        /** 分享图的文件名。 */
        String og() { return path.equals("/") ? (ja() ? "home-ja" : "home") : path.substring(1).replace('/', '-') + (ja() ? "-ja" : ""); }
    }

    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final AppProps props;
    private final Events events;
    private final Stories stories;
    private final String base, css;
    private final Map<String, Page> pages = new LinkedHashMap<>();
    private volatile Map<String, LocalDate> modified = Map.of();
    private volatile long refreshedAt;

    public Site(Db db, AppClock clock, Cfg cfg, AppProps props, Events events, Stories stories) throws IOException {
        this.db = db; this.clock = clock; this.cfg = cfg; this.props = props; this.events = events; this.stories = stories;
        base = props.baseUrl().replaceAll("/+$", "");
        css = text("/site/site.css").replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("\\s*\\n\\s*", "");
        List<Page> l = new ArrayList<>();
        for (Resource r : new PathMatchingResourcePatternResolver().getResources("classpath*:site/*/*.html")) l.add(parse(r));
        l.addAll(legal());
        l.sort(Comparator.comparing(Page::lang).reversed().thenComparing(Page::order).thenComparing(Page::path));
        for (Page p : l) if (pages.put(p.url(), p) != null) throw new IllegalStateException("公开页面的地址重复：" + p.url());
    }

    // ---------------------------------------------------------------- 读取内容
    private static String text(String res) throws IOException {
        try (InputStream in = Site.class.getResourceAsStream(res)) { return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r", ""); }
    }

    /** 文件开头是“键: 值”，一行 --- 之后是正文。 */
    private static Page parse(Resource r) throws IOException {
        String s = new String(r.getContentAsByteArray(), StandardCharsets.UTF_8).replace("\r", "");
        int cut = s.indexOf("\n---\n");
        Map<String, String> m = new HashMap<>();
        for (String line : s.substring(0, cut).split("\n")) { int i = line.indexOf(':'); m.put(line.substring(0, i).strip(), line.substring(i + 1).strip()); }
        for (String k : List.of("path", "type", "title", "desc", "h1", "name")) if (!m.containsKey(k)) throw new IllegalStateException(r.getFilename() + " 缺少 " + k);
        String u = r.getURL().toString(), lang = u.contains("/site/ja/") ? "ja" : "zh";
        return new Page(lang, m.get("path"), m.get("type"), m.get("title"), m.get("desc"), m.get("h1"), m.get("name"), m.getOrDefault("lead", ""), m.get("parent"), m.get("published"), m.get("checked"),
            Integer.parseInt(m.getOrDefault("order", "50")), s.substring(cut + 5).strip());
    }

    private static List<Page> legal() throws IOException {
        Map<String, Object> all = Json.obj(text("/legal.json"));
        List<Page> l = new ArrayList<>();
        for (String id : LEGAL) for (String lang : List.of("zh", "ja")) {
            Map<String, Object> d = (Map<String, Object>) ((Map<String, Object>) all.get(id)).get(lang);
            StringBuilder b = new StringBuilder("{{if seller}}{{else}}<p class=\"note\">" + (lang.equals("ja") ? "草案：運営会社の情報は準備中です。正式公開前に弁護士の確認を受けます。" : "草案：运营公司信息还没有填写，正式上线前会由律师确认。") + "</p>{{end}}");
            if (id.equals("law")) b.append("{{block law}}");
            for (List<Object> sec : (List<List<Object>>) d.get("secs")) {
                b.append("<h2>").append(esc((String) sec.get(0))).append("</h2>");
                for (Object x : (List<Object>) sec.get(1)) {
                    if (x instanceof List<?> li) b.append(li.stream().map(i -> "<li>" + esc((String) i) + "</li>").collect(Collectors.joining("", "<ul>", "</ul>")));
                    else b.append("<p>").append(esc((String) x)).append("</p>");
                }
            }
            String t = (String) d.get("title");
            l.add(new Page(lang, "/" + id, "legal", t + "｜HeartLink", (String) d.get("desc"), t, t, "", null, null, null, 90 + LEGAL.indexOf(id), b.toString().replace("{id}", "{{idDays}}")));
        }
        return l;
    }

    // ---------------------------------------------------------------- 请求入口
    /** 处理了这个请求返回 true；返回 false 时按静态文件或 App 页面处理。 */
    public boolean serve(String path, HttpServletRequest q, HttpServletResponse s) throws IOException {
        if (!indexable()) s.setHeader("X-Robots-Tag", "noindex, nofollow");
        if (path.equals("/robots.txt")) { send(q, s, "text/plain", robots()); return true; }
        if (path.equals("/sitemap.xml")) { send(q, s, "application/xml", sitemap()); return true; }
        if (path.equals("/feed.xml")) { send(q, s, "application/atom+xml", feed()); return true; }
        String key = props.seo().indexnow();
        if (!key.isEmpty() && path.equals("/" + key + ".txt")) { send(q, s, "text/plain", key); return true; }
        if (path.length() > 1 && path.endsWith("/")) { // 只对确实存在的地址去掉末尾的斜杠，避免变成任意跳转
            String to = path.replaceAll("/+$", "");
            if (pages.containsKey(to) || APP.matcher(to).matches()) {
                s.setStatus(301);
                s.setHeader("Location", to + (q.getQueryString() == null ? "" : "?" + q.getQueryString()));
                return true;
            }
        }
        Page p = pages.get(path);
        if (p == null || !shown(p)) return false;
        if (path.equals("/")) {
            s.setHeader("Vary", "Cookie");
            if (inApp(q)) return false; // 已登录或从桌面图标打开：进入 App
        }
        Page other = other(p);
        if (other != null && !p.type.equals("legal")) {
            s.setHeader("Vary", "Cookie, Accept-Language");
            if (toOther(p, other, q, s)) {
                s.setStatus(302);
                s.setHeader("Cache-Control", "no-store");
                s.setHeader("Location", other.url() + (q.getQueryString() == null ? "" : "?" + q.getQueryString()));
                return true;
            }
        }
        s.setHeader("Content-Language", p.code());
        send(q, s, "text/html", render(p));
        return true;
    }

    /** 同一页的另一种语言；没有时返回 null。 */
    private Page other(Page p) {
        Page x = pages.get(new Page(p.ja() ? "zh" : "ja", p.path, "", "", "", "", "", "", null, null, null, 0, "").url());
        return x == null || !shown(x) ? null : x;
    }

    /** 还没有真实的会员故事时，故事页不存在：不给空页面，也不编内容。 */
    public boolean shown(Page p) { return !p.type.equals("stories") || !stories.published(p.lang).isEmpty(); }

    /**
     * 从站外打开时，要不要换到另一种语言：先看以前选过的语言，没选过再看浏览器（跟随系统）的首选语言。
     * 在站内点来点去不换；点“中文／日本語”就是选语言，记住一年。搜索引擎不换，两种语言才都能收录。法务条款不换，签约时看的就是链接指向的那一版。
     */
    private boolean toOther(Page p, Page other, HttpServletRequest q, HttpServletResponse s) {
        String from = inside(q);
        if (from != null) {
            if (from.equals(other.url())) Lang.remember(s, p.lang, props.https());
            return false;
        }
        if ("same-origin".equals(q.getHeader("Sec-Fetch-Site")) || BOT.matcher(Objects.toString(q.getHeader("User-Agent"), "")).find()) return false;
        String want = Lang.chosen(q);
        if (want == null) want = Lang.accepted(q.getHeader("Accept-Language"));
        return want != null && !want.equals(p.lang);
    }

    /** 从本站的哪个地址点过来的；不是从本站来的返回 null。 */
    private static String inside(HttpServletRequest q) {
        try {
            URI r = new URI(Objects.toString(q.getHeader("Referer"), ""));
            return r.getAuthority() != null && r.getAuthority().equalsIgnoreCase(q.getHeader("Host")) ? r.getPath().isEmpty() ? "/" : r.getPath() : null;
        } catch (java.net.URISyntaxException e) { return null; }
    }

    private static boolean inApp(HttpServletRequest q) {
        if ("pwa".equals(q.getParameter("source"))) return true;
        if (q.getCookies() != null) for (Cookie c : q.getCookies()) if (c.getName().equals("hl_sid")) return true;
        return false;
    }

    public boolean isApp(String path) { return path.equals("/") || APP.matcher(path).matches(); }

    private void send(HttpServletRequest q, HttpServletResponse s, String type, String body) throws IOException {
        String tag = "W/\"" + hash(body) + "\"";
        s.setHeader("ETag", tag);
        s.setHeader("Cache-Control", "no-cache");
        if (tag.equals(q.getHeader("If-None-Match"))) { s.setStatus(304); return; }
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        s.setContentType(type + ";charset=UTF-8");
        s.setContentLength(b.length);
        if (!q.getMethod().equals("HEAD")) s.getOutputStream().write(b);
    }

    /** 不存在的地址返回真正的 404，否则搜索引擎会把无数个错误地址当成首页的重复内容。 */
    public void notFound(String path, HttpServletRequest q, HttpServletResponse s) throws IOException {
        boolean ja = path.equals("/ja") || path.startsWith("/ja/");
        Page p = new Page(ja ? "ja" : "zh", "/404", "none", ja ? "ページが見つかりません｜HeartLink" : "页面不存在｜HeartLink", "", ja ? "ページが見つかりません" : "页面不存在", "404", ja ? "URLが変わったか、削除された可能性があります。" : "地址可能写错了，或者页面已经删除。", null, null, null, 0, "{{block nav}}");
        s.setStatus(404);
        s.setHeader("X-Robots-Tag", "noindex");
        byte[] b = render(p).getBytes(StandardCharsets.UTF_8);
        s.setContentType("text/html;charset=UTF-8");
        s.setHeader("Cache-Control", "no-cache");
        s.setContentLength(b.length);
        if (!q.getMethod().equals("HEAD")) s.getOutputStream().write(b);
    }

    /** 记一次访问：只记页面和来源类别，不记 IP、不写 Cookie。首页沿用原来的 view_welcome，注册转化率用它做分母。 */
    public void viewed(String path, HttpServletRequest q) {
        Page p = pages.get(path);
        if (p == null || !q.getMethod().equals("GET") || path.equals("/") && inApp(q) || BOT.matcher(Objects.toString(q.getHeader("User-Agent"), "")).find()) return;
        events.log(p.path.equals("/") ? "view_welcome" : "view_page", null, null, "path", p.url(), "ref", source(q.getHeader("Referer")));
    }

    /** 来源类别。 */
    String source(String ref) {
        if (ref == null || ref.isBlank()) return "direct";
        String h;
        try { h = Objects.toString(URI.create(ref).getHost(), "").toLowerCase(Locale.ROOT); } catch (IllegalArgumentException e) { return "other"; }
        if (h.isEmpty()) return "other";
        if (h.equals(URI.create(base).getHost())) return "internal";
        if (h.matches("(.+\\.)?(chatgpt\\.com|openai\\.com|perplexity\\.ai|claude\\.ai|deepseek\\.com|doubao\\.com|kimi\\.com|moonshot\\.cn)|gemini\\.google\\.com|copilot\\.microsoft\\.com")) return "ai";
        if (h.matches("(.+\\.)?(google\\.[a-z.]+|bing\\.com|yahoo\\.co\\.jp|yahoo\\.com|baidu\\.com|duckduckgo\\.com|sogou\\.com|so\\.com|sm\\.cn|ecosia\\.org|yandex\\.[a-z.]+)")) return "search";
        if (h.matches("(.+\\.)?(line\\.me|weixin\\.qq\\.com|qq\\.com|weibo\\.(com|cn)|t\\.cn|xiaohongshu\\.com|xhslink\\.com|douyin\\.com|bilibili\\.com|t\\.co|x\\.com|twitter\\.com|facebook\\.com|instagram\\.com|threads\\.net|youtube\\.com|note\\.com)")) return "social";
        return "other";
    }

    /** 注册时带来的落地页地址，只接受确实存在的公开页面。 */
    public String origin(String from) { return from != null && pages.containsKey(from) ? from : null; }
    public String nameOf(String url) { Page p = pages.get(url); return p == null ? url : p.path.equals("/") ? (p.ja() ? "首页（日文）" : "首页") : p.name + (p.ja() ? "（日文）" : ""); }
    public Collection<Page> pages() { return pages.values().stream().filter(this::shown).toList(); }

    // ---------------------------------------------------------------- 给搜索引擎的文件
    /** 默认只有正式环境允许收录，避免测试站和正式站内容重复。 */
    public boolean indexable() { return switch (props.seo().index()) { case "true" -> true; case "false" -> false; default -> props.prod(); }; }

    private String robots() {
        return indexable() ? "User-agent: *\nDisallow: /api/\nDisallow: /ws\n\nSitemap: " + base + "/sitemap.xml\n" : "User-agent: *\nDisallow: /\n";
    }

    private String sitemap() {
        refresh(false);
        StringBuilder x = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\" xmlns:xhtml=\"http://www.w3.org/1999/xhtml\">\n");
        for (Page p : pages.values()) if (shown(p)) {
            x.append("<url><loc>").append(abs(p.url())).append("</loc><lastmod>").append(modified.get(p.url())).append("</lastmod>");
            alternates(p).forEach((k, v) -> x.append("<xhtml:link rel=\"alternate\" hreflang=\"").append(k).append("\" href=\"").append(v).append("\"/>"));
            x.append("</url>\n");
        }
        return x.append("</urlset>\n").toString();
    }

    /** 文章的订阅源（Atom）。搜索引擎和阅读器用它更快发现新文章和更新。 */
    private String feed() {
        refresh(false);
        List<Page> l = pages.values().stream().filter(p -> p.type.equals("article")).sorted(Comparator.comparing((Page p) -> modified.get(p.url())).reversed()).toList();
        StringBuilder x = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<feed xmlns=\"http://www.w3.org/2005/Atom\" xml:lang=\"zh-Hans\">\n<title>HeartLink 文章</title>\n<id>").append(base).append("/feed.xml</id>\n<link rel=\"self\" href=\"").append(base).append("/feed.xml\"/>\n<link href=\"").append(base).append("/articles\"/>\n<updated>").append(modified.get(l.getFirst().url())).append("T00:00:00+09:00</updated>\n<author><name>HeartLink 编辑部</name></author>\n");
        for (Page p : l) x.append("<entry xml:lang=\"").append(p.code()).append("\"><title>").append(esc(p.title)).append("</title><id>").append(abs(p.url())).append("</id><link href=\"").append(abs(p.url())).append("\"/><published>").append(p.published).append("T00:00:00+09:00</published><updated>").append(modified.get(p.url())).append("T00:00:00+09:00</updated><summary>").append(esc(p.desc)).append("</summary></entry>\n");
        return x.append("</feed>\n").toString();
    }

    private String abs(String url) { return url.equals("/") ? base + "/" : base + url; }

    /** 中文、日文互为对应页面；只有一种语言的页面不输出。 */
    private Map<String, String> alternates(Page p) {
        Page zh = pages.get(p.path), ja = pages.get(p.path.equals("/") ? "/ja" : "/ja" + p.path);
        Map<String, String> m = new LinkedHashMap<>();
        if (zh != null && ja != null && shown(zh) && shown(ja)) { m.put("zh-Hans", abs(zh.url())); m.put("ja", abs(ja.url())); m.put("x-default", abs(zh.url())); }
        return m;
    }

    /** 核对每个页面的内容指纹，变了才更新修改日期，所以 lastmod 始终是真实的。 */
    public synchronized void refresh(boolean force) {
        if (!force && !modified.isEmpty() && System.currentTimeMillis() - refreshedAt < 600_000) return;
        Map<String, Row> old = new HashMap<>();
        for (Row r : db.list("select path, hash, modified_at from site_pages")) old.put(r.str("path"), r);
        Map<String, LocalDate> m = new HashMap<>();
        LocalDateTime now = clock.now();
        for (Page p : pages.values()) {
            String h = hash(p.title + p.desc + p.h1 + p.lead + fill(p, p.body));
            Row r = old.get(p.url());
            if (r != null && h.equals(r.str("hash"))) { m.put(p.url(), r.time("modifiedAt").toLocalDate()); continue; }
            db.exec("insert into site_pages(path,hash,modified_at) values(?,?,?) on duplicate key update hash=values(hash),modified_at=values(modified_at)", p.url(), h, now);
            m.put(p.url(), now.toLocalDate());
        }
        modified = m;
        refreshedAt = System.currentTimeMillis();
    }

    /** 把有变化的页面地址通知支持 IndexNow 的搜索引擎（Bing、Yandex、Naver 等；Google 不支持，它读站点地图）。只发送公开页面的地址。 */
    public void announce() throws IOException, InterruptedException {
        String key = props.seo().indexnow();
        if (key.isEmpty() || !indexable() || !props.https()) return;
        refresh(true);
        List<Row> rows = db.list("select path, hash from site_pages where announced_hash is null or announced_hash<>hash").stream().filter(r -> pages.containsKey(r.str("path")) && shown(pages.get(r.str("path")))).toList();
        if (rows.isEmpty()) return;
        String body = Json.str(Json.map("host", URI.create(base).getHost(), "key", key, "keyLocation", base + "/" + key + ".txt", "urlList", rows.stream().map(r -> abs(r.str("path"))).toList()));
        try (HttpClient c = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()) {
            int st = c.send(HttpRequest.newBuilder(URI.create("https://api.indexnow.org/indexnow")).timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json; charset=utf-8").POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
            if (st != 200 && st != 202) { log.warn("IndexNow 返回 {}，明天再试", st); return; }
        }
        for (Row r : rows) db.exec("update site_pages set announced_hash=? where path=? and hash=?", r.str("hash"), r.str("path"), r.str("hash"));
        log.info("已通知搜索引擎 {} 个页面有更新", rows.size());
    }

    // ---------------------------------------------------------------- 正文里的变量
    private boolean flag(Page p, String k) { return k.equals("stories") ? !stories.published(p.lang).isEmpty() : flag(k); }
    private boolean flag(String k) {
        return switch (k) {
            case "billing" -> cfg.b("billing.enabled");
            case "super" -> cfg.b("billing.enabled") && cfg.b("super.enabled");
            case "terms", "single", "trial", "target", "meetups", "partners", "invite" -> cfg.b(k + ".enabled");
            case "seller" -> !cfg.s("seller.name").isBlank();
            case "email" -> !cfg.s("seller.email").isBlank();
            default -> throw new IllegalArgumentException("未知条件 " + k);
        };
    }

    private String fill(Page p, String s) {
        s = IF.matcher(s).replaceAll(m -> Matcher.quoteReplacement(flag(p, m.group(1)) ? m.group(2) : Objects.toString(m.group(3), "")));
        return VAR.matcher(s).replaceAll(m -> Matcher.quoteReplacement(value(p, m.group(1).strip())));
    }

    private static String yen(long n) { return String.format("%,d", n); }
    private static String prefJa(String p) { return p.replace("东京", "東京").replace("神奈川县", "神奈川県").replace("县", "県").replace("千叶", "千葉"); }

    private String value(Page p, String k) {
        if (k.startsWith("block ")) return block(p, k.substring(6).strip());
        if (k.startsWith("price.")) return yen(cfg.i("prices." + k.substring(6)));
        if (k.startsWith("q.")) { int n = cfg.i("quotas." + k.substring(2)); return n < 0 ? (p.ja() ? "無制限" : "不限") : String.valueOf(n); }
        if (k.startsWith("avg.")) return yen(Math.round(cfg.i("prices." + k.substring(4)) / Double.parseDouble(k.substring(k.length() - 1)))); // 3 个月、6 个月会员平均每月的价格
        return switch (k) {
            case "h1" -> p.h1;
            case "lead" -> p.lead;
            case "join" -> join(p);
            case "mmTotal" -> yen((long) cfg.i("prices.MM") * cfg.i("mm.months"));
            case "mm.quota", "mm.months", "mm.replyDays", "terms.leaveMonths", "single.replyDays", "trial.quota", "target.quota", "target.months", "target.refundDays", "target.reportDays", "meetups.cancelDays", "meetups.pickHours", "invite.rewardDays" -> String.valueOf(cfg.i(k));
            case "single.price", "trial.price", "target.price", "target.successFee", "meetups.price" -> yen(cfg.i(k));
            case "superPrice" -> yen(cfg.i("super.price"));
            case "idDays" -> String.valueOf(cfg.i("review.idImageDays"));
            case "photoHours" -> String.valueOf(cfg.i("review.photoHours"));
            case "ageHours" -> String.valueOf(cfg.i("review.ageHours"));
            case "email" -> esc(cfg.s("seller.email"));
            case "storyDays" -> String.valueOf(cfg.i("stories.minDays"));
            case "prefs" -> cfg.strings("openPrefs").stream().map(x -> esc(p.ja() ? prefJa(x) : x)).collect(Collectors.joining("、"));
            default -> throw new IllegalArgumentException(p.url() + " 里有未知变量 " + k);
        };
    }

    private static String join(Page p) { return "/login/sms?" + (p.ja() ? "lang=ja&amp;" : "") + "from=" + p.url(); }

    private List<Page> of(String type, String lang) { return pages.values().stream().filter(x -> x.type.equals(type) && x.lang.equals(lang)).toList(); }
    private static String card(Page x, String extra) { return "<li><a href=\"" + x.url() + "\"><b>" + esc(x.h1) + "</b>" + extra + "</a></li>"; }

    private String block(Page p, String name) {
        boolean ja = p.ja();
        if (name.startsWith("pick ")) return Arrays.stream(name.substring(5).split(" ")).map(x -> card(pick(p, x), "<span>" + esc(pick(p, x).desc) + "</span>")).collect(Collectors.joining("", "<ul class=\"cards\">", "</ul>"));
        if (name.startsWith("stories")) return tales(p, name.equals("stories") ? 100 : Integer.parseInt(name.substring(8)));
        return switch (name) {
            // 欢迎页的三条说明，后台可改
            case "points" -> cfg.maps("welcome.points").stream().map(x -> "<li><b>" + esc((String) x.get("title")) + "</b><span>" + esc((String) x.get("text")) + "</span></li>").collect(Collectors.joining("", "<ul class=\"points\">", "</ul>"));
            case "areas" -> of("area", p.lang).stream().map(x -> "<li><a href=\"" + x.url() + "\"><b>" + esc(x.name) + "</b><span>" + (open(x) ? "已开放" : "可登记候补") + "</span></a></li>").collect(Collectors.joining("", "<ul class=\"cards areas\">", "</ul>"));
            case "status" -> open(p) ? "<p class=\"ok\">" + esc(p.name) + "已开放注册。</p>" : "<p class=\"note\">" + esc(p.name) + "还没有开放。现在可以登记候补，开放时会通知你。</p>";
            case "related" -> related(p).stream().map(x -> card(x, "")).collect(Collectors.joining("", "<ul class=\"links\">", "</ul>"));
            case "nav" -> menu(p.lang).stream().map(x -> "<li><a href=\"" + x.url() + "\">" + esc(x.name) + "</a></li>").collect(Collectors.joining("", "<ul class=\"links\">", "</ul>"));
            case "law" -> law(ja);
            case "company" -> company(ja);
            default -> throw new IllegalArgumentException(p.url() + " 里有未知区块 " + name);
        };
    }

    /** 会员写的故事，原文显示。称呼和正文都是会员写的，必须转义。 */
    private String tales(Page p, int max) {
        boolean ja = p.ja();
        StringBuilder b = new StringBuilder("<div class=\"tales\">");
        for (Row s : stories.published(p.lang).stream().limit(max).toList()) {
            LocalDate d = s.date("metOn");
            b.append("<article><h3>").append(esc(s.str("title"))).append("</h3><p class=\"by\">").append(esc(s.str("names")));
            if (s.has("pref")) b.append(ja ? "（" + esc(prefJa(s.str("pref"))) + "）" : "（" + esc(s.str("pref")) + "）");
            b.append(ja ? "　" + d.getYear() + "年" + d.getMonthValue() + "月にマッチング" : "　" + d.getYear() + " 年 " + d.getMonthValue() + " 月互相喜欢").append("</p>");
            for (String x : s.str("body").split("\\n+")) if (!x.isBlank()) b.append("<p>").append(esc(x.strip())).append("</p>");
            b.append("</article>");
        }
        return b.append("</div>").toString();
    }

    private Page pick(Page p, String slug) {
        Page x = pages.get((p.ja() ? "/ja" : "") + "/articles/" + slug);
        if (x == null) throw new IllegalArgumentException(p.url() + " 指定的文章不存在：" + slug);
        return x;
    }

    /** 同类页面里排在后面的三个，到末尾再从头开始。主题相近的文章 order 相邻，这样每篇都会被推荐到。 */
    private List<Page> related(Page p) {
        List<Page> l = of(p.type, p.lang);
        int at = l.indexOf(p);
        return java.util.stream.IntStream.rangeClosed(1, Math.min(3, l.size() - 1)).mapToObj(k -> l.get((at + k) % l.size())).toList();
    }

    private boolean open(Page area) { return cfg.strings("openPrefs").contains(area.name); }

    private String law(boolean ja) {
        Map<String, Object> d;
        try { d = (Map<String, Object>) ((Map<String, Object>) Json.obj(text("/legal.json")).get("law")).get(ja ? "ja" : "zh"); } catch (IOException e) { throw new UncheckedIOException(e); }
        Map<String, String> t = (Map<String, String>) d.get("price");
        String price = flag("billing") ? t.get("on").replace("{super}", flag("super") ? t.get("super") : "").replace("{VIP}", yen(cfg.i("prices.VIP"))).replace("{SVIP}", yen(cfg.i("prices.SVIP"))).replace("{MM}", yen(cfg.i("prices.MM"))).replace("{SUPER}", yen(cfg.i("super.price"))) : t.get("beta");
        StringBuilder b = new StringBuilder("<dl class=\"rows\">");
        for (List<String> r : (List<List<String>>) d.get("rows")) {
            Matcher m = Pattern.compile("^\\{(\\w+)}$").matcher(r.get(1));
            String v = !m.find() ? r.get(1) : m.group(1).equals("price") ? price : cfg.s("seller." + m.group(1)).isBlank() ? (String) d.get("empty") : cfg.s("seller." + m.group(1));
            b.append("<div><dt>").append(esc(r.get(0))).append("</dt><dd>").append(esc(v)).append("</dd></div>");
        }
        return b.append("</dl>").toString();
    }

    /** 只显示后台填写过的经营者信息，没有填写的不编造。 */
    private String company(boolean ja) {
        String[][] f = ja ? new String[][]{{"name", "運営会社"}, {"representative", "運営責任者"}, {"address", "所在地"}, {"phone", "電話番号"}, {"email", "メール"}, {"datingNo", "インターネット異性紹介事業届出番号"}, {"invoiceNo", "適格請求書発行事業者登録番号"}}
            : new String[][]{{"name", "运营公司"}, {"representative", "负责人"}, {"address", "地址"}, {"phone", "电话"}, {"email", "邮箱"}, {"datingNo", "网络异性介绍业届出编号"}, {"invoiceNo", "适格请求书发行编号"}};
        String rows = Arrays.stream(f).filter(x -> !cfg.s("seller." + x[0]).isBlank()).map(x -> "<div><dt>" + x[1] + "</dt><dd>" + esc(cfg.s("seller." + x[0])) + "</dd></div>").collect(Collectors.joining());
        return rows.isEmpty() ? "<p class=\"note\">" + (ja ? "運営会社の情報は、正式公開までにこのページと特定商取引法に基づく表記に掲載します。" : "运营公司的信息会在正式上线前公布在这里和特定商取引法表记中。") + "</p>" : "<dl class=\"rows\">" + rows + "</dl>";
    }

    // ---------------------------------------------------------------- 整页
    private List<Page> menu(String lang) {
        return java.util.stream.Stream.of("/how-it-works", "/pricing", "/matchmaker", "/trust", "/faq", "/areas", "/articles").map(x -> pages.get(lang.equals("ja") ? "/ja" + x : x)).filter(Objects::nonNull).toList();
    }

    String render(Page p) {
        boolean ja = p.ja(), home = p.path.equals("/");
        Function<String, String> u = x -> ja && pages.containsKey("/ja" + (x.equals("/") ? "" : x)) ? "/ja" + (x.equals("/") ? "" : x) : x;
        String body = fill(p, p.body), main;
        List<Page> crumbs = crumbs(p);
        if (home) main = body;
        else {
            List<String[]> toc = new ArrayList<>();
            if (p.type.equals("article") || p.type.equals("legal")) body = H2.matcher(body).replaceAll(m -> { toc.add(new String[]{"s" + (toc.size() + 1), m.group(1)}); return Matcher.quoteReplacement("<h2 id=\"s" + toc.size() + "\">" + m.group(1) + "</h2>"); });
            StringBuilder b = new StringBuilder("<div class=\"wrap text\">");
            if (!p.type.equals("none")) {
                b.append("<nav class=\"crumb\" aria-label=\"").append(ja ? "パンくずリスト" : "当前位置").append("\">");
                for (Page c : crumbs) b.append("<a href=\"").append(c.url()).append("\">").append(c.path.equals("/") ? "HeartLink" : esc(c.name)).append("</a><i>›</i>");
                b.append("<span aria-current=\"page\">").append(esc(p.name)).append("</span></nav>");
            }
            b.append("<h1>").append(esc(p.h1)).append("</h1>");
            if (!p.lead.isEmpty()) b.append("<p class=\"lead\">").append(fill(p, p.lead)).append("</p>");
            if (p.type.equals("article")) b.append("<p class=\"by\">").append(ja ? "HeartLink 編集部　公開日 " : "HeartLink 编辑部　发布于 ").append(time(p.published, ja)).append(ja ? "　資料の確認日 " : "　资料核对于 ").append(time(p.checked, ja)).append("</p>");
            if (p.type.equals("article") && toc.size() > 2) b.append("<nav class=\"toc\" aria-label=\"" + (ja ? "目次\"><b>この記事の内容" : "目录\"><b>本文内容") + "</b><ol>").append(toc.stream().map(t -> "<li><a href=\"#" + t[0] + "\">" + t[1] + "</a></li>").collect(Collectors.joining())).append("</ol></nav>");
            b.append(body);
            if (p.type.equals("article")) {
                b.append("<p class=\"note\">").append(ja ? "この記事は一般的な情報で、法律上の助言ではありません。手続きや金額は、必ず担当機関の最新の案内をご確認ください。内容が古くなっている場合は、<a href=\"/ja/about\">お知らせください</a>。" : "本文是一般信息，不是法律意见。手续和金额以主管机关的最新说明为准；发现内容过时，请<a href=\"/about\">告诉我们</a>。").append("</p>");
                if (of(p.type, p.lang).size() > 1) b.append("<h2 class=\"more\">").append(ja ? "ほかの記事" : "其他文章").append("</h2>").append(block(p, "related"));
            }
            main = b.append("</div>").toString();
            if (!p.type.equals("legal") && !p.type.equals("none")) main += "<section class=\"end\"><div class=\"wrap\"><h2>" + (ja ? "真剣に結婚を考える方のために" : "认真找，从真实资料开始") + "</h2><p>" + (ja ? "登録は無料です。18歳未満の方は利用できません。" : "注册免费。未满 18 岁禁止使用。") + "</p><a class=\"btn\" href=\"" + join(p) + "\">" + (ja ? "無料で登録する" : "免费注册") + "</a></div></section>";
        }
        String title = esc(p.title), desc = esc(p.desc), canon = abs(p.url()), og = base + "/og/" + (Set.of("legal", "none", "stories").contains(p.type) ? (ja ? "home-ja" : "home") : p.og()) + ".png";
        StringBuilder h = new StringBuilder("<!doctype html>\n<html lang=\"").append(p.code()).append("\">\n<head>\n<meta charset=\"utf-8\">\n<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,viewport-fit=cover\">\n<title>").append(title).append("</title>\n");
        if (p.type.equals("none")) h.append("<meta name=\"robots\" content=\"noindex\">\n");
        else {
            h.append("<meta name=\"description\" content=\"").append(desc).append("\">\n<meta name=\"robots\" content=\"").append(indexable() ? "index,follow,max-image-preview:large,max-snippet:-1" : "noindex,nofollow").append("\">\n<link rel=\"canonical\" href=\"").append(canon).append("\">\n");
            alternates(p).forEach((k, v) -> h.append("<link rel=\"alternate\" hreflang=\"").append(k).append("\" href=\"").append(v).append("\">\n"));
            h.append("<meta property=\"og:type\" content=\"").append(p.type.equals("article") ? "article" : "website").append("\">\n<meta property=\"og:site_name\" content=\"HeartLink\">\n<meta property=\"og:locale\" content=\"").append(ja ? "ja_JP" : "zh_CN").append("\">\n<meta property=\"og:title\" content=\"").append(title).append("\">\n<meta property=\"og:description\" content=\"").append(desc).append("\">\n<meta property=\"og:url\" content=\"").append(canon)
                .append("\">\n<meta property=\"og:image\" content=\"").append(og).append("\">\n<meta property=\"og:image:width\" content=\"1200\">\n<meta property=\"og:image:height\" content=\"630\">\n<meta property=\"og:image:alt\" content=\"").append(esc(p.h1)).append("\">\n<meta name=\"twitter:card\" content=\"summary_large_image\">\n");
            if (home) {
                verify(h, "google-site-verification", props.seo().google());
                verify(h, "msvalidate.01", props.seo().bing());
                verify(h, "baidu-site-verification", props.seo().baidu());
                h.append("<link rel=\"preload\" as=\"image\" href=\"/shots/recs.webp\" type=\"image/webp\" fetchpriority=\"high\">\n");
            }
            h.append("<script type=\"application/ld+json\">").append(Json.str(ld(p, body, crumbs, og)).replace("<", "\\u003c")).append("</script>\n");
        }
        h.append("<meta name=\"theme-color\" content=\"#ffffff\">\n<meta name=\"format-detection\" content=\"telephone=no\">\n<link rel=\"alternate\" type=\"application/atom+xml\" title=\"HeartLink 文章\" href=\"/feed.xml\">\n<link rel=\"manifest\" href=\"").append(p.ja() ? "/manifest.ja.webmanifest" : "/manifest.webmanifest").append("\">\n<link rel=\"icon\" href=\"/favicon.ico\" sizes=\"48x48\">\n<link rel=\"icon\" href=\"/icons/icon.svg\" type=\"image/svg+xml\">\n<link rel=\"apple-touch-icon\" href=\"/icons/apple-touch-icon.png\">\n<style>").append(css).append("</style>\n</head>\n<body>\n");
        List<Page> menu = menu(p.lang);
        String links = menu.stream().map(x -> "<a href=\"" + x.url() + "\"" + (x == p ? " aria-current=\"page\"" : "") + ">" + esc(x.name) + "</a>").collect(Collectors.joining());
        Page other = other(p);
        String lang = "<a class=\"lang\" lang=\"" + (ja ? "zh-Hans" : "ja") + "\" hreflang=\"" + (ja ? "zh-Hans" : "ja") + "\" href=\"" + (other != null ? other.url() : ja ? "/" : "/ja") + "\">" + (ja ? "中文" : "日本語") + "</a>";
        h.append("<a class=\"skip\" href=\"#main\">").append(ja ? "本文へ" : "跳到正文").append("</a>\n<header><div class=\"wrap bar\"><a class=\"logo\" href=\"").append(u.apply("/")).append("\">HeartLink</a><nav aria-label=\"").append(ja ? "メニュー" : "主导航").append("\">").append(links).append("</nav>").append(lang)
            .append("<a class=\"btn s\" href=\"").append(join(p.type.equals("none") ? pages.get(ja ? "/ja" : "/") : p)).append("\">").append(ja ? "登録／ログイン" : "注册／登录").append("</a><details class=\"menu\"><summary aria-label=\"").append(ja ? "メニューを開く" : "打开菜单").append("\"><span></span></summary><div>").append(links).append(lang).append("</div></details></div></header>\n<main id=\"main\">")
            .append(main).append("</main>\n<footer><div class=\"wrap\"><p class=\"age\">").append(ja ? "18歳未満の方は利用できません" : "未满 18 岁禁止使用（18歳未満利用禁止）").append("</p><div class=\"cols\">");
        List<Page> serve = new ArrayList<>(menu.stream().filter(x -> !x.path.equals("/areas") && !x.path.equals("/articles")).toList());
        of("stories", p.lang).stream().filter(this::shown).forEach(serve::add);
        column(h, ja ? "サービス" : "服务", serve, p);
        if (!ja) column(h, "开放地区", of("area", "zh"), p);
        column(h, ja ? "記事" : "文章", of("article", p.lang), p);
        List<Page> about = new ArrayList<>();
        about.add(pages.get(u.apply("/about")));
        about.addAll(of("legal", p.lang));
        column(h, ja ? "運営・規約" : "关于与条款", about, p);
        h.append("</div><p class=\"copy\">© ").append(clock.today().getYear()).append(" ").append(flag("seller") ? esc(cfg.s("seller.name")) : "HeartLink").append("</p></div></footer>\n</body>\n</html>\n");
        return h.toString();
    }

    private static void verify(StringBuilder h, String name, String v) { if (!v.isEmpty()) h.append("<meta name=\"").append(name).append("\" content=\"").append(esc(v)).append("\">\n"); }
    private static void column(StringBuilder h, String t, List<Page> l, Page cur) {
        h.append("<nav aria-label=\"").append(t).append("\"><b>").append(t).append("</b>");
        for (Page x : l) if (x != null) h.append("<a href=\"").append(x.url()).append("\"").append(x == cur ? " aria-current=\"page\"" : "").append(">").append(esc(x.name)).append("</a>");
        h.append("</nav>");
    }

    /** 上级页面，从首页开始。 */
    private List<Page> crumbs(Page p) {
        List<Page> l = new ArrayList<>();
        Page home = pages.get(p.ja() ? "/ja" : "/");
        if (p == home || home == null) return l;
        l.add(home);
        if (p.parent != null) l.add(pages.get(p.ja() ? "/ja" + p.parent : p.parent));
        return l;
    }

    private static String time(String iso, boolean ja) { LocalDate d = LocalDate.parse(iso); return "<time datetime=\"" + iso + "\">" + (ja ? d.getYear() + "年" + d.getMonthValue() + "月" + d.getDayOfMonth() + "日" : d.getYear() + " 年 " + d.getMonthValue() + " 月 " + d.getDayOfMonth() + " 日") + "</time>"; }

    // ---------------------------------------------------------------- 结构化数据（只写页面上看得到的、真实的内容）
    private Object ld(Page p, String body, List<Page> crumbs, String og) {
        String url = abs(p.url());
        List<Object> g = new ArrayList<>();
        Map<String, Object> org = Json.map("@type", "Organization", "@id", base + "/#org", "name", "HeartLink", "url", base + "/", "logo", Json.map("@type", "ImageObject", "url", base + "/icons/icon-512.png", "width", 512, "height", 512));
        if (flag("seller")) org.put("legalName", cfg.s("seller.name"));
        if (!cfg.s("seller.address").isBlank()) org.put("address", cfg.s("seller.address"));
        if (flag("email")) org.put("contactPoint", Json.map("@type", "ContactPoint", "contactType", "customer support", "email", cfg.s("seller.email"), "availableLanguage", List.of("zh", "ja")));
        g.add(org);
        g.add(Json.map("@type", "WebSite", "@id", base + "/#site", "url", base + "/", "name", "HeartLink", "inLanguage", List.of("zh-Hans", "ja"), "publisher", Json.map("@id", base + "/#org")));
        if (modified.isEmpty()) refresh(false);
        Map<String, Object> page = Json.map("@type", p.type.equals("faq") ? "FAQPage" : p.path.equals("/about") ? "AboutPage" : p.path.equals("/articles") || p.path.equals("/areas") ? "CollectionPage" : "WebPage", "@id", url + "#page", "url", url, "name", p.title, "description", p.desc,
            "inLanguage", p.code(), "isPartOf", Json.map("@id", base + "/#site"), "dateModified", String.valueOf(modified.get(p.url())));
        if (p.type.equals("faq")) page.put("mainEntity", QA.matcher(body).results().map(m -> Json.map("@type", "Question", "name", plain(m.group(1)), "acceptedAnswer", Json.map("@type", "Answer", "text", plain(m.group(2))))).toList());
        g.add(page);
        if (!crumbs.isEmpty()) {
            List<Page> all = new ArrayList<>(crumbs);
            all.add(p);
            List<Object> items = new ArrayList<>();
            for (Page c : all) items.add(Json.map("@type", "ListItem", "position", items.size() + 1, "name", c.path.equals("/") ? "HeartLink" : c.name, "item", abs(c.url())));
            page.put("breadcrumb", Json.map("@id", url + "#crumbs"));
            g.add(Json.map("@type", "BreadcrumbList", "@id", url + "#crumbs", "itemListElement", items));
        }
        List<Object> prefs = cfg.strings("openPrefs").stream().map(x -> (Object) Json.map("@type", "AdministrativeArea", "name", prefJa(x))).toList();
        if (p.path.equals("/")) g.add(Json.map("@type", "WebApplication", "@id", base + "/#app", "name", "HeartLink", "url", base + "/", "applicationCategory", "LifestyleApplication", "operatingSystem", "iOS, Android, Windows, macOS", "browserRequirements", "Requires JavaScript",
            "inLanguage", List.of("zh-Hans", "ja"), "description", p.desc, "publisher", Json.map("@id", base + "/#org"), "offers", Json.map("@type", "Offer", "price", 0, "priceCurrency", "JPY", "description", p.ja() ? "無料会員" : "免费会员")));
        if (p.path.equals("/pricing") && flag("billing")) g.add(service(p, url, p.ja() ? "HeartLink 有料会員" : "HeartLink 付费会员", p.ja() ? "オンライン婚活サービス" : "线上交友婚恋服务", prefs, offer("VIP", "VIP"), offer("SVIP", "SVIP")));
        if (p.path.equals("/matchmaker")) g.add(flag("billing") ? service(p, url, p.ja() ? "HeartLink 仲人サービス" : "HeartLink 红娘服务", p.ja() ? "結婚相手紹介サービス" : "婚姻介绍服务", prefs, offer(p.ja() ? "仲人サービス" : "基础红娘套餐", "MM")) : service(p, url, p.ja() ? "HeartLink 仲人サービス" : "HeartLink 红娘服务", p.ja() ? "結婚相手紹介サービス" : "婚姻介绍服务", prefs));
        if (p.type.equals("area")) g.add(service(p, url, "HeartLink " + p.name, "在日华人线上交友婚恋服务", List.of(Json.map("@type", "AdministrativeArea", "name", prefJa(p.name)))));
        if (p.type.equals("article")) {
            List<String> cites = Pattern.compile("<a rel=\"cite\" href=\"([^\"]+)\"").matcher(body).results().map(m -> m.group(1).replace("&amp;", "&")).distinct().toList();
            Map<String, Object> a = Json.map("@type", "Article", "@id", url + "#article", "headline", p.h1, "description", p.desc, "image", List.of(og), "datePublished", p.published + "T00:00:00+09:00", "dateModified", modified.get(p.url()) + "T00:00:00+09:00",
                "author", Json.map("@type", "Organization", "name", p.ja() ? "HeartLink 編集部" : "HeartLink 编辑部", "url", base + (p.ja() ? "/ja/about" : "/about")), "publisher", Json.map("@id", base + "/#org"), "mainEntityOfPage", Json.map("@id", url + "#page"), "inLanguage", p.code());
            if (!cites.isEmpty()) a.put("citation", cites);
            g.add(a);
        }
        return Json.map("@context", "https://schema.org", "@graph", g);
    }

    private Map<String, Object> service(Page p, String url, String name, String type, List<Object> areas, Object... offers) {
        Map<String, Object> m = Json.map("@type", "Service", "@id", url + "#service", "name", name, "serviceType", type, "url", url, "description", p.desc, "provider", Json.map("@id", base + "/#org"), "areaServed", areas);
        if (offers.length > 0) m.put("offers", List.of(offers));
        return m;
    }
    private Map<String, Object> offer(String name, String plan) {
        int n = cfg.i("prices." + plan);
        return Json.map("@type", "Offer", "name", name, "price", n, "priceCurrency", "JPY", "priceSpecification", Json.map("@type", "UnitPriceSpecification", "price", n, "priceCurrency", "JPY", "valueAddedTaxIncluded", true, "referenceQuantity", Json.map("@type", "QuantitativeValue", "value", 1, "unitCode", "MON")));
    }

    private static String plain(String html) { return html.replaceAll("<li>", "・").replaceAll("</(p|li|ul|ol)>", " ").replaceAll("<[^>]+>", "").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&").replaceAll("\\s+", " ").strip(); }
    static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;"); }
    private static String hash(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)), 0, 8); } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
