package jp.heartlink.matchmaker;

import jp.heartlink.auth.Member;
import jp.heartlink.common.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/mm")
public class MmController {
    private final MmService mm;
    private final Db db;
    private final AppClock clock;

    public MmController(MmService mm, Db db, AppClock clock) { this.mm = mm; this.db = db; this.clock = clock; }

    @GetMapping public Object home(Member me) { return mm.home(me.id(), me.verified()); }
    @GetMapping("/slots") public Object slots(Member me) { return mm.slots(); }

    @PostMapping("/consults")
    public Object book(Member me, @RequestBody Body b) {
        me.needVerified();
        mm.book(me.id(), b.time("slotAt", "时间"), b.oneOf("mode", "video", "offline"), b.text("message", "想说的话", 500, false));
        return home(me);
    }
    @DeleteMapping("/consults/{id}") public Object cancel(Member me, @PathVariable long id) { mm.cancelConsult(me.id(), id); return home(me); }

    private Row mine(Member me, long id) {
        Row c = db.one("select c.*, s.name staff_name from mm_contracts c join staff s on s.id=c.staff_id where c.id=? and c.user_id=? and c.status<>'withdrawn'", id, me.id());
        if (c == null) throw ApiException.notFound();
        return c;
    }

    @GetMapping("/contracts/{id}")
    public Object contract(Member me, @PathVariable long id) {
        Row c = mine(me, id);
        boolean live = java.util.Set.of("cooling", "serving", "paused").contains(c.str("status"));
        return Json.map("id", id, "no", c.str("no"), "status", c.str("status"), "staff", c.str("staffName"), "months", c.i("months"), "monthlyFee", c.i("monthlyFee"), "total", c.i("total"), "special", c.bool("special"),
            "consentAt", c.time("eConsentAt"), "outlineAt", c.time("outlineAt"), "contractAt", c.time("contractAt"), "coolingUntil", c.time("coolingUntil"), "startAt", c.time("startAt"), "endAt", c.time("endAt"),
            "document", mm.document(c), "settlement", live ? mm.settlement(c) : c.get("settlement"), "canTerminate", live, "unpaid", mm.unpaid(c));
    }
    /** 同意电子交付，并确认已阅读概要书面。 */
    @PostMapping("/contracts/{id}/accept")
    public Object accept(Member me, @PathVariable long id, @RequestBody Body b) {
        mine(me, id);
        ApiException.check(b.flag("electronic") && b.flag("outline"), "请先同意电子交付，并确认已阅读概要书面");
        db.exec("update mm_contracts set e_consent_at=coalesce(e_consent_at,?), outline_at=coalesce(outline_at,?) where id=? and status='offered'", clock.now(), clock.now(), id);
        return contract(me, id);
    }
    @PostMapping("/contracts/{id}/terminate")
    public Object terminate(Member me, @PathVariable long id) { mine(me, id); mm.terminate(id, null); return contract(me, id); }

    @PostMapping("/recs/{id}/reply")
    public Object reply(Member me, @PathVariable long id, @RequestBody Body b) {
        String why = b.has("reason") ? Dict.label("mmDecline", b.choice("reason", "原因", "mmDecline", false)) : null;
        mm.reply(me.id(), id, b.flag("accept"), why);
        return home(me);
    }
}
