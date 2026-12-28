package jp.heartlink.admin;

import jp.heartlink.common.*;
import jp.heartlink.meetup.Meetups;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

/** B09 线下活动：发布、名单、签到、取消。名单只有会员号、昵称、年龄，没有联系方式。 */
@RestController
@RequestMapping("/admin-api/meetups")
@Role(Role.OPS)
public class MeetupAdminController {
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Meetups meetups;
    private final Audit audit;

    public MeetupAdminController(Db db, AppClock clock, Cfg cfg, Meetups meetups, Audit audit) { this.db = db; this.clock = clock; this.cfg = cfg; this.meetups = meetups; this.audit = audit; }

    private static final String COUNTS = "(select count(*) from meetup_signups s where s.meetup_id=m.id and s.status='joined' and s.gender='m') men,(select count(*) from meetup_signups s where s.meetup_id=m.id and s.status='joined' and s.gender='f') women,"
        + "(select count(*) from meetup_signups s where s.meetup_id=m.id and s.status='joined' and s.checked_in_at is not null) checked,(select count(*) from meetup_picks a join meetup_picks b on b.meetup_id=a.meetup_id and b.from_id=a.to_id and b.to_id=a.from_id where a.meetup_id=m.id and a.from_id<a.to_id) matched,"
        + "(select coalesce(sum(o.amount-o.refunded_amount),0) from orders o where o.kind='event' and o.ref_id=m.id and o.paid_at is not null) income";

    @GetMapping
    public Object list() { return Json.map("items", db.list("select m.*," + COUNTS + " from meetups m order by m.status='canceled', m.start_at desc limit 200"), "cfg", cfg.map("meetups"), "billing", cfg.b("billing.enabled")); }

    @GetMapping("/{id}")
    public Object one(@PathVariable long id) {
        Row m = db.one("select m.*," + COUNTS + " from meetups m where m.id=?", id);
        if (m == null) throw ApiException.notFound();
        List<Row> l = db.list("select s.id,s.tag_no,s.gender,s.status,s.pay,s.price,s.checked_in_at,s.canceled_at,s.cancel_by,s.created_at,u.member_no,u.birth_date,p.nickname from meetup_signups s join users u on u.id=s.user_id join profiles p on p.user_id=u.id where s.meetup_id=? order by s.status='canceled', s.gender desc, s.tag_no", id);
        l.forEach(r -> { r.put("age", AppClock.age(r.date("birthDate"), clock.today())); r.remove("birthDate"); });
        return Json.map("meetup", m, "people", l, "canCheckIn", m.str("status").equals("open") && !clock.now().isBefore(m.time("startAt").minusHours(3)));
    }

    private Object[] fields(Body b, Row old) {
        LocalDateTime a = b.time("startAt", "开始时间"), z = b.time("endAt", "结束时间"), close = b.time("closeAt", "报名截止时间");
        ApiException.check(a.isAfter(clock.now()), "开始时间须在现在之后");
        ApiException.check(z.isAfter(a) && z.isBefore(a.plusHours(24)), "结束时间须在开始时间之后，并且不超过 24 小时");
        ApiException.check(!close.isAfter(a), "报名截止时间不能晚于开始时间");
        int price = b.num("price", "价格", 0, 100_000, true);
        ApiException.check(price == 0 || price >= 50, "价格须是 0，或不低于 50 日元（支付服务商的最低金额）");
        Integer early = b.num("earlyPrice", "早报价", 0, 100_000, false);
        LocalDateTime until = early == null ? null : b.time("earlyUntil", "早报截止时间");
        ApiException.check(early == null || early < price && (early == 0 || early >= 50), "早报价须低于价格，并且不低于 50 日元");
        Integer lo = b.num("ageMin", "最小年龄", 18, 80, false), hi = b.num("ageMax", "最大年龄", 18, 80, false);
        ApiException.check(lo == null || hi == null || lo <= hi, "年龄范围无效");
        int cm = b.num("capM", "男性名额", 1, 500, true), cf = b.num("capF", "女性名额", 1, 500, true);
        if (old != null) {
            ApiException.check(cm >= db.num("select count(*) from meetup_signups where meetup_id=? and gender='m' and status='joined'", old.lng("id")) && cf >= db.num("select count(*) from meetup_signups where meetup_id=? and gender='f' and status='joined'", old.lng("id")), "名额不能少于已经报名的人数");
        }
        String pref = b.text("pref", "地区", 20, true);
        ApiException.check(Dict.prefs().containsKey(pref), "地区无效");
        return new Object[]{b.text("title", "活动名称", 60, true), b.text("body", "活动说明", 2000, true), pref, b.text("area", "大致位置", 40, true), b.text("place", "详细地点", 200, true), a, z, close, price, early, until, cm, cf, lo, hi};
    }

    @PostMapping
    public Object add(Staff s, @RequestBody Body b) {
        Object[] f = Arrays.copyOf(fields(b, null), 17);
        f[15] = s.id();
        f[16] = clock.now();
        long id = db.insert("insert into meetups(title,body,pref,area,place,start_at,end_at,close_at,price,early_price,early_until,cap_m,cap_f,age_min,age_max,status,created_by,created_at) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'draft',?,?)", f);
        audit.log(s, "新建活动", "meetup#" + id);
        return Json.map("id", id);
    }

    /** 已经有人报名的活动，时间、地点和价格不能改；要改就取消重开，让大家重新选择。 */
    @PutMapping("/{id}")
    public Object edit(Staff s, @PathVariable long id, @RequestBody Body b) {
        db.run(() -> {
            Row m = db.one("select * from meetups where id=? for update", id);
            if (m == null) throw ApiException.notFound();
            if (!Set.of("draft", "open").contains(m.str("status"))) throw ApiException.conflict("这场活动不能修改了");
            Object[] f = Arrays.copyOf(fields(b, m), 16);
            boolean any = db.exists("select 1 from meetup_signups where meetup_id=? and status='joined'", id);
            if (any && !(f[2].equals(m.str("pref")) && f[4].equals(m.str("place")) && f[5].equals(m.time("startAt")) && f[6].equals(m.time("endAt")) && (int) f[8] == m.i("price"))) throw ApiException.conflict("已经有人报名，不能改时间、地点和价格。需要改时请取消活动，重新发布");
            f[15] = id;
            db.exec("update meetups set title=?,body=?,pref=?,area=?,place=?,start_at=?,end_at=?,close_at=?,price=?,early_price=?,early_until=?,cap_m=?,cap_f=?,age_min=?,age_max=? where id=?", f);
        });
        audit.log(s, "修改活动", "meetup#" + id);
        return one(id);
    }

    @PostMapping("/{id}/publish")
    public Object publish(Staff s, @PathVariable long id) {
        if (db.exec("update meetups set status='open' where id=? and status='draft' and start_at>?", id, clock.now()) == 0) throw ApiException.conflict("只能发布还没有开始的草稿");
        audit.log(s, "发布活动", "meetup#" + id);
        return one(id);
    }
    @PostMapping("/{id}/cancel")
    public Object cancel(Staff s, @PathVariable long id, @RequestBody Body b) {
        ApiException.check(b.flag("confirm"), "取消活动须二次确认");
        String why = b.text("why", "取消原因（报名的人会看到）", 200, true);
        meetups.cancelAll(id, why);
        audit.log(s, "取消活动", "meetup#" + id, "why", why);
        return one(id);
    }
    @PostMapping("/{id}/check-in")
    public Object checkIn(Staff s, @PathVariable long id, @RequestBody Body b) {
        meetups.checkIn(id, b.id("signupId"), b.flag("on"));
        audit.log(s, b.flag("on") ? "活动签到" : "撤销签到", "meetup#" + id, "signup", b.get("signupId"));
        return one(id);
    }
}
