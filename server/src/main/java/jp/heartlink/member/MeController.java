package jp.heartlink.member;

import jp.heartlink.auth.*;
import jp.heartlink.billing.Plans;
import jp.heartlink.common.*;
import jp.heartlink.notify.WebPush;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.*;

@RestController
@RequestMapping("/api")
public class MeController {
    private final Db db;
    private final AppClock clock;
    private final Crypto crypto;
    private final Cfg cfg;
    private final Plans plans;
    private final Waitlist waitlist;
    private final Otp otp;
    private final Sessions sessions;
    private final WebPush push;
    private final Cards cards;
    private final AccountService accounts;
    private final ProfileController profile;
    private final AppProps props;
    private final Events events;

    public MeController(Db db, AppClock clock, Crypto crypto, Cfg cfg, Plans plans, Waitlist waitlist, Otp otp, Sessions sessions, WebPush push, Cards cards, AccountService accounts, ProfileController profile, AppProps props, Events events) {
        this.db = db; this.clock = clock; this.crypto = crypto; this.cfg = cfg; this.plans = plans; this.waitlist = waitlist; this.otp = otp; this.sessions = sessions;
        this.push = push; this.cards = cards; this.accounts = accounts; this.profile = profile; this.props = props; this.events = events;
    }

    /** 不登录也能读的公开信息：开放城市、价格、经营者信息、欢迎页文案。 */
    @Open @GetMapping("/public")
    public Map<String, Object> pub() {
        return Json.map("openPrefs", cfg.get("openPrefs"), "billing", cfg.get("billing"), "prices", cfg.get("prices"), "super", cfg.get("super"), "quotas", cfg.get("quotas"), "mm", cfg.get("mm"), "terms", cfg.get("terms"), "invite", cfg.get("invite"), "single", cfg.get("single"), "trial", cfg.get("trial"), "target", cfg.get("target"), "meetups", cfg.get("meetups"), "steady", cfg.get("steady"), "stories", cfg.get("stories"), "partners", cfg.get("partners"),
            "seller", cfg.get("seller"), "idImageDays", cfg.i("review.idImageDays"), "welcome", Json.map("points", cfg.maps("welcome.points").stream().map(p -> Json.map("title", Lang.t((String) p.get("title")), "text", Lang.t((String) p.get("text")))).toList()), "vapid", push.publicKey(), "dev", !props.prod(), "payProvider", props.pay().provider(), "stripeKey", props.pay().stripePublishable());
    }

    @Open @PostMapping("/welcome")
    public Map<String, Object> welcomeViewed() { events.log("view_welcome", null, null); return Json.map("ok", true); }

    @Open @GetMapping("/me")
    public Map<String, Object> me(Member me) {
        if (me == null) return Json.map("login", false);
        LocalDateTime now = clock.now();
        long id = me.id();
        if (!Lang.cur().equals(me.r.str("lang"))) db.exec("update users set lang=? where id=?", Lang.cur(), id); // 邮件和推送按最近使用的语言发
        Map<String, Object> out = Json.map("login", true, "id", id, "memberNo", me.no(), "stage", "appeal".equals(me.r.str("scope")) ? "banned" : me.stage(), "gender", me.gender(),
            "phone", me.r.has("phoneEnc") ? Otp.mask("sms", crypto.dec(me.r.str("phoneEnc"))) : null, "email", me.r.has("emailEnc") ? Otp.mask("email", crypto.dec(me.r.str("emailEnc"))) : null);
        switch ((String) out.get("stage")) {
            case "waitlist" -> { out.put("waitlist", waitlist.info(id)); return out; }
            case "banned" -> { out.put("appeal", accounts.appealInfo(id)); return out; }
            case "pending_delete" -> { out.put("deleteAt", me.r.time("deleteRequestedAt").plusDays(7)); return out; }
            case "declare" -> { return out; }
            default -> { /* 继续 */ }
        }
        Row p = db.one("select nickname,draft,completeness,answers from profiles where user_id=?", id);
        Object nick = p.has("nickname") ? p.get("nickname") : p.obj("draft").get("nickname");
        out.put("nickname", nick);
        out.put("age", AppClock.age(me.birthDate(), clock.today()));
        out.put("pref", me.r.str("pref"));
        out.put("photo", db.one("select id from photos where user_id=? and status<>'rejected' order by (status='approved') desc, pos, id limit 1", id));
        out.put("completeness", p.i("completeness"));
        out.put("answered", p.obj("answers").size());
        out.put("verified", me.verified());
        out.put("badges", Json.map("age", me.r.str("ageStatus").equals("approved"), "live", me.r.bool("liveVerified"), "single", Cards.single(me.r, clock.today()), "edu", me.r.bool("eduVerified"), "income", me.r.bool("incomeVerified")));
        out.put("paused", me.paused());
        out.put("steady", me.steady());
        out.put("restrict", me.restrictLevel(now) == 0 ? null : Json.map("level", me.restrictLevel(now), "until", me.r.time("restrictUntil"), "reason", me.r.str("restrictReason")));
        out.put("settings", settings(me));
        out.put("plan", plans.summary(id));
        out.put("progress", progress(me));
        out.put("unread", Json.map(
            "messages", db.num("select count(*) from messages m join thread_members tm on tm.thread_id=m.thread_id and tm.user_id=? join threads t on t.id=m.thread_id left join matches x on x.id=t.match_id where m.id>tm.last_read_id and not (m.sender='member' and m.sender_id=?) and (t.kind<>'match' or x.status='active')", id, id)
                + db.num("select count(*) from matches x join threads t on t.match_id=x.id where x.status='active' and x.first_message_at is null and ((x.a_id=? and not x.seen_a) or (x.b_id=? and not x.seen_b))", id, id),
            "notices", db.num("select count(*) from notifications where user_id=? and read_at is null", id),
            "likes", db.num("select count(*) from likes l join users u on u.id=l.from_id where l.to_id=? and l.status='active' and l.expires_at>? and u.status='open' and not u.paused and u.steady_match_id is null", id, now),
            "mm", db.num("select count(*) from mm_recs where (client_id=? and status='wait_a') or (target_id=? and status='wait_b')", id, id)
                + db.num("select count(*) from mm_singles where (to_id=? and status='asking') or (from_id=? and status='agreed')", id, id) + db.num("select count(*) from mm_marriages where user_id=? and status in ('reported','confirmed')", id)));
        // 还没看过的配对：下次打开 App 时弹出配对成功页
        Row m = db.one("select id, if(a_id=?,b_id,a_id) peer from matches where status='active' and ((a_id=? and not seen_a) or (b_id=? and not seen_b)) order by id desc limit 1", id, id, id);
        if (m != null) out.put("newMatch", Json.map("id", m.lng("id"), "peer", cards.brief(List.of(m.lng("peer"))).get(m.lng("peer")), "openers", accounts.openers(id, m.lng("peer")), "threadId", db.num("select id from threads where match_id=?", m.lng("id"))));
        out.put("suggestInstall", me.r.i("openCount") >= 2);
        return out;
    }

    private Map<String, Object> progress(Member me) {
        Row pr = db.one("select status,reasons,note from reviews where user_id=? and kind='profile' and status<>'canceled' order by id desc limit 1", me.id());
        List<Row> ph = db.list("select id,status,reasons,note from photos where user_id=? order by pos,id", me.id());
        String photoSt = ph.isEmpty() ? "none" : ph.stream().anyMatch(x -> x.str("status").equals("approved")) ? "approved" : ph.stream().anyMatch(x -> x.str("status").equals("pending")) ? "pending" : "rejected";
        Row bad = ph.stream().filter(x -> x.str("status").equals("rejected")).findFirst().orElse(null);
        Row age = db.one("select status,reason,attempt from age_checks where user_id=? order by id desc limit 1", me.id());
        return Json.map("profile", pr == null ? Json.map("status", "none") : pr, "photos", Json.map("status", photoSt, "rejected", bad), "age", Json.map("status", me.r.str("ageStatus"), "reason", age == null ? null : age.str("reason")));
    }

    // ---------------------------------------------------------------- 设置
    private Map<String, Object> settings(Member me) {
        Map<String, Object> s = me.r.obj("settings");
        Object n = s.get("notify");
        Map<String, Object> notify = Json.map("match", true, "mm", true, "promo", false, "preview", false);
        if (n instanceof Map<?, ?> m) m.forEach((k, v) -> notify.put((String) k, v));
        return Json.map("visibility", s.getOrDefault("visibility", "all"), "photos", s.getOrDefault("photos", "all"), "stealth", Boolean.TRUE.equals(s.get("stealth")), "travelPref", s.get("travelPref"), "notify", notify,
            "blockCount", db.num("select count(*) from blocks where from_id=?", me.id()), "companyCount", db.num("select count(*) from hidden_companies where user_id=?", me.id()));
    }

    @PutMapping("/settings")
    public Map<String, Object> saveSettings(Member me, @RequestBody Body b) {
        Map<String, Object> s = me.r.obj("settings");
        if (b.has("visibility")) s.put("visibility", b.oneOf("visibility", "all", "liked"));
        if (b.has("photos")) s.put("photos", b.oneOf("photos", "all", "matched"));
        if (b.has("stealth")) {
            if (b.flag("stealth") && !plans.of(me.id()).svip()) throw new ApiException(403, "need_svip", "隐身浏览是 SVIP 权益");
            s.put("stealth", b.flag("stealth"));
        }
        if (b.containsKey("travelPref")) {
            if (b.get("travelPref") == null) s.remove("travelPref");
            else {
                if (!plans.of(me.id()).svip()) throw new ApiException(403, "need_svip", "切换城市是 SVIP 权益");
                ApiException.check(cfg.strings("openPrefs").contains(b.get("travelPref")), "这个地区还没有开放");
                s.put("travelPref", b.get("travelPref"));
            }
        }
        if (b.has("notify")) {
            Map<String, Object> n = Json.map("match", true, "mm", true, "promo", false, "preview", false);
            if (s.get("notify") instanceof Map<?, ?> old) old.forEach((k, v) -> n.put((String) k, v));
            b.obj("notify").forEach((k, v) -> { if (n.containsKey(k)) n.put(k, Boolean.TRUE.equals(v)); });
            s.put("notify", n);
        }
        db.exec("update users set settings=? where id=?", Json.str(s), me.id());
        return settings(new Member(db.one("select * from users where id=?", me.id())));
    }

    // ---- 隐藏公司
    @GetMapping("/settings/companies")
    public Object companies(Member me) {
        return db.list("select company_key,name_enc from hidden_companies where user_id=? order by created_at", me.id()).stream().map(r -> Json.map("key", r.str("companyKey"), "name", crypto.dec(r.str("nameEnc")))).toList();
    }
    @PostMapping("/settings/companies")
    public Object addCompany(Member me, @RequestBody Body b) {
        String n = b.text("name", "公司名", 60, true), k = profile.companyKey(n);
        ApiException.check(k != null, "请填写公司名");
        ApiException.check(db.num("select count(*) from hidden_companies where user_id=?", me.id()) < 10, "最多填写 10 家公司");
        db.exec("insert ignore into hidden_companies(user_id,company_key,name_enc,created_at) values(?,?,?,?)", me.id(), k, crypto.enc(n), clock.now());
        return companies(me);
    }
    @DeleteMapping("/settings/companies/{key}")
    public Object delCompany(Member me, @PathVariable String key) {
        db.exec("delete from hidden_companies where user_id=? and company_key=?", me.id(), key);
        return companies(me);
    }

    // ---- 绑定备用联系方式（收据和提醒发到邮箱）
    @PostMapping("/contact/otp")
    public Object contactOtp(Member me, @RequestBody Body b, jakarta.servlet.http.HttpServletRequest q, jakarta.servlet.http.HttpServletResponse s) {
        return otp.issue(b.oneOf("channel", "sms", "email"), b.text("target", "联系方式", 200, true), "bind", sessions.device(q, s));
    }
    @PostMapping("/contact")
    public Object bind(Member me, @RequestBody Body b, jakarta.servlet.http.HttpServletRequest q, jakarta.servlet.http.HttpServletResponse s) {
        String ch = b.oneOf("channel", "sms", "email");
        String t = otp.verify(ch, b.text("target", "联系方式", 200, true), "bind", b.text("code", "验证码", 6, true), sessions.device(q, s));
        String col = ch.equals("sms") ? "phone" : "email", h = otp.hash(ch, t);
        if (db.exists("select 1 from users where " + col + "_hash=? and id<>?", h, me.id()) || db.exists("select 1 from blocklist where kind=? and hash=? and (until_at is null or until_at>?)", col, h, clock.now()))
            throw ApiException.conflict("这个" + (ch.equals("sms") ? "手机号" : "邮箱") + "不能使用，请换一个");
        db.exec("update users set " + col + "_enc=?, " + col + "_hash=? where id=?", crypto.enc(t), h, me.id());
        return Json.map("ok", true);
    }

    // ---- 暂停、注销、申诉
    @PostMapping("/account/pause")
    public Object pause(Member me, @RequestBody Body b) {
        db.exec("update users set paused=? where id=?", b.flag("paused"), me.id());
        return Json.map("paused", b.flag("paused"));
    }
    @GetMapping("/account/delete-check")
    public Object deleteCheck(Member me) { return accounts.deleteBlockers(me.id()); }
    @PostMapping("/account/delete-otp")
    public Object deleteOtp(Member me, jakarta.servlet.http.HttpServletRequest q, jakarta.servlet.http.HttpServletResponse s) {
        boolean sms = me.r.has("phoneEnc");
        return otp.issue(sms ? "sms" : "email", crypto.dec(me.r.str(sms ? "phoneEnc" : "emailEnc")), "delete", sessions.device(q, s));
    }
    @PostMapping("/account/delete")
    public Object delete(Member me, @RequestBody Body b, jakarta.servlet.http.HttpServletRequest q, jakarta.servlet.http.HttpServletResponse s) {
        List<String> reasons = b.strings("reasons", 6);
        ApiException.check(!reasons.isEmpty() && reasons.stream().allMatch(x -> Dict.has("deleteReason", x)), "请选择注销原因");
        accounts.needNoBlockers(me.id());
        boolean sms = me.r.has("phoneEnc");
        otp.verify(sms ? "sms" : "email", crypto.dec(me.r.str(sms ? "phoneEnc" : "emailEnc")), "delete", b.text("code", "验证码", 6, true), sessions.device(q, s));
        accounts.requestDelete(me, reasons);
        sessions.close(q, s);
        return Json.map("deleteAt", clock.now().plusDays(7));
    }
    @AnyState @PostMapping("/account/restore")
    public Object restore(Member me) { accounts.restore(me); return Json.map("ok", true); }

    @AnyState(appeal = true) @PostMapping("/appeal")
    public Object appeal(Member me, @RequestBody Body b) { accounts.appeal(me.id(), b.text("text", "申诉内容", 1000, true)); return accounts.appealInfo(me.id()); }
    @GetMapping("/appeal")
    public Object appealInfo(Member me) { return Json.map("item", accounts.appealInfo(me.id())); }

    // ---- 通知
    @GetMapping("/notifications")
    public Object notices(Member me) {
        List<Row> l = db.list("select * from notifications where user_id=? order by id desc limit 100", me.id());
        db.exec("update notifications set read_at=? where user_id=? and read_at is null", clock.now(), me.id());
        return l;
    }
    @PostMapping("/push/subscribe")
    public Object subscribe(Member me, @RequestBody Body b) {
        String ep = b.text("endpoint", "推送地址", 700, true);
        // 只接受浏览器厂商的推送服务，防止服务端被引导去请求内网地址
        String host = java.net.URI.create(ep).getHost();
        ApiException.check(ep.startsWith("https://") && host != null && host.matches("(.+\\.)?(googleapis\\.com|push\\.apple\\.com|mozilla\\.com|notify\\.windows\\.com)"), "推送地址无效");
        db.exec("insert into push_subs(user_id,endpoint,endpoint_hash,p256dh,auth,created_at) values(?,?,?,?,?,?) on duplicate key update user_id=values(user_id),p256dh=values(p256dh),auth=values(auth)",
            me.id(), ep, crypto.hash("push", ep), b.text("p256dh", "密钥", 200, true), b.text("auth", "密钥", 60, true), clock.now());
        return Json.map("ok", true);
    }
    @PostMapping("/push/unsubscribe")
    public Object unsubscribe(Member me, @RequestBody Body b) {
        db.exec("delete from push_subs where user_id=? and endpoint_hash=?", me.id(), crypto.hash("push", String.valueOf(b.get("endpoint"))));
        return Json.map("ok", true);
    }

    /** 前端埋点，只接受名单里的事件。 */
    @PostMapping("/track")
    public Object track(Member me, @RequestBody Body b) {
        events.log(b.oneOf("name", "paywall_viewed", "rec_viewed", "install_prompt", "push_granted"), me.id(), me.gender());
        return Json.map("ok", true);
    }
}
