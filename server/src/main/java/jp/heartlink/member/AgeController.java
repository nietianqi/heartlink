package jp.heartlink.member;

import jp.heartlink.auth.Member;
import jp.heartlink.common.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

/** 年龄确认：证件正面 + 自拍，由审核员人工核对。 */
@RestController
@RequestMapping("/api/age-check")
public class AgeController {
    private final Db db;
    private final AppClock clock;
    private final Storage storage;

    public AgeController(Db db, AppClock clock, Storage storage) { this.db = db; this.clock = clock; this.storage = storage; }

    @PostMapping
    public Map<String, Object> submit(Member me, @RequestParam String docType, @RequestParam MultipartFile front, @RequestParam MultipartFile selfie) {
        ApiException.check(Dict.has("docType", docType), "请选择证件种类");
        if (!me.status().equals("open")) throw ApiException.conflict("请先提交资料，再做年龄确认");
        if (!java.util.Set.of("none", "resubmit").contains(me.r.str("ageStatus"))) throw ApiException.conflict("已经提交过了，请等待审核结果");
        byte[] f = Images.jpeg(Images.fit(Images.decode(PhotoController.bytes(front)), 2000, 2000), 0.9), s = Images.jpeg(Images.fit(Images.decode(PhotoController.bytes(selfie)), 1400, 1400), 0.9);
        String key = me.id() + "/" + Crypto.hex(12);
        storage.write(Storage.Bucket.IDS, key + "-front", f);
        storage.write(Storage.Bucket.IDS, key + "-selfie", s);
        db.run(() -> {
            db.one("select id from users where id=? for update", me.id());
            int attempt = (int) db.num("select count(*)+1 from age_checks where user_id=?", me.id());
            if (db.exec("update users set age_status='reviewing' where id=? and age_status in ('none','resubmit')", me.id()) == 0) throw ApiException.conflict("已经提交过了，请等待审核结果");
            // 补件最多 3 次，第 4 次转给主管处理
            db.insert("insert into age_checks(user_id,doc_type,attempt,front_key,selfie_key,status,needs_supervisor,created_at) values(?,?,?,?,?,'reviewing',?,?)",
                me.id(), docType, attempt, key + "-front", key + "-selfie", attempt >= 4, clock.now());
        });
        return Json.map("ok", true);
    }
}
