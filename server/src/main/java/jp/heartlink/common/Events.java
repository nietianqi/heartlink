package jp.heartlink.common;

import org.springframework.stereotype.Component;

/** 埋点：只记录会员号和必要属性，不记录消息正文和证件信息。 */
@Component
public class Events {
    private final Db db;
    private final AppClock clock;
    public Events(Db db, AppClock clock) { this.db = db; this.clock = clock; }

    public void log(String name, Long userId, String gender, Object... props) {
        db.exec("insert into events(name,user_id,gender,props,created_at) values(?,?,?,?,?)", name, userId, gender, Json.str(Json.map(props)), clock.now());
    }
}
