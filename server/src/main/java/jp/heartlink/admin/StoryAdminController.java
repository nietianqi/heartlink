package jp.heartlink.admin;

import jp.heartlink.common.*;
import jp.heartlink.member.Stories;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** B11 幸福故事：审核和撤下。会员写的内容不能改，只能退回请本人修改。 */
@RestController
@RequestMapping("/admin-api/stories")
@Role(Role.OPS)
public class StoryAdminController {
    private final Db db;
    private final Cfg cfg;
    private final Stories stories;
    private final Audit audit;

    public StoryAdminController(Db db, Cfg cfg, Stories stories, Audit audit) { this.db = db; this.cfg = cfg; this.stories = stories; this.audit = audit; }

    @GetMapping
    public Object list() {
        return Json.map("enabled", cfg.b("stories.enabled"), "items", db.list("select s.id,s.lang,s.names,s.pref,s.met_on,s.title,s.body,s.status,s.reason,s.author_ok_at,s.partner_ok_at,s.published_at,s.created_at,s.updated_at,"
            + " a.member_no author_no, b.member_no partner_no, m.steady_at, datediff(coalesce(m.steady_end_at,now()),m.steady_at) steady_days, m.steady_end_at"
            + " from stories s left join users a on a.id=s.author_id left join users b on b.id=s.partner_id left join matches m on m.id=s.match_id"
            + " order by (s.status='pending') desc, s.updated_at desc limit 200"));
    }

    @PostMapping("/{id}/decide")
    public Object decide(Staff s, @PathVariable long id, @RequestBody Body b) {
        String action = b.oneOf("action", "publish", "reject", "off"), reason = b.text("reason", "说明", 200, !action.equals("publish"));
        stories.decide(id, action, reason, s.id());
        audit.log(s, "幸福故事：" + Map.of("publish", "公开", "reject", "退回修改", "off", "撤下").get(action), "story#" + id, "reason", reason);
        return list();
    }
}
