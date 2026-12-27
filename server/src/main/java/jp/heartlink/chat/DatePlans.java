package jp.heartlink.chat;

import jp.heartlink.auth.Member;
import jp.heartlink.common.*;
import jp.heartlink.member.AccountService;
import jp.heartlink.notify.Notifier;
import jp.heartlink.safety.RiskEngine;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** 约见面：双方都点“想见面”才告诉对方；提议时间地点、同意或婉拒；前一天提醒；见面后各自留一句感受（不给对方看）。 */
@Component
public class DatePlans {
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("M 月 d 日 H:mm");
    private final Db db;
    private final AppClock clock;
    private final ChatService chat;
    private final Notifier notifier;
    private final RiskEngine risk;
    private final Events events;

    public DatePlans(Db db, AppClock clock, ChatService chat, Notifier notifier, RiskEngine risk, Events events) {
        this.db = db; this.clock = clock; this.chat = chat; this.notifier = notifier; this.risk = risk; this.events = events;
    }

    private String name(long id) { return db.one("select nickname from profiles where user_id=?", id).str("nickname"); }

    /** 聊天页顶部显示的状态：我点没点想见面、双方是否都点了、当前的约定。 */
    public Map<String, Object> view(long matchId, long me) {
        Row m = db.one("select a_id,meet_a,meet_b from matches where id=?", matchId);
        boolean a = m.lng("aId") == me, both = m.has("meetA") && m.has("meetB");
        Row p = db.one("select * from date_plans where match_id=? and (status='proposed' and meet_at>? or status='accepted' or status='done' and meet_at>? and " + (a ? "feedback_a" : "feedback_b") + " is null) order by id desc limit 1", matchId, clock.now(), clock.now().minusDays(14));
        return Json.map("want", m.has(a ? "meetA" : "meetB"), "both", both, "plan", p == null ? null : Json.map("id", p.lng("id"), "mine", p.lng("proposerId") == me, "at", p.time("meetAt"), "kind", p.str("kind"), "place", p.str("place"), "text", p.str("note"),
            "status", p.str("status").equals("accepted") && !p.time("meetAt").isAfter(clock.now()) ? "done" : p.str("status")));
    }

    public void want(Member me, long threadId, boolean yes) {
        Row t = chat.matchOf(me, threadId);
        LocalDateTime now = clock.now();
        db.run(() -> {
            Row m = db.one("select * from matches where id=? for update", t.lng("matchId"));
            boolean a = m.lng("aId") == me.id();
            if (yes == m.has(a ? "meetA" : "meetB")) return;
            ApiException.check(yes || !(m.has("meetA") && m.has("meetB")), "对方已经知道你想见面了，不想见时可以在聊天里说明");
            db.exec("update matches set " + (a ? "meet_a" : "meet_b") + "=? where id=?", yes ? now : null, m.lng("id"));
            if (!yes || !m.has(a ? "meetB" : "meetA")) return;
            chat.append(threadId, "system", null, "你们都想见面了。可以在这里约个时间和地点。", List.of(), Json.map("type", "date"));
            notifier.send(t.lng("peer"), "meet_both", "/chat/" + threadId, "name", name(me.id()));
            events.log("meet_both", me.id(), me.gender(), "match", m.lng("id"));
        });
    }

    public void propose(Member me, long threadId, Body b) {
        LocalDateTime now = clock.now(), at = b.time("at", "见面时间");
        me.needFree(now, 1);
        Row t = chat.matchOf(me, threadId);
        if (!t.has("firstMessageAt")) throw ApiException.conflict("先聊几句，再约见面吧");
        String kind = b.choice("kind", "见面方式", "dateKind", true), place = b.text("place", "地点", 60, true), note = b.text("note", "补充说明", 100, false);
        ApiException.check(at.isAfter(now.plusHours(1)) && at.isBefore(now.plusDays(60)), "见面时间请选 1 小时以后、60 天以内");
        if (!risk.check(place + " " + (note == null ? "" : note)).isEmpty()) throw new ApiException(422, "risky_text", "地点和说明里不能写联系方式、外部链接或投资推销内容，请修改");
        db.run(() -> {
            db.one("select id from matches where id=? for update", t.lng("matchId"));
            if (db.exists("select 1 from date_plans where match_id=? and status in ('proposed','accepted') and meet_at>?", t.lng("matchId"), now)) throw ApiException.conflict("已经有一个约定了，请先取消再重新提");
            db.insert("insert into date_plans(match_id,proposer_id,meet_at,kind,place,note,status,created_at) values(?,?,?,?,?,?,'proposed',?)", t.lng("matchId"), me.id(), at, kind, place, note, now);
            chat.append(threadId, "system", null, name(me.id()) + "提议见面：" + WHEN.format(at) + "，" + Dict.label("dateKind", kind) + "，" + place, List.of(), Json.map("type", "date"));
            notifier.send(t.lng("peer"), "date_new", "/chat/" + threadId, "name", name(me.id()), "time", WHEN.format(at));
            events.log("date_proposed", me.id(), me.gender(), "match", t.lng("matchId"));
        });
    }

    /** 取出约定，确认是当事人，并锁住。须在事务里调用。 */
    private Row mine(Member me, long id) {
        Row p = db.one("select d.*, m.a_id, m.b_id, m.status match_status, t.id thread_id from date_plans d join matches m on m.id=d.match_id join threads t on t.match_id=m.id where d.id=? for update of d", id);
        if (p == null || p.lng("aId") != me.id() && p.lng("bId") != me.id()) throw ApiException.notFound();
        if (!p.str("matchStatus").equals("active")) throw new ApiException(410, "ended", "对方已不可联系");
        p.put("peer", p.lng("aId") == me.id() ? p.lng("bId") : p.lng("aId"));
        return p;
    }

    public void reply(Member me, long id, boolean yes) {
        LocalDateTime now = clock.now();
        db.run(() -> {
            Row p = mine(me, id);
            if (p.lng("proposerId") == me.id()) throw ApiException.conflict("要等对方回复");
            if (!p.str("status").equals("proposed") || !p.time("meetAt").isAfter(now)) throw ApiException.conflict("这个提议已经处理过，或时间已经过了");
            db.exec("update date_plans set status=?, replied_at=? where id=?", yes ? "accepted" : "declined", now, id);
            String at = WHEN.format(p.time("meetAt")), who = name(me.id());
            chat.append(p.lng("threadId"), "system", null, yes ? "见面约好了：" + at + "，" + p.str("place") : who + "这次不方便，可以再约别的时间。", List.of(), Json.map("type", "date"));
            notifier.send(p.lng("peer"), yes ? "date_yes" : "date_no", "/chat/" + p.lng("threadId"), "name", who, "time", at, "place", p.str("place"));
            if (yes) { chat.safetyTip(p.lng("matchId")); events.log("date_accepted", me.id(), me.gender(), "match", p.lng("matchId")); }
        });
    }

    public void cancel(Member me, long id) {
        LocalDateTime now = clock.now();
        db.run(() -> {
            Row p = mine(me, id);
            if (!Set.of("proposed", "accepted").contains(p.str("status")) || !p.time("meetAt").isAfter(now)) throw ApiException.conflict("这个约定已经结束，不能取消");
            boolean firm = p.str("status").equals("accepted");
            if (!firm && p.lng("proposerId") != me.id()) throw ApiException.conflict("请选择同意或这次不方便");
            db.exec("update date_plans set status='canceled', closed_by=? where id=?", me.id(), id);
            chat.append(p.lng("threadId"), "system", null, name(me.id()) + (firm ? "取消了 " + WHEN.format(p.time("meetAt")) + " 的见面。" : "收回了见面的提议。"), List.of(), Json.map("type", "date"));
            if (firm) notifier.send(p.lng("peer"), "date_off", "/chat/" + p.lng("threadId"), "name", name(me.id()), "time", WHEN.format(p.time("meetAt")));
        });
    }

    public void feedback(Member me, long id, String v) {
        db.run(() -> {
            Row p = mine(me, id);
            ApiException.check(!p.time("meetAt").isAfter(clock.now()) && Set.of("accepted", "done").contains(p.str("status")), "见面以后才能填写");
            db.exec("update date_plans set " + (p.lng("aId") == me.id() ? "feedback_a" : "feedback_b") + "=? where id=?", v, id);
            events.log("date_feedback", me.id(), me.gender(), "v", v);
        });
    }

    /** 不能再联系时（屏蔽、注销、停用、解除配对），取消还没到时间的约定；已经约好的告诉对方一声，免得白跑。不说原因。 */
    public void drop(long userId, Long other) {
        List<Row> l = db.list("select d.id,d.status,d.meet_at,m.a_id,m.b_id from date_plans d join matches m on m.id=d.match_id where d.status in ('proposed','accepted') and d.meet_at>? and (m.a_id=? or m.b_id=?)", clock.now(), userId, userId);
        for (Row p : l) {
            long peer = p.lng("aId") == userId ? p.lng("bId") : p.lng("aId");
            if (other != null && other != peer) continue;
            if (db.exec("update date_plans set status='canceled', closed_by=? where id=? and status in ('proposed','accepted')", userId, p.lng("id")) == 1 && p.str("status").equals("accepted"))
                notifier.send(peer, "date_end", null, "time", WHEN.format(p.time("meetAt")));
        }
    }
    @EventListener public void onGone(AccountService.Unreachable e) { drop(e.userId(), e.otherId()); }

    /** 前一天 18:00 提醒。 */
    public void remind() {
        LocalDateTime from = clock.today().plusDays(1).atStartOfDay();
        for (Row p : db.list("select d.id,d.meet_at,d.place,m.a_id,m.b_id,t.id thread_id from date_plans d join matches m on m.id=d.match_id join threads t on t.match_id=m.id where d.status='accepted' and d.reminded=0 and m.status='active' and d.meet_at>=? and d.meet_at<?", from, from.plusDays(1))) db.run(() -> {
            if (db.exec("update date_plans set reminded=1 where id=? and reminded=0", p.lng("id")) == 1) both(p, "date_remind", "time", DateTimeFormatter.ofPattern("H:mm").format(p.time("meetAt")), "place", p.str("place"));
        });
    }

    /** 第二天 12:00 问一句感受；过期没人回复的提议作废。 */
    public void after() {
        db.exec("update date_plans set status='canceled' where status='proposed' and meet_at<=?", clock.now());
        for (Row p : db.list("select d.id,m.a_id,m.b_id,t.id thread_id from date_plans d join matches m on m.id=d.match_id join threads t on t.match_id=m.id where d.status='accepted' and d.meet_at<? and m.status='active'", clock.today().atStartOfDay())) db.run(() -> {
            if (db.exec("update date_plans set status='done', asked=1 where id=? and status='accepted'", p.lng("id")) == 1) both(p, "date_after");
        });
        db.exec("update date_plans d join matches m on m.id=d.match_id set d.status='done' where d.status='accepted' and d.meet_at<? and m.status<>'active'", clock.now());
    }

    private void both(Row p, String type, Object... vars) {
        for (String[] k : new String[][]{{"aId", "bId"}, {"bId", "aId"}}) {
            List<Object> v = new ArrayList<>(List.of("name", name(p.lng(k[1]))));
            v.addAll(List.of(vars));
            notifier.send(p.lng(k[0]), type, "/chat/" + p.lng("threadId"), v.toArray());
        }
    }
}
