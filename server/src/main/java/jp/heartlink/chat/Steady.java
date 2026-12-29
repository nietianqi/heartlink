package jp.heartlink.chat;

import jp.heartlink.auth.Member;
import jp.heartlink.common.*;
import jp.heartlink.member.AccountService;
import jp.heartlink.notify.Notifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

/**
 * 认真交往：一方提出、对方同意后开始。交往期间双方都不出现在推荐里，也不能再喜欢别人；任何一方随时可以结束。
 * 状态记在 matches.steady_*；users.steady_match_id 只在交往期间有值，推荐和名单靠它排除。
 */
@Component
public class Steady {
    /** 开始认真交往。红娘的客户档案里要记一笔。 */
    public record Started(long a, long b) {}
    /** 交往结束，不包括一方注销账号的情况。 */
    public record Ended(long matchId) {}

    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final ChatService chat;
    private final DatePlans dates;
    private final AccountService accounts;
    private final Notifier notifier;
    private final Events events;
    private final ApplicationEventPublisher bus;

    public Steady(Db db, AppClock clock, Cfg cfg, ChatService chat, DatePlans dates, AccountService accounts, Notifier notifier, Events events, ApplicationEventPublisher bus) {
        this.db = db; this.clock = clock; this.cfg = cfg; this.chat = chat; this.dates = dates; this.accounts = accounts; this.notifier = notifier; this.events = events; this.bus = bus;
    }

    private String name(long id) { return db.one("select nickname from profiles where user_id=?", id).str("nickname"); }
    private static long other(Row m, long me) { return m.lng("aId") == me ? m.lng("bId") : m.lng("aId"); }
    private static final String OTHERS = "from matches where (a_id=? or b_id=?) and status='active' and id<>?";

    /** 聊天页显示的状态：none 还没有、mine 我提出了在等对方、asked 对方提出了、on 正在交往。 */
    public Map<String, Object> view(long matchId, long me) {
        Row m = db.one("select * from matches where id=?", matchId);
        boolean on = m.has("steadyAt") && !m.has("steadyEndAt");
        if (!on && !cfg.b("steady.enabled")) return null;
        return Json.map("state", on ? "on" : !m.has("steadyAskedAt") ? "none" : m.lng("steadyBy") == me ? "mine" : "asked", "days", on ? days(m) : null, "since", on ? m.time("steadyAt") : null,
            "ready", on || both(m), "others", on ? 0 : db.num("select count(*) " + OTHERS, me, me, matchId));
    }

    private long days(Row m) { return ChronoUnit.DAYS.between(m.time("steadyAt").toLocalDate(), clock.today()) + 1; }

    /** 双方都说过话，才能提出。 */
    private boolean both(Row m) {
        return db.num("select count(distinct x.sender_id) from messages x join threads t on t.id=x.thread_id where t.match_id=? and x.sender='member'", m.lng("id")) == 2;
    }

    /** 正在交往的人，首页用来代替推荐。没有时返回 null。 */
    public Map<String, Object> current(Member me) {
        if (!me.steady()) return null;
        Row m = db.one("select m.*, t.id thread_id from matches m join threads t on t.match_id=m.id where m.id=?", me.r.lng("steadyMatchId"));
        if (m == null) return null;
        long peer = other(m, me.id());
        return Json.map("matchId", m.lng("id"), "threadId", m.lng("threadId"), "peerId", peer, "name", name(peer), "days", days(m), "gone", !db.exists("select 1 from users where id=? and status='open'", peer));
    }

    public void ask(Member me, long threadId, boolean clear) {
        LocalDateTime now = clock.now();
        me.needFree(now, 1);
        if (!cfg.b("steady.enabled")) throw ApiException.conflict("这个功能还没有开放");
        Row t = chat.matchOf(me, threadId);
        db.run(() -> {
            Row m = lock(t.lng("matchId"));
            Row u = state(me.id());
            if (u.has("steadyMatchId")) throw ApiException.conflict(m.lng("id") == u.lng("steadyMatchId") ? "你们已经在认真交往了" : "你正在和另一位会员认真交往，请先结束");
            if (m.has("steadyAskedAt")) throw ApiException.conflict(m.lng("steadyBy") == me.id() ? "已经告诉对方了，请等对方回复" : "对方也提出了，请直接回复");
            if (!both(m)) throw ApiException.conflict("先互相聊几句，再确定交往吧");
            db.exec("update matches set steady_by=?, steady_asked_at=?, steady_clear=? where id=?", me.id(), now, clear, m.lng("id"));
            chat.append(threadId, "system", null, name(me.id()) + "提出确定认真交往。", List.of(), Json.map("type", "steady"));
            notifier.send(t.lng("peer"), "steady_ask", "/chat/" + threadId, "name", name(me.id()));
            events.log("steady_ask", me.id(), me.gender(), "match", m.lng("id"));
        });
    }

    /** 提出的人收回。 */
    public void cancel(Member me, long threadId) {
        Row t = chat.matchOf(me, threadId);
        if (db.exec("update matches set steady_by=null, steady_asked_at=null, steady_clear=0 where id=? and steady_by=? and steady_asked_at is not null", t.lng("matchId"), me.id()) == 0) throw ApiException.conflict("对方已经回复了");
        chat.append(threadId, "system", null, name(me.id()) + "收回了刚才的提议。", List.of(), Json.map("type", "steady"));
    }

    public void reply(Member me, long threadId, boolean yes, boolean clear) {
        LocalDateTime now = clock.now();
        Row t = chat.matchOf(me, threadId);
        long peer = t.lng("peer");
        db.run(() -> {
            // 按编号顺序锁住双方，免得两个人同时各自和别人确定
            db.list("select id from users where id in (?,?) order by id for update", me.id(), peer);
            Row m = lock(t.lng("matchId"));
            if (!m.has("steadyAskedAt") || m.lng("steadyBy") == me.id()) throw ApiException.conflict("现在没有要回复的提议");
            if (!yes) {
                db.exec("update matches set steady_by=null, steady_asked_at=null, steady_clear=0 where id=?", m.lng("id"));
                chat.append(threadId, "system", null, name(me.id()) + "想再多了解一段时间。可以继续聊天、见面，不用着急。", List.of(), Json.map("type", "steady"));
                notifier.send(peer, "steady_wait", "/chat/" + threadId, "name", name(me.id()));
                return;
            }
            if (state(me.id()).has("steadyMatchId")) throw ApiException.conflict("你正在和另一位会员认真交往，请先结束");
            if (state(peer).has("steadyMatchId")) throw ApiException.conflict("对方现在不能确定，请在聊天里问一问");
            db.exec("update matches set steady_asked_at=null, steady_at=?, steady_end_at=null, steady_check_at=? where id=?", now, now.plusDays(cfg.i("steady.checkDays")), m.lng("id"));
            db.exec("update users set steady_match_id=? where id in (?,?)", m.lng("id"), me.id(), peer);
            // 双方和别人之间还没回复的提议一起作废
            db.exec("update matches set steady_by=null, steady_asked_at=null, steady_clear=0 where id<>? and steady_asked_at is not null and (a_id in (?,?) or b_id in (?,?))", m.lng("id"), me.id(), peer, me.id(), peer);
            chat.append(threadId, "system", null, "你们确定认真交往了。交往期间，双方都不会出现在推荐里，也不会收到新的喜欢。", List.of(), Json.map("type", "steady"));
            notifier.send(peer, "steady_yes", "/chat/" + threadId, "name", name(me.id()));
            events.log("steady_start", me.id(), me.gender(), "match", m.lng("id"));
            bus.publishEvent(new Started(m.lng("aId"), m.lng("bId")));
            if (clear) leaveOthers(me.id(), m.lng("id"));
            if (m.bool("steadyClear")) leaveOthers(peer, m.lng("id"));
        });
    }

    /** 结束和其他人的对话：对方只看到“已不可联系”，不说原因；已经约好的见面会通知对方取消。 */
    private void leaveOthers(long id, long keep) {
        for (Row m : db.list("select a_id,b_id " + OTHERS, id, id, keep)) {
            long x = other(m, id);
            dates.drop(id, x);
            accounts.endMatch(id, x, id, "steady");
        }
    }

    public void end(Member me) {
        db.run(() -> {
            Row u = state(me.id());
            if (!u.has("steadyMatchId")) throw ApiException.conflict("你现在没有在交往中");
            Row m = lock(u.lng("steadyMatchId"));
            finish(m);
            long t = db.num("select id from threads where match_id=?", m.lng("id")), peer = other(m, me.id());
            chat.append(t, "system", null, "你们的交往状态已经结束。可以继续聊天，也可以在右上角的菜单里解除配对。", List.of(), Json.map("type", "steady"));
            notifier.send(peer, "steady_end", "/chat/" + t);
        });
    }

    private void finish(Row m) {
        db.exec("update matches set steady_end_at=?, steady_check_at=null, steady_by=null where id=?", clock.now(), m.lng("id"));
        db.exec("update users set steady_match_id=null where steady_match_id=?", m.lng("id"));
        bus.publishEvent(new Ended(m.lng("id")));
        events.log("steady_end", null, null, "match", m.lng("id"), "days", days(m));
    }

    /** 解除配对、屏蔽、封禁：交往状态跟着结束，告诉另一方推荐恢复了，不说原因。 */
    @EventListener
    public void onMatchEnd(AccountService.MatchEnding e) {
        Row m = db.one("select * from matches where a_id=? and b_id=? and status='active' for update", Math.min(e.a(), e.b()), Math.max(e.a(), e.b()));
        if (m == null || !m.has("steadyAt") || m.has("steadyEndAt")) return;
        finish(m);
        for (long u : new long[]{e.a(), e.b()}) if (e.by() == null || e.by() != u) notifier.send(u, "steady_end", "/");
    }

    /** 每隔一段时间问候一次，并提醒可以随时恢复推荐。 */
    public void check() {
        Db.each("认真交往问候", db.list("select m.*, t.id thread_id from matches m join threads t on t.match_id=m.id where m.steady_check_at<=? and m.status='active' and m.steady_end_at is null", clock.now()), m -> db.run(() -> {
            if (db.exec("update matches set steady_check_at=? where id=? and steady_check_at=?", clock.now().plusDays(cfg.i("steady.checkDays")), m.lng("id"), m.time("steadyCheckAt")) == 0) return;
            for (long u : new long[]{m.lng("aId"), m.lng("bId")}) if (db.exists("select 1 from users where id=? and status='open'", u))
                notifier.send(u, "steady_check", "/chat/" + m.lng("threadId"), "name", name(other(m, u)), "days", days(m));
        }));
    }

    private Row lock(long id) { return db.one("select * from matches where id=? for update", id); }
    private Row state(long id) { return db.one("select steady_match_id from users where id=?", id); }
}
