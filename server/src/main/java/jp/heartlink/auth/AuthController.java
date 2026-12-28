package jp.heartlink.auth;

import jakarta.servlet.http.*;
import jp.heartlink.common.*;
import jp.heartlink.member.*;
import jp.heartlink.site.Site;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final Db db;
    private final AppClock clock;
    private final Crypto crypto;
    private final Otp otp;
    private final Sessions sessions;
    private final Waitlist waitlist;
    private final Events events;
    private final Site site;
    private final Invites invites;
    private final Cfg cfg;

    public AuthController(Db db, AppClock clock, Crypto crypto, Otp otp, Sessions sessions, Waitlist waitlist, Events events, Site site, Invites invites, Cfg cfg) {
        this.db = db; this.clock = clock; this.crypto = crypto; this.otp = otp; this.sessions = sessions; this.waitlist = waitlist; this.events = events; this.site = site; this.invites = invites; this.cfg = cfg;
    }

    @Open @PostMapping("/otp")
    public Map<String, Object> send(@RequestBody Body b, HttpServletRequest q, HttpServletResponse s) {
        return otp.issue(b.oneOf("channel", "sms", "email"), b.text("target", "手机号或邮箱", 200, true), "login", sessions.device(q, s));
    }

    private boolean blocked(String kind, String hash) {
        return db.exists("select 1 from blocklist where kind=? and hash=? and (until_at is null or until_at>?)", kind, hash, clock.now());
    }

    /** 同一个入口：老会员直接登录，新会员创建账号。 */
    @Open @PostMapping("/verify")
    public Map<String, Object> verify(@RequestBody Body b, HttpServletRequest q, HttpServletResponse s) {
        String ch = b.oneOf("channel", "sms", "email"), dev = sessions.device(q, s);
        String t = otp.verify(ch, b.text("target", "手机号或邮箱", 200, true), "login", b.text("code", "验证码", 6, true), dev);
        String h = otp.hash(ch, t), kind = ch.equals("sms") ? "phone" : "email";
        LocalDateTime now = clock.now();
        Row u = db.one("select id, status, gender from users where " + kind + "_hash=?", h);
        if (u != null) {
            long id = u.lng("id");
            String st = u.str("status");
            if (st.equals("disabled")) throw new ApiException(403, "disabled", "账号已停用，如有疑问请联系客服");
            if (st.equals("banned")) {
                sessions.open(id, "appeal", dev, s);
                return Json.map("state", "banned");
            }
            db.exec("update users set last_active_at=?, open_count=open_count+1 where id=?", now, id);
            sessions.open(id, "full", dev, s);
            events.log("login", id, u.str("gender"));
            return Json.map("state", st);
        }
        // 封禁名单、注销 30 天内：只提示“无法注册”，不说明具体规则
        if (blocked(kind, h) || blocked("device", dev)) throw new ApiException(403, "cannot_register", "无法注册");
        long id = db.insert("insert into users(member_no," + kind + "_enc," + kind + "_hash,status,settings,filters,created_at,last_active_at,open_count) values(?,?,?,'onboarding','{}','{}',?,?,1)",
            Crypto.hex(8), crypto.enc(t), h, now, now);
        db.exec("update users set member_no=? where id=?", "M-" + (10000 + id), id);
        sessions.open(id, "full", dev, s);
        events.log("otp_verified", id, null, "channel", ch, "from", site.origin(b.text("from", "来源页面", 120, false)));
        return Json.map("state", "new");
    }

    /** 三项声明 + 性别、出生日期、居住地。提交后性别和出生日期不能自行修改。 */
    @PostMapping("/register")
    public Map<String, Object> register(Member me, @RequestBody Body b) {
        if (me.gender() != null) throw ApiException.conflict("性别和出生日期已提交，如有错误请联系客服");
        ApiException.check(b.flag("adult") && b.flag("single") && b.flag("resident"), "三项声明都确认后才能继续");
        String gender = b.choice("gender", "性别", "gender", true);
        LocalDate birth = b.date("birthDate", "出生日期");
        int age = AppClock.age(birth, clock.today());
        if (age < 18) throw new ApiException(403, "under_age", "HeartLink 只面向年满 18 岁的用户，暂时不能注册");
        ApiException.check(age <= 80, "请填写正确的出生日期");
        String pref = b.text("pref", "居住地", 20, true), city = b.text("city", "区市", 40, false);
        ApiException.check(Dict.prefs().containsKey(pref), "居住地无效");
        var cities = Dict.prefs().get(pref);
        ApiException.check(cities.isEmpty() || cities.contains(city), "请选择区市");
        LocalDateTime now = clock.now();
        String wait = waitlist.reason(gender, pref), invite = Invites.clean(b.text("invite", "邀请码", 24, false));
        ApiException.check(invite != null || !cfg.b("invite.required"), "现在是邀请制内测，请填写邀请码");
        db.run(() -> {
            if (invite != null) invites.use(me.id(), invite);
            db.exec("update users set gender=?,birth_date=?,pref=?,city=?,declaration=?,status=?,waitlist_reason=?,waitlisted_at=? where id=?",
                gender, birth, pref, cities.isEmpty() ? null : city, Json.str(Json.map("adult", true, "single", true, "resident", true, "at", now)),
                wait == null ? "onboarding" : "waitlist", wait, wait == null ? null : now, me.id());
            db.exec("insert into profiles(user_id,draft,tags,hidden_fields,ideal_prefs,updated_at) values(?,'{}','[]','[]','[]',?)", me.id(), now);
        });
        events.log("registered", me.id(), gender, "waitlist", wait);
        return wait == null ? Json.map("state", "onboarding") : Json.map("state", "waitlist", "waitlist", waitlist.info(me.id()));
    }

    /** 候补会员收到开放通知后继续注册。 */
    @AnyState @PostMapping("/resume")
    public Map<String, Object> resume(Member me) {
        if (!me.status().equals("waitlist") || !me.r.has("waitlistInvitedAt")) throw ApiException.conflict("名额还没有开放，开放后会通知你");
        db.exec("update users set status='onboarding',waitlist_reason=null where id=?", me.id());
        return Json.map("state", "onboarding");
    }

    @AnyState(appeal = true) @PostMapping("/logout")
    public Map<String, Object> logout(HttpServletRequest q, HttpServletResponse s) {
        sessions.close(q, s);
        return Json.map("ok", true);
    }
}
