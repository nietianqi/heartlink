package jp.heartlink.chat;

import jp.heartlink.auth.Member;
import jp.heartlink.common.*;
import jp.heartlink.member.AccountService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class ChatController {
    private final ChatService chat;
    private final AccountService accounts;
    private final Db db;

    public ChatController(ChatService chat, AccountService accounts, Db db) { this.chat = chat; this.accounts = accounts; this.db = db; }

    @GetMapping("/threads") public Object threads(Member me) { return chat.threads(me); }
    @GetMapping("/threads/{id}") public Object open(Member me, @PathVariable long id, @RequestParam(required = false) Long before, @RequestParam(required = false) Long after) { return chat.open(me, id, before, after); }
    @PostMapping("/threads/{id}/messages") public Object send(Member me, @PathVariable long id, @RequestBody Body b) { return chat.send(me, id, b.text("text", "消息", 1000, true)); }
    @PostMapping("/threads/{id}/read") public Object read(Member me, @PathVariable long id, @RequestBody Body b) { chat.read(me, id, b.id("upto")); return Json.map("ok", true); }
    @PostMapping("/threads/{id}/mark") public Object mark(Member me, @PathVariable long id, @RequestBody Body b) { chat.mark(me, id, b.flag("safetySeen"), b.has("riskAck") ? b.id("riskAck") : null); return Json.map("ok", true); }
    @DeleteMapping("/threads/{id}") public Object hide(Member me, @PathVariable long id) { chat.hide(me, id); return Json.map("ok", true); }

    @PostMapping("/threads/{id}/unmatch")
    public Object unmatch(Member me, @PathVariable long id) {
        Row t = chat.matchOf(me, id);
        db.run(() -> accounts.endMatch(me.id(), t.lng("peer"), me.id(), "unmatch"));
        return Json.map("ok", true);
    }

    /** 帮助与客服。 */
    @PostMapping("/support") public Object support(Member me) { return Json.map("threadId", chat.staffThread(me.id(), "support", null)); }
}
