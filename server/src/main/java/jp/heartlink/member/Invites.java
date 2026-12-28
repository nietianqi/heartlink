package jp.heartlink.member;

import jp.heartlink.billing.Plans;
import jp.heartlink.common.*;
import jp.heartlink.notify.Notifier;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 邀请码：每位认证会员有一个自己的码；运营可以发内测用的码；红娘可以为定向寻偶的客户邀请站外人选。
 * 被邀请的人完成认证后，双方各得几天 VIP。
 */
@Component
public class Invites {
    /** 不用容易看错的 0 O 1 I L。 */
    private static final String ABC = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    private static final DateTimeFormatter MD = DateTimeFormatter.ofPattern("M 月 d 日");
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Plans plans;
    private final Notifier notifier;
    private final Events events;

    public Invites(Db db, AppClock clock, Cfg cfg, Plans plans, Notifier notifier, Events events) { this.db = db; this.clock = clock; this.cfg = cfg; this.plans = plans; this.notifier = notifier; this.events = events; }

    /** 一个查到的邀请码：member 是邀请人，batch 是运营或红娘发的码，两者只有一个。 */
    public record Hit(String code, Row member, Row batch) {}

    public static String clean(String code) { return code == null ? null : code.strip().toUpperCase(Locale.ROOT).replaceAll("[\\s-]", ""); }

    public String fresh(int len) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < len; i++) b.append(ABC.charAt(Crypto.random(ABC.length())));
        return b.toString();
    }

    /** 查一个码现在能不能用；不能用时说明原因。 */
    public Hit find(String raw) {
        String code = clean(raw);
        if (code == null || code.isEmpty() || code.length() > 24) throw ApiException.bad("请填写邀请码");
        Row b = db.one("select * from invite_codes where code=?", code);
        if (b != null) {
            if (!b.bool("active") || b.has("expiresAt") && !b.time("expiresAt").isAfter(clock.now())) throw ApiException.conflict("这个邀请码已经失效");
            if (b.i("used") >= b.i("maxUses")) throw ApiException.conflict("这个邀请码的名额已经用完");
            return new Hit(code, null, b);
        }
        Row u = cfg.b("invite.enabled") ? db.one("select id,member_no from users where invite_code=? and status='open' and verified_at is not null", code) : null;
        if (u == null) throw ApiException.bad("邀请码不正确，请检查后重新填写");
        if (left(u.lng("id")) <= 0) throw ApiException.conflict("这个邀请码的名额已经用完");
        return new Hit(code, u, null);
    }

    private int left(long userId) { return cfg.i("invite.perMember") - (int) db.num("select count(*) from users where invited_by=?", userId); }

    /** 注册时使用。须在事务里调用。 */
    public void use(long newUser, String raw) {
        Hit h = find(raw);
        if (h.batch != null) {
            if (db.exec("update invite_codes set used=used+1 where id=? and active=1 and used<max_uses", h.batch.lng("id")) == 0) throw ApiException.conflict("这个邀请码的名额已经用完");
        } else {
            db.one("select id from users where id=? for update", h.member.lng("id"));
            if (left(h.member.lng("id")) <= 0) throw ApiException.conflict("这个邀请码的名额已经用完");
        }
        db.exec("update users set invite_used=?, invited_by=? where id=?", h.code, h.member == null ? null : h.member.lng("id"), newUser);
        events.log("invite_used", newUser, null, "by", h.member == null ? "code" : "member");
    }

    /** 完成认证后发奖励；每位新会员只发一次。红娘邀请的人，写进那份合同的服务记录。 */
    @EventListener
    public void onVerified(MemberState.Verified e) {
        Row u = db.one("select id,member_no,invited_by,invite_used from users where id=? and verified_at is not null and invite_used is not null and invite_rewarded_at is null", e.userId());
        if (u == null || db.exec("update users set invite_rewarded_at=? where id=? and invite_rewarded_at is null", clock.now(), e.userId()) == 0) return;
        Row b = db.one("select contract_id from invite_codes where code=? and contract_id is not null", u.str("inviteUsed"));
        if (b != null) db.insert("insert into mm_logs(contract_id,body,created_at) values(?,?,?)", b.lng("contractId"), "邀请的站外人选 " + u.str("memberNo") + " 已注册并完成年龄确认，可以推荐了", clock.now());
        int days = cfg.i("invite.rewardDays");
        Row by = u.has("invitedBy") ? db.one("select id from users where id=? and status='open'", u.lng("invitedBy")) : null;
        if (by == null || days <= 0 || !cfg.b("invite.enabled")) return;
        give(by.lng("id"), days, "invite", "你邀请的朋友完成了认证");
        give(e.userId(), days, "invited", "通过朋友的邀请注册");
        events.log("invite_rewarded", e.userId(), null);
    }

    public void give(long userId, int days, String reason, String why) {
        LocalDateTime until = plans.gift(userId, days, reason, why);
        notifier.send(userId, "vip_gift", "/invite", "days", days, "why", why, "when", until != null ? "现在已经生效，用到 " + until.format(MD) + "。" : cfg.b("billing.enabled") ? "现在的会员到期后自动开始。" : "内测期间 VIP 本来就免费，正式收费后才开始计算天数。");
    }

    /** 会员自己的邀请页。第一次打开时生成邀请码。 */
    public Map<String, Object> mine(long userId) {
        Row u = db.one("select invite_code from users where id=?", userId);
        String code = u.str("inviteCode");
        for (int i = 0; code == null && i < 20; i++) {
            String c = fresh(6);
            if (!db.exists("select 1 from users where invite_code=?", c) && !db.exists("select 1 from invite_codes where code=?", c) && db.exec("update users set invite_code=? where id=? and invite_code is null", c, userId) == 1) code = c;
        }
        if (code == null) code = db.one("select invite_code from users where id=?", userId).str("inviteCode");
        Row n = db.one("select count(*) joined, coalesce(sum(verified_at is not null),0) verified, coalesce(sum(invite_rewarded_at is not null),0) rewarded from users where invited_by=?", userId);
        return Json.map("code", code, "left", Math.max(0, left(userId)), "max", cfg.i("invite.perMember"), "days", cfg.i("invite.rewardDays"), "joined", n.lng("joined"), "verified", (long) n.dbl("verified"),
            "gifts", db.list("select days,hours,reason,note,ends_at,created_at from vip_gifts where user_id=? order by id desc limit 50", userId), "waiting", plans.giftDays(userId));
    }
}
