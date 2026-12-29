package jp.heartlink.chat;

import jp.heartlink.auth.Member;
import jp.heartlink.common.*;
import jp.heartlink.member.AccountService;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class ChatController {
    private final ChatService chat;
    private final AccountService accounts;
    private final Db db;
    private final DatePlans dates;
    private final Steady steady;

    public ChatController(ChatService chat, AccountService accounts, Db db, DatePlans dates, Steady steady) { this.chat = chat; this.accounts = accounts; this.db = db; this.dates = dates; this.steady = steady; }

    @GetMapping("/threads") public Object threads(Member me) { return chat.threads(me); }
    @GetMapping("/threads/{id}") public Object open(Member me, @PathVariable long id, @RequestParam(required = false) Long before, @RequestParam(required = false) Long after) {
        Map<String, Object> r = chat.open(me, id, before, after);
        if (r.get("matchId") instanceof Long m) { r.put("meet", dates.view(m, me.id())); r.put("steady", steady.view(m, me.id())); }
        return r;
    }
    @PostMapping("/threads/{id}/messages") public Object send(Member me, @PathVariable long id, @RequestBody Body b) { return chat.send(me, id, b.text("text", "消息", 1000, true)); }
    @PostMapping("/threads/{id}/read") public Object read(Member me, @PathVariable long id, @RequestBody Body b) { chat.read(me, id, b.id("upto")); return Json.map("ok", true); }
    @PostMapping("/threads/{id}/mark") public Object mark(Member me, @PathVariable long id, @RequestBody Body b) { chat.mark(me, id, b.flag("safetySeen"), b.has("riskAck") ? b.id("riskAck") : null); return Json.map("ok", true); }
    @DeleteMapping("/threads/{id}") public Object hide(Member me, @PathVariable long id) { chat.hide(me, id); return Json.map("ok", true); }

    @PostMapping("/threads/{id}/unmatch")
    public Object unmatch(Member me, @PathVariable long id) {
        Row t = chat.matchOf(me, id);
        db.run(() -> { dates.drop(me.id(), t.lng("peer")); accounts.endMatch(me.id(), t.lng("peer"), me.id(), "unmatch"); });
        return Json.map("ok", true);
    }

    // ---- 约见面
    @PostMapping("/threads/{id}/meet") public Object meet(Member me, @PathVariable long id, @RequestBody Body b) { dates.want(me, id, b.flag("want")); return dates.view(chat.matchOf(me, id).lng("matchId"), me.id()); }
    @PostMapping("/threads/{id}/dates") public Object propose(Member me, @PathVariable long id, @RequestBody Body b) { dates.propose(me, id, b); return Json.map("ok", true); }
    @PostMapping("/dates/{id}/reply") public Object reply(Member me, @PathVariable long id, @RequestBody Body b) { dates.reply(me, id, b.flag("yes")); return Json.map("ok", true); }
    @PostMapping("/dates/{id}/cancel") public Object cancel(Member me, @PathVariable long id) { dates.cancel(me, id); return Json.map("ok", true); }
    @PostMapping("/dates/{id}/feedback") public Object feedback(Member me, @PathVariable long id, @RequestBody Body b) { dates.feedback(me, id, b.oneOf("v", "again", "unsure", "stop")); return Json.map("ok", true); }

    // ---- 认真交往
    @PostMapping("/threads/{id}/steady") public Object steady(Member me, @PathVariable long id, @RequestBody Body b) {
        switch (b.oneOf("action", "ask", "cancel", "yes", "no")) {
            case "ask" -> steady.ask(me, id, b.flag("clear"));
            case "cancel" -> steady.cancel(me, id);
            case "yes" -> steady.reply(me, id, true, b.flag("clear"));
            default -> steady.reply(me, id, false, false);
        }
        return Json.map("ok", true);
    }
    @PostMapping("/steady/end") public Object steadyEnd(Member me) { steady.end(me); return Json.map("ok", true); }

    /** 帮助与客服。 */
    @PostMapping("/support") public Object support(Member me) { return Json.map("threadId", chat.staffThread(me.id(), "support", null)); }
}
