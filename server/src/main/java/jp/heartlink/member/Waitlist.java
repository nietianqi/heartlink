package jp.heartlink.member;

import jp.heartlink.common.*;
import jp.heartlink.notify.Notifier;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Map;

/** 候补名单：城市未开放，或某一性别超过比例上限。 */
@Component
public class Waitlist {
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Notifier notifier;
    private final Crypto crypto;

    public Waitlist(Db db, AppClock clock, Cfg cfg, Notifier notifier, Crypto crypto) { this.db = db; this.clock = clock; this.cfg = cfg; this.notifier = notifier; this.crypto = crypto; }

    /** 该性别还能放进来多少人；不限制时返回很大的数。 */
    private long room(String gender) {
        if (!cfg.b("ratio.enabled")) return Long.MAX_VALUE;
        long mine = db.num("select count(*) from users where status='open' and verified_at is not null and gender=?", gender);
        long other = db.num("select count(*) from users where status='open' and verified_at is not null and gender<>?", gender);
        if (mine + other < cfg.i("ratio.minBase")) return Long.MAX_VALUE;
        return (long) Math.floor(other * cfg.d("ratio.max")) - mine;
    }

    /** 新注册是否要排队：null 表示不用。超过上限（而不是等于）才排队。 */
    public String reason(String gender, String pref) {
        if (!cfg.strings("openPrefs").contains(pref)) return "city";
        return room(gender) < 0 ? "ratio" : null;
    }

    public Map<String, Object> info(long userId) {
        Row u = db.one("select * from users where id=?", userId);
        String reason = u.str("waitlistReason");
        String same = reason.equals("city") ? "pref=?" : "gender=?";
        long ahead = db.num("select count(*) from users where status='waitlist' and waitlist_reason=? and " + same + " and (waitlisted_at<? or (waitlisted_at=? and id<?))",
            reason, reason.equals("city") ? u.str("pref") : u.str("gender"), u.time("waitlistedAt"), u.time("waitlistedAt"), userId);
        return Json.map("reason", reason, "pref", u.str("pref"), "position", ahead + 1, "invited", u.has("waitlistInvitedAt"),
            "expiresAt", u.has("waitlistInvitedAt") ? u.time("waitlistInvitedAt").plusDays(7) : null);
    }

    /** 定时任务：按排队顺序通知，7 天没有完成注册的排到队尾。 */
    public int release() {
        LocalDateTime now = clock.now();
        db.exec("update users set waitlisted_at=?, waitlist_invited_at=null where status='waitlist' and waitlist_invited_at<?", now, now.minusDays(7));
        int n = 0;
        for (String g : new String[]{"m", "f"}) {
            long room = room(g);
            if (room != Long.MAX_VALUE) room = room + 1 - db.num("select count(*) from users where status='waitlist' and gender=? and waitlist_invited_at is not null", g);
            for (Row u : db.list("select id,pref,phone_enc,email_enc,lang from users where status='waitlist' and gender=? and waitlist_invited_at is null order by waitlisted_at,id", g)) {
                if (room <= 0) break;
                if (!cfg.strings("openPrefs").contains(u.str("pref"))) continue;
                db.exec("update users set waitlist_invited_at=? where id=?", now, u.lng("id"));
                notifier.send(u.lng("id"), "waitlist_open", "/");
                if (u.has("phoneEnc")) notifier.queue("sms", u.lng("id"), u.str("phoneEnc"), "waitlist_open", null, Lang.t(u.str("lang"), "【HeartLink】你排队的名额已开放，请在 7 天内登录完成注册。"), null, now);
                room--;
                n++;
            }
        }
        return n;
    }
}
