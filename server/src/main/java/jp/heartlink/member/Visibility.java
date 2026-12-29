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
    private final Cfg cfg;

    public Visibility(Db db, AppClock clock, Plans plans, Cfg cfg) { this.db = db; this.clock = clock; this.plans = plans; this.cfg = cfg; }

    public boolean blocked(long a, long b) { return db.exists("select 1 from blocks where (from_id=? and to_id=?) or (from_id=? and to_id=?)", a, b, b, a); }

    public boolean matched(long a, long b) { return db.exists("select 1 from matches where a_id=? and b_id=? and status='active'", Math.min(a, b), Math.max(a, b)); }

    public boolean canView(long viewer, long target) {
        if (viewer == target) return true;
        Row t = db.one("select status, profile_status, paused, steady_match_id, settings from users where id=?", target);
        if (t == null || !t.str("status").equals("open") || !t.str("profileStatus").equals("approved") || blocked(viewer, target)) return false;
        if (matched(viewer, target)) return true;
        // 红娘推荐：A 始终能看 B；B 在 A 同意之后才能看 A
        if (db.exists("select 1 from mm_recs where status not in ('declined','expired','canceled') and ((client_id=? and target_id=?) or (target_id=? and client_id=? and status<>'wait_a'))", viewer, target, viewer, target)) return true;
        // 单次牵线：红娘问过对方之后，双方都能看对方
        if (db.exists("select 1 from mm_singles where status in ('asking','agreed','arranging','scheduled','met','reviewed') and ((from_id=? and to_id=?) or (from_id=? and to_id=?))", viewer, target, target, viewer)) return true;
        // 参加了同一场线下活动、都签到过：选人期间互相能看，也能举报
        if (db.exists("select 1 from meetup_signups a join meetup_signups b on b.meetup_id=a.meetup_id join meetups m on m.id=a.meetup_id where a.user_id=? and b.user_id=? and a.status='joined' and b.status='joined' and a.checked_in_at is not null and b.checked_in_at is not null and m.status<>'canceled' and m.end_at>?",
            viewer, target, clock.now().minusHours(cfg.i("meetups.pickHours")))) return true;
        if (t.bool("paused") || t.has("steadyMatchId")) return false; // 休息一下，或正在和别人认真交往
        boolean likedByTarget = db.exists("select 1 from likes where from_id=? and to_id=? and status='active' and expires_at>?", target, viewer, clock.now());
        if ("liked".equals(t.obj("settings").get("visibility")) && !likedByTarget) return false; // 仅我喜欢的人可见
        if (db.exists("select 1 from recs where user_id=? and target_id=? and day>=?", viewer, target, clock.appDay().minusDays(30))) return true;
        if (db.exists("select 1 from likes where from_id=? and to_id=? and status='active'", viewer, target)) return true;
        return (likedByTarget || db.exists("select 1 from profile_views where viewer_id=? and target_id=? and stealth=0", target, viewer)) && plans.of(viewer).vip();
    }

    /** 双方都表示过愿意：互相喜欢，或红娘介绍后两边都同意见面。设置了“配对后才显示其他照片”的，这时才能看全部照片。 */
    public boolean mutual(long a, long b) {
        return a == b || matched(a, b)
            || db.exists("select 1 from mm_recs where status in ('arranging','scheduled','met','reviewed') and ((client_id=? and target_id=?) or (client_id=? and target_id=?))", a, b, b, a)
            || db.exists("select 1 from mm_singles where status in ('agreed','arranging','scheduled','met','reviewed') and ((from_id=? and to_id=?) or (from_id=? and to_id=?))", a, b, b, a);
    }

    public void needView(long viewer, long target) { if (!canView(viewer, target)) throw ApiException.notFound(); }
}
