package jp.heartlink.member;

import jp.heartlink.common.*;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.*;

/** 审核单：每次文字修改、每张照片各一张。 */
@Component
public class Reviews {
    private final Db db;
    private final AppClock clock;

    public Reviews(Db db, AppClock clock) { this.db = db; this.clock = clock; }

    /** 同一类内容连续 3 次被驳回后，24 小时内不能再提交。 */
    public void checkRejects(long userId, String kind) {
        List<Row> last = db.list("select status, decided_at from reviews where user_id=? and kind=? and status not in ('pending','canceled') order by id desc limit 3", userId, kind);
        if (last.size() == 3 && last.stream().allMatch(r -> r.str("status").startsWith("rejected")) && last.getFirst().time("decidedAt").isAfter(clock.now().minusHours(24)))
            throw new ApiException(429, "review_cooldown", "连续 3 次没有通过审核，请 24 小时后再提交", "until", last.getFirst().time("decidedAt").plusHours(24));
    }

    public void submitProfile(long userId, Map<String, Object> draft) {
        checkRejects(userId, "profile");
        db.exec("update reviews set status='canceled' where user_id=? and kind='profile' and status='pending'", userId);
        db.insert("insert into reviews(user_id,kind,payload,checks,status,reasons,created_at) values(?,'profile',?,?,'pending','[]',?)", userId, Json.str(draft), Json.str(Json.map("sensitive", "pass")), clock.now());
    }

    public long submitPhoto(long userId, long photoId, Map<String, Object> checks, boolean reject) {
        LocalDateTime now = clock.now();
        return db.insert("insert into reviews(user_id,kind,photo_id,payload,checks,status,reasons,auto,created_at,decided_at) values(?,'photo',?,'{}',?,?,?,?,?,?)",
            userId, photoId, Json.str(checks), reject ? "rejected" : "pending", reject ? "[\"contact\"]" : "[]", reject, now, reject ? now : null);
    }
}
