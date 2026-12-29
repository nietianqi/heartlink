package jp.heartlink.member;

import jp.heartlink.auth.Member;
import jp.heartlink.common.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.time.Duration;
import java.util.*;

@RestController
@RequestMapping("/api/photos")
public class PhotoController {
    private final Db db;
    private final AppClock clock;
    private final Storage storage;
    private final Reviews reviews;
    private final MemberState state;
    private final Visibility vis;
    private final ProfileController profile;

    public PhotoController(Db db, AppClock clock, Storage storage, Reviews reviews, MemberState state, Visibility vis, ProfileController profile) {
        this.db = db; this.clock = clock; this.storage = storage; this.reviews = reviews; this.state = state; this.vis = vis; this.profile = profile;
    }

    public static byte[] bytes(MultipartFile f) {
        ApiException.check(f != null && !f.isEmpty(), "请选择图片");
        ApiException.check(f.getSize() <= 10 * 1024 * 1024, "图片不能超过 10 MB");
        try { return f.getBytes(); } catch (IOException e) { throw ApiException.bad("图片上传不完整，请重试"); }
    }

    @PostMapping
    public Map<String, Object> upload(Member me, @RequestParam("file") MultipartFile file) {
        reviews.checkRejects(me.id(), "photo");
        room(me.id());
        BufferedImage im = Images.decode(bytes(file));
        ApiException.check(Math.min(im.getWidth(), im.getHeight()) >= 400, "照片太小，请换一张更清晰的（短边至少 400 像素）");
        String hash = Images.phash(im);
        boolean qr = Images.hasQr(im);
        Row dup = db.one("select u.member_no from photos p join users u on u.id=p.user_id where p.user_id<>? and bit_count(cast(conv(p.phash,16,10) as unsigned) ^ cast(conv(?,16,10) as unsigned))<=4 limit 1", me.id(), hash);
        String key = store(me.id(), im);
        BufferedImage full = Images.fit(im, 1080, 1440);
        // 人脸检测需要接入识别服务，未接入前由审核员人工确认
        Map<String, Object> checks = Json.map("face", "manual", "duplicate", dup == null ? "pass" : "hit", "duplicateOf", dup == null ? null : dup.str("memberNo"), "qr", qr ? "hit" : "pass", "metadata", "pass");
        long id = db.tx(() -> {
            db.one("select id from users where id=? for update", me.id());
            room(me.id()); // 同时上传几张时，拿到锁后再数一次
            int pos = (int) db.num("select coalesce(max(pos)+1,0) from photos where user_id=?", me.id());
            long pid = db.insert("insert into photos(user_id,pos,status,file_key,phash,width,height,checks,reasons,created_at) values(?,?,?,?,?,?,?,?,?,?)",
                me.id(), pos, qr ? "rejected" : "pending", key, hash, full.getWidth(), full.getHeight(), Json.str(checks), qr ? "[\"contact\"]" : "[]", clock.now());
            reviews.submitPhoto(me.id(), pid, checks, qr);
            profile.updateCompleteness(me.id());
            state.refresh(me.id());
            return pid;
        });
        return db.one("select id,pos,status,reasons,note from photos where id=?", id);
    }

    private void room(long userId) { ApiException.check(db.num("select count(*) from photos where user_id=?", userId) < 6, "最多上传 6 张照片"); }

    /** 加水印并保存 4 种尺寸，返回文件编号。 */
    public String store(long userId, BufferedImage im) {
        String key = userId + "/" + Crypto.hex(12);
        BufferedImage full = Images.watermark(Images.fit(im, 1080, 1440), (int) userId);
        storage.write(Storage.Bucket.PHOTOS, key + "-full", Images.jpeg(full, 0.86));
        storage.write(Storage.Bucket.PHOTOS, key + "-card", Images.jpeg(Images.fit(full, 720, 960), 0.84));
        storage.write(Storage.Bucket.PHOTOS, key + "-thumb", Images.jpeg(Images.square(im, 240), 0.82));
        storage.write(Storage.Bucket.PHOTOS, key + "-blur", Images.jpeg(Images.blur(im), 0.6));
        return key;
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(Member me, @PathVariable long id) {
        Row p = db.one("select * from photos where id=? and user_id=?", id, me.id());
        if (p == null) throw ApiException.notFound();
        if (me.status().equals("open") && p.str("status").equals("approved") && db.num("select count(*) from photos where user_id=? and status='approved'", me.id()) == 1)
            throw ApiException.conflict("至少保留 1 张已通过审核的照片；请先上传新照片，通过后再删除这张");
        db.run(() -> {
            db.exec("update reviews set status='canceled' where photo_id=? and status='pending'", id);
            db.exec("delete from photos where id=?", id);
            profile.updateCompleteness(me.id());
            state.refresh(me.id());
        });
        purgeFiles(p.str("fileKey"));
        return Json.map("ok", true);
    }

    public void purgeFiles(String key) { for (String s : new String[]{"full", "card", "thumb", "blur"}) storage.delete(Storage.Bucket.PHOTOS, key + "-" + s); }

    @PutMapping("/order")
    public Map<String, Object> order(Member me, @RequestBody Body b) {
        List<?> ids = b.get("ids") instanceof List<?> l ? l : List.of();
        ApiException.check(ids.size() <= 6 && ids.stream().allMatch(Number.class::isInstance), "照片顺序无效");
        db.run(() -> { int i = 0; for (Object o : ids) db.exec("update photos set pos=? where id=? and user_id=?", i++, ((Number) o).longValue(), me.id()); });
        return Json.map("ok", true);
    }

    @GetMapping("/{id}/{size}")
    public ResponseEntity<byte[]> view(Member me, @PathVariable long id, @PathVariable String size) {
        ApiException.check(Set.of("full", "card", "thumb").contains(size), "尺寸无效");
        Row p = db.one("select user_id,status,file_key from photos where id=?", id);
        if (p == null || p.lng("userId") != me.id() && (!p.str("status").equals("approved") || !vis.canView(me.id(), p.lng("userId")))) throw ApiException.notFound();
        // 对方设置了配对后才显示其他照片：没配对时只给第一张
        if (p.lng("userId") != me.id() && Cards.photosLocked(db.one("select settings from users where id=?", p.lng("userId"))) && !vis.mutual(me.id(), p.lng("userId"))
            && db.num("select id from photos where user_id=? and status='approved' order by pos,id limit 1", p.lng("userId")) != id) throw ApiException.notFound();
        return jpeg(storage.read(Storage.Bucket.PHOTOS, p.str("fileKey") + "-" + size), 3600);
    }

    public static ResponseEntity<byte[]> jpeg(byte[] b, int seconds) {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(seconds == 0 ? CacheControl.noStore() : CacheControl.maxAge(Duration.ofSeconds(seconds)).cachePrivate()).body(b);
    }
}
