package jp.heartlink.admin;

import jp.heartlink.common.*;
import jp.heartlink.member.*;
import jp.heartlink.notify.Notifier;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

/** B01 资格证明审核：单身、学历、收入。 */
@RestController
@RequestMapping("/admin-api/certs")
@Role(Role.REVIEWER)
public class CertAdminController {
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Storage storage;
    private final Notifier notifier;
    private final Audit audit;

    public CertAdminController(Db db, AppClock clock, Cfg cfg, Storage storage, Notifier notifier, Audit audit) { this.db = db; this.clock = clock; this.cfg = cfg; this.storage = storage; this.notifier = notifier; this.audit = audit; }

    @GetMapping("/{id}")
    public Object one(Staff s, @PathVariable long id) {
        Row r = db.one("select c.*,u.member_no,u.gender,u.birth_date,u.pref,u.city,u.created_at user_created,u.age_status,u.live_verified,p.marriage,p.has_children,(select count(*) from reviews x where x.user_id=u.id and x.status like 'rejected%') rejects from certs c join users u on u.id=c.user_id join profiles p on p.user_id=u.id where c.id=?", id);
        if (r == null) throw ApiException.notFound();
        audit.log(s, "查看证明", r.str("memberNo"), "cert", id);
        String k = r.str("kind");
        return Json.map("id", id, "kind", k, "docType", r.str("docType"), "docLabel", Dict.label(CertController.docs(k), r.str("docType")), "claim", r.str("claim"),
            "claimLabel", k.equals("single") ? Dict.label("marriage", r.str("claim")) : Dict.label(k, r.str("claim")), "files", r.strings("fileKeys").size(), "images", !r.has("imagesDeletedAt"), "status", r.str("status"), "at", r.time("createdAt"), "declaredBirth", r.date("birthDate"), "reasons", cfg.strings("rejects.cert"),
            "user", Json.map("id", r.lng("userId"), "no", r.str("memberNo"), "gender", r.str("gender"), "age", AppClock.age(r.date("birthDate"), clock.today()), "pref", r.str("pref"), "city", r.str("city"), "days", Duration.between(r.time("userCreated"), clock.now()).toDays(), "ageStatus", r.str("ageStatus"), "rejects", r.i("rejects")),
            "photos", db.list("select id,status from photos where user_id=? order by pos,id", r.lng("userId")));
    }

    /** n=0 是证件，1–3 是证明。只能在审核任务中查看，处理完就看不到了。 */
    @GetMapping("/{id}/{n}")
    public ResponseEntity<byte[]> image(@PathVariable long id, @PathVariable int n) {
        Row r = db.one("select file_keys,id_key,status,images_deleted_at from certs where id=?", id);
        if (r == null || r.has("imagesDeletedAt") || !r.str("status").equals("reviewing") || n < 0 || n > r.strings("fileKeys").size()) throw ApiException.notFound();
        return PhotoController.jpeg(storage.read(Storage.Bucket.IDS, n == 0 ? r.str("idKey") : r.strings("fileKeys").get(n - 1)), 0);
    }

    @PostMapping("/{id}/decide")
    public Object decide(Staff s, @PathVariable long id, @RequestBody Body b) {
        boolean ok = b.oneOf("action", "approve", "reject").equals("approve");
        String reason = b.text("reason", "原因", 300, !ok);
        LocalDate on = ok ? b.date("issuedOn", "证明的开具日期") : null;
        LocalDateTime now = clock.now();
        db.run(() -> {
            Row r = db.one("select c.*,p.marriage,p.education,p.income from certs c join profiles p on p.user_id=c.user_id where c.id=? for update of c", id);
            if (r == null) throw ApiException.notFound();
            if (!r.str("status").equals("reviewing")) throw ApiException.conflict("这张审核单已经处理过了");
            String k = r.str("kind");
            long uid = r.lng("userId");
            if (ok) {
                if (on.isAfter(clock.today())) throw ApiException.conflict("开具日期不能晚于今天");
                if (k.equals("single") && on.isBefore(clock.today().minusMonths(3))) throw ApiException.conflict("单身证明须是最近 3 个月内开具的");
                ApiException.check(b.flag("match"), "请先确认姓名、出生日期和资料内容都一致");
                db.exec("update users set " + (k.equals("single") ? "single_on=?" : (k.equals("education") ? "edu" : "income") + "_verified=(? is not null)") + " where id=?", on, uid);
            }
            db.exec("update certs set status=?,reason=?,issued_on=?,decided_at=?,decided_by=? where id=?", ok ? "approved" : "rejected", reason, on, now, s.id(), id);
            String what = Dict.label("certKind", k);
            if (ok) notifier.send(uid, "cert_ok", "/certs", "what", what); else notifier.send(uid, "cert_reject", "/certs", "what", what, "reason", reason);
        });
        audit.log(s, "证明审核" + (ok ? "通过" : "没有通过"), "cert#" + id, "reason", reason);
        return Json.map("ok", true);
    }
}
