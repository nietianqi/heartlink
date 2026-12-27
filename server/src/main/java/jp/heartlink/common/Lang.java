package jp.heartlink.common;

import jakarta.servlet.http.*;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseCookie;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.*;

/**
 * 界面语言（zh、ja）。程序里的文字一律写中文，日文在 shared/ja.json（选项、地名）和 resources/ja.json（提示、通知）里按中文原文查。
 * 带变量的句子写成“请填写{0}”，变量部分也会查一次。会员自己写的内容不翻译。
 */
public final class Lang {
    public static final String COOKIE = "hl_lang";
    private static final ThreadLocal<String> CUR = new ThreadLocal<>();
    private static final Pattern HOLE = Pattern.compile("\\{[^{}]*}"), HAN = Pattern.compile("\\p{IsHan}");
    /** 这些变量是人名，不翻译。 */
    private static final Set<String> KEEP = Set.of("{name}", "{staff}");
    private static final Map<String, String> WORDS = new HashMap<>();
    private static final List<Tpl> TPLS = new ArrayList<>();
    private static final Map<String, String> CACHE = new ConcurrentHashMap<>();
    /** 词典里的日文。已经翻好的字段再经过一次翻译时，原样返回。 */
    private static final Set<String> DONE = new HashSet<>();
    /** 要显示给日文用户、但没有日文的句子。只记第一次，方便补；测试会检查它是空的。 */
    public static final Set<String> MISSING = ConcurrentHashMap.newKeySet();

    private record Tpl(Pattern p, List<String> names, String ja, int weight) {}

    static {
        load("/ja.json");
        load("/ja-server.json");
        TPLS.sort(Comparator.comparingInt((Tpl t) -> -t.weight));
    }

    private static void load(String res) {
        try (InputStream in = Lang.class.getResourceAsStream(res)) {
            Json.obj(new String(in.readAllBytes(), StandardCharsets.UTF_8)).forEach((zh, ja) -> {
                Matcher m = HOLE.matcher(zh);
                DONE.add((String) ja);
                WORDS.put(zh, (String) ja); // 带变量的也放进来，通知模板先翻译再填变量
                if (!m.find()) return;
                StringBuilder r = new StringBuilder();
                List<String> names = new ArrayList<>();
                int at = 0;
                m.reset();
                while (m.find()) { r.append(Pattern.quote(zh.substring(at, m.start()))).append("(.*?)"); names.add(m.group()); at = m.end(); }
                r.append(Pattern.quote(zh.substring(at)));
                TPLS.add(new Tpl(Pattern.compile(r.toString(), Pattern.DOTALL), names, (String) ja, HOLE.matcher(zh).replaceAll("").length()));
            });
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    // ---------------------------------------------------------------- 选语言
    public static void set(String lang) { if (lang == null) CUR.remove(); else CUR.set(lang); }
    public static String cur() { return "ja".equals(CUR.get()) ? "ja" : "zh"; }
    public static boolean ja() { return "ja".equals(CUR.get()); }

    /** 会员自己选过的语言；没选过返回 null。 */
    public static String chosen(HttpServletRequest q) {
        if (q.getCookies() != null) for (Cookie c : q.getCookies()) if (c.getName().equals(COOKIE) && (c.getValue().equals("ja") || c.getValue().equals("zh"))) return c.getValue();
        return null;
    }

    /** 浏览器或系统的首选语言里，中文和日文谁排在前面；两个都没有返回 null。 */
    public static String accepted(String header) {
        if (header == null || header.isBlank()) return null;
        try {
            for (Locale.LanguageRange r : Locale.LanguageRange.parse(header)) { // 已按 q 值从高到低排好
                if (r.getWeight() <= 0) continue;
                String l = r.getRange().toLowerCase(Locale.ROOT);
                if (l.equals("ja") || l.startsWith("ja-")) return "ja";
                if (l.equals("zh") || l.startsWith("zh-") || l.equals("yue") || l.startsWith("yue-")) return "zh";
            }
        } catch (IllegalArgumentException e) { /* 写错的请求头当作没有 */ }
        return null;
    }

    /** 接口用：App 每次请求都带 X-Lang；没有时按选过的、浏览器的语言。 */
    public static String of(HttpServletRequest q) {
        String l = q.getHeader("X-Lang");
        if (!"ja".equals(l) && !"zh".equals(l)) l = chosen(q);
        if (l == null) l = accepted(q.getHeader("Accept-Language"));
        return l == null ? "zh" : l;
    }

    /** 记住选择一年。App 也要读，所以不设 HttpOnly；里面只有 zh 或 ja。 */
    public static void remember(HttpServletResponse s, String lang, boolean https) {
        s.addHeader("Set-Cookie", ResponseCookie.from(COOKIE, lang).secure(https).sameSite("Lax").path("/").maxAge(Duration.ofDays(365)).build().toString());
    }

    // ---------------------------------------------------------------- 翻译
    /** 按当前请求的语言返回；中文原样返回。 */
    public static String t(String zh) { return ja() ? ja(zh) : zh; }
    public static String t(String lang, String zh) { return "ja".equals(lang) ? ja(zh) : zh; }

    public static String ja(String zh) {
        if (zh == null || !HAN.matcher(zh).find()) return zh;
        String hit = CACHE.get(zh);
        if (hit != null) return hit;
        String r = find(zh, 0);
        if (r == null) r = list(zh);
        if (r == null && (DONE.contains(zh) || CACHE.containsValue(zh))) return zh;
        if (r == null) { if (MISSING.size() < 500 && MISSING.add(zh)) LoggerFactory.getLogger(Lang.class).debug("没有日文：{}", zh); return zh; }
        if (CACHE.size() > 5000) CACHE.clear();
        CACHE.put(zh, r);
        return r;
    }

    /** 用 vars 填好模板里的 {变量}；日文时模板和变量分别翻译，人名不翻。 */
    public static String fill(String lang, String tpl, Map<String, Object> vars) {
        boolean ja = "ja".equals(lang);
        String s = ja ? ja(tpl) : tpl;
        for (Map.Entry<String, Object> e : vars.entrySet()) {
            String k = "{" + e.getKey() + "}", v = String.valueOf(e.getValue());
            s = s.replace(k, !ja || KEEP.contains(k) ? v : e.getKey().equals("text") ? ja(v) : part(v, 0));
        }
        return s;
    }

    private static String find(String zh, int depth) {
        String w = WORDS.get(zh);
        if (w != null || depth > 3) return w;
        for (Tpl t : TPLS) {
            Matcher m = t.p.matcher(zh);
            if (!m.matches()) continue;
            String r = t.ja;
            for (int i = 0; i < t.names.size(); i++) r = r.replace(t.names.get(i), "\u0000" + i + "\u0000");
            for (int i = 0; i < t.names.size(); i++) r = r.replace("\u0000" + i + "\u0000", KEEP.contains(t.names.get(i)) ? m.group(i + 1) : part(m.group(i + 1), depth + 1));
            return r;
        }
        return null;
    }

    /** “未婚，无子女”这样几项并列的：每一项都查得到才翻。 */
    private static String list(String zh) {
        for (String sep : new String[]{"，", "、", "／"}) if (zh.contains(sep)) {
            StringBuilder b = new StringBuilder();
            for (String x : zh.split(sep, -1)) {
                String r = !HAN.matcher(x).find() ? x : find(x, 1);
                if (r == null) r = list(x);
                if (r == null) return null;
                b.append(b.isEmpty() ? "" : sep.equals("，") ? "、" : sep).append(r);
            }
            return b.toString();
        }
        return null;
    }

    /** 变量部分：能查到就翻，几项并列时逐项翻，其余（人名、数字、会员写的内容）不变。 */
    private static String part(String v, int depth) {
        if (!HAN.matcher(v).find()) return v;
        String r = find(v, depth);
        if (r != null) return r;
        for (String sep : new String[]{"；", "、", "，"}) if (v.contains(sep)) {
            StringBuilder b = new StringBuilder();
            for (String x : v.split(sep, -1)) b.append(b.isEmpty() ? "" : sep.equals("，") ? "、" : sep).append(part(x, depth + 1));
            return b.toString();
        }
        return v;
    }

    private Lang() {}
}
