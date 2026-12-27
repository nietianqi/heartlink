package jp.heartlink.discover;

import jp.heartlink.common.*;

import java.time.LocalDate;
import java.util.*;

/** H03 筛选条件。基础项所有人可用，高级项只对 VIP 生效（到期后保留但不生效）。 */
public record Filters(int ageMin, int ageMax, List<String> prefs, Integer heightMin, Integer heightMax, List<String> marryWhen, List<String> certs,
                      List<String> education, List<String> income, List<String> marriage, List<String> hasChildren, List<String> smoking) {

    static final List<String> ADVANCED = List.of("education", "income", "marriage", "hasChildren", "smoking");

    /** 没设置筛选时，用资料里“理想的另一半”作为默认条件。 */
    public static Filters of(Row u, boolean vip) {
        Map<String, Object> f = u.obj("filters");
        int lo = u.has("idealAgeMin") ? u.i("idealAgeMin") : 18, hi = u.has("idealAgeMax") ? u.i("idealAgeMax") : 80;
        if (f.get("ageMin") instanceof Number n) lo = n.intValue();
        if (f.get("ageMax") instanceof Number n) hi = n.intValue();
        List<String> prefs = f.containsKey("prefs") ? Json.strings(f.get("prefs")) : u.strings("idealPrefs");
        return new Filters(lo, hi, prefs, num(f, "heightMin"), num(f, "heightMax"), list(f, "marryWhen", true), list(f, "certs", true),
            list(f, "education", vip), list(f, "income", vip), list(f, "marriage", vip), list(f, "hasChildren", vip), list(f, "smoking", vip));
    }

    private static Integer num(Map<String, Object> f, String k) { return f.get(k) instanceof Number n ? n.intValue() : null; }
    private static List<String> list(Map<String, Object> f, String k, boolean on) { return on ? Json.strings(f.get(k)) : List.of(); }

    /** 推荐不足时放宽：年龄 ±2 岁，居住地不限（开放城市以内）。 */
    public Filters relax() { return new Filters(Math.max(18, ageMin - 2), ageMax + 2, List.of(), heightMin, heightMax, marryWhen, certs, education, income, marriage, hasChildren, smoking); }

    /** 拼成 SQL 条件；u、p 是候选人的 users、profiles。 */
    public void sql(StringBuilder s, List<Object> a, LocalDate today) {
        s.append(" and u.birth_date<=? and u.birth_date>?");
        a.add(today.minusYears(ageMin));
        a.add(today.minusYears(ageMax + 1L));
        in(s, a, "coalesce(json_unquote(json_extract(u.settings,'$.travelPref')),u.pref)", prefs);
        if (heightMin != null) { s.append(" and p.height>=?"); a.add(heightMin); }
        if (heightMax != null) { s.append(" and p.height<=?"); a.add(heightMax); }
        in(s, a, "p.marry_when", marryWhen);
        if (certs.contains("single")) { s.append(" and u.single_on>?"); a.add(today.minusYears(1)); }
        if (certs.contains("education")) s.append(" and u.edu_verified=1");
        if (certs.contains("income")) s.append(" and u.income_verified=1");
        in(s, a, "p.education", education);
        in(s, a, "p.income", income);
        in(s, a, "p.marriage", marriage);
        in(s, a, "p.has_children", hasChildren);
        in(s, a, "p.smoking", smoking);
    }

    private static void in(StringBuilder s, List<Object> a, String col, List<String> v) {
        if (v.isEmpty()) return;
        s.append(" and ").append(col).append(" in (").append(String.join(",", Collections.nCopies(v.size(), "?"))).append(")");
        a.addAll(v);
    }
}
