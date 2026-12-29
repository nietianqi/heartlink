package jp.heartlink.auth;

import jp.heartlink.common.ApiException;
import jp.heartlink.common.Row;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** 当前登录的会员（users 表的一行）。 */
public class Member {
    public final Row r;
    public Member(Row r) { this.r = r; }

    public long id() { return r.lng("id"); }
    public String no() { return r.str("memberNo"); }
    public String status() { return r.str("status"); }
    public String gender() { return r.str("gender"); }
    public LocalDate birthDate() { return r.date("birthDate"); }
    public boolean verified() { return "open".equals(status()) && r.has("verifiedAt"); }
    public boolean profileOk() { return "open".equals(status()) && "approved".equals(r.str("profileStatus")); }
    public boolean paused() { return r.bool("paused"); }

    /** 正在和一位会员认真交往。 */
    public boolean steady() { return r.has("steadyMatchId"); }

    /** 会员走到哪一步，前端据此决定显示哪个页面。 */
    public String stage() {
        return switch (status()) {
            case "waitlist" -> "waitlist";
            case "onboarding" -> r.str("gender") == null ? "declare" : "onboarding";
            case "open" -> !profileOk() ? ("rejected".equals(r.str("profileStatus")) ? "rejected" : "reviewing") : !verified() ? "need_age" : "active";
            default -> status();
        };
    }

    public int restrictLevel(LocalDateTime now) {
        LocalDateTime until = r.time("restrictUntil");
        return until != null && !until.isAfter(now) ? 0 : r.i("restrictLevel");
    }

    /** 能浏览推荐：资料审核已通过。 */
    public void needBrowse() {
        if (!profileOk()) throw new ApiException(403, "need_review", "资料审核通过后才能浏览推荐");
    }

    /** 能喜欢、聊天：认证会员，且没有被限制。 */
    public void needVerified() {
        needBrowse();
        if (!verified()) throw new ApiException(403, "need_age", "按照日本法律，喜欢和聊天前须先完成年龄确认");
    }

    /** 正在认真交往的人不能再喜欢别人、请红娘牵线或参加单身活动。 */
    public void needSingle() {
        if (steady()) throw new ApiException(403, "steady", "你正在认真交往中，结束以后才能再认识别人");
    }

    public void needFree(LocalDateTime now, int blockAt) {
        if (restrictLevel(now) >= blockAt) throw new ApiException(403, "restricted", "你的账号目前受到限制，暂时不能使用这个功能", "until", r.time("restrictUntil"), "reason", r.str("restrictReason"));
    }
}
