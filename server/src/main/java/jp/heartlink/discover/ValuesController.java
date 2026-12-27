package jp.heartlink.discover;

import jp.heartlink.auth.Member;
import jp.heartlink.common.*;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** 价值观问答（选填）：回答不直接给别人看，只用来算合拍度和提示共同点。 */
@RestController
@RequestMapping("/api/values")
public class ValuesController {
    private final Db db;
    public ValuesController(Db db) { this.db = db; }

    @GetMapping
    public Map<String, Object> mine(Member me) {
        ApiException.check(me.gender() != null, "请先完成注册");
        Map<String, Object> a = db.one("select answers from profiles where user_id=?", me.id()).obj("answers");
        return Json.map("items", Values.all().stream().map(q -> Json.map("id", q.id(), "q", q.q(), "options", q.o().entrySet().stream().map(e -> Json.map("k", e.getKey(), "label", e.getValue())).toList(), "answer", a.get(q.id()))).toList(),
            "done", Values.all().stream().filter(q -> a.get(q.id()) != null).count(), "min", Values.MIN);
    }

    /** 逐题保存；a 为空表示清除这题的回答。 */
    @PutMapping
    public Map<String, Object> save(Member me, @RequestBody Body b) {
        ApiException.check(me.gender() != null, "请先完成注册");
        String id = String.valueOf(b.get("id")), v = b.get("a") == null ? null : b.get("a").toString();
        ApiException.check(Values.all().stream().anyMatch(q -> q.id().equals(id)) && (v == null || Values.valid(id, v)), "选项无效");
        db.run(() -> {
            Map<String, Object> a = db.one("select answers from profiles where user_id=? for update", me.id()).obj("answers");
            if (v == null) a.remove(id); else a.put(id, v);
            db.exec("update profiles set answers=? where user_id=?", a.isEmpty() ? null : Json.str(a), me.id());
        });
        return mine(me);
    }
}
