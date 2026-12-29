package jp.heartlink.member;

import jp.heartlink.auth.Member;
import jp.heartlink.chat.Steady;
import jp.heartlink.common.*;
import jp.heartlink.notify.Notifier;
import jp.heartlink.safety.RiskEngine;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 幸福故事：认真交往满一段时间的两个人写下经过。写的人和对方都同意、工作人员看过以后，才显示在公开页面上。
 * 只刊登会员自己写的，不代写、不给报酬；双方任何一人都可以随时撤下。
 */
@Component
public class Stories {
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final RiskEngine risk;
    private final Notifier notifier;
    private volatile List<Row> shown;
    private volatile long loadedAt;

    public Stories(Db db, AppClock clock, Cfg cfg, RiskEngine risk, Notifier notifier) { this.db = db; this.clock = clock; this.cfg = cfg; this.risk = risk; this.notifier = notifier; }

    private String name(long id) { return db.one("select nickname from profiles where user_id=?", id).str("nickname"); }
    private Row match(Member me) {
        Row m = me.steady() ? db.one("select id,a_id,b_id,created_at,steady_at from matches where id=?", me.r.lng("steadyMatchId")) : null;
        if (m != null) m.put("peer", m.lng("aId") == me.id() ? m.lng("bId") : m.lng("aId"));
        return m;
    }
    private Row live(long matchId) { return db.one("select * from stories where match_id=? and live=1", matchId); }

    /** 会员端：能不能写、写过的内容和进度。交往结束以后，仍然可以看到并撤下已经公开的。 */
    public Map<String, Object> mine(Member me) {
        Row m = match(me);
        Row s = m != null ? live(m.lng("id")) : db.one("select * from stories where (author_id=? or partner_id=?) and status='published' order by id desc limit 1", me.id(), me.id());
        LocalDate from = m == null ? null : m.time("steadyAt").toLocalDate().plusDays(cfg.i("stories.minDays"));
        return Json.map("enabled", cfg.b("stories.enabled"), "steady", m != null, "from", from, "can", m != null && !from.isAfter(clock.today()), "peer", m == null ? null : name(m.lng("peer")), "pref", me.r.str("pref"),
            "story", s == null ? null : Json.map("id", s.lng("id"), "mine", s.has("authorId") && s.lng("authorId") == me.id(), "names", s.str("names"), "pref", s.str("pref"), "title", s.str("title"), "body", s.str("body"), "status", s.str("status"), "reason", s.str("reason"), "publishedAt", s.time("publishedAt")));
    }

    /** 提交或修改。改过内容以后，对方要重新同意。 */
    public void save(Member me, Body b) {
        LocalDateTime now = clock.now();
        me.needFree(now, 1);
        if (!cfg.b("stories.enabled")) throw ApiException.conflict("这个功能还没有开放");
        String names = b.text("names", "称呼", 20, true), title = b.text("title", "标题", 30, true), body = b.text("body", "故事", 1000, true);
        ApiException.check(body.length() >= 60, "再多写一点吧，至少 60 个字");
        ApiException.check(b.flag("agree"), "请先确认同意公开");
        if (!risk.check(names + " " + title + " " + body).isEmpty()) throw new ApiException(422, "risky_text", "故事里不能写联系方式、外部链接或投资推销内容，请修改");
        db.run(() -> {
            Row m = match(me);
            if (m == null) throw ApiException.conflict("确定认真交往以后才能写");
            if (m.time("steadyAt").toLocalDate().plusDays(cfg.i("stories.minDays")).isAfter(clock.today())) throw ApiException.conflict("认真交往满 " + cfg.i("stories.minDays") + " 天以后再来写吧");
            db.one("select id from matches where id=? for update", m.lng("id"));
            Row s = live(m.lng("id"));
            if (s != null && s.lng("authorId") != me.id()) throw ApiException.conflict("对方已经写了一篇，请先看一看");
            String pref = b.flag("showPref") ? me.r.str("pref") : null;
            if (s != null) db.exec("update stories set names=?,pref=?,title=?,body=?,lang=?,status='asking',reason=null,author_ok_at=?,partner_ok_at=null,published_at=null,updated_at=? where id=?", names, pref, title, body, Lang.cur(), now, now, s.lng("id"));
            else db.insert("insert into stories(match_id,author_id,partner_id,lang,names,pref,met_on,title,body,status,author_ok_at,created_at,updated_at) values(?,?,?,?,?,?,?,?,?,'asking',?,?,?)",
                m.lng("id"), me.id(), m.lng("peer"), Lang.cur(), names, pref, m.time("createdAt").toLocalDate(), title, body, now, now, now);
            notifier.send(m.lng("peer"), "story_ask", "/story", "name", name(me.id()));
        });
        shown = null;
    }

    public void reply(Member me, long id, boolean yes) {
        LocalDateTime now = clock.now();
        db.run(() -> {
            Row s = db.one("select * from stories where id=? for update", id);
            if (s == null || !s.has("partnerId") || s.lng("partnerId") != me.id()) throw ApiException.notFound();
            if (!s.str("status").equals("asking")) throw ApiException.conflict("这篇故事已经处理过了");
            db.exec("update stories set status=?, partner_ok_at=?, updated_at=? where id=?", yes ? "pending" : "declined", yes ? now : null, now, id);
            if (!yes && s.has("authorId")) notifier.send(s.lng("authorId"), "story_no", "/story", "name", name(me.id()));
        });
    }

    /** 双方任何一人都可以撤下，马上从公开页面消失。 */
    public void withdraw(Member me, long id) {
        db.run(() -> {
            Row s = db.one("select * from stories where id=? and (author_id=? or partner_id=?) for update", id, me.id(), me.id());
            if (s == null) throw ApiException.notFound();
            if (!s.has("live")) throw ApiException.conflict("这篇故事已经处理过了");
            boolean open = s.str("status").equals("published");
            db.exec("update stories set status='withdrawn', updated_at=? where id=?", clock.now(), id);
            String other = s.has("authorId") && s.lng("authorId") == me.id() ? "partnerId" : "authorId";
            if (open && s.has(other)) notifier.send(s.lng(other), "story_off", "/story");
        });
        shown = null;
    }

    /** 分开了，故事就不再是事实：没公开的不再公开，已经公开的撤下。 */
    @EventListener
    public void onEnded(Steady.Ended e) {
        if (db.exec("update stories set status='withdrawn', updated_at=? where match_id=? and live=1", clock.now(), e.matchId()) > 0) Db.afterCommit(() -> shown = null);
    }

    /** 工作人员：通过、退回修改、撤下。不能改会员写的内容。 */
    public void decide(long id, String action, String reason, long staffId) {
        LocalDateTime now = clock.now();
        db.run(() -> {
            Row s = db.one("select * from stories where id=? for update", id);
            if (s == null) throw ApiException.notFound();
            String st = s.str("status");
            if (action.equals("off") ? !st.equals("published") : !st.equals("pending")) throw ApiException.conflict("这篇故事已经处理过了");
            // 注销账号以前同意过的继续有效；两个人都没有同意记录的不能公开
            if (action.equals("publish") && !s.has("partnerOkAt")) throw ApiException.conflict("对方还没有同意公开");
            db.exec("update stories set status=?, reason=?, reviewed_by=?, reviewed_at=?, published_at=?, updated_at=? where id=?", switch (action) { case "publish" -> "published"; case "off" -> "withdrawn"; default -> "rejected"; },
                reason, staffId, now, action.equals("publish") ? now : s.get("publishedAt"), now, id);
            if (action.equals("reject")) { if (s.has("authorId")) notifier.send(s.lng("authorId"), "story_reject", "/story", "reason", reason); }
            else for (String k : new String[]{"authorId", "partnerId"}) if (s.has(k)) notifier.send(s.lng(k), action.equals("publish") ? "story_ok" : "story_off", "/story");
        });
        shown = null;
    }

    /** 公开页面用：这种语言写的、正在公开的故事，新的在前。 */
    public List<Row> published(String lang) {
        List<Row> l = shown;
        if (l == null || System.currentTimeMillis() - loadedAt > 60_000) {
            l = db.list("select id,lang,names,pref,met_on,title,body,published_at from stories where status='published' order by published_at desc, id desc limit 100");
            loadedAt = System.currentTimeMillis();
            shown = l;
        }
        return cfg.b("stories.enabled") ? l.stream().filter(s -> s.str("lang").equals(lang)).toList() : List.of();
    }
}
