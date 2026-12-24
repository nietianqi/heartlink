package jp.heartlink.common;

import jp.heartlink.auth.Open;
import org.slf4j.LoggerFactory;
import org.springframework.boot.availability.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 给负载均衡和监控用：启动完成而且数据库连得上时返回 200，否则 503。不返回任何业务信息。 */
@RestController
public class HealthController {
    private final Db db;
    private final ApplicationAvailability app;
    public HealthController(Db db, ApplicationAvailability app) { this.db = db; this.app = app; }

    @Open @GetMapping("/api/health")
    public ResponseEntity<Object> health() {
        if (app.getReadinessState() != ReadinessState.ACCEPTING_TRAFFIC) return ResponseEntity.status(503).body(Json.map("ok", false)); // 正在启动或关闭
        try {
            db.num("select 1");
            return ResponseEntity.ok(Json.map("ok", true));
        } catch (RuntimeException e) {
            LoggerFactory.getLogger(HealthController.class).error("[告警] 数据库连不上", e);
            return ResponseEntity.status(503).body(Json.map("ok", false));
        }
    }
}
