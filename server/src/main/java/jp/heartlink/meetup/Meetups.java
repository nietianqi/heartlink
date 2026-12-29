package jp.heartlink.meetup;

import jp.heartlink.auth.Member;
import jp.heartlink.billing.*;
import jp.heartlink.common.*;
import jp.heartlink.discover.LikeService;
import jp.heartlink.member.*;
import jp.heartlink.notify.Notifier;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 线下活动：报名、付款、签到、活动后互相喜欢。报名前须完成年龄确认；男女同价，优惠也对所有人一样。
 * 付费功能打开前可以报名，费用在现场付。
 */
@Component
public class Meetups implements Shop {
    public static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("M 月 d 日 HH:mm");
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Billing billing;
    private final Notifier notifier;
    private final Events events;
    private final Cards cards;
    private final Visibility vis;
    private final LikeService likes;

    public Meetups(Db db, AppClock clock, Cfg cfg, Billing billing, Notifier notifier, Events events, Cards cards, Visibility vis, LikeService likes) {
        this.db = db; this.clock = clock; this.cfg = cfg; this.billing = billing; this.notifier = notifier; this.events = events; this.cards = cards; this.vis = vis; this.likes = likes;
    }

    /** 现在报名多少钱。早报优惠对所有人一样。 */
    public int price(Row m) { return m.has("earlyPrice") && m.has("earlyUntil") && m.time("earlyUntil").isAfter(clock.now()) ? m.i("earlyPrice") : m.i("price"); }
    private LocalDateTime refundUntil(Row m) { return m.time("startAt").minusDays(cfg.i("meetups.cancelDays")); }
    private LocalDateTime pickUntil(Row m) { return m.time("endAt").plusHours(cfg.i("meetups.pickHours")); }
    private int joined(long id, String gender) { return (int) db.num("select count(*) from meetup_signups where meetup_id=? and gender=? and status='joined'", id, gender); }
    private Row signup(long id, long userId) { return db.one("select * from meetup_signups where meetup_id=? and user_id=? and status='joined'", id, userId); }

    private Row open(long id) {
        Row m = db.one("select * from meetups where id=? and status<>'draft'", id);
        if (m == null) throw ApiException.notFound();
        return m;
    }

    /** 现在不能报名的原因；可以时返回 null。 */
    private String blocked(Row m, Member me) {
        LocalDateTime now = clock.now();
        if (m.str("status").equals("canceled")) return "活动已取消";
        if (!m.time("closeAt").isAfter(now) || !m.str("status").equals("open")) return "报名已经截止";
        int age = AppClock.age(me.birthDate(), m.time("startAt").toLocalDate());
        if (m.has("ageMin") && age < m.i("ageMin") || m.has("ageMax") && age > m.i("ageMax")) return "这场活动的年龄范围是 " + (m.has("ageMin") ? m.i("ageMin") : 18) + "–" + (m.has("ageMax") ? m.i("ageMax") : 80) + " 岁";
        if (joined(m.lng("id"), me.gender()) >= m.i(me.gender().equals("m") ? "capM" : "capF")) return me.gender().equals("m") ? "男性名额已满" : "女性名额已满";
        if (db.exists("select 1 from meetup_signups s join meetups x on x.id=s.meetup_id where s.user_id=? and s.status='joined' and x.status='open' and x.id<>? and x.start_at<? and x.end_at>?", me.id(), m.lng("id"), m.time("endAt"), m.time("startAt"))) return "你在同一时间报名了另一场活动";
        return null;
    }

    // ---------------------------------------------------------------- 会员看到的
    private Map<String, Object> card(Row m, Member me) {
        long id = m.lng("id");
        Row s = signup(id, me.id());
        LocalDateTime now = clock.now();
        return Json.map("id", id, "title", m.str("title"), "pref", m.str("pref"), "area", m.str("area"), "startAt", m.time("startAt"), "endAt", m.time("endAt"), "closeAt", m.time("closeAt"), "price", m.i("price"), "now", price(m), "earlyUntil", price(m) < m.i("price") ? m.time("earlyUntil") : null,
            "men", joined(id, "m"), "women", joined(id, "f"), "capM", m.i("capM"), "capF", m.i("capF"), "ageMin", m.get("ageMin"), "ageMax", m.get("ageMax"), "status", m.str("status"), "mine", s != null, "ended", !m.time("endAt").isAfter(now),
            "picking", s != null && s.has("checkedInAt") && !m.time("startAt").isAfter(now) && pickUntil(m).isAfter(now) && !m.str("status").equals("canceled"));
    }

    public Map<String, Object> list(Member me) {
        LocalDateTime now = clock.now();
        return Json.map("items", db.list("select * from meetups where status='open' and end_at>? order by start_at limit 50", now).stream().map(m -> card(m, me)).toList(),
            "past", db.list("select m.* from meetups m join meetup_signups s on s.meetup_id=m.id where s.user_id=? and s.status='joined' and m.end_at<=? order by m.start_at desc limit 20", me.id(), now).stream().map(m -> card(m, me)).toList());
    }

    public Map<String, Object> one(Member me, long id) {
        Row m = open(id), s = signup(id, me.id());
        Map<String, Object> c = card(m, me);
        c.put("body", m.str("body"));
        c.put("cancelReason", m.str("cancelReason"));
        c.put("online", cfg.b("billing.enabled") && price(m) > 0);
        c.put("refundUntil", refundUntil(m));
        c.put("cancelDays", cfg.i("meetups.cancelDays"));
        c.put("blocked", s != null ? null : !me.verified() ? null : blocked(m, me));
        c.put("verified", me.verified());
        c.put("ticket", s == null ? null : Json.map("tag", s.get("tagNo"), "place", m.str("place"), "pay", s.str("pay"), "price", s.i("price"), "checkedIn", s.has("checkedInAt"), "canCancel", m.time("startAt").isAfter(clock.now()), "refundable", s.has("orderId") && refundUntil(m).isAfter(clock.now())));
        return c;
    }

    // ---------------------------------------------------------------- 报名
    /** 不用在线付款的报名：免费，或付费功能还没有打开（现场付）。 */
    public void join(Member me, long id) {
        me.needVerified();
        me.needSingle();
        me.needFree(clock.now(), 1);
        db.run(() -> {
            Row m = db.one("select * from meetups where id=? and status<>'draft' for update", id);
            if (m == null) throw ApiException.notFound();
            int p = price(m);
            if (p > 0 && cfg.b("billing.enabled")) throw ApiException.conflict("这场活动须在线付款后才算报名成功");
            if (signup(id, me.id()) != null) throw ApiException.conflict("你已经报名了");
            String no = blocked(m, me);
            if (no != null) throw ApiException.conflict(no);
            add(m, me.id(), me.gender(), p == 0 ? "free" : "onsite", p, null);
        });
    }

    private void add(Row m, long userId, String gender, String pay, int price, Long orderId) {
        // 现场号码：男女分开编号，取没有用过的最小号
        Set<Integer> used = new HashSet<>();
        for (Row r : db.list("select tag_no from meetup_signups where meetup_id=? and gender=? and status='joined'", m.lng("id"), gender)) used.add(r.i("tagNo"));
        int tag = 1;
        while (used.contains(tag)) tag++;
        db.insert("insert into meetup_signups(meetup_id,user_id,gender,tag_no,status,pay,price,order_id,created_at) values(?,?,?,?,'joined',?,?,?,?)", m.lng("id"), userId, gender, tag, pay, price, orderId, clock.now());
        events.log("meetup_joined", userId, gender, "meetup", m.lng("id"));
        notifier.send(userId, "meetup_joined", "/events/" + m.lng("id"), "title", m.str("title"), "time", m.time("startAt").format(WHEN), "place", m.str("place"));
    }

    /** 会员取消报名。期限前取消的，在线付的款全额退回。 */
    public void cancel(long userId, long id) {
        db.run(() -> {
            Row m = db.one("select * from meetups where id=? for update", id), s = m == null ? null : signup(id, userId);
            if (s == null) throw ApiException.notFound();
            if (!m.time("startAt").isAfter(clock.now())) throw ApiException.conflict("活动已经开始，不能取消");
            drop(s, "member");
            if (s.has("orderId") && refundUntil(m).isAfter(clock.now())) billing.giveBack(s.lng("orderId"), "活动开始 " + cfg.i("meetups.cancelDays") + " 天前取消报名");
        });
    }
    private void drop(Row s, String by) { db.exec("update meetup_signups set status='canceled',canceled_at=?,cancel_by=? where id=?", clock.now(), by, s.lng("id")); }

    // ---------------------------------------------------------------- 付款
    @Override public String item() { return "EVENT"; }
    @Override public String kind() { return "event"; }

    @Override public Goods quote(long userId, long ref) {
        Member me = new Member(db.one("select * from users where id=?", userId));
        me.needVerified();
        me.needFree(clock.now(), 1);
        me.needSingle();
        Row m = open(ref);
        if (signup(ref, userId) != null) throw ApiException.conflict("你已经报名了");
        String no = blocked(m, me);
        if (no != null) throw ApiException.conflict(no);
        int p = price(m);
        ApiException.check(p > 0, "这场活动免费，直接报名就可以");
        LocalDateTime until = refundUntil(m);
        return new Goods("线下活动：" + m.str("title"), p, List.of(
            Billing.term("商品", "线下活动：" + m.str("title")),
            Billing.term("价格", Billing.yen(p) + " 日元（含税），男女同价"),
            Billing.term("付款时间", "现在一次性支付，不会自动续费"),
            Billing.term("活动时间", m.time("startAt").format(WHEN) + "–" + m.time("endAt").toLocalTime()),
            Billing.term("活动地点", m.str("pref") + m.str("area") + "，付款后显示详细地点"),
            Billing.term("如何取消", "在活动页取消报名"),
            Billing.term("退款", (until.isAfter(clock.now()) ? until.format(WHEN) + " 以前取消，全额退款；之后取消不退款" : "活动开始前不到 " + cfg.i("meetups.cancelDays") + " 天，取消不退款") + "。主办方取消活动时全额退款"),
            billing.cardTerm()));
    }

    @Override public String deliver(Row order, long ref) {
        Row m = db.one("select * from meetups where id=? for update", ref);
        long uid = order.lng("userId");
        if (m == null || !m.str("status").equals("open") || !m.time("startAt").isAfter(clock.now())) return "活动已取消或已经开始";
        if (signup(ref, uid) != null) return "已经报名了，这笔是重复付款";
        String g = db.one("select gender from users where id=?", uid).str("gender");
        if (joined(ref, g) >= m.i(g.equals("m") ? "capM" : "capF")) return "付款时名额已经满了";
        add(m, uid, g, "online", order.i("amount"), order.lng("id"));
        return null;
    }

    @Override public void refunded(Row order, long ref, boolean full, boolean revoke) {
        if (revoke) db.exec("update meetup_signups set status='canceled',canceled_at=?,cancel_by='host' where order_id=? and status='joined'", clock.now(), order.lng("id"));
    }

    // ---------------------------------------------------------------- 活动后互相喜欢
    private Row attending(long id, long userId) {
        Row m = open(id), s = signup(id, userId);
        LocalDateTime now = clock.now();
        if (s == null || !s.has("checkedInAt")) throw ApiException.forbidden("只有签到过的人能选");
        if (m.time("startAt").isAfter(now) || !pickUntil(m).isAfter(now) || m.str("status").equals("canceled")) throw ApiException.conflict("现在不能选了");
        return m;
    }

    /** 同场签到过的异性：号码、昵称和照片。 */
    public Map<String, Object> people(Member me, long id) {
        Row m = attending(id, me.id());
        List<Row> l = db.list("select s.user_id,s.tag_no from meetup_signups s join users u on u.id=s.user_id where s.meetup_id=? and s.status='joined' and s.checked_in_at is not null and s.gender<>? and u.status='open' and u.profile_status='approved' order by s.tag_no", id, me.gender());
        Map<Long, Map<String, Object>> b = cards.brief(l.stream().map(r -> r.lng("userId")).toList());
        Set<Long> picked = new HashSet<>(db.ids("select to_id from meetup_picks where meetup_id=? and from_id=?", id, me.id()));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Row r : l) {
            long u = r.lng("userId");
            if (!b.containsKey(u) || vis.blocked(me.id(), u)) continue;
            Row t = db.one("select t.id from matches x join threads t on t.match_id=x.id where x.a_id=? and x.b_id=? and x.status='active'", Math.min(u, me.id()), Math.max(u, me.id()));
            out.add(Json.map("id", u, "tag", r.i("tagNo"), "card", b.get(u), "picked", picked.contains(u), "threadId", t == null ? null : t.lng("id")));
        }
        return Json.map("title", m.str("title"), "until", pickUntil(m), "max", cfg.i("meetups.pickMax"), "items", out);
    }

    /** 选一个人。双方都选了就配对，可以聊天；只有一方选的，不告诉对方。 */
    public Map<String, Object> pick(Member me, long id, long to, boolean on) {
        me.needVerified();
        me.needSingle();
        me.needFree(clock.now(), 1);
        Long thread = db.tx(() -> {
            db.list("select id from users where id in (?,?) order by id for update", me.id(), to);
            attending(id, me.id());
            Row t = signup(id, to);
            if (t == null || !t.has("checkedInAt") || t.str("gender").equals(me.gender()) || vis.blocked(me.id(), to) || !db.exists("select 1 from users where id=? and status='open'", to)) throw ApiException.notFound();
            if (vis.matched(me.id(), to)) throw ApiException.conflict("你们已经配对了");
            if (!on) { db.exec("delete from meetup_picks where meetup_id=? and from_id=? and to_id=?", id, me.id(), to); return null; }
            if (db.num("select count(*) from meetup_picks where meetup_id=? and from_id=? and to_id<>?", id, me.id(), to) >= cfg.i("meetups.pickMax")) throw ApiException.conflict("最多选 " + cfg.i("meetups.pickMax") + " 位");
            db.exec("insert ignore into meetup_picks(meetup_id,from_id,to_id,created_at) values(?,?,?,?)", id, me.id(), to, clock.now());
            if (!db.exists("select 1 from meetup_picks where meetup_id=? and from_id=? and to_id=?", id, to, me.id())) return null;
            long match = likes.pair(me.id(), to);
            events.log("meetup_match", me.id(), me.gender(), "meetup", id);
            return db.num("select id from threads where match_id=?", match);
        });
        Map<String, Object> out = people(me, id);
        out.put("matched", thread);
        return out;
    }

    // ---------------------------------------------------------------- 主办方
    public void checkIn(long id, long signupId, boolean on) {
        Row m = open(id);
        ApiException.check(!on || !clock.now().isBefore(m.time("startAt").minusHours(3)), "活动开始前 3 小时起可以签到");
        if (db.exec("update meetup_signups set checked_in_at=? where id=? and meetup_id=? and status='joined'", on ? clock.now() : null, signupId, id) == 0) throw ApiException.notFound();
    }

    /** 取消活动：在线付的款全部退回，通知每个人。 */
    public void cancelAll(long id, String why) {
        db.run(() -> {
            Row m = db.one("select * from meetups where id=? for update", id);
            if (m == null || !Set.of("open", "draft").contains(m.str("status"))) throw ApiException.conflict("这场活动不能取消了");
            if (!m.time("endAt").isAfter(clock.now())) throw ApiException.conflict("活动已经结束，不能取消");
            db.exec("update meetups set status='canceled',cancel_reason=? where id=?", why, id);
            for (Row s : db.list("select * from meetup_signups where meetup_id=? and status='joined'", id)) {
                drop(s, "host");
                if (s.has("orderId")) billing.giveBack(s.lng("orderId"), "主办方取消活动，全额退款");
                notifier.send(s.lng("userId"), "meetup_canceled", "/events/" + id, "title", m.str("title"), "time", m.time("startAt").format(WHEN), "why", why, "refund", s.has("orderId") ? "费用会全额退回。" : "");
            }
        });
    }

    /** 注销或被封禁的人，自动退出还没开始的活动。 */
    @EventListener
    public void onUnreachable(AccountService.Unreachable e) {
        if (e.otherId() != null) return;
        for (Row s : db.list("select s.*, m.start_at from meetup_signups s join meetups m on m.id=s.meetup_id where s.user_id=? and s.status='joined' and m.start_at>?", e.userId(), clock.now())) {
            drop(s, "system");
            if (s.has("orderId") && s.time("startAt").minusDays(cfg.i("meetups.cancelDays")).isAfter(clock.now())) billing.giveBack(s.lng("orderId"), "活动开始前退出服务");
        }
    }

    // ---------------------------------------------------------------- 定时任务
    public void tick() {
        LocalDateTime now = clock.now();
        // 结束后请签到过的人选想继续认识的人
        Db.each("活动后请人选择", db.list("select * from meetups where status='open' and asked=0 and end_at<=?", now), m -> db.run(() -> {
            if (db.exec("update meetups set asked=1, status='done' where id=? and asked=0", m.lng("id")) == 0) return;
            for (Row s : db.list("select user_id from meetup_signups where meetup_id=? and status='joined' and checked_in_at is not null", m.lng("id")))
                notifier.send(s.lng("userId"), "meetup_pick", "/events/" + m.lng("id") + "/people", "title", m.str("title"), "time", pickUntil(m).format(WHEN));
        }));
    }

    /** 活动前一天 18:00 提醒。 */
    public void remind() {
        LocalDate d = clock.today().plusDays(1);
        Db.each("活动提醒", db.list("select * from meetups where status='open' and reminded=0 and start_at>=? and start_at<?", d.atStartOfDay(), d.plusDays(1).atStartOfDay()), m -> db.run(() -> {
            db.exec("update meetups set reminded=1 where id=?", m.lng("id"));
            for (Row s : db.list("select user_id from meetup_signups where meetup_id=? and status='joined'", m.lng("id")))
                notifier.send(s.lng("userId"), "meetup_soon", "/events/" + m.lng("id"), "title", m.str("title"), "time", m.time("startAt").toLocalTime().toString(), "place", m.str("place"));
        }));
    }
}
