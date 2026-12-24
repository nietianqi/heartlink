package jp.heartlink.billing;

import jp.heartlink.common.*;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

/** 会员等级、权益和额度。 */
@Component
public class Plans {
    /** 当前等级：tier 为 FREE、VIP、SVIP；sub 是提供该等级的订阅（内测期可能没有）。 */
    public record Tier(String tier, Row sub) {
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
        return new Tier(cfg.b("billing.enabled") ? "FREE" : "VIP", null);
    }

    public int quota(Tier t, String key) { return cfg.i("quotas." + t.tier + "." + key); }
    public double weight(String tier) { return cfg.d("quotas." + tier + ".weight"); }

    public String dayKey() { return clock.appDay().toString(); }

    /** 每月额度跟随付费周期重置；内测期按自然月。 */
    public String monthKey(Tier t) {
        return t.sub != null ? "s" + t.sub.lng("id") + "-" + t.sub.i("periodNo") : clock.today().toString().substring(0, 7);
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
        return Json.map("tier", t.tier, "beta", !cfg.b("billing.enabled"), "until", t.sub == null ? null : t.sub.time("periodEnd"), "plan", t.sub == null ? null : t.sub.str("plan"),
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
