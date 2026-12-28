package jp.heartlink.member;

import jp.heartlink.auth.*;
import jp.heartlink.common.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class InviteController {
    private final Invites invites;
    private final Cfg cfg;

    public InviteController(Invites invites, Cfg cfg) { this.invites = invites; this.cfg = cfg; }

    /** 注册前先检查邀请码。不返回邀请人的任何信息。 */
    @Open @PostMapping("/invites/check")
    public Object check(@RequestBody Body b) {
        Invites.Hit h = invites.find(b.text("code", "邀请码", 24, true));
        return Json.map("code", h.code(), "days", h.member() == null ? 0 : cfg.i("invite.rewardDays"));
    }

    @GetMapping("/invite")
    public Object mine(Member me) {
        me.needVerified();
        if (!cfg.b("invite.enabled")) throw ApiException.notFound();
        return invites.mine(me.id());
    }
}
