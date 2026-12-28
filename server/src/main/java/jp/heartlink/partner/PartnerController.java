package jp.heartlink.partner;

import jp.heartlink.auth.Member;
import jp.heartlink.common.*;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** 合作方：签证代办、翻译、婚纱照等。页面标明“广告”或“合作”；会员同意后，运营才把联系方式转交给合作方。 */
@RestController
@RequestMapping("/api/partners")
public class PartnerController {
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Crypto crypto;
    private final Events events;

    public PartnerController(Db db, AppClock clock, Cfg cfg, Crypto crypto, Events events) { this.db = db; this.clock = clock; this.cfg = cfg; this.crypto = crypto; this.events = events; }

    @GetMapping
    public Object list(Member me) {
        me.needBrowse();
        if (!cfg.b("partners.enabled")) throw ApiException.notFound();
        return Json.map("items", db.list("select id,name,kind,label,intro,offer,area,url from partners where active=1 order by sort,id"),
            "sent", db.list("select l.partner_id,l.status,l.created_at from partner_leads l where l.user_id=? order by l.id desc limit 50", me.id()));
    }

    /** 申请由合作方联系。只转交会员在这里填写的内容，不包括资料、照片和手机号。 */
    @PostMapping("/{id}/leads")
    public Object ask(Member me, @PathVariable long id, @RequestBody Body b) {
        me.needBrowse();
        if (!cfg.b("partners.enabled") || !db.exists("select 1 from partners where id=? and active=1", id)) throw ApiException.notFound();
        ApiException.check(b.flag("consent"), "请先同意把联系方式转交给合作方");
        String name = b.text("name", "称呼", 40, true), contact = b.text("contact", "联系方式", 100, true), msg = b.text("message", "想咨询的内容", 300, false);
        db.run(() -> {
            db.one("select id from users where id=? for update", me.id());
            if (db.exists("select 1 from partner_leads where user_id=? and partner_id=? and status='new'", me.id(), id)) throw ApiException.conflict("已经提交过了，合作方会和你联系");
            if (db.num("select count(*) from partner_leads where user_id=? and created_at>?", me.id(), clock.now().minusDays(1)) >= 5) throw ApiException.conflict("今天提交的次数太多了，请明天再来");
            db.insert("insert into partner_leads(partner_id,user_id,member_no,name_enc,contact_enc,message_enc,consent_at,status,created_at) values(?,?,?,?,?,?,?,'new',?)", id, me.id(), me.no(), crypto.enc(name), crypto.enc(contact), msg == null ? null : crypto.enc(msg), clock.now(), clock.now());
        });
        events.log("partner_lead", me.id(), me.gender(), "partner", id);
        return list(me);
    }

    /** 会员撤回：还没有转交的直接删除。 */
    @DeleteMapping("/{id}/leads")
    public Object withdraw(Member me, @PathVariable long id) { db.exec("delete from partner_leads where user_id=? and partner_id=? and status='new'", me.id(), id); return list(me); }
}
