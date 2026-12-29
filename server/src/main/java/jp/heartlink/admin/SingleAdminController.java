package jp.heartlink.admin;

import jp.heartlink.chat.ChatService;
import jp.heartlink.common.*;
import jp.heartlink.matchmaker.*;
import jp.heartlink.member.Cards;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** B03 单次牵线：待查看的请求所有红娘都能接，接下后由本人负责。 */
@RestController
@RequestMapping("/admin-api/singles")
@Role(Role.MATCHMAKER)
public class SingleAdminController {
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Singles singles;
    private final Cards cards;
    private final ChatService chat;
    private final Audit audit;

    public SingleAdminController(Db db, AppClock clock, Cfg cfg, Singles singles, Cards cards, ChatService chat, Audit audit) {
        this.db = db; this.clock = clock; this.cfg = cfg; this.singles = singles; this.cards = cards; this.chat = chat; this.audit = audit;
    }

    static Integer minutes(Body b) { return b.num("minutes", "花费的分钟数", 0, 600, false); }

    private Row mine(Staff s, long id) {
        Row r = db.one("select * from mm_singles where id=?", id);
        if (r == null || !s.admin() && r.has("staffId") && r.lng("staffId") != s.id()) throw ApiException.notFound();
        return r;
    }

    @GetMapping
    public Object list(Staff s, @RequestParam(defaultValue = "open") String tab) {
        String where = switch (tab) { case "closed" -> "g.status in ('reviewed','declined','expired','canceled')"; default -> "g.status not in ('reviewed','declined','expired','canceled')"; };
        return Json.map("items", db.list("select g.id,g.status,g.price,g.refunded,g.message,g.created_at,g.expires_at,g.meet_at,g.meet_place,g.closed_by,g.close_reason,g.result,g.order_id is not null paid,t.name staff,"
                + "a.member_no from_no,pa.nickname from_name,a.gender from_gender,b.member_no to_no,pb.nickname to_name from mm_singles g join users a on a.id=g.from_id join profiles pa on pa.user_id=a.id join users b on b.id=g.to_id join profiles pb on pb.user_id=b.id left join staff t on t.id=g.staff_id"
                + " where " + where + " and (g.staff_id is null or g.staff_id=? or ?) order by " + (tab.equals("closed") ? "g.closed_at desc" : "field(g.status,'requested','arranging','met','scheduled','asking','agreed'), g.created_at") + " limit 200", s.id(), s.admin()),
            "freeUsed", db.num("select count(*) from mm_singles where price=0 and status<>'canceled'"), "freeTotal", cfg.i("single.freeTotal"), "billing", cfg.b("billing.enabled"));
    }

    @GetMapping("/{id}")
    public Object one(Staff s, @PathVariable long id) {
        Row r = mine(s, id);
        audit.log(s, "查看单次牵线", "single#" + id);
        long a = r.lng("fromId"), b = r.lng("toId");
        return Json.map("single", r, "from", side(a), "to", side(b), "logs", db.list("select l.body,l.minutes,l.created_at,s.name staff from mm_logs l left join staff s on s.id=l.staff_id where l.single_id=? order by l.id desc", id),
            "between", db.list("select id,status,created_at,result from mm_singles where id<>? and ((from_id=? and to_id=?) or (from_id=? and to_id=?)) order by id desc limit 10", id, a, b, b, a));
    }
    private Map<String, Object> side(long uid) {
        Row u = db.one("select u.status,u.paused,u.verified_at,wx.id contract from users u left join mm_contracts wx on wx.user_id=u.id and wx.status in ('cooling','serving','paused') where u.id=? limit 1", uid);
        Row t = db.one("select id from threads where user_id=? and kind='mm'", uid);
        return Json.map("card", cards.full(uid, uid), "open", u.str("status").equals("open") && u.has("verifiedAt"), "paused", u.bool("paused"), "client", u.has("contract"), "threadId", t == null ? null : t.lng("id"),
            "asked", db.num("select count(*) from mm_singles where to_id=? and asked_at>?", uid, clock.now().minusDays(30)));
    }

    @PostMapping("/{id}/ask")
    public Object ask(Staff s, @PathVariable long id, @RequestBody Body b) {
        mine(s, id);
        singles.ask(id, s.id(), s.name(), b.text("intro", "给对方看的介绍", 600, true), minutes(b));
        audit.log(s, "单次牵线：问对方", "single#" + id);
        return one(s, id);
    }
    @PostMapping("/{id}/refuse")
    public Object refuse(Staff s, @PathVariable long id, @RequestBody Body b) {
        mine(s, id);
        String why = b.text("why", "原因（发起人会看到）", 200, true);
        singles.refuse(id, s.id(), why, minutes(b));
        audit.log(s, "单次牵线：不去问", "single#" + id, "why", why);
        return one(s, id);
    }
    @PostMapping("/{id}/meet")
    public Object meet(Staff s, @PathVariable long id, @RequestBody Body b) { mine(s, id); singles.meet(id, s.id(), b.time("at", "见面时间"), b.text("place", "地点", 200, true), minutes(b)); return one(s, id); }
    @PostMapping("/{id}/result")
    public Object result(Staff s, @PathVariable long id, @RequestBody Body b) { mine(s, id); singles.result(id, s.id(), b.oneOf("result", "continue", "stop"), b.text("note", "回访说明", 500, true), minutes(b)); return one(s, id); }
    @PostMapping("/{id}/cancel")
    public Object cancel(Staff s, @PathVariable long id, @RequestBody Body b) {
        mine(s, id);
        String by = b.oneOf("by", "a", "b", "s"), why = b.text("why", "原因", 200, true);
        singles.cancelBy(id, s.id(), by, why, minutes(b));
        audit.log(s, "单次牵线：取消", "single#" + id, "by", by, "why", why);
        return one(s, id);
    }
    @PostMapping("/{id}/log")
    public Object log(Staff s, @PathVariable long id, @RequestBody Body b) { mine(s, id); singles.log(id, s.id(), b.text("body", "记录", 1000, true), minutes(b)); return one(s, id); }

    /** 给其中一方发消息。side：a 发起人，b 对方。 */
    @PostMapping("/{id}/message")
    public Object message(Staff s, @PathVariable long id, @RequestBody Body b) {
        Row r = mine(s, id);
        boolean a = b.oneOf("side", "a", "b").equals("a");
        if (!a && !r.has("askedAt")) throw ApiException.conflict("还没有问对方，先点“去问对方”");
        return chat.staffSend(chat.staffThread(r.lng(a ? "fromId" : "toId"), "mm", s.id()), s.id(), s.name(), b.text("text", "消息", 1000, true), null);
    }
}
