package jp.heartlink.admin;

import jp.heartlink.common.*;
import jp.heartlink.site.Site;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

/** B07 数据看板：PRD 第 17 章的指标，只有汇总数字，不含个人信息。 */
@RestController
@RequestMapping("/admin-api/metrics")
@Role({Role.OPS, Role.FINANCE})
public class MetricsController {
    private final Db db;
    private final AppClock clock;
    private final Audit audit;
    private final Cfg cfg;
    private final Site site;
    public MetricsController(Db db, AppClock clock, Audit audit, Cfg cfg, Site site) { this.db = db; this.clock = clock; this.audit = audit; this.cfg = cfg; this.site = site; }

    private static Map<String, Object> m(String name, String def, long a, long b, String target) {
        return Json.map("name", name, "def", def, "num", a, "den", b, "rate", b == 0 ? null : Math.round(1000.0 * a / b) / 10.0, "target", target);
    }

    @GetMapping
    public Map<String, Object> metrics(@RequestParam(defaultValue = "30") int days, @RequestParam(defaultValue = "") String gender) {
        ApiException.check(days >= 1 && days <= 366 && Set.of("", "m", "f").contains(gender), "参数无效");
        LocalDateTime now = clock.now(), from = clock.today().minusDays(days - 1L).atStartOfDay();
        String g = gender.isEmpty() ? "" : " and u.gender='" + gender + "'"; // 只可能是 m、f
        List<Map<String, Object>> l = new ArrayList<>();
        if (gender.isEmpty()) l.add(m("注册转化率", "从首页来的完成手机或邮箱验证 ÷ 打开首页", db.num("select count(*) from events where name='otp_verified' and created_at>=? and coalesce(props->>'$.from','null') in ('null','/','/ja')", from), db.num("select count(*) from events where name='view_welcome' and created_at>=?", from), "≥25%"));
        l.add(m("认证完成率", "注册后 7 天内成为认证会员的比例", db.num("select count(*) from users u where u.created_at>=? and u.verified_at<u.created_at + interval 7 day" + g, from), db.num("select count(*) from users u where u.created_at>=? and u.gender is not null" + g, from), "≥60%"));
        LocalDate day = clock.appDay();
        l.add(m("当日可推荐充足率", "今日推荐 ≥10 人的认证会员 ÷ 今日有推荐记录的认证会员", db.num("select count(*) from (select r.user_id from recs r join users u on u.id=r.user_id where r.day=? and u.verified_at is not null" + g + " group by r.user_id having count(*)>=10) x", day),
            db.num("select count(distinct r.user_id) from recs r join users u on u.id=r.user_id where r.day=? and u.verified_at is not null" + g, day), "≥90%"));
        // 配对率按发出喜欢的一方算性别；开聊率按谁先发第一条消息算性别
        String first = "(select count(*) from (select mt.id, (select x.sender_id from messages x where x.thread_id=t.id and x.sender='member' order by x.id limit 1) uid from matches mt join threads t on t.match_id=mt.id where mt.created_at>=? and mt.first_message_at<mt.created_at + interval 48 hour) y join users u on u.id=y.uid where 1=1" + g + ")";
        l.add(m("配对率", gender.isEmpty() ? "配对数 ÷ 喜欢数" : "这个性别发出的喜欢中，最终配对的比例", gender.isEmpty() ? db.num("select count(*) from matches where created_at>=?", from) : db.num("select count(*) from likes l join users u on u.id=l.from_id where l.created_at>=? and exists(select 1 from matches mt where mt.a_id=least(l.from_id,l.to_id) and mt.b_id=greatest(l.from_id,l.to_id) and mt.created_at>=l.created_at)" + g, from), db.num("select count(*) from likes l join users u on u.id=l.from_id where l.created_at>=?" + g, from), "持续跟踪"));
        l.add(m("开聊率", gender.isEmpty() ? "48 小时内有人发出第一条消息的配对 ÷ 全部配对" : "48 小时内由这个性别先开口的配对 ÷ 全部配对", gender.isEmpty() ? db.num("select count(*) from matches where created_at>=? and first_message_at<created_at + interval 48 hour", from) : db.num("select " + first, from), db.num("select count(*) from matches where created_at>=?", from), gender.isEmpty() ? "≥50%" : "持续跟踪"));
        if (gender.isEmpty()) {
            l.add(m("约见面率", "对方同意了见面提议的配对 ÷ 已经开聊的配对", db.num("select count(distinct d.match_id) from date_plans d join matches x on x.id=d.match_id where x.created_at>=? and (d.status in ('accepted','done') or d.status='canceled' and d.replied_at is not null)", from), db.num("select count(*) from matches where created_at>=? and first_message_at is not null", from), "持续跟踪"));
            l.add(m("想再见面的比例", "见面后选“想再见面”的 ÷ 填了感受的（只统计数量，看不到是谁）", db.num("select coalesce(sum((feedback_a='again')+(feedback_b='again')),0) from (select coalesce(feedback_a,'') feedback_a, coalesce(feedback_b,'') feedback_b from date_plans where meet_at>=?) x", from), db.num("select coalesce(sum((feedback_a is not null)+(feedback_b is not null)),0) from date_plans where meet_at>=?", from), "持续跟踪"));
        }
        l.add(m("价值观问答完成率", "回答了 6 题以上的认证会员 ÷ 新认证的会员", db.num("select count(*) from users u join profiles p on p.user_id=u.id where u.verified_at>=? and json_length(p.answers)>=6" + g, from), db.num("select count(*) from users u where u.verified_at>=?" + g, from), "持续跟踪"));
        for (int d : new int[]{7, 30}) l.add(m(d + " 日留存", "认证后第 " + d + " 天及以后仍有活动的会员比例", db.num("select count(*) from users u where u.verified_at between ? and ? and u.last_active_at>=u.verified_at + interval " + d + " day" + g, from.minusDays(d), now.minusDays(d)),
            db.num("select count(*) from users u where u.verified_at between ? and ?" + g, from.minusDays(d), now.minusDays(d)), d == 7 ? "≥40%" : "≥25%"));
        l.add(m("月付费率", "近 30 天有付费的会员 ÷ 近 30 天活跃会员", db.num("select count(distinct o.user_id) from orders o join users u on u.id=o.user_id where o.paid_at>=?" + g, now.minusDays(30)), db.num("select count(*) from users u where u.last_active_at>=? and u.gender is not null" + g, now.minusDays(30)), "≥5%（第 12 个月）"));
        long renewed = db.num("select count(*) from orders o join users u on u.id=o.user_id where o.kind='renew' and o.paid_at>=?" + g, from), ended = db.num("select count(*) from subscriptions s join users u on u.id=s.user_id where s.status='ended' and s.ended_at>=? and s.plan<>'MM'" + g, from);
        l.add(m("续费率", "到期订阅中续订的比例", renewed, renewed + ended, "≥70%"));
        l.add(m("审核及时率", cfg.i("review.photoHours") + " 小时内完成的资料审核 ÷ 全部资料审核", db.num("select count(*) from reviews r join users u on u.id=r.user_id where r.auto=0 and r.status<>'canceled' and r.decided_at>=? and r.decided_at<=r.created_at + interval ? hour" + g, from, cfg.i("review.photoHours")), db.num("select count(*) from reviews r join users u on u.id=r.user_id where r.auto=0 and r.decided_at>=? and r.status<>'canceled'" + g, from), "≥95%"));
        if (gender.isEmpty()) l.add(m("举报处理及时率", "24 小时内处理完的举报 ÷ 全部举报", db.num("select count(*) from reports where created_at>=? and decided_at<=due_at", from), db.num("select count(*) from reports where created_at>=? and (decided_at is not null or due_at<?)", from, now), "≥95%"));

        if (gender.isEmpty()) {
            l.add(m("单次牵线成功率", "对方同意见面的 ÷ 已经问过对方并有结果的", db.num("select count(*) from mm_singles where asked_at>=? and replied_at is not null and status<>'declined'", from), db.num("select count(*) from mm_singles where asked_at>=? and status<>'asking' and (replied_at is not null or status='expired')", from), "持续跟踪"));
            l.add(m("牵线见面后继续的比例", "回访时双方愿意继续的 ÷ 已经回访的（单次牵线和签约客户合计）", db.num("select (select count(*) from mm_singles where closed_at>=? and result='continue')+(select count(*) from mm_recs where meet_at>=? and result='continue')", from, from), db.num("select (select count(*) from mm_singles where closed_at>=? and result is not null)+(select count(*) from mm_recs where meet_at>=? and result is not null)", from, from), "持续跟踪"));
            l.add(m("体验转签约率", "体验到期后又签了基础套餐或定向寻偶的 ÷ 到期的体验", db.num("select count(*) from mm_contracts t where t.kind='trial' and t.start_at is not null and t.end_at between ? and ? and exists(select 1 from mm_contracts n where n.user_id=t.user_id and n.kind<>'trial' and n.start_at>=t.start_at)", from, now), db.num("select count(*) from mm_contracts t where t.kind='trial' and t.start_at is not null and t.end_at between ? and ?", from, now), "≥30%"));
            l.add(m("邀请来的认证率", "用邀请码注册的人里，完成认证的比例", db.num("select count(*) from users where created_at>=? and invite_used is not null and verified_at is not null", from), db.num("select count(*) from users where created_at>=? and invite_used is not null", from), "≥60%"));
            l.add(m("活动到场率", "签到的人 ÷ 报名没有取消的人（已经开始的活动）", db.num("select count(*) from meetup_signups s join meetups e on e.id=s.meetup_id where e.start_at between ? and ? and e.status<>'canceled' and s.status='joined' and s.checked_in_at is not null", from, now), db.num("select count(*) from meetup_signups s join meetups e on e.id=s.meetup_id where e.start_at between ? and ? and e.status<>'canceled' and s.status='joined'", from, now), "持续跟踪"));
        }

        Map<String, Map<String, Object>> daily = new LinkedHashMap<>();
        for (int i = 0; i < days; i++) daily.put(from.toLocalDate().plusDays(i).toString(), Json.map("day", from.toLocalDate().plusDays(i).toString(), "registered", 0L, "verified", 0L, "matches", 0L, "revenue", 0L));
        fill(daily, "registered", "select date(u.created_at) d, count(*) n from users u where u.created_at>=?" + g + " group by d", from);
        fill(daily, "verified", "select date(u.verified_at) d, count(*) n from users u where u.verified_at>=?" + g + " group by d", from);
        fill(daily, "matches", "select date(created_at) d, count(*) n from matches where created_at>=? group by d", from);
        fill(daily, "revenue", "select date(o.paid_at) d, sum(o.amount-o.refunded_amount) n from orders o join users u on u.id=o.user_id where o.paid_at>=?" + g + " group by d", from);
        Row pool = db.one("select sum(gender='m') m, sum(gender='f') f from users where status='open' and verified_at is not null");
        return Json.map("metrics", l, "daily", daily.values(), "pool", Json.map("m", (long) pool.dbl("m"), "f", (long) pool.dbl("f"), "waitlist", db.num("select count(*) from users where status='waitlist'")),
            "plans", db.list("select plan, count(*) n from subscriptions where status in ('active','grace') group by plan"), "service", gender.isEmpty() ? service(from, now) : null, "funnel", funnel(from, g), "areas", gender.isEmpty() ? areas(now) : null, "leave", leave(from, gender));
    }

    /** 这段时间注册的人，现在分别走到了哪一步。已经注销并删除资料的人不在内。 */
    private List<Map<String, Object>> funnel(LocalDateTime from, String g) {
        String mine = "exists(select 1 from matches x where (x.a_id=u.id or x.b_id=u.id)";
        Row r = db.one("select count(*) registered, coalesce(sum(u.verified_at is not null),0) verified, coalesce(sum(" + mine + ")),0) matched, coalesce(sum(" + mine + " and x.first_message_at is not null)),0) talked,"
            + " coalesce(sum(" + mine + " and exists(select 1 from date_plans d where d.match_id=x.id and d.status in ('accepted','done')))),0) dated, coalesce(sum(" + mine + " and x.steady_at is not null)),0) steady"
            + " from users u where u.created_at>=? and u.gender is not null" + g, from);
        List<Map<String, Object>> l = new ArrayList<>();
        for (String[] x : new String[][]{{"registered", "注册"}, {"verified", "完成认证"}, {"matched", "有过配对"}, {"talked", "聊过天"}, {"dated", "约好见面"}, {"steady", "认真交往"}}) l.add(Json.map("name", x[1], "n", (long) r.dbl(x[0])));
        return l;
    }

    /** 各地区现在能被推荐的会员。男女差得多的地方，就知道该去哪里找人。 */
    private List<Map<String, Object>> areas(LocalDateTime now) {
        String on = "u.status='open' and u.verified_at is not null and u.paused=0 and u.steady_match_id is null";
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (Row r : db.list("select u.pref, sum(" + on + " and u.gender='m') m, sum(" + on + " and u.gender='f') f, sum(" + on + " and u.last_active_at>=?) active, sum(u.status='waitlist') waiting from users u where u.pref is not null group by u.pref", now.minusDays(7)))
            out.put(r.str("pref"), Json.map("pref", r.str("pref"), "m", (long) r.dbl("m"), "f", (long) r.dbl("f"), "active", (long) r.dbl("active"), "waiting", (long) r.dbl("waiting")));
        for (String p : cfg.strings("openPrefs")) out.putIfAbsent(p, Json.map("pref", p, "m", 0L, "f", 0L, "active", 0L, "waiting", 0L));
        return out.values().stream().filter(x -> (Long) x.get("m") + (Long) x.get("f") + (Long) x.get("waiting") > 0 || cfg.strings("openPrefs").contains((String) x.get("pref")))
            .sorted(Comparator.comparing(x -> -(Long) x.get("m") - (Long) x.get("f"))).toList();
    }

    /** 注销时选的原因（可以多选）：等待删除的，加上已经删除后只留下的次数。 */
    private List<Map<String, Object>> leave(LocalDateTime from, String gender) {
        Map<String, Long> n = new HashMap<>();
        String g = gender.isEmpty() ? "" : " and gender='" + gender + "'";
        for (Row r : db.list("select delete_reasons reasons from users where status='pending_delete' and delete_requested_at>=?" + g + " union all select props->'$.reasons' from events where name='account_deleted' and created_at>=? and props->'$.reasons' is not null" + g, from, from))
            for (String k : r.strings("reasons")) n.merge(k, 1L, Long::sum);
        return n.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())).map(e -> Json.map("k", e.getKey(), "n", e.getValue())).toList();
    }

    /** 服务情况：脱单、红娘工时、牵线、邀请、活动。 */
    private List<Map<String, Object>> service(LocalDateTime from, LocalDateTime now) {
        LocalDateTime month = clock.today().withDayOfMonth(1).atStartOfDay();
        long clients = db.num("select count(*) from mm_contracts where status in ('cooling','serving')"), minutes = db.num("select coalesce(sum(l.minutes),0) from mm_logs l join mm_contracts c on c.id=l.contract_id where l.created_at>=? and c.status in ('cooling','serving')", month);
        long couples = db.num("select count(*) from (select user_id from subscriptions where left_at>=? union select user_id from mm_marriages where created_at>=? and status in ('confirmed','paid') union select id from users where status='pending_delete' and delete_requested_at>=? and json_contains(delete_reasons,'\"found\"')) x", from, from, from)
            + db.num("select count(*) from events where name='account_deleted' and created_at>=? and props->>'$.found'='true'", from);
        return List.of(
            Json.map("name", "脱单人数", "value", couples, "unit", "人", "note", "提前离开退款、成婚确认、注销时选“找到对象了”的合计"),
            Json.map("name", "认真交往中", "value", db.num("select count(*) from matches where status='active' and steady_at is not null and steady_end_at is null"), "unit", "对", "note", "这段时间新开始 " + db.num("select count(*) from events where name='steady_start' and created_at>=?", from) + " 对，结束 " + db.num("select count(*) from events where name='steady_end' and created_at>=?", from) + " 对"),
            Json.map("name", "红娘客户", "value", clients, "unit", "位", "note", "现在服务中的合同"),
            Json.map("name", "每位客户工时", "value", clients == 0 ? 0 : Math.round(minutes / 6.0 / clients) / 10.0, "unit", "小时", "note", "这个月的平均，目标不超过 5 小时", "bad", clients > 0 && minutes > 300 * clients),
            Json.map("name", "单次牵线", "value", db.num("select count(*) from mm_singles where created_at>=?", from), "unit", "次", "note", "其中安排了见面 " + db.num("select count(*) from mm_singles where created_at>=? and meet_at is not null", from) + " 次"),
            Json.map("name", "邀请来的会员", "value", db.num("select count(*) from users where created_at>=? and invite_used is not null", from), "unit", "人", "note", "其中会员邀请 " + db.num("select count(*) from users where created_at>=? and invited_by is not null", from) + " 人"),
            Json.map("name", "线下活动", "value", db.num("select count(*) from meetups where start_at between ? and ? and status<>'canceled'", from, now), "unit", "场", "note", "到场 " + db.num("select count(*) from meetup_signups s join meetups e on e.id=s.meetup_id where e.start_at between ? and ? and s.checked_in_at is not null", from, now) + " 人次"));
    }

    /** 公开页面的访问和注册：哪些页面、哪些来源带来了会员。只有次数，不含个人信息。 */
    @GetMapping("/site")
    public Map<String, Object> site(@RequestParam(defaultValue = "30") int days) {
        ApiException.check(days >= 1 && days <= 366, "参数无效");
        LocalDateTime from = clock.today().minusDays(days - 1L).atStartOfDay();
        Map<String, Map<String, Object>> pages = new LinkedHashMap<>(), refs = new LinkedHashMap<>();
        for (Row r : db.list("select coalesce(props->>'$.path','/') path, coalesce(props->>'$.ref','direct') ref, count(*) n from events where name in ('view_page','view_welcome') and created_at>=? group by 1,2", from)) {
            var p = pages.computeIfAbsent(r.str("path"), k -> Json.map("path", k, "name", site.nameOf(k), "views", 0L, "search", 0L, "registered", 0L));
            p.merge("views", r.lng("n"), (a, b) -> (Long) a + (Long) b);
            if (r.str("ref").equals("search")) p.merge("search", r.lng("n"), (a, b) -> (Long) a + (Long) b);
            refs.computeIfAbsent(r.str("ref"), k -> Json.map("ref", k, "views", 0L)).merge("views", r.lng("n"), (a, b) -> (Long) a + (Long) b);
        }
        for (Row r : db.list("select props->>'$.from' path, count(*) n from events where name='otp_verified' and created_at>=? and coalesce(props->>'$.from','null')<>'null' group by 1", from))
            pages.computeIfAbsent(r.str("path"), k -> Json.map("path", k, "name", site.nameOf(k), "views", 0L, "search", 0L, "registered", 0L)).put("registered", r.lng("n"));
        Comparator<Map<String, Object>> byViews = Comparator.comparing(x -> -(Long) x.get("views"));
        return Json.map("pages", pages.values().stream().sorted(byViews).toList(), "refs", refs.values().stream().sorted(byViews).toList(), "indexable", site.indexable());
    }

    private void fill(Map<String, Map<String, Object>> daily, String key, String sql, Object... a) {
        for (Row r : db.list(sql, a)) { var x = daily.get(r.date("d").toString()); if (x != null) x.put(key, (long) r.dbl("n")); }
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> export(Staff s, @RequestParam(defaultValue = "30") int days, @RequestParam(defaultValue = "") String gender) {
        Map<String, Object> d = metrics(days, gender);
        StringBuilder x = new StringBuilder("\uFEFF指标,定义,分子,分母,比率（%）,目标\r\n");
        for (Object o : (List<?>) d.get("metrics")) { Map<?, ?> r = (Map<?, ?>) o; x.append(String.join(",", OpsController.csv((String) r.get("name")), OpsController.csv((String) r.get("def")), r.get("num").toString(), r.get("den").toString(), r.get("rate") == null ? "" : r.get("rate").toString(), OpsController.csv((String) r.get("target")))).append("\r\n"); }
        if (d.get("service") instanceof List<?> sv) { x.append("\r\n项目,数值,单位,说明\r\n"); for (Object o : sv) { Map<?, ?> r = (Map<?, ?>) o; x.append(String.join(",", OpsController.csv((String) r.get("name")), r.get("value").toString(), (String) r.get("unit"), OpsController.csv((String) r.get("note")))).append("\r\n"); } }
        x.append("\r\n走到的一步,人数\r\n");
        for (Object o : (List<?>) d.get("funnel")) { Map<?, ?> r = (Map<?, ?>) o; x.append(r.get("name")).append(',').append(r.get("n")).append("\r\n"); }
        if (d.get("areas") instanceof List<?> ar) { x.append("\r\n地区,男,女,近 7 天来过,候补\r\n"); for (Object o : ar) { Map<?, ?> r = (Map<?, ?>) o; x.append(OpsController.csv((String) r.get("pref"))).append(',').append(r.get("m")).append(',').append(r.get("f")).append(',').append(r.get("active")).append(',').append(r.get("waiting")).append("\r\n"); } }
        x.append("\r\n日期,注册,认证,配对,收入（日元）\r\n");
        for (Object o : (Collection<?>) d.get("daily")) { Map<?, ?> r = (Map<?, ?>) o; x.append(String.join(",", r.get("day").toString(), r.get("registered").toString(), r.get("verified").toString(), r.get("matches").toString(), r.get("revenue").toString())).append("\r\n"); }
        audit.log(s, "导出指标", null, "days", days);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=metrics.csv").contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).body(x.toString().getBytes(StandardCharsets.UTF_8));
    }
}
