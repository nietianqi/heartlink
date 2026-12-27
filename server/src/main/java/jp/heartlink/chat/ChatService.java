package jp.heartlink.chat;

import jp.heartlink.auth.Member;
import jp.heartlink.billing.Plans;
import jp.heartlink.common.*;
import jp.heartlink.member.Cards;
import jp.heartlink.notify.*;
import jp.heartlink.safety.*;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.*;

/** 会话与消息。kind：match 会员之间、mm 会员与红娘、support 会员与客服。 */
@Component
public class ChatService {
    private final Db db;
    private final AppClock clock;
    private final Crypto crypto;
    private final Plans plans;
    private final Cards cards;
    private final RiskEngine risk;
    private final SafetyService safety;
    private final Notifier notifier;
    private final Realtime realtime;
    private final Events events;

    public ChatService(Db db, AppClock clock, Crypto crypto, Plans plans, Cards cards, RiskEngine risk, SafetyService safety, Notifier notifier, Realtime realtime, Events events) {
        this.db = db; this.clock = clock; this.crypto = crypto; this.plans = plans; this.cards = cards; this.risk = risk; this.safety = safety; this.notifier = notifier; this.realtime = realtime; this.events = events;
    }

    // ---------------------------------------------------------------- 列表
    public Map<String, Object> threads(Member me) {
        long id = me.id();
        List<Row> l = db.list("select t.id,t.kind,t.staff_id,t.last_message_at,t.created_at,m.status match_status,m.first_message_at,m.created_at matched_at,if(m.a_id=?,m.b_id,m.a_id) peer,tm.hidden,tm.hidden_upto_id,s.name staff_name,"
            + "(select count(*) from messages x where x.thread_id=t.id and x.id>greatest(tm.last_read_id,tm.hidden_upto_id) and not (x.sender='member' and x.sender_id=?)) unread,"
            + "(select body_enc from messages x where x.id=t.last_message_id and x.id>tm.hidden_upto_id) last_enc,(select sender from messages x where x.id=t.last_message_id) last_sender,(select sender_id from messages x where x.id=t.last_message_id) last_sender_id"
            + " from thread_members tm join threads t on t.id=tm.thread_id left join matches m on m.id=t.match_id left join staff s on s.id=t.staff_id where tm.user_id=? and (t.kind<>'match' or m.status='active')"
            + " order by (t.kind='mm') desc, coalesce(t.last_message_at,t.created_at) desc", id, id, id);
        Map<Long, Map<String, Object>> peers = cards.brief(l.stream().filter(r -> r.has("peer")).map(r -> r.lng("peer")).toList());
        List<Map<String, Object>> fresh = new ArrayList<>(), list = new ArrayList<>();
        for (Row r : l) {
            boolean match = r.str("kind").equals("match");
            Map<String, Object> t = Json.map("id", r.lng("id"), "kind", r.str("kind"), "peer", match ? peers.get(r.lng("peer")) : null, "staff", r.str("staffName"), "unread", r.i("unread"), "at", r.has("lastMessageAt") ? r.time("lastMessageAt") : r.time("createdAt"));
            if (match && !r.has("firstMessageAt")) { fresh.add(t); continue; }
            if (r.bool("hidden")) continue;
            if (r.has("lastEnc")) {
                String s = text(r.str("lastSender"), r.str("lastEnc"));
                boolean mine = "member".equals(r.str("lastSender")) && r.lng("lastSenderId") == id;
                t.put("preview", (mine ? Lang.ja() ? "自分：" : "我：" : "") + s.substring(0, s.offsetByCodePoints(0, Math.min(40, s.codePointCount(0, s.length())))));
            }
            list.add(t);
        }
        return Json.map("fresh", fresh, "list", list);
    }

    private Row access(Member me, long threadId) {
        Row t = db.one("select t.*, tm.last_read_id,tm.hidden_upto_id,tm.risk_ack_id,tm.safety_seen, m.a_id,m.b_id,m.status match_status,m.first_message_at,m.created_at matched_at,m.safety_tip_at from threads t join thread_members tm on tm.thread_id=t.id and tm.user_id=? left join matches m on m.id=t.match_id where t.id=?", me.id(), threadId);
        if (t == null) throw ApiException.notFound();
        if (t.str("kind").equals("match")) {
            me.needVerified();
            if (!t.str("matchStatus").equals("active")) throw new ApiException(410, "ended", "对方已不可联系");
            t.put("peer", t.lng("aId") == me.id() ? t.lng("bId") : t.lng("aId"));
        }
        return t;
    }

    public Map<String, Object> open(Member me, long threadId, Long before, Long after) {
        Row t = access(me, threadId);
        String kind = t.str("kind");
        long from = Math.max(t.lng("hiddenUptoId"), after == null ? 0 : after);
        List<Row> l = after != null
            ? db.list("select * from messages where thread_id=? and id>? order by id limit 200", threadId, from)
            : db.list("select * from (select * from messages where thread_id=? and id>? and id<? order by id desc limit 50) x order by id", threadId, from, before == null ? Long.MAX_VALUE : before);
        Map<String, Object> out = Json.map("id", threadId, "kind", kind, "messages", l.stream().map(m -> view(m, me.id())).toList(), "more", after == null && l.size() == 50);
        if (kind.equals("match")) {
            long peer = t.lng("peer");
            Plans.Tier tier = plans.of(me.id());
            out.put("peer", cards.brief(List.of(peer)).get(peer));
            out.put("matchId", t.lng("matchId"));
            out.put("matchedAt", t.time("matchedAt"));
            out.put("started", t.has("firstMessageAt"));
            out.put("riskAck", t.lng("riskAckId"));
            out.put("showSafety", !t.bool("safetySeen"));
            out.put("plan", plans.summary(me.id()));
            if (tier.svip()) out.put("peerRead", db.num("select last_read_id from thread_members where thread_id=? and user_id=?", threadId, peer));
        } else out.put("staff", t.has("staffId") ? db.one("select name from staff where id=?", t.lng("staffId")).str("name") : null);
        return out;
    }

    /** 系统消息按看的人的语言显示；双方自己写的不翻译。 */
    private String text(String sender, String enc) { String s = crypto.dec(enc); return "system".equals(sender) ? Lang.t(s) : s; }

    private Map<String, Object> view(Row m, long me) {
        boolean mine = m.str("sender").equals("member") && m.lng("senderId") == me;
        List<String> labels = m.strings("risk");
        return Json.map("id", m.lng("id"), "mine", mine, "sender", m.str("sender"), "text", text(m.str("sender"), m.str("bodyEnc")), "at", m.time("createdAt"), "card", m.get("card"), "risk", mine ? List.of() : labels);
    }

    // ---------------------------------------------------------------- 发送
    public Map<String, Object> send(Member me, long threadId, String text) {
        LocalDateTime now = clock.now();
        me.needFree(now, 2);
        return db.tx(() -> {
            db.one("select id from threads where id=? for update", threadId);
            Row t = access(me, threadId);
            if (!t.str("kind").equals("match")) {
                long id = append(threadId, "member", me.id(), text, List.of(), null);
                db.exec("update threads set needs_reply_since=coalesce(needs_reply_since,?) where id=?", now, threadId);
                db.exec("update thread_members set last_read_id=?, hidden=0 where thread_id=? and user_id=?", id, threadId, me.id());
                return view(db.one("select * from messages where id=?", id), me.id());
            }
            long peer = t.lng("peer");
            boolean first = !t.has("firstMessageAt");
            if (first) {
                me.needFree(now, 1); // 被限制时不能发起新对话，已有对话可以继续
                Plans.Tier tier = plans.of(me.id());
                if (!plans.take(me.id(), "newchat", plans.dayKey(), plans.quota(tier, "newchats"))) throw new ApiException(403, "chat_quota", "今天可以发起的新对话用完了，明天 5:00 恢复", "tier", tier.tier());
            }
            List<RiskEngine.Hit> hits = risk.check(text);
            // 前 3 条消息不能带链接和联系方式
            if (hits.stream().anyMatch(h -> h.kind().equals("contact")) && db.num("select count(*) from messages where thread_id=? and sender='member' and sender_id=?", threadId, me.id()) < 3)
                throw new ApiException(422, "contact_early", "刚开始聊天时不能发送链接或联系方式，先在这里多聊几句吧");
            List<String> labels = hits.stream().map(RiskEngine.Hit::label).distinct().toList();
            long id = append(threadId, "member", me.id(), text, labels, null);
            if (first) {
                db.exec("update matches set first_message_at=?, seen_a=1, seen_b=1 where id=?", now, t.lng("matchId"));
                events.log("first_message", me.id(), me.gender(), "match", t.lng("matchId"));
            }
            db.exec("update thread_members set last_read_id=?, hidden=0 where thread_id=? and user_id=?", id, threadId, me.id());
            if (!labels.isEmpty()) safety.riskHit(me.id(), threadId, peer, labels);
            if (!t.has("safetyTipAt") && risk.mentionsMeeting(text)) safetyTip(t.lng("matchId"));
            pushMessage(threadId, peer, me.id(), text, now);
            return view(db.one("select * from messages where id=?", id), me.id());
        });
    }

    /** 写入一条消息并通知会话里的会员（实时）。 */
    public long append(long threadId, String sender, Long senderId, String text, List<String> risk, Map<String, Object> card) {
        LocalDateTime now = clock.now();
        long id = db.insert("insert into messages(thread_id,sender,sender_id,body_enc,risk,card,created_at) values(?,?,?,?,?,?,?)", threadId, sender, senderId, crypto.enc(text), Json.str(risk), card == null ? null : Json.str(card), now);
        db.exec("update threads set last_message_id=?, last_message_at=? where id=?", id, now, threadId);
        db.exec("update thread_members set hidden=0 where thread_id=?", threadId);
        for (long u : db.ids("select user_id from thread_members where thread_id=?", threadId)) realtime.to(u, Json.map("t", "msg", "thread", threadId, "id", id));
        return id;
    }

    /** 离线推送；同一会话 5 分钟内合并。默认不显示正文。 */
    private void pushMessage(long threadId, long to, long from, String text, LocalDateTime now) {
        if (realtime.isOnline(to) || db.exec("update thread_members set last_push_at=? where thread_id=? and user_id=? and (last_push_at is null or last_push_at<?)", now, threadId, to, now.minusMinutes(5)) == 0) return;
        Object n = db.one("select settings from users where id=?", to).obj("settings").get("notify");
        boolean preview = n instanceof Map<?, ?> m && Boolean.TRUE.equals(m.get("preview"));
        String name = db.one("select nickname from profiles where user_id=?", from).str("nickname");
        notifier.sendText(to, "message", "/chat/" + threadId, preview ? name + "：" + text.substring(0, Math.min(60, text.length())) : null, "name", name);
    }

    /** 见面安全提示，每个配对只发一次。 */
    public void safetyTip(long matchId) {
        if (db.exec("update matches set safety_tip_at=? where id=? and safety_tip_at is null", clock.now(), matchId) == 0) return;
        Row m = db.one("select m.a_id,m.b_id,t.id thread_id from matches m join threads t on t.match_id=m.id where m.id=?", matchId);
        append(m.lng("threadId"), "system", null, "准备见面时，请约在人多的公共场所，告诉朋友行程；不要借钱、转账或投资。", List.of(), Json.map("type", "safety"));
        for (String k : new String[]{"aId", "bId"}) notifier.send(m.lng(k), "safety_tip", "/safety");
    }

    // ---------------------------------------------------------------- 已读、删除、解除
    public void read(Member me, long threadId, long upto) {
        Row t = access(me, threadId);
        if (db.exec("update thread_members set last_read_id=? where thread_id=? and user_id=? and last_read_id<?", Math.min(upto, t.lng("lastMessageId")), threadId, me.id(), Math.min(upto, t.lng("lastMessageId"))) == 1 && t.has("peer"))
            realtime.to(t.lng("peer"), Json.map("t", "read", "thread", threadId));
        if (t.has("matchId")) db.exec("update matches set seen_a=if(a_id=?,1,seen_a), seen_b=if(b_id=?,1,seen_b) where id=?", me.id(), me.id(), t.lng("matchId"));
    }

    public void mark(Member me, long threadId, boolean safetySeen, Long riskAck) {
        access(me, threadId);
        if (safetySeen) db.exec("update thread_members set safety_seen=1 where thread_id=? and user_id=?", threadId, me.id());
        if (riskAck != null) db.exec("update thread_members set risk_ack_id=greatest(risk_ack_id,?) where thread_id=? and user_id=?", riskAck, threadId, me.id());
    }

    public void hide(Member me, long threadId) {
        Row t = access(me, threadId);
        db.exec("update thread_members set hidden=1, hidden_upto_id=?, last_read_id=greatest(last_read_id,?) where thread_id=? and user_id=?", t.lng("lastMessageId"), t.lng("lastMessageId"), threadId, me.id());
    }

    public Row matchOf(Member me, long threadId) {
        Row t = access(me, threadId);
        ApiException.check(t.has("peer"), "只有和会员的对话可以这样操作");
        return t;
    }

    // ---------------------------------------------------------------- 客服、红娘会话
    public long staffThread(long userId, String kind, Long staffId) {
        return db.tx(() -> {
            db.one("select id from users where id=? for update", userId);
            Row t = db.one("select id from threads where user_id=? and kind=?", userId, kind);
            long id;
            if (t == null) {
                id = db.insert("insert into threads(kind,user_id,staff_id,created_at) values(?,?,?,?)", kind, userId, staffId, clock.now());
                db.exec("insert into thread_members(thread_id,user_id) values(?,?)", id, userId);
            } else {
                id = t.lng("id");
                if (staffId != null) db.exec("update threads set staff_id=? where id=?", staffId, id);
            }
            return id;
        });
    }

    public Map<String, Object> staffSend(long threadId, long staffId, String staffName, String text, Map<String, Object> card) {
        return db.tx(() -> {
            Row t = db.one("select * from threads where id=? for update", threadId);
            long id = append(threadId, "staff", staffId, text, List.of(), card);
            db.exec("update threads set needs_reply_since=null, staff_id=if(kind='support',?,staff_id) where id=?", staffId, threadId);
            boolean mm = t.str("kind").equals("mm");
            if (!realtime.isOnline(t.lng("userId"))) notifier.send(t.lng("userId"), mm ? "mm_message" : "support_message", "/chat/" + threadId, "name", staffName);
            return view(db.one("select * from messages where id=?", id), 0);
        });
    }

    /** 后台查看客服、红娘会话（不包括会员之间的聊天）。 */
    public List<Map<String, Object>> staffView(long threadId) {
        return db.list("select * from (select m.* from messages m join threads t on t.id=m.thread_id where m.thread_id=? and t.kind<>'match' order by m.id desc limit 200) x order by id", threadId).stream().map(m -> view(m, 0)).toList();
    }
}
