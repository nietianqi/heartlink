package jp.heartlink.member;

import jp.heartlink.billing.Plans;
import jp.heartlink.common.*;
import org.springframework.stereotype.Component;

/** 谁能看谁的资料。所有资料页、照片接口都经过这里。 */
@Component
public class Visibility {
    private final Db db;
    private final AppClock clock;
    private final Plans plans;

    public Visibility(Db db, AppClock clock, Plans plans) { this.db = db; this.clock = clock; this.plans = plans; }

    public boolean blocked(long a, long b) { return db.exists("select 1 from blocks where (from_id=? and to_id=?) or (from_id=? and to_id=?)", a, b, b, a); }

    public boolean matched(long a, long b) { return db.exists("select 1 from matches where a_id=? and b_id=? and status='active'", Math.min(a, b), Math.max(a, b)); }

    public boolean canView(long viewer, long target) {
        if (viewer == target) return true;
        Row t = db.one("select status, profile_status, paused, settings from users where id=?", target);
        if (t == null || !t.str("status").equals("open") || !t.str("profileStatus").equals("approved") || blocked(viewer, target)) return false;
        if (matched(viewer, target)) return true;
        // 红娘推荐：A 始终能看 B；B 在 A 同意之后才能看 A
        if (db.exists("select 1 from mm_recs where status not in ('declined','expired','canceled') and ((client_id=? and target_id=?) or (target_id=? and client_id=? and status<>'wait_a'))", viewer, target, viewer, target)) return true;
        if (t.bool("paused")) return false;
        boolean likedByTarget = db.exists("select 1 from likes where from_id=? and to_id=? and status='active' and expires_at>?", target, viewer, clock.now());
        if ("liked".equals(t.obj("settings").get("visibility")) && !likedByTarget) return false; // 仅我喜欢的人可见
        if (db.exists("select 1 from recs where user_id=? and target_id=? and day>=?", viewer, target, clock.appDay().minusDays(30))) return true;
        if (db.exists("select 1 from likes where from_id=? and to_id=? and status='active'", viewer, target)) return true;
        return (likedByTarget || db.exists("select 1 from profile_views where viewer_id=? and target_id=? and stealth=0", target, viewer)) && plans.of(viewer).vip();
    }

    public void needView(long viewer, long target) { if (!canView(viewer, target)) throw ApiException.notFound(); }
}
