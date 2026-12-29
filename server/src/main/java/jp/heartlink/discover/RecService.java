package jp.heartlink.discover;

import jp.heartlink.billing.Plans;
import jp.heartlink.common.*;
import jp.heartlink.member.MemberState;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** 每日推荐（PRD 第 9 章）：先硬过滤，再按匹配度、活跃度、完整度、新会员加权排序。 */
@Component
public class RecService {
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Plans plans;

    public RecService(Db db, AppClock clock, Cfg cfg, Plans plans) { this.db = db; this.clock = clock; this.cfg = cfg; this.plans = plans; }

    private static final String ME = "select u.*, p.* from users u join profiles p on p.user_id=u.id where u.id=?";

    /** 候选人的基本条件。双向：我也要在对方设置的年龄范围内。红娘挑候选人时也用这套条件。 */
    public void base(StringBuilder s, List<Object> a, Row me, boolean seekable) {
        LocalDateTime now = clock.now();
        long id = me.lng("id");
        int myAge = AppClock.age(me.date("birthDate"), clock.today());
        List<String> open = cfg.strings("openPrefs");
        s.append(" where u.id<>? and u.gender<>? and u.status='open' and u.profile_status='approved' and u.verified_at is not null and u.paused=0 and u.steady_match_id is null");
        a.add(id); a.add(me.str("gender"));
        s.append(" and (u.restrict_level=0 or u.restrict_until<=?)"); a.add(now);
        s.append(" and u.pref in (").append(open.isEmpty() ? "''" : String.join(",", Collections.nCopies(open.size(), "?"))).append(")"); a.addAll(open);
        s.append(" and ? between coalesce(cast(json_unquote(json_extract(u.filters,'$.ageMin')) as signed),p.ideal_age_min,18) and coalesce(cast(json_unquote(json_extract(u.filters,'$.ageMax')) as signed),p.ideal_age_max,120)"); a.add(myAge);
        s.append(" and not exists(select 1 from blocks b where (b.from_id=? and b.to_id=u.id) or (b.from_id=u.id and b.to_id=?))"); a.add(id); a.add(id);
        // 隐藏公司：任何一方填了对方的公司，双方都互不可见
        s.append(" and not exists(select 1 from hidden_companies h where h.user_id=? and h.company_key=p.company_key)"); a.add(id);
        if (me.has("companyKey")) { s.append(" and not exists(select 1 from hidden_companies h where h.user_id=u.id and h.company_key=?)"); a.add(me.str("companyKey")); }
        s.append(" and not exists(select 1 from matches m where m.a_id=least(u.id,?) and m.b_id=greatest(u.id,?) and (m.status='active' or m.ended_at>?))");
        a.add(id); a.add(id); a.add(now.minusDays(cfg.i("recs.rematchDays")));
        if (!seekable) return;
        s.append(" and (coalesce(json_unquote(json_extract(u.settings,'$.visibility')),'all')<>'liked' or exists(select 1 from likes l where l.from_id=u.id and l.to_id=? and l.status='active' and l.expires_at>?))"); a.add(id); a.add(now);
        s.append(" and not exists(select 1 from skips k where k.from_id=? and k.to_id=u.id and k.undone_at is null and k.created_at>?)"); a.add(id); a.add(now.minusDays(cfg.i("recs.skipDays")));
        s.append(" and not exists(select 1 from likes l where l.from_id=? and l.to_id=u.id and l.status in ('active','matched'))"); a.add(id);
    }

    /** 每天 5:00 批量生成；会员打开推荐页时如果还没有也会立即生成。 */
    public int generateAll() {
        int n = 0;
        for (long id : db.ids("select id from users where status='open' and profile_status='approved' and verified_at is not null and steady_match_id is null and last_active_at>? order by id", clock.now().minusDays(30))) {
            try { ensure(id); n++; }
            catch (RuntimeException e) { LoggerFactory.getLogger(RecService.class).error("生成推荐失败 user#{}", id, e); }
        }
        return n;
    }

    @EventListener public void onVerified(MemberState.Verified e) { ensure(e.userId()); }

    public void ensure(long userId) {
        db.run(() -> {
            // 只锁资料行：写入 recs 时要用到对方的 users 行，锁自己的 users 行会和同时在生成推荐的对方互相等待
            Row me = db.one(ME + " for update of p", userId);
            if (me == null || !me.str("profileStatus").equals("approved") || !me.str("status").equals("open") || me.has("steadyMatchId")) return;
            Plans.Tier t = plans.of(userId);
            LocalDate day = clock.appDay();
            Row have = db.one("select sum(kind='daily') d, sum(kind='select') s, coalesce(max(rank_no),0) r from recs where user_id=? and day=?", userId, day);
            int daily = plans.quota(t, "recs") - (int) have.dbl("d"), select = plans.quota(t, "select") - (int) have.dbl("s");
            if (daily <= 0 && select <= 0) return;
            // 候选人不够、凑不满时，一小时内不重复查询；刚升级套餐的立即补足
            boolean upgraded = select > 0 || have.dbl("d") == plans.quota(new Plans.Tier("FREE", null), "recs");
            Row last = db.one("select max(created_at) c from recs where user_id=? and day=?", userId, day);
            if (!upgraded && last.has("c") && last.time("c").isAfter(clock.now().minusHours(1))) return;

            Filters f = Filters.of(me, t.vip());
            List<Scored> pool = query(me, f, day);
            if (pool.size() < Math.min(10, daily)) {
                Set<Long> seen = new HashSet<>(pool.stream().map(x -> x.id).toList());
                for (Scored x : query(me, f.relax(), day)) if (seen.add(x.id)) pool.add(new Scored(x.id, x.score * 0.8, x.likesYou, x.superYou));
            }
            pool.sort(Comparator.comparing((Scored x) -> !x.superYou).thenComparing(x -> !x.likesYou).thenComparing(x -> -x.score));
            int rank = have.i("r");
            // SVIP 精选：匹配分最高的几位
            Set<Long> picked = new HashSet<>();
            if (select > 0) for (Scored x : pool.stream().sorted(Comparator.comparingDouble(x -> -x.score)).limit(select).toList()) { picked.add(x.id); add(userId, x, day, "select", ++rank); }
            for (Scored x : pool) if (daily > 0 && !picked.contains(x.id)) { add(userId, x, day, "daily", ++rank); daily--; }
        });
    }

    private record Scored(long id, double score, boolean likesYou, boolean superYou) {}

    private void add(long userId, Scored x, LocalDate day, String kind, int rank) {
        db.exec("insert ignore into recs(user_id,target_id,day,kind,rank_no,score,likes_you,super_you,created_at) values(?,?,?,?,?,?,?,?,?)",
            userId, x.id, day, kind, rank, x.score, x.likesYou, x.superYou, clock.now());
    }

    private List<Scored> query(Row me, Filters f, LocalDate day) {
        LocalDateTime now = clock.now();
        long id = me.lng("id");
        StringBuilder s = new StringBuilder("select u.id,u.birth_date,u.pref,u.settings,u.last_active_at,u.verified_at,p.marriage,p.has_children,p.marry_when,p.accept_children,p.smoking,p.stay_plan,p.education,p.tags,p.answers,p.completeness,"
            + " (select l.is_super from likes l where l.from_id=u.id and l.to_id=? and l.status='active' and l.expires_at>? limit 1) liked,"
            + " (select plan from subscriptions x where x.user_id=u.id and x.status in ('active','grace') order by (x.plan='SVIP') desc limit 1) plan,"
            + " (select count(*) from recs r where r.user_id=? and r.target_id=u.id and r.day>=? and r.state='pending') seen"
            + " from users u join profiles p on p.user_id=u.id");
        List<Object> a = new ArrayList<>(List.of(id, now, id, day.minusDays(7)));
        base(s, a, me, true);
        f.sql(s, a, clock.today());
        s.append(" and not exists(select 1 from recs r where r.user_id=? and r.target_id=u.id and r.day=?)"); a.add(id); a.add(day);
        // 曝光上限；喜欢了我的人不受限制，保证喜欢能送达
        s.append(" and ((select count(*) from recs r where r.target_id=u.id and r.day=?)<? or exists(select 1 from likes l where l.from_id=u.id and l.to_id=? and l.status='active'))");
        a.add(day); a.add(cfg.i("recs.exposureCap")); a.add(id);
        s.append(" order by u.last_active_at desc limit 500");
        List<Scored> out = new ArrayList<>();
        for (Row r : db.list(s.toString(), a.toArray())) {
            double score = score(me, r, f) * weight(r.str("plan"));
            if (r.i("seen") > 0) score *= 0.8; // 最近推荐过但没有操作的，往后排，让人看到新面孔
            out.add(new Scored(r.lng("id"), score, r.has("liked"), r.bool("liked")));
        }
        return out;
    }

    /** VIP、SVIP 在别人的推荐里加权；内测期所有人一样。 */
    private double weight(String plan) { return plan == null ? 1 : plans.weight(plan.equals("SVIP") ? "SVIP" : "VIP"); }

    public double score(Row me, Row c, Filters f) {
        LocalDateTime now = clock.now();
        double days = ChronoUnit.HOURS.between(c.time("lastActiveAt"), now) / 24.0;
        double active = days <= 1 ? 1 : days <= 3 ? 0.8 : days <= 7 ? 0.5 : 0.1;
        double fresh = c.has("verifiedAt") && c.time("verifiedAt").isAfter(now.minusDays(14)) ? 1 : 0;
        return cfg.d("recs.match") * fitness(me, c, f, null) + cfg.d("recs.active") * active + cfg.d("recs.complete") * c.i("completeness") / 100.0 + cfg.d("recs.newcomer") * fresh;
    }

    private static String city(Row u) {
        Object t = u.obj("settings").get("travelPref");
        return t != null ? t.toString() : u.str("pref");
    }

    /** 0–1 的匹配度；why 不为空时顺便写出理由，给红娘看。 */
    public double fitness(Row me, Row c, Filters f, List<String> why) {
        double s = 0;
        int age = AppClock.age(c.date("birthDate"), clock.today()), mid = (f.ageMin() + f.ageMax()) / 2, half = Math.max(1, (f.ageMax() - f.ageMin()) / 2);
        s += 0.2 * Math.max(0, 1 - Math.abs(age - mid) / (2.0 * half));
        boolean near = Objects.equals(city(me), city(c));
        s += near ? 0.2 : 0.1;
        if (near && why != null) why.add("都住在" + city(c));
        boolean sameWhen = me.has("marryWhen") && Objects.equals(me.str("marryWhen"), c.str("marryWhen"));
        s += sameWhen ? 0.2 : Set.of("soon", "1_2y").contains(String.valueOf(me.str("marryWhen"))) && Set.of("soon", "1_2y").contains(String.valueOf(c.str("marryWhen"))) ? 0.15 : 0.05;
        if (sameWhen && why != null) why.add("结婚时间想法一致（" + Dict.label("marryWhen", c.str("marryWhen")) + "）");
        double kids = Math.min(kids(me, c), kids(c, me));
        s += 0.15 * kids;
        if (kids == 0 && why != null) why.add("注意：一方有子女，另一方不接受");
        s += 0.05 * (Objects.equals(me.str("marriage"), c.str("marriage")) ? 1 : 0.5);
        s += 0.05 * (me.has("smoking") && me.str("smoking").equals(c.str("smoking")) ? 1 : 0.3);
        if ("no".equals(me.str("smoking")) && "no".equals(c.str("smoking")) && why != null) why.add("都不吸烟");
        s += 0.05 * (me.has("stayPlan") && me.str("stayPlan").equals(c.str("stayPlan")) ? 1 : 0.4);
        List<String> common = new ArrayList<>(me.strings("tags"));
        common.retainAll(c.strings("tags"));
        s += 0.1 * Math.min(1, common.size() / 3.0);
        if (!common.isEmpty() && why != null) why.add("共同兴趣：" + String.join("、", common));
        // 两个人都做过价值观问答时，合拍度占两成；没做过的不加也不减
        Integer p = Values.percent(me.obj("answers"), c.obj("answers"));
        if (p != null && why != null) why.add("价值观合拍度 " + p + "%");
        return p == null ? s : 0.8 * s + 0.2 * p / 100;
    }

    /** a 能不能接受 b 的子女情况。 */
    private static double kids(Row a, Row b) {
        if (!b.has("hasChildren") || b.str("hasChildren").equals("no")) return 1;
        return "yes".equals(a.str("acceptChildren")) ? 1 : "no".equals(a.str("acceptChildren")) ? 0 : 0.5;
    }

    public Row me(long id) { return db.one(ME, id); }

    /** 符合筛选条件的人数（H03 底部实时显示）。 */
    public long count(long userId, Map<String, Object> filters) {
        Row me = me(userId);
        me.put("filters", filters);
        StringBuilder s = new StringBuilder("select count(*) from users u join profiles p on p.user_id=u.id");
        List<Object> a = new ArrayList<>();
        base(s, a, me, true);
        Filters.of(me, plans.of(userId).vip()).sql(s, a, clock.today());
        return db.num(s.toString(), a.toArray());
    }
}
