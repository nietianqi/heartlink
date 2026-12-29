package jp.heartlink.matchmaker;

import jp.heartlink.auth.Member;
import jp.heartlink.billing.*;
import jp.heartlink.chat.ChatService;
import jp.heartlink.common.*;
import jp.heartlink.member.*;
import jp.heartlink.notify.Notifier;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.*;
import java.util.*;

/**
 * 单次牵线：会员在资料页选一个人，红娘先看双方条件，再去问对方。对方同意见面后，发起人才付款；
 * 对方不用付钱，拒绝不收费，对方临时取消时全额退款。付费功能打开前免费试做，不经过付款这一步。
 */
@Component
public class Singles implements Shop {
    private static final Set<String> OPEN = Set.of("requested", "asking", "agreed", "arranging", "scheduled");
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Notifier notifier;
    private final Events events;
    private final Billing billing;
    private final Cards cards;
    private final ChatService chat;
    private final Visibility vis;

    public Singles(Db db, AppClock clock, Cfg cfg, Notifier notifier, Events events, Billing billing, Cards cards, ChatService chat, Visibility vis) {
        this.db = db; this.clock = clock; this.cfg = cfg; this.notifier = notifier; this.events = events; this.billing = billing; this.cards = cards; this.chat = chat; this.vis = vis;
    }

    public void log(long id, Long staffId, String body, Integer minutes) { db.insert("insert into mm_logs(single_id,staff_id,body,minutes,created_at) values(?,?,?,?,?)", id, staffId, body, minutes, clock.now()); }
    private String no(long userId) { return db.one("select member_no from users where id=?", userId).str("memberNo"); }
    private boolean free() { return !cfg.b("billing.enabled"); }

    // ---------------------------------------------------------------- 发起
    /** 现在不能请红娘去问的原因；可以时返回 null。 */
    private String blocked(Member me, long to) {
        LocalDateTime now = clock.now();
        if (vis.matched(me.id(), to)) return "你们已经配对，可以直接聊天";
        if (db.exists("select 1 from mm_singles where from_id=? and to_id=? and live=1", to, me.id())) return "红娘正在为你们牵线，请到“红娘”页查看";
        if (db.exists("select 1 from mm_recs where ((client_id=? and target_id=?) or (client_id=? and target_id=?)) and status in ('wait_a','wait_b','arranging','scheduled')", me.id(), to, to, me.id())) return "红娘正在为你们牵线，请到“红娘”页查看";
        if (db.exists("select 1 from mm_singles where from_id=? and to_id=? and (status in ('declined','expired','reviewed') or status='canceled' and closed_by='b') and closed_at>?", me.id(), to, now.minusDays(90))) return "90 天内已经问过一次，暂时不能再问";
        if (db.num("select count(*) from mm_singles where from_id=? and live=1", me.id()) >= cfg.i("single.openMax")) return "最多同时请红娘问 " + cfg.i("single.openMax") + " 位，等有结果后再来";
        if (free() && db.num("select count(*) from mm_singles where price=0 and status<>'canceled'") >= cfg.i("single.freeTotal")) return "内测期的免费名额已经用完";
        return null;
    }

    /** 资料页的“请红娘牵线”按钮要显示什么。 */
    public Map<String, Object> offer(Member me, long to) {
        if (!cfg.b("single.enabled") || to == me.id()) return null;
        Row s = db.one("select id,status from mm_singles where from_id=? and to_id=? and live=1", me.id(), to);
        return Json.map("price", free() ? 0 : cfg.i("single.price"), "id", s == null ? null : s.lng("id"), "status", s == null ? null : s.str("status"), "blocked", s == null ? blocked(me, to) : null);
    }

    public long request(Member me, long to, String message) {
        me.needVerified();
        me.needFree(clock.now(), 1);
        me.needSingle();
        if (!cfg.b("single.enabled")) throw ApiException.conflict("单次牵线还没有开放");
        return db.tx(() -> {
            db.list("select id from users where id in (?,?) order by id for update", me.id(), to);
            Row t = db.one("select gender,verified_at from users where id=?", to);
            if (to == me.id() || t == null || !t.has("verifiedAt") || t.str("gender").equals(me.gender()) || !vis.canView(me.id(), to)) throw ApiException.notFound();
            if (db.exists("select 1 from mm_singles where from_id=? and to_id=? and live=1", me.id(), to)) throw ApiException.conflict("已经请红娘去问这位会员了");
            String no = blocked(me, to);
            if (no != null) throw ApiException.conflict(no);
            long id = db.insert("insert into mm_singles(from_id,to_id,message,price,status,created_at) values(?,?,?,?,'requested',?)", me.id(), to, message, free() ? 0 : cfg.i("single.price"), clock.now());
            log(id, null, me.no() + " 请红娘去问 " + no(to) + (message == null ? "" : "，留言：" + message), null);
            events.log("single_requested", me.id(), me.gender());
            return id;
        });
    }

    // ---------------------------------------------------------------- 状态变化
    private Row lock(long id, String... st) {
        Row s = db.one("select * from mm_singles where id=? for update", id);
        if (s == null) throw ApiException.notFound();
        if (!List.of(st).contains(s.str("status"))) throw ApiException.conflict("当前状态不能这样操作");
        return s;
    }

    /** 红娘看过双方条件，去问对方。 */
    public void ask(long id, long staffId, String staffName, String intro, Integer minutes) {
        db.run(() -> {
            Row s = lock(id, "requested");
            if (!vis.canView(s.lng("fromId"), s.lng("toId"))) throw ApiException.conflict("对方现在不能联系（可能已暂停、屏蔽或离开），请结束这次牵线");
            LocalDateTime now = clock.now();
            int days = cfg.i("single.replyDays");
            db.exec("update mm_singles set status='asking',staff_id=?,intro=?,asked_at=?,expires_at=? where id=?", staffId, intro, now, now.plusDays(days), id);
            log(id, staffId, "看过双方条件，开始问 " + no(s.lng("toId")), minutes);
            notifier.send(s.lng("toId"), "single_ask", "/mm", "staff", staffName, "days", days);
        });
    }

    /** 红娘看过条件后决定不去问。 */
    public void refuse(long id, long staffId, String why, Integer minutes) {
        db.run(() -> {
            Row s = lock(id, "requested");
            close(s, "declined", "s", why, staffId, minutes);
            notifier.send(s.lng("fromId"), "single_refused", "/mm", "why", why);
        });
    }

    private void close(Row s, String status, String by, String why, Long staffId, Integer minutes) {
        db.exec("update mm_singles set status=?,closed_by=?,close_reason=?,closed_at=?,staff_id=coalesce(staff_id,?) where id=?", status, by, why, clock.now(), staffId, s.lng("id"));
        String who = switch (by) { case "a" -> "发起人"; case "b" -> "对方"; case "s" -> "红娘"; default -> "系统"; };
        log(s.lng("id"), staffId, who + (status.equals("expired") ? by.equals("a") ? "没有在期限内付款" : "没有在期限内回复" : status.equals("declined") ? "没有同意" : "结束了这次牵线") + (why == null ? "" : "：" + why), minutes);
    }

    /** 对方的回复。 */
    public void reply(long userId, long id, boolean accept, String reason) {
        LocalDateTime now = clock.now();
        db.run(() -> {
            Row s = lock(id, "asking");
            if (s.lng("toId") != userId) throw ApiException.notFound();
            if (!s.time("expiresAt").isAfter(now)) throw ApiException.conflict("回复时间已过");
            db.exec("update mm_singles set replied_at=? where id=?", now, id);
            if (!accept) {
                close(s, "declined", "b", reason, null, null);
                notifier.send(s.lng("fromId"), "single_declined", "/mm"); // 不透露对方的原因
                return;
            }
            events.log("single_agreed", userId, null);
            if (s.i("price") == 0) { start(s, null); return; }
            int days = cfg.i("single.payDays");
            db.exec("update mm_singles set status='agreed',expires_at=? where id=?", now.plusDays(days), id);
            log(id, null, no(userId) + " 愿意见面，等发起人付款", null);
            notifier.send(s.lng("fromId"), "single_agreed", "/mm", "days", days);
        });
    }

    private void start(Row s, Long orderId) {
        long id = s.lng("id");
        db.exec("update mm_singles set status='arranging',order_id=?,paid_at=?,expires_at=null where id=?", orderId, orderId == null ? null : clock.now(), id);
        log(id, null, orderId == null ? no(s.lng("toId")) + " 愿意见面，待安排见面（免费试做）" : "发起人已付款，待安排见面", null);
        for (long u : both(s)) {
            notifier.send(u, "single_start", "/mm");
            if (!db.exists("select 1 from threads where user_id=? and kind='mm' and staff_id is not null", u)) chat.staffThread(u, "mm", s.lng("staffId"));
        }
    }
    private static long[] both(Row s) { return new long[]{s.lng("fromId"), s.lng("toId")}; }

    public void meet(long id, long staffId, LocalDateTime at, String place, Integer minutes) {
        ApiException.check(at.isAfter(clock.now()), "见面时间须在现在之后");
        db.run(() -> {
            Row s = lock(id, "arranging", "scheduled");
            db.exec("update mm_singles set status='scheduled',meet_at=?,meet_place=?,reminded=0 where id=?", at, place, id);
            log(id, staffId, "见面时间：" + at.format(MmService.MDHM) + "，地点：" + place, minutes);
            for (long u : both(s)) {
                notifier.send(u, "mm_meet", "/mm", "time", at.format(MmService.MDHM), "place", place);
                chat.append(chat.staffThread(u, "mm", null), "system", null, "见面已安排：" + at.format(MmService.MDHM) + "，" + place + "。首次见面请约在公共场所，不要借钱或转账。", List.of(), Json.map("type", "meeting", "at", at, "place", place));
            }
        });
    }

    public void result(long id, long staffId, String result, String note, Integer minutes) {
        db.run(() -> {
            Row s = lock(id, "scheduled", "met");
            if (s.time("meetAt").isAfter(clock.now())) throw ApiException.conflict("还没到见面时间");
            db.exec("update mm_singles set status='reviewed',result=?,result_note=?,closed_at=? where id=?", result, note, clock.now(), id);
            log(id, staffId, "回访：" + (result.equals("continue") ? "双方愿意继续接触" : "没有继续") + "。" + note, minutes);
        });
    }

    /** 会员取消。对方取消时全额退款；发起人在见面时间定下来之前取消也全额退款。 */
    public void cancel(long userId, long id) {
        db.run(() -> {
            Row s = lock(id, "requested", "asking", "agreed", "arranging", "scheduled");
            boolean a = s.lng("fromId") == userId;
            if (!a && s.lng("toId") != userId || !a && Set.of("requested", "asking").contains(s.str("status"))) throw ApiException.notFound();
            if (s.has("meetAt") && !s.time("meetAt").isAfter(clock.now())) throw ApiException.conflict("见面时间已过，请联系红娘");
            stop(s, a ? "a" : "b", null, null, null);
        });
    }
    /** 红娘代为取消，例如对方没有到场。by：a 发起人的原因，b 对方的原因，s 双方时间约不上等其他原因。 */
    public void cancelBy(long id, long staffId, String by, String why, Integer minutes) {
        db.run(() -> stop(lock(id, "asking", "agreed", "arranging", "scheduled", "met"), by, why, staffId, minutes));
    }

    private void stop(Row s, String by, String why, Long staffId, Integer minutes) {
        String st = s.str("status");
        boolean refund = s.has("orderId") && (!by.equals("a") || !s.has("meetAt"));
        close(s, "canceled", by, why, staffId, minutes);
        if (refund) { db.exec("update mm_singles set refunded=1 where id=?", s.lng("id")); billing.giveBack(s.lng("orderId"), by.equals("a") ? "见面时间确定前取消单次牵线" : by.equals("b") ? "对方取消见面，单次牵线全额退款" : "没有安排成见面，单次牵线全额退款"); }
        if (st.equals("requested")) return;
        String paid = !s.has("orderId") ? "" : refund ? "已付的费用全额退回。" : "见面时间已经确定，按约定不退款。";
        if (!by.equals("a") || staffId != null) notifier.send(s.lng("fromId"), "single_canceled", "/mm", "text", (by.equals("a") ? "这次牵线已取消。" : by.equals("b") ? "对方不方便继续，这次牵线已取消。" : "这次没有安排成见面，牵线已取消。") + paid);
        if (!by.equals("b") || staffId != null) notifier.send(s.lng("toId"), "single_canceled", "/mm", "text", st.equals("asking") ? "这次牵线已取消，不用再回复。" : by.equals("b") ? "这次牵线已取消。" : "对方不方便继续，这次牵线已取消。");
    }

    /** 有一方注销、被封禁或屏蔽了对方。 */
    @EventListener
    public void onUnreachable(AccountService.Unreachable e) {
        long id = e.userId();
        for (Row s : db.list("select * from mm_singles where (from_id=? or to_id=?) and live=1 for update", id, id)) {
            boolean a = s.lng("fromId") == id;
            if (e.otherId() != null && e.otherId() != s.lng(a ? "toId" : "fromId")) continue;
            if (s.has("meetAt") && !s.time("meetAt").isAfter(clock.now())) continue; // 已经见过面，不算取消，由红娘回访
            stop(s, a ? "a" : "b", e.why(), null, null);
        }
    }

    // ---------------------------------------------------------------- 付款
    @Override public String item() { return "SINGLE"; }
    @Override public String kind() { return "single"; }

    @Override public Goods quote(long userId, long ref) {
        Row s = db.one("select g.*, p.nickname from mm_singles g join profiles p on p.user_id=g.to_id where g.id=? and g.from_id=?", ref, userId);
        if (s == null) throw ApiException.notFound();
        if (!s.str("status").equals("agreed") || !s.time("expiresAt").isAfter(clock.now())) throw ApiException.conflict(s.has("orderId") ? "这次牵线已经付过款了" : "这次牵线现在不能付款");
        int price = s.i("price");
        return new Goods("单次牵线", price, List.of(
            Billing.term("商品", "单次牵线：请红娘安排你和 " + s.str("nickname") + " 见面"),
            Billing.term("价格", Billing.yen(price) + " 日元（含税）"),
            Billing.term("付款时间", "现在一次性支付，不会自动续费"),
            Billing.term("服务内容", "红娘和双方确认时间、地点，见面后分别回访"),
            Billing.term("开始时间", "付款成功后，红娘开始安排见面"),
            Billing.term("如何取消", "在“红娘”页随时可以取消"),
            Billing.term("退款", "对方取消、没有到场，或没有安排成见面时，全额退款。你在见面时间确定前取消，全额退款；确定后取消，不退款"),
            billing.cardTerm()));
    }

    @Override public String deliver(Row order, long ref) {
        Row s = db.one("select * from mm_singles where id=? for update", ref);
        if (s == null || !s.str("status").equals("agreed")) return "牵线已经取消，没有开始安排";
        start(s, order.lng("id"));
        return null;
    }

    @Override public void refunded(Row order, long ref, boolean full, boolean revoke) {
        db.exec("update mm_singles set refunded=1 where id=? and order_id=?", ref, order.lng("id"));
        if (!revoke) return;
        Row s = db.one("select * from mm_singles where id=? for update", ref);
        if (s != null && OPEN.contains(s.str("status"))) close(s, "canceled", "s", "订单已退款", null, null);
    }

    // ---------------------------------------------------------------- 定时任务
    public void tick() {
        LocalDateTime now = clock.now();
        Db.each("单次牵线过期", db.list("select id from mm_singles where status in ('asking','agreed') and expires_at<=?", now), r -> db.run(() -> {
            Row s = db.one("select * from mm_singles where id=? for update", r.lng("id"));
            if (!Set.of("asking", "agreed").contains(s.str("status")) || s.time("expiresAt").isAfter(now)) return;
            boolean asking = s.str("status").equals("asking");
            // 付款请求已经发出、还没有结果的，先等结果
            if (!asking && db.exists("select 1 from orders where kind='single' and ref_id=? and status='pending'", s.lng("id"))) return;
            close(s, "expired", asking ? "b" : "a", null, null, null);
            if (asking) notifier.send(s.lng("fromId"), "single_declined", "/mm");
            else {
                notifier.send(s.lng("fromId"), "single_canceled", "/mm", "text", "没有在期限内付款，这次牵线已取消。");
                notifier.send(s.lng("toId"), "single_canceled", "/mm", "text", "对方不方便继续，这次牵线已取消。");
            }
        }));
        db.exec("update mm_singles set status='met' where status='scheduled' and meet_at<=?", now);
    }

    /** 见面前一天 18:00 提醒双方。 */
    public void remind() {
        LocalDate d = clock.today().plusDays(1);
        Db.each("单次牵线见面提醒", db.list("select * from mm_singles where status='scheduled' and reminded=0 and meet_at>=? and meet_at<?", d.atStartOfDay(), d.plusDays(1).atStartOfDay()), s -> db.run(() -> {
            db.exec("update mm_singles set reminded=1 where id=?", s.lng("id"));
            for (long u : both(s)) notifier.send(u, "mm_remind", "/mm", "time", s.time("meetAt").toLocalTime().toString(), "place", s.str("meetPlace"));
        }));
    }

    // ---------------------------------------------------------------- 会员看到的
    public List<Map<String, Object>> list(long userId) {
        List<Map<String, Object>> out = new ArrayList<>();
        // 对方只看得到已经开始征询、自己没有拒绝的
        for (Row s : db.list("select g.*, f.name staff_name from mm_singles g left join staff f on f.id=g.staff_id where g.from_id=? or (g.to_id=? and g.asked_at is not null and g.status not in ('declined','expired') and not (g.status='canceled' and g.replied_at is null))"
            + " order by g.live is null, g.id desc limit 30", userId, userId)) {
            boolean a = s.lng("fromId") == userId;
            String st = s.str("status");
            long peer = s.lng(a ? "toId" : "fromId");
            Map<String, Object> m = Json.map("id", s.lng("id"), "side", a ? "a" : "b", "status", st, "staff", s.str("staffName"), "price", a ? s.i("price") : 0, "at", s.time("createdAt"), "expiresAt", s.time("expiresAt"), "meetAt", s.time("meetAt"), "place", s.str("meetPlace"),
                "text", a ? s.str("message") : s.has("intro") ? s.str("intro") : s.str("staffName") + "受一位会员委托，想介绍你们认识。", "canReply", !a && st.equals("asking"), "canPay", a && st.equals("agreed"),
                "canCancel", OPEN.contains(st) && (a || !st.equals("asking")) && (!s.has("meetAt") || s.time("meetAt").isAfter(clock.now())), "paid", a && s.has("orderId"), "refundable", a && s.has("orderId") && !s.has("meetAt"), "refunded", a && s.bool("refunded"),
                "why", a && st.equals("declined") && "s".equals(s.str("closedBy")) ? s.str("closeReason") : null, "closedBy", a || !"a".equals(s.str("closedBy")) ? s.str("closedBy") : "x");
            if (!Set.of("declined", "expired", "canceled").contains(st) && vis.canView(userId, peer)) m.put("peer", cards.full(peer, userId));
            else m.put("peerName", db.one("select nickname from profiles where user_id=?", peer).str("nickname"));
            out.add(m);
        }
        return out;
    }
}
