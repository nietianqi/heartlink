package jp.heartlink.admin;

import jp.heartlink.common.*;
import jp.heartlink.member.*;
import jp.heartlink.notify.Notifier;
import jp.heartlink.safety.SafetyService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

/** B01 资料、照片、证件审核；B02 举报处理。 */
@RestController
@RequestMapping("/admin-api")
@Role(Role.REVIEWER)
public class ReviewController {
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Crypto crypto;
    private final Storage storage;
    private final Notifier notifier;
    private final Events events;
    private final MemberState state;
    private final SafetyService safety;
    private final Audit audit;

    public ReviewController(Db db, AppClock clock, Cfg cfg, Crypto crypto, Storage storage, Notifier notifier, Events events, MemberState state, SafetyService safety, Audit audit) {
        this.db = db; this.clock = clock; this.cfg = cfg; this.crypto = crypto; this.storage = storage; this.notifier = notifier; this.events = events; this.state = state; this.safety = safety; this.audit = audit;
    }

    private Map<String, Object> user(Row u) {
        return Json.map("id", u.lng("userId"), "no", u.str("memberNo"), "gender", u.str("gender"), "age", AppClock.age(u.date("birthDate"), clock.today()), "pref", u.str("pref"), "city", u.str("city"),
            "days", Duration.between(u.time("userCreated"), clock.now()).toDays(), "ageStatus", u.str("ageStatus"), "rejects", u.i("rejects"));
    }
    private static final String USER = "u.id user_id,u.member_no,u.gender,u.birth_date,u.pref,u.city,u.created_at user_created,u.age_status,(select count(*) from reviews x where x.user_id=u.id and x.status like 'rejected%') rejects";

    @GetMapping("/reviews")
    public Object queue(@RequestParam(defaultValue = "photo") String kind) {
        LocalDateTime now = clock.now(), late = now.minusHours(kind.equals("cert") ? 72 : cfg.i("review.photoHours")); // 证明是选填的，告诉会员 3 天内审完
        Map<String, Object> stats = Json.map("photo", db.num("select count(*) from reviews where status='pending' and kind='photo'"), "profile", db.num("select count(*) from reviews where status='pending' and kind='profile'"),
            "age", db.num("select count(*) from age_checks where status='reviewing'"), "cert", db.num("select count(*) from certs c join users u on u.id=c.user_id where c.status='reviewing' and u.status='open'"), "note", db.num("select count(*) from reviews where status='pending' and kind='note'"), "late", kind.equals("cert") ? db.num("select count(*) from certs c join users u on u.id=c.user_id where c.status='reviewing' and u.status='open' and c.created_at<?", late) : db.num("select count(*) from reviews where status='pending' and created_at<?", late) + db.num("select count(*) from age_checks where status='reviewing' and created_at<?", late));
        String order = cfg.b("review.femaleFirst") ? " order by (u.gender='f') desc, r.created_at, r.id limit 200" : " order by r.created_at, r.id limit 200";
        List<Row> l = kind.equals("age")
            ? db.list("select r.id,r.created_at,r.doc_type,r.attempt,r.needs_supervisor," + USER + " from age_checks r join users u on u.id=r.user_id where r.status='reviewing'" + order)
            : kind.equals("cert") ? db.list("select r.id,r.created_at,r.kind cert_kind,r.doc_type," + USER + " from certs r join users u on u.id=r.user_id where r.status='reviewing' and u.status='open'" + order)
            : db.list("select r.id,r.created_at,r.photo_id," + USER + " from reviews r join users u on u.id=r.user_id where r.status='pending' and r.kind=? and u.status in ('open','onboarding')" + order, kind);
        return Json.map("stats", stats, "items", l.stream().map(r -> Json.map("id", r.lng("id"), "at", r.time("createdAt"), "late", r.time("createdAt").isBefore(late), "photoId", r.get("photoId"), "docType", r.get("docType"), "certKind", r.get("certKind"), "attempt", r.get("attempt"), "supervisor", r.bool("needsSupervisor"), "user", user(r))).toList());
    }

    @GetMapping("/reviews/{id}")
    public Object one(@PathVariable long id) {
        Row r = db.one("select r.*," + USER + ",p.nickname,p.occupation,p.bio,p.ideal_note,p.hometown from reviews r join users u on u.id=r.user_id join profiles p on p.user_id=u.id where r.id=?", id);
        if (r == null) throw ApiException.notFound();
        return Json.map("id", id, "kind", r.str("kind"), "status", r.str("status"), "photoId", r.get("photoId"), "payload", r.get("payload"), "checks", r.get("checks"), "at", r.time("createdAt"), "user", user(r), "reasons", cfg.strings("rejects." + r.str("kind")),
            "before", Json.map("nickname", r.get("nickname"), "occupation", r.get("occupation"), "bio", r.get("bio"), "idealNote", r.get("idealNote"), "hometown", r.get("hometown")),
            "photos", db.list("select id,status from photos where user_id=? order by pos,id", r.lng("userId")),
            "to", r.has("likeId") ? db.one("select u.member_no no, l.status, l.created_at at from likes l join users u on u.id=l.to_id where l.id=?", r.lng("likeId")) : null,
            "history", db.list("select kind,status,reasons,note,decided_at from reviews where user_id=? and status in ('approved','rejected','rejected_restrict') order by id desc limit 10", r.lng("userId")));
    }

    @GetMapping("/photos/{id}")
    public ResponseEntity<byte[]> photo(@PathVariable long id) {
        Row p = db.one("select file_key from photos where id=?", id);
        if (p == null) throw ApiException.notFound();
        return PhotoController.jpeg(storage.read(Storage.Bucket.PHOTOS, p.str("fileKey") + "-full"), 0);
    }

    @PostMapping("/reviews/{id}/decide")
    public Object decide(Staff s, @PathVariable long id, @RequestBody Body b) {
        String action = b.oneOf("action", "approve", "reject", "reject_restrict");
        List<String> reasons = b.strings("reasons", 6);
        String note = b.text("note", "说明", 300, false);
        LocalDateTime now = clock.now();
        if (!action.equals("approve")) {
            Row k = db.one("select kind from reviews where id=?", id);
            ApiException.check(k != null && !reasons.isEmpty() && reasons.stream().allMatch(x -> x.equals("other") || cfg.strings("rejects." + k.str("kind")).contains(x)), "请选择驳回原因");
            ApiException.check(!reasons.contains("other") || note != null, "选“其他”时须填写说明");
        }
        db.run(() -> {
            Row r = db.one("select * from reviews where id=? for update", id);
            if (r == null) throw ApiException.notFound();
            if (!r.str("status").equals("pending")) throw ApiException.conflict("这张审核单已经处理过了");
            long uid = r.lng("userId");
            boolean photo = r.str("kind").equals("photo"), ok = action.equals("approve"), words = r.str("kind").equals("note");
            db.exec("update reviews set status=?,reasons=?,note=?,decided_at=?,decided_by=? where id=?", ok ? "approved" : action.equals("reject") ? "rejected" : "rejected_restrict", Json.str(reasons), note, now, s.id(), id);
            String why = String.join("、", reasons.stream().filter(x -> !x.equals("other")).toList()) + (note == null ? "" : (reasons.size() > 1 || !reasons.contains("other") ? "；" : "") + note);
            if (words) { // 超级喜欢附的一句话：通过后对方才能看到，没通过不影响这次超级喜欢
                db.exec("update likes set note_status=? where id=?", ok ? "approved" : "rejected", r.lng("likeId"));
                Row k = db.one("select l.to_id,p.nickname from likes l join profiles p on p.user_id=l.from_id where l.id=? and l.status='active' and l.expires_at>?", r.lng("likeId"), now);
                if (!ok) notifier.send(uid, "note_reject", "/likes?tab=sent", "reason", why);
                else if (k != null) notifier.send(k.lng("toId"), "super_note", "/likes");
                if (action.equals("reject_restrict")) safety.systemRestrict(uid, "附言审核发现严重违规：" + why);
                return;
            }
            if (photo) {
                db.exec("update photos set status=?,reasons=?,note=? where id=?", ok ? "approved" : "rejected", Json.str(reasons), note, r.lng("photoId"));
                if (ok) events.log("photo_approved", uid, null);
            } else if (ok) {
                Map<String, Object> d = r.obj("payload");
                db.exec("update profiles set nickname=?,occupation=?,bio=?,ideal_note=?,hometown=? where user_id=?", d.get("nickname"), d.get("occupation"), d.get("bio"), d.get("idealNote"), d.get("hometown"), uid);
            }
            String before = db.one("select profile_status from users where id=?", uid).str("profileStatus");
            state.refresh(uid);
            String after = db.one("select profile_status from users where id=?", uid).str("profileStatus");
            // 首次全部通过时只发一条“资料已通过”，不再逐张发
            if (ok) {
                if (after.equals("approved") && !before.equals("approved")) notifier.send(uid, "profile_ok", "/");
                else if (before.equals("approved")) notifier.send(uid, photo ? "photo_ok" : "profile_ok", "/me");
            } else notifier.send(uid, photo ? "photo_reject" : "profile_reject", "/progress", "reason", why);
            if (action.equals("reject_restrict")) safety.systemRestrict(uid, "资料审核发现严重违规：" + why);
        });
        audit.log(s, "审核" + (action.equals("approve") ? "通过" : action.equals("reject") ? "驳回" : "驳回并限制"), "review#" + id, "reasons", reasons, "note", note);
        return Json.map("ok", true);
    }

    // ---------------------------------------------------------------- 证件
    @GetMapping("/age-checks/{id}")
    public Object age(Staff s, @PathVariable long id) {
        Row r = db.one("select r.*," + USER + " from age_checks r join users u on u.id=r.user_id where r.id=?", id);
        if (r == null) throw ApiException.notFound();
        audit.log(s, "查看证件", r.str("memberNo"), "check", id);
        return Json.map("id", id, "docType", r.str("docType"), "attempt", r.i("attempt"), "supervisor", r.bool("needsSupervisor"), "status", r.str("status"), "at", r.time("createdAt"), "user", user(r), "declaredBirth", r.date("birthDate"), "images", !r.has("imagesDeletedAt"), "reasons", cfg.strings("rejects.age"),
            "photos", db.list("select id,status from photos where user_id=? order by pos,id", r.lng("userId")));
    }

    @GetMapping("/age-checks/{id}/{side}")
    public ResponseEntity<byte[]> ageImage(Staff s, @PathVariable long id, @PathVariable String side) {
        ApiException.check(Set.of("front", "selfie").contains(side), "参数无效");
        Row r = db.one("select front_key,selfie_key,status,images_deleted_at from age_checks where id=?", id);
        // 只能在审核任务中查看；处理完就看不到了
        if (r == null || r.has("imagesDeletedAt") || !r.str("status").equals("reviewing")) throw ApiException.notFound();
        return PhotoController.jpeg(storage.read(Storage.Bucket.IDS, r.str(side + "Key")), 0);
    }

    @PostMapping("/age-checks/{id}/decide")
    public Object ageDecide(Staff s, @PathVariable long id, @RequestBody Body b) {
        String action = b.oneOf("action", "approve", "resubmit", "fail");
        String reason = b.text("reason", "原因", 300, !action.equals("approve"));
        LocalDate birth = action.equals("resubmit") ? null : b.date("birthOnDoc", "证件上的出生日期");
        LocalDate expiry = b.has("docExpiry") ? b.date("docExpiry", "证件有效期") : null;
        String docNo = b.text("docNo", "证件号码", 40, !action.equals("resubmit"));
        String docHash = docNo == null ? null : crypto.hash("doc", docNo.toUpperCase().replaceAll("[^A-Z0-9]", ""));
        LocalDateTime now = clock.now();
        db.run(() -> {
            Row r = db.one("select a.*, u.birth_date, u.status user_status from age_checks a join users u on u.id=a.user_id where a.id=? for update", id);
            if (r == null) throw ApiException.notFound();
            if (!r.str("status").equals("reviewing")) throw ApiException.conflict("这张审核单已经处理过了");
            if (r.bool("needsSupervisor") && !s.lead() && !s.admin()) throw ApiException.forbidden("第 4 次及以后的提交须由审核主管处理");
            long uid = r.lng("userId");
            if (action.equals("approve")) {
                if (AppClock.age(birth, clock.today()) < 18) throw ApiException.conflict("按证件上的出生日期未满 18 岁，不能通过");
                if (expiry != null && expiry.isBefore(clock.today())) throw ApiException.conflict("证件已过期，请选“需补件”");
                if (db.exists("select 1 from blocklist where kind='doc' and hash=?", docHash)) throw ApiException.conflict("这张证件已被禁止使用，请选“未通过”");
                if (db.exists("select 1 from age_checks where doc_hash=? and user_id<>? and status='approved'", docHash, uid)) throw ApiException.conflict("这张证件已用于其他账号，请选“未通过”");
            }
            db.exec("update age_checks set status=?,reason=?,birth_on_doc=?,doc_expiry=?,doc_hash=?,live_match=?,decided_at=?,decided_by=? where id=?",
                action.equals("approve") ? "approved" : action.equals("fail") ? "failed" : "resubmit", reason, birth, expiry, docHash, b.flag("liveMatch"), now, s.id(), id);
            switch (action) {
                case "approve" -> {
                    // 出生日期以证件为准
                    db.exec("update users set age_status='approved', live_verified=?, birth_date=? where id=?", b.flag("liveMatch"), birth, uid);
                    events.log("age_verified", uid, null);
                    notifier.send(uid, "age_ok", "/");
                    state.refresh(uid);
                }
                case "resubmit" -> {
                    db.exec("update users set age_status='resubmit' where id=?", uid);
                    notifier.send(uid, "age_resubmit", "/age", "reason", reason);
                }
                default -> {
                    db.exec("insert into blocklist(kind,hash,reason,created_at) values('doc',?,'age',?)", docHash, now);
                    db.exec("update users set age_status='failed', status='disabled', verified_at=null where id=?", uid);
                    db.exec("delete from sessions where user_id=?", uid);
                    notifier.send(uid, "age_failed", null);
                }
            }
        });
        audit.log(s, "证件审核" + (action.equals("approve") ? "通过" : action.equals("fail") ? "未通过" : "需补件"), "age#" + id, "reason", reason);
        return Json.map("ok", true);
    }

    // ---------------------------------------------------------------- 举报
    @GetMapping("/reports")
    public Object reports(@RequestParam(defaultValue = "open") String tab) {
        String where = switch (tab) { case "appeal" -> "r.status='appealing'"; case "closed" -> "r.status in ('closed','appeal_closed')"; default -> "r.status in ('open','working')"; };
        return Json.map("counts", Json.map("open", db.num("select count(*) from reports where status in ('open','working')"), "appeal", db.num("select count(*) from reports where status='appealing'")),
            "items", db.list("select r.id,r.no,r.source,r.reason,r.risk,r.status,r.target_no,r.created_at,r.due_at,r.decision,r.decided_at,r.appeal_at from reports r where " + where + " order by " + (tab.equals("closed") ? "r.decided_at desc" : "(r.risk='high') desc, r.created_at") + " limit 200"));
    }

    @GetMapping("/reports/{id}")
    public Object report(Staff s, @PathVariable long id) {
        Row r = db.one("select r.*, a.member_no reporter_no, d.name decided_name, e.name appeal_name from reports r left join users a on a.id=r.reporter_id left join staff d on d.id=r.decided_by left join staff e on e.id=r.appeal_by where r.id=?", id);
        if (r == null) throw ApiException.notFound();
        if (r.str("status").equals("open")) db.exec("update reports set status='working', handler_id=? where id=? and status='open'", s.id(), id);
        Row u = db.one("select u.*, p.nickname from users u left join profiles p on p.user_id=u.id where u.id=?", r.lng("targetId"));
        audit.log(s, "查看举报", r.str("no"));
        LocalDateTime now = clock.now();
        Map<String, Object> out = new LinkedHashMap<>(r.without("excerptEnc"));
        Row full = db.one("select excerpt_enc from reports where id=?", id);
        out.put("excerpt", full.has("excerptEnc") ? Json.parse(crypto.dec(full.str("excerptEnc"))) : List.of());
        out.put("target", u == null ? null : Json.map("id", u.lng("id"), "no", u.str("memberNo"), "nickname", u.str("nickname"), "gender", u.str("gender"), "age", AppClock.age(u.date("birthDate"), clock.today()), "days", Duration.between(u.time("createdAt"), now).toDays(),
            "verified", u.has("verifiedAt"), "status", u.str("status"), "restrict", u.i("restrictLevel"), "photos", db.ids("select id from photos where user_id=? order by pos", u.lng("id"))));
        out.put("riskHits", db.num("select count(*) from risk_hits where user_id=? and created_at>?", r.lng("targetId"), now.minusDays(7)));
        out.put("history", db.list("select no,reason,status,decision,created_at from reports where target_id=? and id<>? order by id desc limit 20", r.lng("targetId"), id));
        return out;
    }

    @GetMapping("/reports/{id}/shots/{n}")
    public ResponseEntity<byte[]> shot(@PathVariable long id, @PathVariable int n) {
        Row r = db.one("select screenshots from reports where id=?", id);
        if (r == null || n < 0 || n >= r.strings("screenshots").size()) throw ApiException.notFound();
        return PhotoController.jpeg(storage.read(Storage.Bucket.REPORTS, r.strings("screenshots").get(n)), 0);
    }

    @PostMapping("/reports/{id}/decide")
    public Object reportDecide(Staff s, @PathVariable long id, @RequestBody Body b) {
        String d = b.oneOf("decision", "dismiss", "warn", "restrict", "ban"), note = b.text("note", "处理说明", 1000, true);
        safety.decide(id, s.id(), d, note, b.flag("blockIds"), b.flag("notifyPeers"));
        audit.log(s, "举报处理：" + Map.of("dismiss", "不成立", "warn", "警告", "restrict", "限制 7 天", "ban", "封禁").get(d), "report#" + id, "note", note, "blockIds", b.flag("blockIds"), "notifyPeers", b.flag("notifyPeers"));
        return Json.map("ok", true);
    }

    @PostMapping("/reports/{id}/appeal")
    public Object appeal(Staff s, @PathVariable long id, @RequestBody Body b) {
        String r = b.oneOf("result", "uphold", "revoke"), note = b.text("note", "复核说明", 1000, true);
        safety.decideAppeal(id, s.id(), r, note);
        audit.log(s, "申诉复核：" + (r.equals("revoke") ? "撤销原处理" : "维持原处理"), "report#" + id, "note", note);
        return Json.map("ok", true);
    }
}
