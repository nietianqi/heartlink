package jp.heartlink.discover;

import jp.heartlink.auth.Member;
import jp.heartlink.billing.Plans;
import jp.heartlink.common.*;
import jp.heartlink.member.*;
import jp.heartlink.notify.Notifier;
import jp.heartlink.safety.RiskEngine;
import org.springframework.stereotype.Component;

import java.time.*;
import java.util.*;

/** 喜欢、超级喜欢、跳过、撤回、配对。 */
@Component
public class LikeService {
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Plans plans;
    private final Visibility vis;
    private final Notifier notifier;
    private final Events events;
    private final Cards cards;
    private final AccountService accounts;
    private final RiskEngine risk;

    public LikeService(Db db, AppClock clock, Cfg cfg, Plans plans, Visibility vis, Notifier notifier, Events events, Cards cards, AccountService accounts, RiskEngine risk) {
        this.db = db; this.clock = clock; this.cfg = cfg; this.plans = plans; this.vis = vis; this.notifier = notifier; this.events = events; this.cards = cards; this.accounts = accounts; this.risk = risk;
    }

    /** 超级喜欢可以附一句话：不能带联系方式，审核通过后对方才看得到。 */
    private String note(String s, boolean isSuper) {
        if (s == null) return null;
        ApiException.check(isSuper && cfg.b("super.note"), "只有超级喜欢可以附一句话");
        List<RiskEngine.Hit> hits = risk.check(s);
        ApiException.check(hits.stream().noneMatch(h -> h.kind().equals("contact")), "附的话里不能写联系方式或链接");
        ApiException.check(hits.isEmpty(), "这句话不能发送，请换一种说法");
        return s;
    }

    public Map<String, Object> like(Member me, long to, boolean isSuper, String text) {
        me.needVerified();
        LocalDateTime now = clock.now();
        me.needFree(now, 1);
        me.needSingle();
        String note = note(text, isSuper);
        ApiException.check(to != me.id(), "不能喜欢自己");
        Long match = db.tx(() -> {
            // 按编号顺序锁住双方，两人同时点喜欢时也只会配对一次
            db.list("select id from users where id in (?,?) order by id for update", me.id(), to);
            Row t = db.one("select gender, verified_at from users where id=?", to);
            if (t == null || !t.has("verifiedAt") || t.str("gender").equals(me.gender()) || !vis.canView(me.id(), to)) throw ApiException.notFound();
            if (vis.matched(me.id(), to)) throw ApiException.conflict("你们已经配对了");
            db.exec("update likes set status='expired' where status='active' and expires_at<=? and ((from_id=? and to_id=?) or (from_id=? and to_id=?))", now, me.id(), to, to, me.id());
            Row mine = db.one("select id,is_super from likes where from_id=? and to_id=? and status='active'", me.id(), to);
            if (mine != null && (!isSuper || mine.bool("isSuper"))) throw ApiException.conflict("你已经喜欢过对方了");
            Plans.Tier tier = plans.of(me.id());
            if (isSuper) {
                if (!plans.takeSuper(me.id(), tier)) throw new ApiException(403, "need_super", "超级喜欢的次数用完了", "canBuy", cfg.b("super.enabled") && cfg.b("billing.enabled"), "tier", tier.tier());
            } else if (!plans.take(me.id(), "like", plans.dayKey(), plans.quota(tier, "likes")))
                throw new ApiException(403, "like_quota", "今天的喜欢次数用完了，明天 5:00 恢复", "tier", tier.tier());
            LocalDateTime until = now.plusDays(cfg.i("recs.likeDays"));
            long lid;
            if (mine != null) { lid = mine.lng("id"); db.exec("update likes set is_super=1, note=?, note_status=?, created_at=?, expires_at=? where id=?", note, note == null ? null : "pending", now, until, lid); }
            else lid = db.insert("insert into likes(from_id,to_id,is_super,note,note_status,status,created_at,expires_at,blur_token) values(?,?,?,?,?,'active',?,?,?)", me.id(), to, isSuper, note, note == null ? null : "pending", now, until, Crypto.hex(16));
            if (note != null) db.insert("insert into reviews(user_id,kind,like_id,payload,checks,status,reasons,created_at) values(?,'note',?,?,'{}','pending','[]',?)", me.id(), lid, Json.str(Json.map("note", note)), now);
            db.exec("update recs set state=?, acted_at=? where user_id=? and target_id=? and state in ('pending','skipped')", isSuper ? "super" : "liked", now, me.id(), to);
            events.log(isSuper ? "super_like" : "like", me.id(), me.gender());
            boolean back = db.exists("select 1 from likes where from_id=? and to_id=? and status='active' and expires_at>?", to, me.id(), now);
            return back ? pair(me.id(), to) : null;
        });
        if (match == null) return Json.map("matched", false, "plan", plans.summary(me.id()));
        return Json.map("matched", true, "plan", plans.summary(me.id()), "match", Json.map("id", match, "threadId", db.num("select id from threads where match_id=?", match),
            "peer", cards.brief(List.of(to)).get(to), "openers", accounts.openers(me.id(), to)));
    }

    /** 建立配对和会话，通知双方。须在事务里调用。 */
    public long pair(long x, long y) {
        LocalDateTime now = clock.now();
        long a = Math.min(x, y), b = Math.max(x, y);
        db.exec("update likes set status='matched' where status='active' and ((from_id=? and to_id=?) or (from_id=? and to_id=?))", a, b, b, a);
        long id = db.insert("insert into matches(a_id,b_id,status,created_at) values(?,?,'active',?)", a, b, now);
        long tid = db.insert("insert into threads(kind,match_id,created_at) values('match',?,?)", id, now);
        for (long u : new long[]{a, b}) {
            db.exec("insert into thread_members(thread_id,user_id) values(?,?)", tid, u);
            db.exec("update recs set state='liked', acted_at=? where user_id=? and target_id=? and state='pending'", now, u, u == a ? b : a);
            notifier.send(u, "match", "/chat/" + tid, "name", name(u == a ? b : a));
        }
        events.log("match", x, db.one("select gender from users where id=?", x).str("gender"), "match", id);
        return id;
    }

    private String name(long id) { return db.one("select nickname from profiles where user_id=?", id).str("nickname"); }

    public Map<String, Object> skip(Member me, long to) {
        me.needBrowse();
        LocalDateTime now = clock.now();
        db.run(() -> {
            if (!vis.canView(me.id(), to)) throw ApiException.notFound();
            if (vis.matched(me.id(), to)) throw ApiException.conflict("你们已经配对了");
            db.insert("insert into skips(from_id,to_id,created_at) values(?,?,?)", me.id(), to, now);
            db.exec("update recs set state='skipped', acted_at=? where user_id=? and target_id=? and state='pending'", now, me.id(), to);
            db.exec("update likes set status='declined' where from_id=? and to_id=? and status='active'", to, me.id());
        });
        events.log("skip", me.id(), me.gender());
        return Json.map("ok", true);
    }

    /** 撤回当天最近一次跳过（VIP）。 */
    public Map<String, Object> undo(Member me) {
        if (!plans.of(me.id()).vip()) throw new ApiException(403, "need_vip", "找回刚跳过的人是 VIP 权益");
        LocalDateTime now = clock.now();
        LocalDate day = clock.appDay();
        long to = db.tx(() -> {
            Row k = db.one("select * from skips where from_id=? order by id desc limit 1 for update", me.id());
            if (k == null || k.has("undoneAt") || !AppClock.appDay(k.time("createdAt")).equals(day)) throw ApiException.conflict("没有可以找回的人");
            long t = k.lng("toId");
            db.exec("update skips set undone_at=? where id=?", now, k.lng("id"));
            db.exec("update recs set state='pending', acted_at=null where user_id=? and target_id=? and day=? and state='skipped'", me.id(), t, day);
            // 跳过时一并拒绝的喜欢也恢复（已有新的喜欢时不重复）
            db.exec("update likes l left join likes x on x.from_id=l.from_id and x.to_id=l.to_id and x.live=1 set l.status='active' where l.from_id=? and l.to_id=? and l.status='declined' and l.expires_at>? and x.id is null", t, me.id(), now);
            return t;
        });
        return Json.map("id", to);
    }

    public int expireLikes() { return db.exec("update likes set status='expired' where status='active' and expires_at<=?", clock.now()); }
}
