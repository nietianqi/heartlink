package jp.heartlink.admin;

import jp.heartlink.chat.ChatService;
import jp.heartlink.common.*;
import jp.heartlink.matchmaker.*;
import jp.heartlink.member.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** B03 红娘工作台：只能看本人负责的客户；看不到证件图像和会员之间的聊天。 */
@RestController
@RequestMapping("/admin-api/mm")
@Role(Role.MATCHMAKER)
public class MmAdminController {
    private final Db db;
    private final AppClock clock;
    private final MmService mm;
    private final Marriages marriages;
    private final Invites invites;
    private final Cards cards;
    private final ChatService chat;
    private final Audit audit;
    private final Cfg cfg;
    private final Storage storage;
    private final MemberAdminController members;

    public MmAdminController(Db db, AppClock clock, MmService mm, Marriages marriages, Invites invites, Cards cards, ChatService chat, Audit audit, Cfg cfg, Storage storage, MemberAdminController members) {
        this.db = db; this.clock = clock; this.mm = mm; this.marriages = marriages; this.invites = invites; this.cards = cards; this.chat = chat; this.audit = audit; this.cfg = cfg; this.storage = storage; this.members = members;
    }

    private Row mine(Staff s, long id) {
        Row c = db.one("select c.*, s.name staff_name from mm_contracts c join staff s on s.id=c.staff_id where c.id=?", id);
        if (c == null || c.lng("staffId") != s.id() && !s.admin()) throw ApiException.notFound();
        return c;
    }

    @GetMapping("/clients")
    public Object clients(Staff s, @RequestParam(defaultValue = "false") boolean ended) {
        List<Row> l = db.list("select c.*, u.member_no, u.gender, u.birth_date, p.nickname, (select min(created_at) from mm_recs r where r.contract_id=c.id and r.status in ('arranging','met')) waiting, (select needs_reply_since from threads t where t.user_id=c.user_id and t.kind='mm') reply_since"
            + " from mm_contracts c join users u on u.id=c.user_id join profiles p on p.user_id=u.id where (c.staff_id=? or ?) and c.status " + (ended ? "in ('terminated','ended','withdrawn')" : "in ('offered','cooling','serving','paused')") + " order by c.id desc", s.id(), s.admin());
        return l.stream().map(c -> Json.map("id", c.lng("id"), "no", c.str("no"), "status", c.str("status"), "userId", c.lng("userId"), "memberNo", c.str("memberNo"), "nickname", c.str("nickname"), "gender", c.str("gender"), "age", AppClock.age(c.date("birthDate"), clock.today()),
            "kind", c.str("kind"), "months", c.i("months"), "hours", hours(c.lng("id")), "reportDue", reportDue(c), "endAt", c.time("endAt"), "usage", mm.usage(c), "waiting", c.time("waiting"), "replySince", c.time("replySince"), "expiring", c.has("endAt") && c.time("endAt").isBefore(clock.now().plusDays(14)))).toList();
    }

    /** 这个月花在这位客户身上的小时数。 */
    private double hours(long contract) { return Math.round(db.num("select coalesce(sum(minutes),0) from mm_logs where contract_id=? and created_at>=?", contract, clock.today().withDayOfMonth(1).atStartOfDay()) / 6.0) / 10.0; }
    /** 定向寻偶：下次沟通进展的期限。 */
    private java.time.LocalDate reportDue(Row c) {
        if (c.i("reportDays") <= 0 || !Set.of("cooling", "serving").contains(c.str("status"))) return null;
        return (c.has("reportedAt") ? c.time("reportedAt") : c.time("startAt")).toLocalDate().plusDays(c.i("reportDays"));
    }

    /** 现在可以签的服务和价格，给“发出签约邀请”用。 */
    @GetMapping("/kinds")
    public Object kinds() {
        List<Object> l = new ArrayList<>();
        l.add(mm.kind("base", null));
        for (String k : List.of("trial", "target")) if (cfg.b(k + ".enabled")) l.add(mm.kind(k, null));
        return Json.map("items", l, "maxClients", cfg.i("mm.maxClients"));
    }

    @GetMapping("/consults")
    public Object consults(Staff s) {
        return db.list("select c.id,c.user_id,c.slot_at,c.mode,c.message,c.status,c.meeting_info,c.note,c.created_at,u.member_no,p.nickname,s.name staff,(select x.status from mm_contracts x where x.user_id=c.user_id and x.status in ('offered','cooling','serving','paused') order by x.id desc limit 1) contract from mm_consults c join users u on u.id=c.user_id join profiles p on p.user_id=u.id left join staff s on s.id=c.staff_id where c.status<>'canceled' and (c.staff_id is null or c.staff_id=? or ?) order by field(c.status,'booked','confirmed','done'), c.slot_at limit 200", s.id(), s.admin());
    }
    @PostMapping("/consults/{id}/confirm")
    public Object confirm(Staff s, @PathVariable long id, @RequestBody Body b) { mm.confirmConsult(id, s.id(), s.name(), b.text("info", "会议链接或地点", 300, true)); return Json.map("ok", true); }
    @PostMapping("/consults/{id}/done")
    public Object done(Staff s, @PathVariable long id, @RequestBody Body b) { mm.finishConsult(id, s.id(), b.text("note", "咨询记录", 1000, true)); return Json.map("ok", true); }

    @PostMapping("/contracts")
    public Object offer(Staff s, @RequestBody Body b) {
        String kind = b.has("kind") ? b.oneOf("kind", "base", "trial", "target") : "base";
        long id = mm.offer(b.id("userId"), s.id(), mm.kind(kind, kind.equals("base") ? b.num("months", "月数", 1, 12, true) : null));
        audit.log(s, "发出签约邀请", "contract#" + id, "kind", kind);
        return Json.map("id", id);
    }

    @GetMapping("/clients/{id}")
    public Object client(Staff s, @PathVariable long id) {
        Row c = mine(s, id);
        long uid = c.lng("userId");
        audit.log(s, "查看客户", c.str("no"));
        Row thread = db.one("select id from threads where user_id=? and kind='mm'", uid);
        List<Row> recs = db.list("select r.*, u.member_no, p.nickname from mm_recs r join users u on u.id=r.target_id join profiles p on p.user_id=u.id where r.contract_id=? order by r.id desc", id);
        return Json.map("contract", c, "usage", mm.usage(c), "member", cards.full(uid, uid), "recs", recs, "kind", c.str("kind"), "hours", hours(id), "reportDue", reportDue(c), "marriages", marriages.of(id), "codes", db.list("select id,code,note,used,max_uses,active,created_at from invite_codes where contract_id=? order by id desc", id),
            "logs", db.list("select l.body,l.minutes,l.created_at,s.name staff from mm_logs l left join staff s on s.id=l.staff_id where l.contract_id=? order by l.id desc limit 200", id),
            "threadId", thread == null ? null : thread.lng("id"), "messages", thread == null ? List.of() : chat.staffView(thread.lng("id")), "unpaid", mm.unpaid(c), "settlement", Set.of("cooling", "serving", "paused").contains(c.str("status")) ? mm.settlement(c) : c.get("settlement"),
            "consult", db.one("select slot_at,mode,message,note from mm_consults where user_id=? and status='done' order by id desc limit 1", uid));
    }

    @PutMapping("/clients/{id}")
    public Object update(Staff s, @PathVariable long id, @RequestBody Body b) {
        Row c = mine(s, id);
        Map<String, Object> in = b.obj("criteria"), out = new LinkedHashMap<>();
        Body x = new Body();
        x.putAll(in);
        if (x.has("ageMin") || x.has("ageMax")) {
            int lo = x.num("ageMin", "最小年龄", 18, 80, true), hi = x.num("ageMax", "最大年龄", 18, 80, true);
            ApiException.check(lo <= hi, "年龄范围无效");
            out.put("ageMin", lo);
            out.put("ageMax", hi);
        }
        out.put("prefs", x.strings("prefs", 47));
        for (String k : List.of("education", "income", "marriage", "hasChildren", "smoking", "marryWhen")) {
            List<String> v = x.strings(k, 10);
            ApiException.check(v.stream().allMatch(o -> Dict.has(k, o)), "条件无效");
            if (!v.isEmpty()) out.put(k, v);
        }
        db.exec("update mm_contracts set wishes=?,dealbreakers=?,criteria=?,interviewed_at=coalesce(interviewed_at,?) where id=?", b.text("wishes", "希望条件", 1000, false), b.text("dealbreakers", "不能接受的条件", 1000, false), Json.str(out), clock.now(), c.lng("id"));
        db.insert("insert into mm_logs(contract_id,staff_id,body,created_at) values(?,?,'更新希望条件',?)", id, s.id(), clock.now());
        return client(s, id);
    }

    @GetMapping("/clients/{id}/candidates") public Object candidates(Staff s, @PathVariable long id) { return mm.candidates(mine(s, id)); }

    /** 候选人资料：只能看会员公开的内容。 */
    @GetMapping("/clients/{id}/candidates/{uid}")
    public Object candidate(Staff s, @PathVariable long id, @PathVariable long uid) {
        mine(s, id);
        if (!db.exists("select 1 from users where id=? and verified_at is not null and status='open'", uid)) throw ApiException.notFound();
        return cards.full(uid, uid);
    }
    @GetMapping("/photos/{pid}")
    public ResponseEntity<byte[]> photo(@PathVariable long pid) {
        Row p = db.one("select p.file_key from photos p join users u on u.id=p.user_id where p.id=? and p.status='approved' and u.status='open' and u.verified_at is not null", pid);
        if (p == null) throw ApiException.notFound();
        return PhotoController.jpeg(storage.read(Storage.Bucket.PHOTOS, p.str("fileKey") + "-card"), 600);
    }

    @PostMapping("/clients/{id}/recs")
    public Object recommend(Staff s, @PathVariable long id, @RequestBody Body b) {
        long r = mm.recommend(mine(s, id), b.id("targetId"), s.id(), s.name(), b.text("reason", "推荐理由", 500, true), b.text("intro", "给对方看的介绍", 500, false));
        audit.log(s, "红娘推荐", "mmrec#" + r);
        return Json.map("id", r);
    }

    private void myRec(Staff s, long rec) { Row r = db.one("select contract_id from mm_recs where id=?", rec); if (r == null) throw ApiException.notFound(); mine(s, r.lng("contractId")); }

    @PostMapping("/recs/{id}/meet") public Object meet(Staff s, @PathVariable long id, @RequestBody Body b) { myRec(s, id); mm.meet(id, s.id(), b.time("at", "见面时间"), b.text("place", "地点", 200, true)); return Json.map("ok", true); }
    @PostMapping("/recs/{id}/result") public Object result(Staff s, @PathVariable long id, @RequestBody Body b) { myRec(s, id); mm.result(id, s.id(), b.oneOf("result", "continue", "stop"), b.text("note", "回访说明", 500, true)); return Json.map("ok", true); }

    @PostMapping("/clients/{id}/log")
    public Object log(Staff s, @PathVariable long id, @RequestBody Body b) { mine(s, id); db.insert("insert into mm_logs(contract_id,staff_id,body,minutes,created_at) values(?,?,?,?,?)", id, s.id(), b.text("body", "记录", 1000, true), SingleAdminController.minutes(b), clock.now()); return Json.map("ok", true); }

    /** 定向寻偶：把进展发给客户，同时记进服务记录。 */
    @PostMapping("/clients/{id}/report")
    public Object report(Staff s, @PathVariable long id, @RequestBody Body b) {
        Row c = mine(s, id);
        if (!Set.of("cooling", "serving").contains(c.str("status"))) throw ApiException.conflict("合同没有在服务中");
        String text = b.text("text", "进展", 1000, true);
        chat.staffSend(chat.staffThread(c.lng("userId"), "mm", s.id()), s.id(), c.str("staffName"), "进展：" + text, null);
        db.exec("update mm_contracts set reported_at=? where id=?", clock.now(), id);
        db.insert("insert into mm_logs(contract_id,staff_id,body,minutes,created_at) values(?,?,?,?,?)", id, s.id(), "沟通进展：" + text, SingleAdminController.minutes(b), clock.now());
        return client(s, id);
    }

    /** 站外人选：给一个只能用 1 次的邀请码，本人同意后用它注册，完成年龄确认才能推荐。 */
    @PostMapping("/clients/{id}/codes")
    public Object code(Staff s, @PathVariable long id, @RequestBody Body b) {
        Row c = mine(s, id);
        if (!c.str("kind").equals("target") || !Set.of("cooling", "serving").contains(c.str("status"))) throw ApiException.conflict("只有服务中的定向寻偶合同可以邀请站外人选");
        ApiException.check(b.flag("consent"), "请先确认已经得到本人同意");
        String note = b.text("note", "备注", 60, true), code;
        do code = invites.fresh(8); while (db.exists("select 1 from invite_codes where code=?", code) || db.exists("select 1 from users where invite_code=?", code));
        db.insert("insert into invite_codes(code,note,max_uses,expires_at,contract_id,created_by,created_at) values(?,?,1,?,?,?,?)", code, note, clock.now().plusDays(30), id, s.id(), clock.now());
        db.insert("insert into mm_logs(contract_id,staff_id,body,created_at) values(?,?,?,?)", id, s.id(), "邀请站外人选（" + note + "），邀请码 " + code + "，已得到本人同意", clock.now());
        audit.log(s, "邀请站外人选", c.str("no"), "code", code);
        return client(s, id);
    }

    @PostMapping("/clients/{id}/marriages")
    public Object marry(Staff s, @PathVariable long id, @RequestBody Body b) {
        Row c = mine(s, id);
        String kind = b.oneOf("kind", "agreed", "registered");
        ApiException.check(kind.equals("registered") || b.flag("written"), "请先拿到双方的书面确认");
        long m = marriages.report(c, s.id(), kind, b.date("on", "日期"), b.text("partner", "对方", 80, true), b.text("note", "说明", 500, false));
        audit.log(s, "记录成婚", c.str("no"), "marriage", m, "kind", kind);
        return client(s, id);
    }
    @PostMapping("/clients/{id}/marriages/{mid}")
    public Object marriage(Staff s, @PathVariable long id, @PathVariable long mid, @RequestBody Body b) {
        Row c = mine(s, id);
        if (!db.exists("select 1 from mm_marriages where id=? and contract_id=?", mid, id)) throw ApiException.notFound();
        String act = b.oneOf("action", "withdraw", "broken");
        if (act.equals("withdraw")) marriages.withdraw(mid, s.id()); else marriages.broken(mid, s.id(), b.text("note", "说明", 500, true));
        audit.log(s, act.equals("withdraw") ? "撤回成婚记录" : "记录分手", c.str("no"), "marriage", mid);
        return client(s, id);
    }
    @PostMapping("/clients/{id}/message")
    public Object message(Staff s, @PathVariable long id, @RequestBody Body b) {
        Row c = mine(s, id);
        return chat.staffSend(chat.staffThread(c.lng("userId"), "mm", s.id()), s.id(), c.str("staffName"), b.text("text", "消息", 1000, true), null);
    }
    @PostMapping("/clients/{id}/contract")
    public Object contract(Staff s, @PathVariable long id, @RequestBody Body b) {
        mine(s, id);
        String act = b.oneOf("action", "withdraw", "pause", "resume", "terminate");
        switch (act) {
            case "withdraw" -> mm.withdraw(id, s.id());
            case "pause" -> mm.pause(id, s.id(), true);
            case "resume" -> mm.pause(id, s.id(), false);
            default -> mm.terminate(id, s.id());
        }
        audit.log(s, "合同：" + Map.of("withdraw", "撤回邀请", "pause", "暂停", "resume", "恢复", "terminate", "解约").get(act), "contract#" + id);
        return Json.map("ok", true);
    }

    /** 与被推荐方（非客户）的会话。 */
    @GetMapping("/threads")
    public Object threads(Staff s) {
        return db.list("select t.id,t.needs_reply_since,t.last_message_at,u.member_no,p.nickname from threads t join users u on u.id=t.user_id join profiles p on p.user_id=u.id where t.kind='mm' and (t.staff_id=? or ?) order by (t.needs_reply_since is null), t.last_message_at desc limit 200", s.id(), s.admin());
    }
    @GetMapping("/threads/{id}") public Object thread(Staff s, @PathVariable long id) { members.need(id, "mm", s.admin() ? null : s.id()); return chat.staffView(id); }
    @PostMapping("/threads/{id}") public Object send(Staff s, @PathVariable long id, @RequestBody Body b) { members.need(id, "mm", s.admin() ? null : s.id()); return chat.staffSend(id, s.id(), s.name(), b.text("text", "消息", 1000, true), null); }
}
