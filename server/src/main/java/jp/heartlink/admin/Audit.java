package jp.heartlink.admin;

import jp.heartlink.common.*;
import org.springframework.stereotype.Component;

/** 敏感操作日志：只能追加，保存 3 年。 */
@Component
public class Audit {
    private final Db db;
    private final AppClock clock;
    public Audit(Db db, AppClock clock) { this.db = db; this.clock = clock; }

    public void log(Staff s, String action, String target, Object... detail) {
        db.insert("insert into audit_logs(staff_id,staff_name,action,target,detail,ip,created_at) values(?,?,?,?,?,?,?)", s == null ? null : s.id(), s == null ? "系统" : s.name(), action, target, Json.str(Json.map(detail)), s == null ? null : s.ip(), clock.now());
    }
}
