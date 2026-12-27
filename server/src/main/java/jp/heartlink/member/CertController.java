package jp.heartlink.member;

import jp.heartlink.auth.Member;
import jp.heartlink.common.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.*;

/** 资格证明（选填）：单身、学历、收入。人工核对后在资料上显示标识；图片按证件图片同样的期限删除。 */
@RestController
@RequestMapping("/api/certs")
public class CertController {
    /** 证明种类 → 资料里对应的选项、选项字典。 */
    static final Map<String, String> FIELD = Map.of("single", "marriage", "education", "education", "income", "income");
    private final Db db;
    private final AppClock clock;
    private final Storage storage;
    private final Cfg cfg;

    public CertController(Db db, AppClock clock, Storage storage, Cfg cfg) { this.db = db; this.clock = clock; this.storage = storage; this.cfg = cfg; }

    public static String docs(String kind) { return switch (kind) { case "single" -> "certSingle"; case "education" -> "certEducation"; case "income" -> "certIncome"; default -> throw ApiException.bad("参数 kind 无效"); }; }

    @GetMapping
    public Map<String, Object> mine(Member me) {
        Row p = db.one("select marriage,education,income from profiles where user_id=?", me.id());
        List<Object> l = new ArrayList<>();
        for (String k : List.of("single", "education", "income")) {
            Row c = db.one("select status,reason,doc_type,created_at,decided_at from certs where user_id=? and kind=? and status<>'canceled' order by id desc limit 1", me.id(), k);
            boolean ok = switch (k) { case "single" -> Cards.single(me.r, clock.today()); case "education" -> me.r.bool("eduVerified"); default -> me.r.bool("incomeVerified"); };
            String st = ok ? "approved" : c == null || c.str("status").equals("approved") ? "none" : c.str("status"); // 资料改过、单身证明满一年的，要重新提交
            l.add(Json.map("kind", k, "status", st, "claim", p == null ? null : p.str(FIELD.get(k)), "reason", st.equals("rejected") ? c.str("reason") : null, "until", ok && k.equals("single") ? me.r.date("singleOn").plusYears(1) : null));
        }
        return Json.map("items", l, "ready", me.r.str("ageStatus").equals("approved"), "days", cfg.i("review.idImageDays"));
    }

    @PostMapping
    public Map<String, Object> submit(Member me, @RequestParam String kind, @RequestParam String docType, @RequestParam List<MultipartFile> files, @RequestParam MultipartFile idImage) {
        ApiException.check(Dict.has(docs(kind), docType), "请选择证明的种类");
        ApiException.check(!files.isEmpty() && files.size() <= 3, "请上传 1–3 张证明的照片");
        if (!me.r.str("ageStatus").equals("approved")) throw new ApiException(403, "need_age", "请先完成年龄确认，再提交其他证明");
        String claim = db.one("select " + FIELD.get(kind) + " v from profiles where user_id=?", me.id()).str("v");
        if (claim == null) throw ApiException.conflict("请先在资料里填写这一项，再提交证明");
        long recent = db.num("select count(*) from certs where user_id=? and kind=? and status='rejected' and decided_at>?", me.id(), kind, clock.now().minusDays(1));
        if (recent >= 3) throw new ApiException(429, "review_cooldown", "连续 3 次没有通过审核，请 24 小时后再提交");
        String key = me.id() + "/" + Crypto.hex(12);
        List<String> keys = new ArrayList<>();
        List<byte[]> imgs = new ArrayList<>();
        for (MultipartFile f : files) { imgs.add(image(f)); keys.add(key + "-" + imgs.size()); }
        byte[] id = image(idImage);
        for (int i = 0; i < keys.size(); i++) storage.write(Storage.Bucket.IDS, keys.get(i), imgs.get(i));
        storage.write(Storage.Bucket.IDS, key + "-id", id);
        db.run(() -> {
            db.one("select id from users where id=? for update", me.id());
            if (db.exists("select 1 from certs where user_id=? and kind=? and status='reviewing'", me.id(), kind)) throw ApiException.conflict("已经提交过了，请等待审核结果");
            db.insert("insert into certs(user_id,kind,doc_type,claim,file_keys,id_key,status,created_at) values(?,?,?,?,?,?,'reviewing',?)", me.id(), kind, docType, claim, Json.str(keys), key + "-id", clock.now());
        });
        return Json.map("ok", true);
    }

    private static byte[] image(MultipartFile f) { return Images.jpeg(Images.fit(Images.decode(PhotoController.bytes(f)), 2200, 2200), 0.88); }

    /** 资料里的对应项改了：标识取消，在审的作废。 */
    static void reset(Db db, long userId, String kind) {
        db.exec("update users set " + (kind.equals("single") ? "single_on=null" : (kind.equals("education") ? "edu" : "income") + "_verified=0") + " where id=?", userId);
        db.exec("update certs set status='canceled' where user_id=? and kind=? and status='reviewing'", userId, kind);
    }
}
