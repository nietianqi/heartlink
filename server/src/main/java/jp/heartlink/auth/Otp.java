package jp.heartlink.auth;

import jp.heartlink.common.*;
import jp.heartlink.notify.Notifier;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;

/** 验证码：6 位、5 分钟有效、60 秒后可重发、每天最多 10 次；连续错 5 次锁 30 分钟。 */
@Component
public class Otp {
    private final Db db;
    private final AppClock clock;
    private final Crypto crypto;
    private final Notifier notifier;
    private final AppProps props;

    public Otp(Db db, AppClock clock, Crypto crypto, Notifier notifier, AppProps props) { this.db = db; this.clock = clock; this.crypto = crypto; this.notifier = notifier; this.props = props; }

    /** 归一化联系方式：手机号统一为 +81 开头，只接受日本手机号。 */
    public static String normalize(String channel, String target) {
        String t = target == null ? "" : target.strip();
        if (channel.equals("sms")) {
            String d = t.replaceAll("[\\s\\-()－ー]", "");
            if (d.startsWith("+81")) d = "0" + d.substring(3).replaceFirst("^0", "");
            ApiException.check(d.matches("0[789]0\\d{8}"), "请输入日本手机号（070、080 或 090 开头，共 11 位）");
            return "+81" + d.substring(1);
        }
        t = t.toLowerCase();
        ApiException.check(t.length() <= 200 && t.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s.]{2,}"), "请输入正确的邮箱地址");
        return t;
    }

    public static String mask(String channel, String t) {
        if (channel.equals("sms")) return "+81 " + t.substring(3, 5) + "-****-" + t.substring(9);
        int at = t.indexOf('@');
        return t.charAt(0) + "***" + t.substring(at);
    }

    public String hash(String channel, String target) { return crypto.hash(channel.equals("sms") ? "phone" : "email", target); }

    private void checkLock(String h, LocalDateTime now) {
        Row l = db.one("select * from otp_locks where target_hash=?", h);
        if (l != null && l.has("lockedUntil") && l.time("lockedUntil").isAfter(now))
            throw new ApiException(429, "locked", "验证码输错次数太多，请在 30 分钟后再试", "until", l.time("lockedUntil"));
    }

    private void checkDevice(String device, LocalDateTime now) {
        if (db.num("select count(*) from otp_attempts where device_hash=? and created_at>?", device, now.minusHours(1)) >= 20)
            throw new ApiException(429, "rate_limited", "尝试次数太多，请 1 小时后再试");
        db.insert("insert into otp_attempts(device_hash,created_at) values(?,?)", device, now);
    }

    public Map<String, Object> issue(String channel, String rawTarget, String purpose, String device) {
        String t = normalize(channel, rawTarget), h = hash(channel, t);
        LocalDateTime now = clock.now();
        checkLock(h, now);
        Row last = db.one("select created_at from otps where target_hash=? order by id desc limit 1", h);
        if (last != null && last.time("createdAt").plusSeconds(60).isAfter(now)) {
            long wait = Duration.between(now, last.time("createdAt").plusSeconds(60)).toSeconds() + 1;
            throw new ApiException(429, "too_soon", "刚发送过验证码，请 " + wait + " 秒后再试", "wait", wait);
        }
        if (db.num("select count(*) from otps where target_hash=? and created_at>=?", h, now.toLocalDate().atStartOfDay()) >= 10)
            throw new ApiException(429, "daily_limit", "今天发送验证码的次数已用完，请明天再试或改用" + (channel.equals("sms") ? "邮箱" : "手机号"));
        checkDevice(device, now);
        String code = Crypto.digits(6);
        db.insert("insert into otps(target_hash,channel,purpose,code_hash,created_at,expires_at) values(?,?,?,?,?,?)", h, channel, purpose, crypto.hash("otp", h + code), now, now.plusMinutes(5));
        notifier.queue(channel, null, crypto.enc(t), "otp", Lang.t("【HeartLink】验证码"), Lang.t("【HeartLink】验证码 " + code + "，5 分钟内有效。请勿告诉他人。"), null, now);
        Map<String, Object> out = Json.map("masked", mask(channel, t), "expiresIn", 300, "resendIn", 60);
        if (!props.prod()) out.put("devCode", code); // 只在开发环境返回，生产环境不会出现
        return out;
    }

    /** 校验通过返回归一化后的联系方式。 */
    public String verify(String channel, String rawTarget, String purpose, String code, String device) {
        String t = normalize(channel, rawTarget), h = hash(channel, t);
        LocalDateTime now = clock.now();
        checkLock(h, now);
        checkDevice(device, now);
        Row o = db.one("select * from otps where target_hash=? and purpose=? and used_at is null and expires_at>? order by id desc limit 1", h, purpose, now);
        if (o != null && code != null && o.str("codeHash").equals(crypto.hash("otp", h + code))
            && db.exec("update otps set used_at=? where id=? and used_at is null", now, o.lng("id")) == 1) {
            db.exec("delete from otp_locks where target_hash=?", h);
            return t;
        }
        db.exec("insert into otp_locks(target_hash,fails) values(?,1) on duplicate key update fails=if(locked_until is not null and locked_until<=?,1,fails+1), locked_until=if(locked_until<=?,null,locked_until)", h, now, now);
        int fails = (int) db.num("select fails from otp_locks where target_hash=?", h);
        if (fails >= 5) {
            db.exec("update otp_locks set locked_until=? where target_hash=?", now.plusMinutes(30), h);
            throw new ApiException(429, "locked", "验证码连续输错 5 次，30 分钟内不能再试", "until", now.plusMinutes(30));
        }
        throw new ApiException(400, "wrong_code", o == null ? "验证码已过期，请重新发送" : "验证码不正确，还可以试 " + (5 - fails) + " 次", "left", 5 - fails);
    }
}
