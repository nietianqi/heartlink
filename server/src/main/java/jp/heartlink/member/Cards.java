package jp.heartlink.member;

import jp.heartlink.common.*;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/** 对外展示的资料：只取审核通过的内容，去掉会员选择不公开的字段。 */
@Component
public class Cards {
    /** 这两项是会员自己写的，不翻译。 */
    private static final Set<String> USER_TEXT = Set.of("职业", "家乡");
    private final Db db;
    private final AppClock clock;
    private final Visibility vis;

    public Cards(Db db, AppClock clock, Visibility vis) { this.db = db; this.clock = clock; this.vis = vis; }

    private static final String SQL = "select u.id,u.birth_date,u.pref,u.city,u.gender,u.age_status,u.live_verified,u.edu_verified,u.income_verified,u.single_on,u.last_active_at,u.paused,u.settings,p.* from users u join profiles p on p.user_id=u.id where u.id in (%s)";

    /** 粗略活跃时间，不显示实时在线。 */
    public static String activeLabel(LocalDateTime last, LocalDateTime now) {
        long h = Duration.between(last, now).toHours();
        return Lang.t(h < 3 ? "3 小时内在线" : last.toLocalDate().equals(now.toLocalDate()) ? "今天在线" : h < 72 ? "3 天内在线" : h < 168 ? "1 周内在线" : null);
    }

    /** 单身证明只说明开具那天的情况，满一年后不再显示，请会员重新提交。 */
    public static boolean single(Row u, LocalDate today) { return u.has("singleOn") && u.date("singleOn").isAfter(today.minusYears(1)); }

    public static List<String> badges(Row u, LocalDate today) {
        List<String> b = new ArrayList<>();
        if ("approved".equals(u.str("ageStatus"))) b.add("年龄确认");
        if (u.bool("liveVerified")) b.add("真人认证");
        if (single(u, today)) b.add("单身证明");
        if (u.bool("eduVerified")) b.add("学历认证");
        if (u.bool("incomeVerified")) b.add("收入认证");
        return b.stream().map(Lang::t).toList();
    }

    public Map<Long, Map<String, Object>> brief(Collection<Long> ids) {
        Map<Long, Map<String, Object>> out = new HashMap<>();
        if (ids.isEmpty()) return out;
        Map<Long, List<Long>> photos = photos(ids);
        for (Row u : db.list(SQL.formatted(Db.in(ids)))) out.put(u.lng("id"), brief(u, photos.getOrDefault(u.lng("id"), List.of()), false));
        return out;
    }

    private Map<Long, List<Long>> photos(Collection<Long> ids) {
        Map<Long, List<Long>> m = new HashMap<>();
        for (Row r : db.list("select id,user_id from photos where status='approved' and user_id in (" + Db.in(ids) + ") order by pos,id")) m.computeIfAbsent(r.lng("userId"), k -> new ArrayList<>()).add(r.lng("id"));
        return m;
    }

    /** 会员选了“配对后才显示其他照片”。 */
    public static boolean photosLocked(Row u) { return "matched".equals(u.obj("settings").get("photos")); }

    private Map<String, Object> brief(Row u, List<Long> photos, boolean all) {
        int more = !all && photosLocked(u) ? Math.max(0, photos.size() - 1) : 0;
        if (more > 0) photos = photos.subList(0, 1);
        Set<String> hide = new HashSet<>(u.strings("hiddenFields"));
        List<String> tags = new ArrayList<>();
        if (u.has("marryWhen") && !hide.contains("marryWhen")) tags.add(u.str("marryWhen").equals("right_one") ? "遇到合适的人就结婚" : "希望" + (u.str("marryWhen").equals("soon") ? "尽快结婚" : " 1–2 年内结婚"));
        if ("no".equals(u.str("smoking")) && !hide.contains("smoking")) tags.add("不吸烟");
        for (String t : u.strings("tags")) if (tags.size() < 3) tags.add(t);
        tags.replaceAll(Lang::t);
        String travel = (String) u.obj("settings").get("travelPref");
        return Json.map("id", u.lng("id"), "name", u.str("nickname"), "age", AppClock.age(u.date("birthDate"), clock.today()),
            "pref", Lang.t(travel != null ? travel : u.str("pref")), "city", travel != null ? null : Lang.t(u.str("city")),
            "occupation", hide.contains("occupation") ? null : u.str("occupation"), "height", hide.contains("height") ? null : u.get("height"),
            "badges", badges(u, clock.today()), "tags", tags, "photos", photos, "morePhotos", more);
    }

    /** viewer：谁在看，决定能不能看到全部照片。工作人员看时传会员本人的编号。 */
    public Map<String, Object> full(long id, long viewer) {
        Row u = db.one(SQL.formatted(id));
        if (u == null) throw ApiException.notFound();
        Map<String, Object> m = brief(u, photos(List.of(id)).getOrDefault(id, List.of()), vis.mutual(viewer, id));
        Set<String> hide = new HashSet<>(u.strings("hiddenFields"));
        List<String[]> f = new ArrayList<>();
        add(f, hide, "height", "身高", u.has("height") ? u.i("height") + " cm" : null);
        add(f, hide, "education", "学历", u.has("education") ? Dict.label("education", u.str("education")) + (u.bool("eduVerified") ? "（已认证）" : "") : null);
        add(f, hide, "occupation", "职业", u.str("occupation"));
        add(f, hide, "income", "年收入", u.has("income") ? Dict.label("income", u.str("income")) + (u.bool("incomeVerified") ? "（已认证）" : "（自述）") : null);
        add(f, hide, "marriage", "婚史", join("，", Dict.label("marriage", u.str("marriage")), Dict.label("hasChildren", u.str("hasChildren"))));
        if (single(u, clock.today())) add(f, hide, "single", "单身证明", u.date("singleOn").getYear() + " 年 " + u.date("singleOn").getMonthValue() + " 月开具");
        add(f, hide, "stay", "在日年限", join("，", u.has("yearsInJapan") ? u.i("yearsInJapan") + " 年" : null, Dict.label("stayPlan", u.str("stayPlan"))));
        add(f, hide, "languages", "会说的语言", join("、", u.strings("languages").stream().map(x -> Dict.label("languages", x)).toArray(String[]::new)));
        add(f, hide, "languages", "日语水平", Dict.label("japanese", u.str("japanese")));
        add(f, hide, "hometown", "家乡", u.str("hometown"));
        add(f, hide, "smoking", "吸烟／饮酒", join("／", Dict.label("smoking", u.str("smoking")), Dict.label("drinking", u.str("drinking"))));
        add(f, hide, "marryWhen", "希望何时结婚", Dict.label("marryWhen", u.str("marryWhen")));
        add(f, hide, "acceptChildren", "对方有子女", Dict.label("acceptChildren", u.str("acceptChildren")));
        m.put("active", activeLabel(u.time("lastActiveAt"), clock.now()));
        m.put("bio", u.str("bio"));
        m.put("allTags", u.strings("tags").stream().map(Lang::t).toList());
        m.put("fields", f.stream().map(x -> Json.map("k", Lang.t(x[0]), "v", USER_TEXT.contains(x[0]) ? x[1] : Lang.t(x[1]))).toList());
        String ideal = join("，", u.has("idealAgeMin") ? u.i("idealAgeMin") + "–" + u.i("idealAgeMax") + " 岁" : null, u.strings("idealPrefs").isEmpty() ? null : String.join("、", u.strings("idealPrefs")));
        m.put("ideal", join("。", Lang.t(ideal), u.str("idealNote")));
        return m;
    }

    private static void add(List<String[]> f, Set<String> hide, String key, String label, String v) { if (v != null && !hide.contains(key)) f.add(new String[]{label, v}); }

    static String join(String sep, String... s) {
        String r = String.join(sep, Arrays.stream(s).filter(x -> x != null && !x.isBlank()).toList());
        return r.isEmpty() ? null : r;
    }
}
