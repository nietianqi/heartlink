package jp.heartlink.member;

import jp.heartlink.common.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** 根据审核结果重新计算会员状态：资料通过 + 年龄确认通过 = 认证会员。 */
@Component
public class MemberState {
    public record Verified(long userId) {}

    private final Db db;
    private final AppClock clock;
    private final Events events;
    private final ApplicationEventPublisher bus;

    public MemberState(Db db, AppClock clock, Events events, ApplicationEventPublisher bus) { this.db = db; this.clock = clock; this.events = events; this.bus = bus; }

    public void refresh(long userId) {
        Row u = db.one("select u.*, p.nickname from users u join profiles p on p.user_id=u.id where u.id=?", userId);
        if (u == null || !u.str("status").equals("open")) return;
        boolean textOk = u.has("nickname"), photoOk = db.exists("select 1 from photos where user_id=? and status='approved'", userId);
        // 首次提交时文字和照片都要通过；缺哪一项、有没有在审，决定显示“审核中”还是“已驳回”
        boolean waitText = !textOk && db.exists("select 1 from reviews where user_id=? and kind='profile' and status='pending'", userId);
        boolean waitPhoto = !photoOk && db.exists("select 1 from photos where user_id=? and status='pending'", userId);
        String st = textOk && photoOk ? "approved" : (textOk || waitText) && (photoOk || waitPhoto) ? "reviewing" : "rejected";
        db.exec("update users set profile_status=? where id=?", st, userId);
        if (st.equals("approved") && u.str("ageStatus").equals("approved") && !u.has("verifiedAt")) {
            db.exec("update users set verified_at=? where id=?", clock.now(), userId);
            events.log("verified", userId, u.str("gender"));
            bus.publishEvent(new Verified(userId));
        } else if (st.equals("approved") && !u.str("profileStatus").equals("approved")) {
            bus.publishEvent(new Verified(userId)); // 资料刚通过，先生成一批推荐供浏览
        }
    }

    public boolean nudged(Row u) { return u.i("openCount") >= 2; }
}
