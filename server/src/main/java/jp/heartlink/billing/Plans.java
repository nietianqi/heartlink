package jp.heartlink.billing;

import jp.heartlink.common.*;
import org.springframework.stereotype.Component;

import java.time.*;
import java.util.Map;

/** 会员等级、权益和额度。 */
@Component
public class Plans {
    /** 当前等级：tier 为 FREE、VIP、SVIP；sub 是提供该等级的订阅（内测期可能没有）；giftUntil 是赠送的 VIP 到什么时候。 */
    public record Tier(String tier, Row sub, LocalDateTime giftUntil) {
        public Tier(String tier, Row sub) { this(tier, sub, null); }
        public boolean vip() { return !tier.equals("FREE"); }
        public boolean svip() { return tier.equals("SVIP"); }
    }

    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;

    public Plans(Db db, AppClock clock, Cfg cfg) { this.db = db; this.clock = clock; this.cfg = cfg; }

    public Tier of(long userId) {
        // 红娘套餐含 VIP 权益；宽限期内权益保留
        Row s = db.one("select * from subscriptions where user_id=? and status in ('active','grace') order by (plan='SVIP') desc, period_end desc limit 1", userId);
        if (s != null) return new Tier("SVIP".equals(s.str("plan")) ? "SVIP" : "VIP", s);
        // 内测期（付费功能关闭）：所有会员按 VIP 权益使用
        if (!cfg.b("billing.enabled")) return new Tier("VIP", null);
        LocalDateTime g = db.one("select max(ends_at) t from vip_gifts where user_id=? and ends_at>?", userId, clock.now()).time("t");
        return new Tier(g == null ? "FREE" : "VIP", null, g);
    }

    // ---------------------------------------------------------------- 赠送的 VIP
    /** 送几天 VIP。内测免费期间、有付费会员时先存着，之后自动开始。返回开始用了的话到什么时候，没有开始返回 null。 */
    public LocalDateTime gift(long userId, int days, String reason, String note) {
        return db.tx(() -> {
            db.insert("insert into vip_gifts(user_id,days,hours,reason,note,created_at) values(?,?,?,?,?,?)", userId, days, days * 24, reason, note, clock.now());
            return startGifts(userId);
        });
    }

    private LocalDateTime startGifts(long userId) {
        return db.tx(() -> {
            db.one("select id from users where id=? for update", userId);
            if (!cfg.b("billing.enabled") || db.exists("select 1 from subscriptions where user_id=? and status in ('active','grace')", userId)) return null;
            LocalDateTime now = clock.now(), at = db.one("select max(ends_at) t from vip_gifts where user_id=?", userId).time("t");
            if (at == null || at.isBefore(now)) at = now;
            for (Row g : db.list("select id,hours from vip_gifts where user_id=? and ends_at is null and hours>0 order by id", userId)) {
                at = at.plusHours(g.i("hours"));
                db.exec("update vip_gifts set ends_at=? where id=?", at, g.lng("id"));
            }
            return at.isAfter(now) ? at : null;
        });
    }
    /** 定时任务：付费会员或内测结束后，存着的赠送天数开始计时。 */
    public void startGifts() {
        if (!cfg.b("billing.enabled")) return;
        Db.each("赠送的 VIP 开始计时", db.list("select distinct g.user_id from vip_gifts g where g.ends_at is null and g.hours>0 and not exists(select 1 from subscriptions s where s.user_id=g.user_id and s.status in ('active','grace')) limit 500"), g -> startGifts(g.lng("userId")));
    }
    /** 开通付费会员时，正在用的赠送天数停下来，剩下的以后再用。须在事务里调用。 */
    void holdGifts(long userId) {
        LocalDateTime now = clock.now();
        for (Row g : db.list("select id,hours,ends_at from vip_gifts where user_id=? and ends_at>?", userId, now))
            db.exec("update vip_gifts set hours=?, ends_at=null where id=?", (int) Math.min(g.i("hours"), Math.ceilDiv(Duration.between(now, g.time("endsAt")).toMinutes(), 60L)), g.lng("id"));
    }
    /** 还没有开始用的天数。 */
    public int giftDays(long userId) { return (int) Math.ceilDiv(db.num("select coalesce(sum(hours),0) from vip_gifts where user_id=? and ends_at is null", userId), 24L); }

    public int quota(Tier t, String key) { return cfg.i("quotas." + t.tier + "." + key); }
    public double weight(String tier) { return cfg.d("quotas." + tier + ".weight"); }

    public String dayKey() { return clock.appDay().toString(); }

    /** 每月额度跟随付费周期重置，3 个月、6 个月会员也是每个月重置一次；内测期按自然月。 */
    public String monthKey(Tier t) {
        if (t.sub == null) return clock.today().toString().substring(0, 7);
        int i = monthIndex(t.sub, clock.now());
        return "s" + t.sub.lng("id") + "-" + t.sub.i("periodNo") + (i == 0 ? "" : "-" + i);
    }
    /** 当期里的第几个月，从 0 开始。 */
    static int monthIndex(Row s, LocalDateTime now) {
        int n = 0;
        while (n + 1 < s.i("months") && !addMonths(s.time("periodStart"), n + 1, s.i("anchorDay")).isAfter(now)) n++;
        return n;
    }

    public int used(long userId, String kind, String period) {
        Row r = db.one("select used from usage_counters where user_id=? and kind=? and period=?", userId, kind, period);
        return r == null ? 0 : r.i("used");
    }

    /** 原子地占用一次额度；limit 小于 0 表示不限。返回 false 表示用完了。 */
    public boolean take(long userId, String kind, String period, int limit) {
        db.exec("insert ignore into usage_counters(user_id,kind,period,used) values(?,?,?,0)", userId, kind, period);
        return db.exec("update usage_counters set used=used+1 where user_id=? and kind=? and period=? and (?<0 or used<?)", userId, kind, period, limit, limit) == 1;
    }

    /** 超级喜欢：先用每月赠送，再用单次购买的（先到期的先用）。 */
    public boolean takeSuper(long userId, Tier t) {
        int q = quota(t, "supers");
        if (q != 0 && take(userId, "super", monthKey(t), q)) return true;
        Row p = db.one("select id from super_packs where user_id=? and used<qty and expires_at>? order by expires_at limit 1 for update", userId, clock.now());
        return p != null && db.exec("update super_packs set used=used+1 where id=? and used<qty", p.lng("id")) == 1;
    }

    public int supersLeft(long userId, Tier t) {
        int q = quota(t, "supers");
        long pack = db.num("select coalesce(sum(qty-used),0) from super_packs where user_id=? and expires_at>?", userId, clock.now());
        return (int) (Math.max(0, q - used(userId, "super", monthKey(t))) + pack);
    }

    public Map<String, Object> summary(long userId) {
        Tier t = of(userId);
        int likes = quota(t, "likes"), chats = quota(t, "newchats");
        return Json.map("tier", t.tier, "beta", !cfg.b("billing.enabled"), "until", t.sub == null ? t.giftUntil : t.sub.time("periodEnd"), "gift", t.giftUntil != null, "giftDays", giftDays(userId), "plan", t.sub == null ? null : t.sub.str("plan"),
            "grace", t.sub != null && t.sub.str("status").equals("grace"), "autoRenew", t.sub != null && t.sub.bool("autoRenew"),
            "likesLeft", likes < 0 ? null : Math.max(0, likes - used(userId, "like", dayKey())),
            "chatsLeft", chats < 0 ? null : Math.max(0, chats - used(userId, "newchat", dayKey())),
            "supersLeft", supersLeft(userId, t));
    }

    /** 加 n 个月后的同一天；月底对齐（1 月 31 日 → 2 月 28 日 → 3 月 31 日）。 */
    public static LocalDateTime addMonths(LocalDateTime from, int n, int anchorDay) {
        LocalDate first = from.toLocalDate().withDayOfMonth(1).plusMonths(n);
        return first.withDayOfMonth(Math.min(anchorDay, first.lengthOfMonth())).atTime(from.toLocalTime());
    }
}
