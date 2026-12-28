package jp.heartlink.admin;

import jp.heartlink.common.*;
import jp.heartlink.member.Invites;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

/** B08 邀请码和赠送 VIP。 */
@RestController
@RequestMapping("/admin-api")
@Role(Role.OPS)
public class GrowthController {
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Invites invites;
    private final Audit audit;
    private final AppProps props;

    public GrowthController(Db db, AppClock clock, Cfg cfg, Invites invites, Audit audit, AppProps props) { this.props = props; this.db = db; this.clock = clock; this.cfg = cfg; this.invites = invites; this.audit = audit; }

    @GetMapping("/invites")
    public Object list() {
        return Json.map("base", props.baseUrl() + "/invite/", "codes", db.list("select c.id,c.code,c.note,c.max_uses,c.used,c.expires_at,c.active,c.created_at,s.name staff,m.no contract,(select count(*) from users u where u.invite_used=c.code and u.verified_at is not null) verified"
                + " from invite_codes c left join staff s on s.id=c.created_by left join mm_contracts m on m.id=c.contract_id order by c.id desc limit 300"),
            "members", Json.map("inviters", db.num("select count(distinct invited_by) from users where invited_by is not null"), "joined", db.num("select count(*) from users where invited_by is not null"), "verified", db.num("select count(*) from users where invited_by is not null and verified_at is not null")),
            "gifts", Json.map("count", db.num("select count(*) from vip_gifts"), "people", db.num("select count(distinct user_id) from vip_gifts"), "waiting", db.num("select count(*) from vip_gifts where ends_at is null")),
            "invite", cfg.map("invite"), "billing", cfg.b("billing.enabled"), "verified", db.num("select count(*) from users where status='open' and verified_at is not null"));
    }

    @PostMapping("/invites")
    public Object add(Staff s, @RequestBody Body b) {
        String note = b.text("note", "用途", 80, true), code = Invites.clean(b.text("code", "邀请码", 24, false));
        int max = b.num("maxUses", "名额", 1, 100_000, true);
        LocalDate until = b.has("until") ? b.date("until", "截止日期") : null;
        ApiException.check(until == null || !until.isBefore(clock.today()), "截止日期不能早于今天");
        ApiException.check(code == null || code.matches("[A-Z0-9]{4,24}"), "邀请码只能用 4–24 位字母和数字");
        if (code == null) do code = invites.fresh(8); while (db.exists("select 1 from invite_codes where code=?", code));
        if (db.exists("select 1 from invite_codes where code=?", code) || db.exists("select 1 from users where invite_code=?", code)) throw ApiException.conflict("这个邀请码已经有了");
        db.insert("insert into invite_codes(code,note,max_uses,expires_at,created_by,created_at) values(?,?,?,?,?,?)", code, note, max, until == null ? null : until.plusDays(1).atStartOfDay(), s.id(), clock.now());
        audit.log(s, "新增邀请码", code, "note", note, "max", max);
        return list();
    }

    @PostMapping("/invites/{id}/active")
    public Object active(Staff s, @PathVariable long id, @RequestBody Body b) {
        if (db.exec("update invite_codes set active=? where id=?", b.flag("on"), id) == 0) throw ApiException.notFound();
        audit.log(s, b.flag("on") ? "启用邀请码" : "停用邀请码", "invite#" + id);
        return list();
    }

    /** 赠送 VIP：给一位会员，或给现在全部认证会员（例如正式收费时送首发会员 1 个月）。 */
    @PostMapping("/gifts")
    public Object gift(Staff s, @RequestBody Body b) {
        int days = b.num("days", "天数", 1, 366, true);
        String note = b.text("note", "说明（会员会看到）", 60, true);
        boolean all = b.oneOf("to", "one", "all").equals("all");
        List<Long> to;
        if (all) {
            ApiException.check(b.flag("confirm"), "赠送给全部会员须二次确认");
            // 同一个说明只送一次，重复点击不会再送
            to = db.ids("select u.id from users u where u.status='open' and u.verified_at is not null and not exists(select 1 from vip_gifts g where g.user_id=u.id and g.reason='gift' and g.note=? and g.days=?)", note, days);
        } else {
            to = db.ids("select id from users where member_no=? and status='open'", b.text("memberNo", "会员号", 20, true).toUpperCase());
            if (to.isEmpty()) throw ApiException.bad("没有找到这位会员");
        }
        for (long u : to) db.run(() -> invites.give(u, days, "gift", note));
        audit.log(s, "赠送 VIP", all ? "全部认证会员" : (String) b.get("memberNo"), "days", days, "note", note, "count", to.size());
        return Json.map("count", to.size());
    }
}
