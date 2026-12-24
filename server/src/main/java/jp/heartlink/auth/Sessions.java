package jp.heartlink.auth;

import jakarta.servlet.http.*;
import jp.heartlink.common.*;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;

@Component
public class Sessions {
    public static final String SID = "hl_sid", DID = "hl_did";
    private final Db db;
    private final AppClock clock;
    private final Crypto crypto;
    private final AppProps props;

    public Sessions(Db db, AppClock clock, Crypto crypto, AppProps props) { this.db = db; this.clock = clock; this.crypto = crypto; this.props = props; }

    public static String cookie(HttpServletRequest q, String name) {
        if (q.getCookies() != null) for (Cookie c : q.getCookies()) if (c.getName().equals(name) && !c.getValue().isBlank()) return c.getValue();
        return null;
    }

    private void set(HttpServletResponse s, String name, String value, Duration age) {
        s.addHeader("Set-Cookie", ResponseCookie.from(name, value).httpOnly(true).secure(props.https()).sameSite("Lax").path("/").maxAge(age).build().toString());
    }

    /** 设备号：随机 cookie，只存摘要，用于限流和封禁。 */
    public String device(HttpServletRequest q, HttpServletResponse s) {
        String d = cookie(q, DID);
        if (d == null) { d = Crypto.token(); set(s, DID, d, Duration.ofDays(730)); }
        return crypto.hash("device", d);
    }

    public void open(long userId, String scope, String device, HttpServletResponse s) {
        String t = Crypto.token();
        LocalDateTime now = clock.now();
        Duration life = scope.equals("appeal") ? Duration.ofHours(1) : Duration.ofDays(60);
        db.exec("insert into sessions(token_hash,user_id,scope,device_hash,created_at,last_seen_at,expires_at) values(?,?,?,?,?,?,?)",
            crypto.hash("sid", t), userId, scope, device, now, now, now.plus(life));
        set(s, SID, t, life);
    }

    /** 返回 users 的一行，另带 scope。没有登录返回 null。 */
    public Row find(String token) {
        if (token == null) return null;
        LocalDateTime now = clock.now();
        String h = crypto.hash("sid", token);
        Row r = db.one("select u.*, s.scope, s.last_seen_at from sessions s join users u on u.id=s.user_id where s.token_hash=? and s.expires_at>?", h, now);
        if (r != null && r.time("lastSeenAt").isBefore(now.minusMinutes(5))) {
            db.exec("update sessions set last_seen_at=?, expires_at=if(scope='full',?,expires_at) where token_hash=?", now, now.plusDays(60), h);
            db.exec("update users set last_active_at=? where id=?", now, r.lng("id"));
        }
        return r;
    }

    public void close(HttpServletRequest q, HttpServletResponse s) {
        String t = cookie(q, SID);
        if (t != null) db.exec("delete from sessions where token_hash=?", crypto.hash("sid", t));
        set(s, SID, "", Duration.ZERO);
    }

    public void closeAll(long userId) { db.exec("delete from sessions where user_id=?", userId); }
}
