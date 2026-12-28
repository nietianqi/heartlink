package jp.heartlink.admin;

import jp.heartlink.common.*;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

/** B10 合作方：页面内容和会员的咨询申请。联系方式加密保存，点开时记日志。 */
@RestController
@RequestMapping("/admin-api/partners")
@Role(Role.OPS)
public class PartnerAdminController {
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Crypto crypto;
    private final Audit audit;

    public PartnerAdminController(Db db, AppClock clock, Cfg cfg, Crypto crypto, Audit audit) { this.db = db; this.clock = clock; this.cfg = cfg; this.crypto = crypto; this.audit = audit; }

    @GetMapping
    public Object list() {
        return Json.map("enabled", cfg.b("partners.enabled"), "items", db.list("select p.*,(select count(*) from partner_leads l where l.partner_id=p.id) leads,(select count(*) from partner_leads l where l.partner_id=p.id and l.status='new') waiting from partners p order by p.sort,p.id"),
            "leads", db.list("select l.id,l.member_no,l.status,l.consent_at,l.sent_at,l.created_at,p.name partner,s.name staff from partner_leads l join partners p on p.id=l.partner_id left join staff s on s.id=l.sent_by order by l.status<>'new', l.id desc limit 200"));
    }

    private Object[] fields(Body b) {
        String url = b.text("url", "网址", 300, false);
        ApiException.check(url == null || url.matches("https://[^\\s\"'<>]+"), "网址须以 https:// 开头");
        return new Object[]{b.text("name", "名称", 60, true), b.choice("kind", "类型", "partnerKind", true), b.oneOf("label", "ad", "coop"), b.text("intro", "介绍", 600, true), b.text("offer", "给会员的优惠", 200, false), b.text("area", "服务地区", 80, false), url,
            b.num("monthlyFee", "每月合作费", 0, 100_000_000, false) instanceof Integer n ? n : 0, b.flag("active"), b.num("sort", "排序", 0, 9999, false) instanceof Integer n ? n : 0, clock.now(), null};
    }
    @PostMapping
    public Object add(Staff s, @RequestBody Body b) {
        Object[] f = fields(b);
        f[11] = clock.now();
        long id = db.insert("insert into partners(name,kind,label,intro,offer,area,url,monthly_fee,active,sort,updated_at,created_at) values(?,?,?,?,?,?,?,?,?,?,?,?)", f);
        audit.log(s, "新增合作方", "partner#" + id, "name", f[0]);
        return list();
    }
    @PutMapping("/{id}")
    public Object edit(Staff s, @PathVariable long id, @RequestBody Body b) {
        Object[] f = fields(b);
        f[11] = id;
        if (db.exec("update partners set name=?,kind=?,label=?,intro=?,offer=?,area=?,url=?,monthly_fee=?,active=?,sort=?,updated_at=? where id=?", f) == 0) throw ApiException.notFound();
        audit.log(s, "修改合作方", "partner#" + id, "name", f[0], "active", f[8]);
        return list();
    }

    @GetMapping("/leads/{id}")
    public Object lead(Staff s, @PathVariable long id) {
        Row r = db.one("select l.*, p.name partner from partner_leads l join partners p on p.id=l.partner_id where l.id=?", id);
        if (r == null) throw ApiException.notFound();
        audit.log(s, "查看合作咨询的联系方式", r.str("memberNo"), "lead", id);
        return Json.map("id", id, "partner", r.str("partner"), "memberNo", r.str("memberNo"), "status", r.str("status"), "at", r.time("createdAt"), "consentAt", r.time("consentAt"), "name", crypto.dec(r.str("nameEnc")), "contact", crypto.dec(r.str("contactEnc")), "message", r.has("messageEnc") ? crypto.dec(r.str("messageEnc")) : null);
    }
    @PostMapping("/leads/{id}")
    public Object mark(Staff s, @PathVariable long id, @RequestBody Body b) {
        String st = b.oneOf("status", "sent", "closed");
        if (db.exec("update partner_leads set status=?,sent_at=if(?='sent',?,sent_at),sent_by=? where id=? and status='new'", st, st, clock.now(), s.id(), id) == 0) throw ApiException.conflict("这条已经处理过了");
        audit.log(s, st.equals("sent") ? "已把联系方式转交合作方" : "关闭合作咨询", "lead#" + id);
        return list();
    }
}
