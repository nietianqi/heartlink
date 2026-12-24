package jp.heartlink.admin;

import jakarta.servlet.http.*;
import jp.heartlink.auth.Sessions;
import jp.heartlink.common.*;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.*;

import java.time.*;

/** 后台登录：密码 + 两步验证（TOTP）。 */
@RestController
@RequestMapping("/admin-api")
public class LoginController {
    private final Db db;
    private final AppClock clock;
    private final Crypto crypto;
    private final AppProps props;
    private final StaffInterceptor sessions;
    private final Audit audit;

    public LoginController(Db db, AppClock clock, Crypto crypto, AppProps props, StaffInterceptor sessions, Audit audit) { this.db = db; this.clock = clock; this.crypto = crypto; this.props = props; this.sessions = sessions; this.audit = audit; }

    private void cookie(HttpServletResponse s, String v, Duration age) {
        s.addHeader("Set-Cookie", ResponseCookie.from(StaffInterceptor.COOKIE, v).httpOnly(true).secure(props.adminUrl().startsWith("https://")).sameSite("Strict").path("/admin-api").maxAge(age).build().toString());
    }

    private void fail(Row s) {
        int f = s.i("fails") + 1;
        db.exec("update staff set fails=?, locked_until=? where id=?", f >= 5 ? 0 : f, f >= 5 ? clock.now().plusMinutes(30) : null, s.lng("id"));
    }

    @Role(Role.PUBLIC) @PostMapping("/login")
    public Object login(@RequestBody Body b, HttpServletResponse res) {
        Row s = db.one("select * from staff where login=? and active=1", b.text("login", "账号", 40, true));
        String pass = b.text("password", "密码", 200, true);
        if (s != null && s.has("lockedUntil") && s.time("lockedUntil").isAfter(clock.now())) throw new ApiException(429, "locked", "输错次数太多，请 30 分钟后再试");
        if (s == null || !Crypto.passOk(pass, s.str("passHash"))) {
            if (s != null) fail(s);
            throw new ApiException(401, "wrong", "账号或密码不正确");
        }
        String t = Crypto.token();
        db.exec("insert into staff_sessions(token_hash,staff_id,stage,created_at,expires_at) values(?,?,'totp',?,?)", crypto.hash("staff", t), s.lng("id"), clock.now(), clock.now().plusMinutes(10));
        cookie(res, t, Duration.ofHours(12));
        var out = Json.map("setup", !s.bool("totpReady"));
        String secret = crypto.dec(s.str("totpEnc"));
        if (secret == null) db.exec("update staff set totp_enc=? where id=?", crypto.enc(secret = Crypto.totpSecret()), s.lng("id"));
        if (!s.bool("totpReady")) { // 首次登录时绑定验证器
            out.put("secret", secret);
            out.put("qr", Images.qr("otpauth://totp/HeartLink:" + java.net.URLEncoder.encode(s.str("login"), java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20") + "?secret=" + secret + "&issuer=HeartLink"));
        }
        if (!props.prod()) out.put("devCode", Crypto.totp(secret, System.currentTimeMillis() / 1000)); // 仅开发环境
        return out;
    }

    @Role(Role.PUBLIC) @PostMapping("/totp")
    public Object totp(@RequestBody Body b, HttpServletRequest q, HttpServletResponse res) {
        Row s = sessions.session(q);
        if (s == null || !s.str("stage").equals("totp")) throw new ApiException(401, "login", "请重新登录");
        if (s.has("lockedUntil") && s.time("lockedUntil").isAfter(clock.now())) throw new ApiException(429, "locked", "输错次数太多，请 30 分钟后再试");
        if (!Crypto.totpOk(crypto.dec(s.str("totpEnc")), b.text("code", "验证码", 6, true))) { fail(s); throw new ApiException(400, "wrong", "验证码不正确"); }
        // 换新的会话编号，避免沿用密码阶段的编号
        db.exec("delete from staff_sessions where token_hash=?", crypto.hash("staff", Sessions.cookie(q, StaffInterceptor.COOKIE)));
        String t = Crypto.token();
        db.exec("insert into staff_sessions(token_hash,staff_id,stage,created_at,expires_at) values(?,?,'full',?,?)", crypto.hash("staff", t), s.lng("id"), clock.now(), clock.now().plusHours(12));
        db.exec("update staff set totp_ready=1, fails=0, locked_until=null, last_login_at=? where id=?", clock.now(), s.lng("id"));
        cookie(res, t, Duration.ofHours(12));
        audit.log(new Staff(s.lng("id"), s.str("login"), s.str("name"), s.str("role"), false, q.getRemoteAddr()), "登录", null);
        return Json.map("ok", true);
    }

    @Role(Role.PUBLIC) @PostMapping("/logout")
    public Object logout(HttpServletRequest q, HttpServletResponse res) {
        String t = Sessions.cookie(q, StaffInterceptor.COOKIE);
        if (t != null) db.exec("delete from staff_sessions where token_hash=?", crypto.hash("staff", t));
        cookie(res, "", Duration.ZERO);
        return Json.map("ok", true);
    }

    @Role(Role.ANY) @GetMapping("/me")
    public Object me(Staff s) { return Json.map("id", s.id(), "name", s.name(), "login", s.login(), "role", s.role(), "lead", s.lead(), "dev", !props.prod()); }
}
