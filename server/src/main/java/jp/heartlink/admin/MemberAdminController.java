package jp.heartlink.admin;

import jp.heartlink.auth.Otp;
import jp.heartlink.billing.Plans;
import jp.heartlink.chat.ChatService;
import jp.heartlink.common.*;
import jp.heartlink.member.*;
import jp.heartlink.notify.Notifier;
import jp.heartlink.safety.SafetyService;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

/** 工作台、B04 会员管理、客服会话。 */
@RestController
@RequestMapping("/admin-api")
public class MemberAdminController {
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Crypto crypto;
    private final Otp otp;
    private final Plans plans;
    private final SafetyService safety;
    private final ChatService chat;
    private final Notifier notifier;
    private final Audit audit;
    private final MemberState state;

    public MemberAdminController(Db db, AppClock clock, Cfg cfg, Crypto crypto, Otp otp, Plans plans, SafetyService safety, ChatService chat, Notifier notifier, Audit audit, MemberState state) {
        this.db = db; this.clock = clock; this.cfg = cfg; this.crypto = crypto; this.otp = otp; this.plans = plans; this.safety = safety; this.chat = chat; this.notifier = notifier; this.audit = audit; this.state = state;
    }

    private void todo(List<Map<String, Object>> l, String label, String link, String sql, Object... a) {
        Row r = db.one(sql, a);
        l.add(Json.map("label", label, "link", link, "count", r.i("n"), "oldest", r.time("t")));
    }

    /** 工作台：按角色显示待办、数量和最早等待时间。 */
    @Role(Role.ANY) @GetMapping("/dashboard")
    public Object dashboard(Staff s) {
        List<Map<String, Object>> l = new ArrayList<>();
        if (s.is(Role.REVIEWER)) {
            todo(l, "待审照片", "/reviews?kind=photo", "select count(*) n, min(created_at) t from reviews where status='pending' and kind='photo'");
            todo(l, "待审资料", "/reviews?kind=profile", "select count(*) n, min(created_at) t from reviews where status='pending' and kind='profile'");
            todo(l, "待审证件", "/reviews?kind=age", "select count(*) n, min(created_at) t from age_checks where status='reviewing'");
            todo(l, "待审证明", "/reviews?kind=cert", "select count(*) n, min(c.created_at) t from certs c join users u on u.id=c.user_id where c.status='reviewing' and u.status='open'");
            todo(l, "待处理举报", "/reports", "select count(*) n, min(created_at) t from reports where status in ('open','working')");
            todo(l, "待复核申诉", "/reports?tab=appeal", "select count(*) n, min(appeal_at) t from reports where status='appealing' and decided_by<>?", s.id());
        }
        if (s.is(Role.MATCHMAKER)) {
            todo(l, "待确认的咨询预约", "/mm?tab=consults", "select count(*) n, min(created_at) t from mm_consults where status='booked'");
            todo(l, "待回复的客户消息", "/mm", "select count(*) n, min(needs_reply_since) t from threads where kind='mm' and needs_reply_since is not null and (staff_id=? or ?)", s.id(), s.admin());
            todo(l, "待安排见面", "/mm", "select count(*) n, min(b_replied_at) t from mm_recs where status='arranging' and (staff_id=? or ?)", s.id(), s.admin());
            todo(l, "待回访", "/mm", "select count(*) n, min(meet_at) t from mm_recs where (status='met' or (status='scheduled' and meet_at<?)) and (staff_id=? or ?)", clock.now(), s.id(), s.admin());
        }
        if (s.is(Role.SUPPORT)) todo(l, "待回复的客服咨询", "/support", "select count(*) n, min(needs_reply_since) t from threads where kind='support' and needs_reply_since is not null");
        if (s.is(Role.FINANCE, Role.OPS)) todo(l, "待审批退款", "/orders?tab=refunds", "select count(*) n, min(requested_at) t from refunds where status in ('requested','failed')");
        if (s.is(Role.OPS)) {
            todo(l, "候补会员", "/members?status=waitlist", "select count(*) n, min(waitlisted_at) t from users where status='waitlist'");
            todo(l, "发送失败的通知（24 小时内）", "/metrics", "select count(*) n, min(created_at) t from outbox where sent_at is null and attempts>=5 and created_at>?", clock.now().minusHours(24));
        }
        return Json.map("todo", l, "today", Json.map("registered", db.num("select count(*) from users where created_at>=?", clock.today().atStartOfDay()), "verified", db.num("select count(*) from users where verified_at>=?", clock.today().atStartOfDay()),
            "matches", db.num("select count(*) from matches where created_at>=?", clock.today().atStartOfDay()), "active", db.num("select count(*) from users where last_active_at>=?", clock.today().atStartOfDay())));
    }

    // ---------------------------------------------------------------- B04
    @Role({Role.REVIEWER, Role.SUPPORT, Role.OPS}) @GetMapping("/members")
    public Object search(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "") String status, @RequestParam(defaultValue = "0") int page) {
        StringBuilder w = new StringBuilder(" where 1=1");
        List<Object> a = new ArrayList<>();
        String s = q.strip();
        if (!s.isEmpty()) {
            if (s.matches("(?i)m?-?\\d{4,8}") && !s.startsWith("0")) { w.append(" and u.member_no=?"); a.add("M-" + s.replaceAll("\\D", "")); }
            else if (s.contains("@")) { w.append(" and u.email_hash=?"); a.add(otp.hash("email", Otp.normalize("email", s))); }
            else if (s.matches("[+\\d\\- ]{10,16}")) { w.append(" and u.phone_hash=?"); a.add(otp.hash("sms", Otp.normalize("sms", s))); }
            else { w.append(" and (p.nickname like ? or json_unquote(json_extract(p.draft,'$.nickname')) like ?)"); a.add("%" + s.replaceAll("[%_\\\\]", "") + "%"); a.add(a.getLast()); }
        }
        switch (status) {
            case "" -> { /* 全部 */ }
            case "verified" -> w.append(" and u.status='open' and u.verified_at is not null");
            case "restricted" -> { w.append(" and u.restrict_level>0 and (u.restrict_until is null or u.restrict_until>?)"); a.add(clock.now()); }
            default -> { w.append(" and u.status=?"); a.add(status); }
        }
        String from = " from users u left join profiles p on p.user_id=u.id" + w;
        long total = db.num("select count(*)" + from, a.toArray());
        a.add(Math.max(0, page) * 50);
        List<Row> l = db.list("select u.id,u.member_no,p.nickname,u.gender,u.birth_date,u.pref,u.city,u.status,u.profile_status,u.age_status,u.verified_at,u.restrict_level,u.restrict_until,u.paused,u.created_at,u.last_active_at" + from + " order by u.id desc limit 50 offset ?", a.toArray());
        l.forEach(r -> r.with("age", r.has("birthDate") ? AppClock.age(r.date("birthDate"), clock.today()) : null).without("birthDate"));
        return Json.map("total", total, "items", l);
    }

    @Role({Role.REVIEWER, Role.SUPPORT, Role.OPS}) @GetMapping("/members/{id}")
    public Object member(Staff s, @PathVariable long id) {
        Row u = db.one("select * from users where id=?", id);
        if (u == null) throw ApiException.notFound();
        Row p = db.one("select * from profiles where user_id=?", id);
        if (p != null) p.without("companyEnc", "companyKey", "userId", "draft", "answers");
        boolean orders = s.is(Role.SUPPORT, Role.OPS, Role.FINANCE);
        audit.log(s, "查看会员", u.str("memberNo"));
        return Json.map("id", id, "no", u.str("memberNo"), "status", u.str("status"), "gender", u.str("gender"), "birthDate", u.date("birthDate"), "age", u.has("birthDate") ? AppClock.age(u.date("birthDate"), clock.today()) : null, "pref", u.str("pref"), "city", u.str("city"),
            "phone", u.has("phoneEnc") ? Otp.mask("sms", crypto.dec(u.str("phoneEnc"))) : null, "email", u.has("emailEnc") ? Otp.mask("email", crypto.dec(u.str("emailEnc"))) : null,
            "profileStatus", u.str("profileStatus"), "ageStatus", u.str("ageStatus"), "verifiedAt", u.time("verifiedAt"), "paused", u.bool("paused"), "restrict", u.i("restrictLevel"), "restrictUntil", u.time("restrictUntil"), "restrictReason", u.str("restrictReason"),
            "badges", Cards.badges(u, clock.today()), "createdAt", u.time("createdAt"), "lastActiveAt", u.time("lastActiveAt"), "profile", p, "photos", db.list("select id,status from photos where user_id=? order by pos,id", id),
            "plan", plans.of(id).tier(), "subscriptions", orders ? db.list("select plan,status,price,period_start,period_end,auto_renew from subscriptions where user_id=? order by id desc", id) : List.of(),
            "orders", orders ? db.list("select id,no,item,amount,status,paid_at,created_at,refunded_amount from orders where user_id=? order by id desc limit 50", id) : List.of(),
            "ageChecks", db.list("select doc_type,attempt,status,reason,decided_at from age_checks where user_id=? order by id desc", id),
            "certs", db.list("select kind,doc_type,status,reason,issued_on,decided_at from certs where user_id=? order by id desc", id),
            "reports", s.is(Role.REVIEWER) ? db.list("select id,no,reason,status,decision,created_at from reports where target_id=? order by id desc", id) : List.of(),
            "logs", db.list("select staff_name,action,detail,created_at from audit_logs where target=? order by id desc limit 50", u.str("memberNo")));
    }

    /** 查看手机号、邮箱全文：须说明理由并记录日志。 */
    @Role({Role.SUPPORT, Role.REVIEWER, Role.OPS}) @PostMapping("/members/{id}/contact")
    public Object contact(Staff s, @PathVariable long id, @RequestBody Body b) {
        String why = b.text("reason", "查看理由", 200, true);
        ApiException.check(why.length() >= 5, "请写明查看理由（至少 5 个字）");
        Row u = db.one("select member_no,phone_enc,email_enc from users where id=?", id);
        if (u == null) throw ApiException.notFound();
        audit.log(s, "查看联系方式", u.str("memberNo"), "reason", why);
        return Json.map("phone", crypto.dec(u.str("phoneEnc")), "email", crypto.dec(u.str("emailEnc")));
    }

    @Role(Role.REVIEWER) @PostMapping("/members/{id}/action")
    public Object action(Staff s, @PathVariable long id, @RequestBody Body b) {
        String act = b.oneOf("action", "restrict", "unrestrict", "ban", "reset"), note = b.text("note", "说明", 500, true);
        Row u = db.one("select member_no,status from users where id=?", id);
        if (u == null) throw ApiException.notFound();
        switch (act) {
            case "restrict" -> safety.manual(id, s.id(), "restrict", note, false, false);
            case "unrestrict" -> safety.unrestrict(id);
            case "ban" -> {
                if (u.str("status").equals("banned")) throw ApiException.conflict("账号已经封禁");
                safety.manual(id, s.id(), "ban", note, b.flag("blockIds"), b.flag("notifyPeers"));
            }
            default -> {
                // 重置资料：清空文字，要求重新填写并审核
                db.run(() -> {
                    db.exec("update profiles set nickname=null,occupation=null,bio=null,ideal_note=null,hometown=null,draft='{}' where user_id=?", id);
                    db.exec("update reviews set status='canceled' where user_id=? and kind='profile' and status='pending'", id);
                    db.exec("update users set status=if(status='open','onboarding',status), profile_status='none' where id=?", id);
                    notifier.send(id, "profile_reject", "/onboarding", "reason", note);
                });
            }
        }
        audit.log(s, Map.of("restrict", "限制 7 天", "unrestrict", "解除限制", "ban", "封禁", "reset", "重置资料").get(act), u.str("memberNo"), "note", note);
        return Json.map("ok", true);
    }

    /** 客服更正性别、出生日期（会员自己不能改）。年龄确认通过后出生日期以证件为准，不能再改。 */
    @Role(Role.SUPPORT) @PostMapping("/members/{id}/correct")
    public Object correct(Staff s, @PathVariable long id, @RequestBody Body b) {
        Row u = db.one("select member_no,gender,birth_date,age_status from users where id=?", id);
        if (u == null) throw ApiException.notFound();
        ApiException.check(!u.str("ageStatus").equals("approved"), "年龄确认已通过，以证件为准，不能更改");
        String g = b.choice("gender", "性别", "gender", true), why = b.text("reason", "理由", 200, true);
        LocalDate d = b.date("birthDate", "出生日期");
        ApiException.check(AppClock.age(d, clock.today()) >= 18, "未满 18 岁");
        db.exec("update users set gender=?, birth_date=? where id=?", g, d, id);
        audit.log(s, "更正基本信息", u.str("memberNo"), "before", Json.map("gender", u.str("gender"), "birthDate", String.valueOf(u.date("birthDate"))), "after", Json.map("gender", g, "birthDate", d.toString()), "reason", why);
        return Json.map("ok", true);
    }

    // ---------------------------------------------------------------- 客服会话
    @Role(Role.SUPPORT) @GetMapping("/support")
    public Object threads() {
        return db.list("select t.id,t.needs_reply_since,t.last_message_at,u.id user_id,u.member_no,p.nickname,s.name staff from threads t join users u on u.id=t.user_id left join profiles p on p.user_id=u.id left join staff s on s.id=t.staff_id where t.kind='support' and t.last_message_id is not null order by (t.needs_reply_since is null), t.needs_reply_since, t.last_message_at desc limit 200");
    }
    @Role(Role.SUPPORT) @GetMapping("/support/{id}")
    public Object thread(@PathVariable long id) { need(id, "support", null); return chat.staffView(id); }
    @Role(Role.SUPPORT) @PostMapping("/support/{id}")
    public Object reply(Staff s, @PathVariable long id, @RequestBody Body b) { need(id, "support", null); return chat.staffSend(id, s.id(), "客服", b.text("text", "回复", 1000, true), null); }

    void need(long threadId, String kind, Long staff) {
        Row t = db.one("select kind, staff_id from threads where id=?", threadId);
        if (t == null || !t.str("kind").equals(kind) || staff != null && t.lng("staffId") != staff) throw ApiException.notFound();
    }
}
