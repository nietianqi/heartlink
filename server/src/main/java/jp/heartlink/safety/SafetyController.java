package jp.heartlink.safety;

import jp.heartlink.auth.Member;
import jp.heartlink.common.*;
import jp.heartlink.member.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.*;

@RestController
@RequestMapping("/api")
public class SafetyController {
    private final Db db;
    private final SafetyService safety;
    private final Storage storage;
    private final Cards cards;
    private final Visibility vis;

    public SafetyController(Db db, SafetyService safety, Storage storage, Cards cards, Visibility vis) { this.db = db; this.safety = safety; this.storage = storage; this.cards = cards; this.vis = vis; }

    @GetMapping("/blocks")
    public Object blocks(Member me) {
        List<Row> l = db.list("select b.to_id id, b.created_at, p.nickname name from blocks b join profiles p on p.user_id=b.to_id where b.from_id=? order by b.created_at desc", me.id());
        return l.stream().map(r -> Json.map("id", r.lng("id"), "name", r.str("name"), "at", r.time("createdAt"))).toList();
    }
    @PostMapping("/blocks") public Object block(Member me, @RequestBody Body b) { safety.block(me.id(), b.id("userId")); return Json.map("ok", true); }
    /** 取消屏蔽后不会恢复原来的配对。 */
    @DeleteMapping("/blocks/{id}") public Object unblock(Member me, @PathVariable long id) { db.exec("delete from blocks where from_id=? and to_id=?", me.id(), id); return blocks(me); }

    @PostMapping("/reports")
    public Object report(Member me, @RequestParam long targetId, @RequestParam String reason, @RequestParam(required = false) String detail, @RequestParam(defaultValue = "false") boolean block, @RequestParam(required = false) List<MultipartFile> files) {
        ApiException.check(Dict.has("reportReason", reason), "请选择举报原因");
        ApiException.check(detail == null || detail.codePointCount(0, detail.length()) <= 500, "补充说明最多 500 字");
        ApiException.check(files == null || files.size() <= 3, "截图最多 3 张");
        // 只能举报见过的人：看得到资料，或曾经配对过
        boolean met = vis.canView(me.id(), targetId) || db.exists("select 1 from matches where a_id=? and b_id=?", Math.min(me.id(), targetId), Math.max(me.id(), targetId));
        if (!met) throw ApiException.notFound();
        List<String> keys = new ArrayList<>();
        if (files != null) for (MultipartFile f : files) {
            String key = me.id() + "/" + Crypto.hex(12);
            storage.write(Storage.Bucket.REPORTS, key, Images.jpeg(Images.fit(Images.decode(PhotoController.bytes(f)), 1600, 2400), 0.85));
            keys.add(key);
        }
        safety.report(me, targetId, reason, detail == null || detail.isBlank() ? null : detail.strip(), keys, block);
        return Json.map("ok", true);
    }
}
