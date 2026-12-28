package jp.heartlink.meetup;

import jp.heartlink.auth.Member;
import jp.heartlink.common.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/meetups")
public class MeetupController {
    private final Meetups meetups;
    private final Cfg cfg;

    public MeetupController(Meetups meetups, Cfg cfg) { this.meetups = meetups; this.cfg = cfg; }

    private void on(Member me) {
        if (!cfg.b("meetups.enabled")) throw ApiException.notFound();
        me.needBrowse();
    }

    @GetMapping public Object list(Member me) { on(me); return meetups.list(me); }
    @GetMapping("/{id}") public Object one(Member me, @PathVariable long id) { on(me); return meetups.one(me, id); }
    @PostMapping("/{id}/join") public Object join(Member me, @PathVariable long id) { on(me); meetups.join(me, id); return meetups.one(me, id); }
    @PostMapping("/{id}/cancel") public Object cancel(Member me, @PathVariable long id) { meetups.cancel(me.id(), id); return meetups.one(me, id); }
    @GetMapping("/{id}/people") public Object people(Member me, @PathVariable long id) { on(me); return meetups.people(me, id); }
    @PostMapping("/{id}/picks") public Object pick(Member me, @PathVariable long id, @RequestBody Body b) { on(me); return meetups.pick(me, id, b.id("to"), b.flag("on")); }
}
