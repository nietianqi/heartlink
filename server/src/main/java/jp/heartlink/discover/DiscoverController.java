package jp.heartlink.discover;

import jp.heartlink.auth.Member;
import jp.heartlink.billing.Plans;
import jp.heartlink.chat.Steady;
import jp.heartlink.common.*;
import jp.heartlink.matchmaker.Singles;
import jp.heartlink.member.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api")
public class DiscoverController {
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Plans plans;
    private final RecService recs;
    private final LikeService likes;
    private final Cards cards;
    private final Visibility vis;
    private final Storage storage;
    private final Singles singles;
    private final Steady steady;

    public DiscoverController(Db db, AppClock clock, Cfg cfg, Plans plans, RecService recs, LikeService likes, Cards cards, Visibility vis, Storage storage, Singles singles, Steady steady) {
        this.db = db; this.clock = clock; this.cfg = cfg; this.plans = plans; this.recs = recs; this.likes = likes; this.cards = cards; this.vis = vis; this.storage = storage; this.singles = singles; this.steady = steady;
    }

    @GetMapping("/recs")
    public Map<String, Object> today(Member me) {
        me.needBrowse();
        Map<String, Object> with = steady.current(me); // 正在认真交往：不推荐别人
        if (with != null) return Json.map("steady", with, "cards", List.of(), "left", 0, "total", 0, "canUndo", false, "plan", plans.summary(me.id()), "verified", me.verified(), "tier", plans.of(me.id()).tier());
        recs.ensure(me.id());
        LocalDate day = clock.appDay();
        List<Row> all = db.list("select r.target_id,r.kind,r.state,r.likes_you,(select is_super from likes l where l.from_id=r.target_id and l.to_id=r.user_id and l.status='active' and l.expires_at>? limit 1) liked,"
            + "(select l.note from likes l where l.from_id=r.target_id and l.to_id=r.user_id and l.status='active' and l.expires_at>? and l.note_status='approved' limit 1) note"
            + " from recs r join users u on u.id=r.target_id where r.user_id=? and r.day=? and (r.state<>'pending' or (u.status='open' and u.paused=0 and u.steady_match_id is null and u.profile_status='approved'"
            + " and not exists(select 1 from blocks b where (b.from_id=r.user_id and b.to_id=u.id) or (b.from_id=u.id and b.to_id=r.user_id)))) order by r.rank_no", clock.now(), clock.now(), me.id(), day);
        List<Row> left = all.stream().filter(r -> r.str("state").equals("pending")).toList();
        // 先看完列表里的前 5 位，前端每次只需要几张卡片
        List<Long> ids = left.stream().limit(5).map(r -> r.lng("targetId")).toList();
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, Object> mine = answers(me.id());
        for (Row r : left.stream().limit(5).toList()) {
            Map<String, Object> c = cards.full(r.lng("targetId"), me.id());
            c.put("values", Values.compare(mine, answers(r.lng("targetId"))));
            c.put("kind", r.str("kind"));
            c.put("likesYou", r.has("liked"));
            c.put("superYou", r.bool("liked"));
            c.put("note", r.str("note"));
            if (me.verified()) c.put("single", singles.offer(me, r.lng("targetId")));
            out.add(c);
        }
        Plans.Tier t = plans.of(me.id());
        Row k = db.one("select to_id, created_at, undone_at from skips where from_id=? order by id desc limit 1", me.id());
        boolean undo = k != null && !k.has("undoneAt") && AppClock.appDay(k.time("createdAt")).equals(day);
        if (!ids.isEmpty()) db.exec("insert into events(name,user_id,gender,props,created_at) values('rec_viewed',?,?,'{}',?)", me.id(), me.gender(), clock.now());
        return Json.map("cards", out, "left", left.size(), "total", all.size(), "canUndo", undo, "plan", plans.summary(me.id()), "extra", plans.quota(new Plans.Tier("VIP", null), "recs") - plans.quota(new Plans.Tier("FREE", null), "recs"),
            "verified", me.verified(), "tier", t.tier(), "answered", mine.size());
    }

    private Map<String, Object> answers(long id) { return db.one("select answers from profiles where user_id=?", id).obj("answers"); }

    @PostMapping("/likes") public Object like(Member me, @RequestBody Body b) { return likes.like(me, b.id("to"), b.flag("super"), b.text("note", "附的话", 60, false)); }
    @PostMapping("/skips") public Object skip(Member me, @RequestBody Body b) { return likes.skip(me, b.id("to")); }
    @PostMapping("/skips/undo") public Object undo(Member me) { return likes.undo(me); }
    @PostMapping("/matches/{id}/seen") public Object seen(Member me, @PathVariable long id) {
        db.exec("update matches set seen_a=if(a_id=?,1,seen_a), seen_b=if(b_id=?,1,seen_b) where id=? and (a_id=? or b_id=?)", me.id(), me.id(), id, me.id(), me.id());
        return Json.map("ok", true);
    }

    @GetMapping("/members/{id}")
    public Object member(Member me, @PathVariable long id) {
        me.needBrowse();
        vis.needView(me.id(), id);
        Map<String, Object> c = cards.full(id, me.id());
        LocalDateTime now = clock.now();
        Row in = db.one("select is_super,if(note_status='approved',note,null) note from likes where from_id=? and to_id=? and status='active' and expires_at>?", id, me.id(), now);
        // 免费会员只有在今日推荐里遇到对方时，才显示“喜欢了你”
        boolean show = in != null && (plans.of(me.id()).vip() || db.exists("select 1 from recs where user_id=? and target_id=? and day=?", me.id(), id, clock.appDay()));
        c.put("likesYou", show);
        c.put("superYou", show && in.bool("isSuper"));
        c.put("note", show ? in.str("note") : null);
        if (me.verified() && id != me.id()) c.put("single", singles.offer(me, id));
        c.put("liked", db.exists("select 1 from likes where from_id=? and to_id=? and status='active' and expires_at>?", me.id(), id, now));
        Row t = db.one("select t.id from matches m join threads t on t.match_id=m.id where m.a_id=? and m.b_id=? and m.status='active'", Math.min(id, me.id()), Math.max(id, me.id()));
        c.put("threadId", t == null ? null : t.lng("id"));
        if (id != me.id()) c.put("values", Values.compare(answers(me.id()), answers(id)));
        if (id != me.id()) {
            boolean stealth = Boolean.TRUE.equals(me.r.obj("settings").get("stealth")) && plans.of(me.id()).svip();
            db.exec("insert into profile_views(viewer_id,target_id,day,stealth,viewed_at) values(?,?,?,?,?) on duplicate key update viewed_at=values(viewed_at), stealth=values(stealth)", me.id(), id, clock.appDay(), stealth, now);
        }
        return c;
    }

    // ---------------------------------------------------------------- 心动
    @GetMapping("/likes")
    public Object list(Member me, @RequestParam(defaultValue = "got") String tab) {
        me.needBrowse();
        LocalDateTime now = clock.now();
        boolean vip = plans.of(me.id()).vip();
        String visible = " and u.status='open' and u.paused=0 and u.steady_match_id is null and u.profile_status='approved' and not exists(select 1 from blocks b where (b.from_id=l.from_id and b.to_id=l.to_id) or (b.from_id=l.to_id and b.to_id=l.from_id))";
        switch (tab) {
            case "got" -> {
                List<Row> l = db.list("select l.from_id id,l.is_super,if(l.note_status='approved',l.note,null) note,l.created_at,l.blur_token from likes l join users u on u.id=l.from_id where l.to_id=? and l.status='active' and l.expires_at>?" + visible + " order by l.is_super desc, l.created_at desc limit 200", me.id(), now);
                if (vip) return Json.map("locked", false, "count", l.size(), "items", merge(l));
                // 免费会员只拿到人数和模糊图，资料编号不下发
                return Json.map("locked", true, "count", l.size(), "items", l.stream().limit(12).map(r -> Json.map("blur", r.str("blurToken"))).toList());
            }
            case "sent" -> {
                List<Row> l = db.list("select l.to_id id,l.is_super,l.note,l.note_status,l.created_at,l.expires_at from likes l join users u on u.id=l.to_id where l.from_id=? and l.status='active' and l.expires_at>?" + visible + " order by l.created_at desc limit 200", me.id(), now);
                return Json.map("count", l.size(), "items", merge(l));
            }
            case "mutual" -> {
                List<Row> l = db.list("select if(m.a_id=?,m.b_id,m.a_id) id, m.created_at, t.id thread_id from matches m join threads t on t.match_id=m.id where (m.a_id=? or m.b_id=?) and m.status='active' order by m.created_at desc limit 200", me.id(), me.id(), me.id());
                return Json.map("count", l.size(), "items", merge(l));
            }
            case "visitors" -> {
                if (!vip) return Json.map("locked", true, "count", 0, "items", List.of());
                List<Row> l = db.list("select l.viewer_id id, max(l.viewed_at) created_at from profile_views l join users u on u.id=l.viewer_id where l.target_id=? and l.stealth=0 and l.viewed_at>?"
                    + visible.replace("l.from_id", "l.viewer_id").replace("l.to_id", "l.target_id") + " group by l.viewer_id order by created_at desc limit 100", me.id(), now.minusDays(30));
                return Json.map("locked", false, "count", l.size(), "items", merge(l));
            }
            default -> throw ApiException.bad("参数 tab 无效");
        }
    }

    private List<Map<String, Object>> merge(List<Row> l) {
        Map<Long, Map<String, Object>> m = cards.brief(l.stream().map(r -> r.lng("id")).toList());
        List<Map<String, Object>> out = new ArrayList<>();
        for (Row r : l) if (m.containsKey(r.lng("id"))) {
            Map<String, Object> c = new LinkedHashMap<>(m.get(r.lng("id")));
            c.put("isSuper", r.bool("isSuper"));
            c.put("at", r.time("createdAt"));
            c.put("threadId", r.get("threadId"));
            c.put("note", r.get("note"));
            c.put("noteStatus", r.get("noteStatus"));
            out.add(c);
        }
        return out;
    }

    @GetMapping("/likes/blur/{token}")
    public ResponseEntity<byte[]> blur(Member me, @PathVariable String token) {
        Row p = db.one("select p.file_key from likes l join photos p on p.user_id=l.from_id and p.status='approved' where l.blur_token=? and l.to_id=? and l.status='active' order by p.pos,p.id limit 1", token, me.id());
        if (p == null) throw ApiException.notFound();
        return PhotoController.jpeg(storage.read(Storage.Bucket.PHOTOS, p.str("fileKey") + "-blur"), 600);
    }

    // ---------------------------------------------------------------- 筛选
    private Map<String, Object> clean(Body b, boolean vip, Map<String, Object> old) {
        Map<String, Object> f = new LinkedHashMap<>();
        int lo = b.num("ageMin", "最小年龄", 18, 80, true), hi = b.num("ageMax", "最大年龄", 18, 80, true);
        ApiException.check(lo <= hi, "年龄范围的最小值不能大于最大值");
        f.put("ageMin", lo);
        f.put("ageMax", hi);
        List<String> prefs = b.strings("prefs", 47);
        ApiException.check(new HashSet<>(cfg.strings("openPrefs")).containsAll(prefs), "只能选择已开放的地区");
        f.put("prefs", prefs);
        Integer h1 = b.num("heightMin", "最低身高", 130, 220, false), h2 = b.num("heightMax", "最高身高", 130, 220, false);
        ApiException.check(h1 == null || h2 == null || h1 <= h2, "身高范围的最小值不能大于最大值");
        f.put("heightMin", h1);
        f.put("heightMax", h2);
        f.put("marryWhen", options(b, "marryWhen"));
        List<String> certs = b.strings("certs", 3);
        ApiException.check(certs.stream().allMatch(x -> Dict.has("certKind", x)), "筛选条件无效");
        f.put("certs", certs);
        for (String k : Filters.ADVANCED) {
            List<String> v = options(b, k);
            if (vip) f.put(k, v);
            else if (old.get(k) != null) f.put(k, old.get(k)); // 到期后保留原来的条件，但不生效
        }
        return f;
    }
    private static List<String> options(Body b, String k) {
        List<String> v = b.strings(k, 10);
        ApiException.check(v.stream().allMatch(x -> Dict.has(k, x)), "筛选条件无效");
        return v;
    }

    @GetMapping("/filters")
    public Object filters(Member me) {
        Row u = recs.me(me.id());
        Filters f = Filters.of(u, true);
        return Json.map("ageMin", f.ageMin(), "ageMax", Math.min(80, f.ageMax()), "prefs", f.prefs(), "heightMin", f.heightMin(), "heightMax", f.heightMax(), "marryWhen", f.marryWhen(), "certs", f.certs(),
            "education", f.education(), "income", f.income(), "marriage", f.marriage(), "hasChildren", f.hasChildren(), "smoking", f.smoking(), "vip", plans.of(me.id()).vip());
    }
    @PostMapping("/filters/count")
    public Object count(Member me, @RequestBody Body b) { me.needBrowse(); return Json.map("count", recs.count(me.id(), clean(b, plans.of(me.id()).vip(), Map.of()))); }
    @PutMapping("/filters")
    public Object save(Member me, @RequestBody Body b) {
        db.exec("update users set filters=? where id=?", Json.str(clean(b, plans.of(me.id()).vip(), me.r.obj("filters"))), me.id());
        return Json.map("ok", true);
    }
}
