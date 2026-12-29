package jp.heartlink.matchmaker;

import jp.heartlink.billing.*;
import jp.heartlink.chat.ChatService;
import jp.heartlink.common.*;
import jp.heartlink.discover.*;
import jp.heartlink.member.*;
import jp.heartlink.notify.Notifier;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** 红娘服务：咨询预约、合同（基础套餐、体验、定向寻偶）、推荐、见面、回访、解约。 */
@Component
public class MmService {
    static final DateTimeFormatter MDHM = DateTimeFormatter.ofPattern("M 月 d 日 HH:mm");
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Notifier notifier;
    private final Events events;
    private final Billing billing;
    private final RecService recs;
    private final Cards cards;
    private final ChatService chat;
    private final Visibility vis;

    public MmService(Db db, AppClock clock, Cfg cfg, Notifier notifier, Events events, Billing billing, RecService recs, Cards cards, ChatService chat, Visibility vis) {
        this.db = db; this.clock = clock; this.cfg = cfg; this.notifier = notifier; this.events = events; this.billing = billing; this.recs = recs; this.cards = cards; this.chat = chat; this.vis = vis;
    }

    void log(long contractId, Long staffId, String body) { db.insert("insert into mm_logs(contract_id,staff_id,body,created_at) values(?,?,?,?)", contractId, staffId, body, clock.now()); }

    // ---------------------------------------------------------------- 咨询预约
    /** 明天起 14 天内，10:00–19:30 每半小时一档；同一时段的预约数不超过红娘人数。 */
    public List<Map<String, Object>> slots() {
        long staff = Math.max(1, db.num("select count(*) from staff where role='matchmaker' and active=1"));
        LocalDate from = clock.today().plusDays(1);
        Map<LocalDateTime, Integer> busy = new HashMap<>();
        for (Row r : db.list("select slot_at, count(*) n from mm_consults where status in ('booked','confirmed') and slot_at>=? group by slot_at", from.atStartOfDay())) busy.put(r.time("slotAt"), r.i("n"));
        List<Map<String, Object>> out = new ArrayList<>();
        for (int d = 0; d < 14; d++) {
            LocalDate day = from.plusDays(d);
            List<String> times = new ArrayList<>();
            for (LocalTime t = LocalTime.of(10, 0); t.isBefore(LocalTime.of(20, 0)); t = t.plusMinutes(30)) if (busy.getOrDefault(day.atTime(t), 0) < staff) times.add(t.toString());
            out.add(Json.map("date", day.toString(), "times", times));
        }
        return out;
    }

    public void book(long userId, LocalDateTime slot, String mode, String message) {
        ApiException.check(slots().stream().anyMatch(s -> s.get("date").equals(slot.toLocalDate().toString()) && ((List<?>) s.get("times")).contains(slot.toLocalTime().toString())), "这个时段已经约满或不可预约，请换一个");
        db.run(() -> {
            db.one("select id from users where id=? for update", userId);
            if (db.exists("select 1 from mm_consults where user_id=? and status in ('booked','confirmed')", userId)) throw ApiException.conflict("你已经有一个预约了，可以先取消再重新预约");
            db.insert("insert into mm_consults(user_id,slot_at,mode,message,status,created_at) values(?,?,?,?,'booked',?)", userId, slot, mode, message, clock.now());
        });
        events.log("mm_consult_booked", userId, null, "mode", mode);
    }

    public void cancelConsult(long userId, long id) {
        if (db.exec("update mm_consults set status='canceled' where id=? and user_id=? and status in ('booked','confirmed')", id, userId) == 0) throw ApiException.notFound();
    }

    public void confirmConsult(long id, long staffId, String staffName, String info) {
        Row c = db.one("select * from mm_consults where id=?", id);
        if (c == null || !Set.of("booked", "confirmed").contains(c.str("status"))) throw ApiException.conflict("这个预约已经处理过了");
        db.run(() -> {
            db.exec("update mm_consults set status='confirmed',staff_id=?,meeting_info=?,confirmed_at=? where id=?", staffId, info, clock.now(), id);
            notifier.send(c.lng("userId"), "mm_consult", "/mm", "staff", staffName, "time", c.time("slotAt").format(MDHM), "info", (c.str("mode").equals("video") ? "视频链接：" : "地点：") + info);
            chat.staffThread(c.lng("userId"), "mm", staffId);
        });
    }

    public void finishConsult(long id, long staffId, String note) {
        if (db.exec("update mm_consults set status='done',staff_id=?,note=?,done_at=? where id=? and status='confirmed'", staffId, note, clock.now(), id) == 0) throw ApiException.conflict("请先确认预约");
    }

    // ---------------------------------------------------------------- 合同
    /** 可以签的合同。months 为 null 时会员和红娘商量月数。 */
    public record Kind(String kind, int months, int fee, int quota, int successFee) {}
    public Kind kind(String k, Integer months) {
        return switch (k) {
            case "trial" -> { ApiException.check(cfg.b("trial.enabled"), "红娘体验还没有开放"); yield new Kind(k, 1, cfg.i("trial.price"), cfg.i("trial.quota"), 0); }
            case "target" -> { ApiException.check(cfg.b("target.enabled"), "定向寻偶还没有开放"); yield new Kind(k, cfg.i("target.months"), cfg.i("target.price"), cfg.i("target.quota"), cfg.i("target.successFee")); }
            default -> new Kind("base", months == null ? cfg.i("mm.months") : months, cfg.i("prices.MM"), cfg.i("mm.quota"), 0);
        };
    }

    public long offer(long userId, long staffId, Kind k) {
        int months = k.months, fee = k.fee, quota = k.quota;
        boolean target = k.kind.equals("target");
        return db.tx(() -> {
            Row u = db.one("select * from users where id=? for update", userId);
            if (u == null || !u.has("verifiedAt") || !u.str("status").equals("open")) throw ApiException.conflict("只能与已完成年龄确认的会员签约");
            if (!db.exists("select 1 from mm_consults where user_id=? and status='done'", userId)) throw ApiException.conflict("请先完成免费咨询再发起签约");
            if (db.exists("select 1 from mm_contracts where user_id=? and status in ('offered','cooling','serving','paused')", userId)) throw ApiException.conflict("这位会员已有待签或生效中的合同");
            if (cfg.b("mm.needSingle") && !Cards.single(u, clock.today())) throw ApiException.conflict("签约前须先通过单身证明，请会员在“资格证明”里提交");
            if (k.kind.equals("trial") && db.exists("select 1 from mm_contracts where user_id=? and start_at is not null", userId)) throw ApiException.conflict("红娘体验只限第一次使用红娘服务的会员");
            db.one("select id from staff where id=? for update", staffId);
            long busy = db.num("select count(*) from mm_contracts where staff_id=? and status in ('offered','cooling','serving','paused')", staffId);
            if (busy >= cfg.i("mm.maxClients")) throw ApiException.conflict("你已经有 " + busy + " 位客户，达到上限，请转给其他红娘");
            int total = months * fee;
            long id = db.insert("insert into mm_contracts(no,user_id,staff_id,kind,months,monthly_fee,total,success_fee,refund_days,pay_days,report_days,quota,status,special,criteria,created_at) values(?,?,?,?,?,?,?,?,?,?,?,?,'offered',?,'{}',?)",
                Crypto.hex(16), userId, staffId, k.kind, months, fee, total, k.successFee, target ? cfg.i("target.refundDays") : 0, target ? cfg.i("target.payDays") : 0, target ? cfg.i("target.reportDays") : 0, quota, months > 2 && total > 50_000, clock.now());
            db.exec("update mm_contracts set no=? where id=?", "MM-%06d".formatted(id), id);
            log(id, staffId, "发出签约邀请：" + Billing.mmName(db.one("select kind from mm_contracts where id=?", id)) + " " + months + " 个月，每月 " + Billing.yen(fee) + " 日元，合计 " + Billing.yen(total) + " 日元" + (k.successFee > 0 ? "，成婚费 " + Billing.yen(k.successFee) + " 日元" : ""));
            chat.staffThread(userId, "mm", staffId);
            notifier.send(userId, "mm_offer", "/mm/contract/" + id);
            return id;
        });
    }

    public void withdraw(long id, long staffId) {
        if (db.exec("update mm_contracts set status='withdrawn' where id=? and staff_id=? and status='offered'", id, staffId) == 0) throw ApiException.conflict("只能撤回还没有签约的邀请");
        log(id, staffId, "撤回签约邀请");
    }

    /** 会员付款后合同生效。合同书面以付款时刻为交付日，解约期从当天算起 8 天。 */
    @EventListener
    public void onPaid(Billing.ContractPaid e) {
        LocalDateTime now = clock.now();
        Row c = db.one("select * from mm_contracts where id=? for update", e.contractId());
        if (c.str("status").equals("paused")) { restart(c, "会员补交费用，恢复服务，合同期顺延"); return; }
        if (!c.str("status").equals("offered")) return;
        boolean special = c.bool("special");
        db.exec("update mm_contracts set status=?, contract_at=?, cooling_until=?, start_at=?, end_at=? where id=?", special ? "cooling" : "serving", now,
            special ? now.toLocalDate().plusDays(8).atStartOfDay() : null, now, Plans.addMonths(now, c.i("months"), now.getDayOfMonth()), c.lng("id"));
        long t = chat.staffThread(c.lng("userId"), "mm", c.lng("staffId"));
        chat.append(t, "system", null, "红娘服务已开始。请和红娘约一次访谈，说说你的情况和希望的条件。", List.of(), null);
        log(c.lng("id"), null, "会员完成签约并付款，合同书面已交付");
    }

    /** 客户在 App 里和人确定了认真交往：记进档案，红娘好跟进，也避免再推荐别人。 */
    @EventListener
    public void onSteady(jp.heartlink.chat.Steady.Started e) {
        for (long[] x : new long[][]{{e.a(), e.b()}, {e.b(), e.a()}})
            for (long c : db.ids("select id from mm_contracts where user_id=? and status in ('cooling','serving','paused')", x[0])) log(c, null, "客户和 " + no(x[1]) + " 在 App 里确定了认真交往。请先和客户确认，再决定要不要继续推荐");
    }

    /** 续费没有扣到款：暂停服务，会员在“红娘”页补交后自动恢复。 */
    @EventListener
    public void onUnpaid(Billing.ContractUnpaid e) {
        Row c = db.one("select * from mm_contracts where id=? for update", e.contractId());
        if (!Set.of("cooling", "serving").contains(c.str("status")) || !c.time("endAt").isAfter(clock.now())) return;
        db.exec("update mm_contracts set status='paused', paused_at=? where id=?", clock.now(), c.lng("id"));
        log(c.lng("id"), null, "没有扣到续费款项，服务暂停；会员补交后自动恢复");
        notifier.send(c.lng("userId"), "mm_unpaid", "/mm");
    }

    /** 有一方注销、被封禁或屏蔽了对方：推荐取消。已经约好见面的，要告诉另一方和红娘，免得白跑一趟。 */
    @EventListener
    public void onUnreachable(AccountService.Unreachable e) {
        long id = e.userId();
        for (Row r : db.list("select * from mm_recs where (client_id=? or target_id=?) and status in ('wait_a','wait_b','arranging','scheduled') for update", id, id)) {
            boolean isA = r.lng("clientId") == id;
            long other = r.lng(isA ? "targetId" : "clientId");
            if (e.otherId() != null && e.otherId() != other) continue;
            String st = r.str("status");
            db.exec("update mm_recs set status='canceled' where id=?", r.lng("id"));
            log(r.lng("contractId"), null, (isA ? "客户" : no(id)) + e.why() + "，与 " + no(isA ? other : r.lng("targetId")) + " 的推荐已取消" + (r.has("meetAt") ? "（原定见面：" + r.time("meetAt").format(MDHM) + "）" : ""));
            if (Set.of("arranging", "scheduled").contains(st)) notifier.send(other, "mm_canceled", "/mm");
            else if (st.equals("wait_b") && !isA) notifier.send(other, "mm_declined", "/mm");
        }
    }

    public boolean unpaid(Row contract) { return billing.unpaid(contract); }

    private void restart(Row c, String why) {
        db.exec("update mm_contracts set status='serving', end_at=?, paused_at=null where id=?", c.time("endAt").plus(Duration.between(c.time("pausedAt"), clock.now())), c.lng("id"));
        log(c.lng("id"), null, why);
    }

    /** 合同书面内容。经营者信息在后台配置，未填写时明确标出。 */
    public Map<String, Object> document(Row c) {
        int total = c.i("total"), fee = c.i("monthlyFee"), m = c.i("months"), marry = c.i("successFee");
        boolean target = c.str("kind").equals("target"), carry = m > 1 && cfg.b("mm.carryOver");
        Map<String, Object> s = cfg.map("seller");
        LocalDateTime from = c.has("startAt") ? c.time("startAt") : clock.now();
        List<Map<String, Object>> l = new ArrayList<>();
        add(l, "经营者", val(s, "name") + "，代表：" + val(s, "representative") + "，地址：" + val(s, "address") + "，电话：" + val(s, "phone"));
        add(l, "服务内容", target ? "专人负责；一对一访谈；从已完成年龄确认的会员中推荐人选，也在站外寻找（只限本人同意加入，并完成年龄确认的人）；每 " + c.i("reportDays") + " 天沟通一次进展；协调见面时间和地点；见面后回访；服务期间含 VIP 会员权益。"
            : "一对一访谈；由红娘从已完成年龄确认的会员中推荐人选；协调见面时间和地点；见面后回访；服务期间含 VIP 会员权益。");
        add(l, "推荐次数", (m == 1 ? "共 " : "每月 ") + c.i("quota") + " 次有效推荐。双方都同意见面计 1 次。" + (carry ? "当月没有用完的次数顺延到下个月。" : ""));
        add(l, "服务期间", c.has("startAt") ? Billing_YMD(from) + " 至 " + Billing_YMD(c.time("endAt")) : "付款之日起 " + m + " 个月");
        add(l, "费用", (m == 1 ? Billing.yen(fee) + " 日元（含税）。" : "每月 " + Billing.yen(fee) + " 日元，" + m + " 个月合计 " + Billing.yen(total) + " 日元（含税）。") + (marry > 0 ? "没有入会费。成婚后另付成婚费。" : "没有入会费、成婚费等其他费用。"));
        if (marry > 0) add(l, "成婚费", Billing.yen(marry) + " 日元（含税）。和合同期间由红娘介绍的人成婚时支付；没有成婚不收。以下两项中先发生的一项算作成婚：双方书面确认结婚意思；已经登记结婚。会员在 App 里确认成婚后，" + c.i("payDays") + " 天内付款。确认后 " + c.i("refundDays") + " 天内没有登记并分手的，全额退还。");
        add(l, "付款时间和方法", m == 1 ? "签约时用信用卡一次付清。期满不自动续约。" : "签约时付第 1 个月，之后每月同一天用信用卡扣款，共 " + m + " 次。期满不自动续约。");
        if (c.bool("special")) add(l, "无条件解约（クーリング・オフ）", "收到合同书面之日起 8 天内，可以用书面或电子方式（App 内“解约”按钮、电子邮件）无条件解约。不收解约金和违约金，已付费用全额退还，已提供的服务也不收费。如果因为我们的不实说明或威胁而没有解约，期限重新计算。");
        add(l, "中途解约", (c.bool("special") ? "8 天之后也可以随时解约。" : "可以随时解约。") + "需要支付：已提供服务的费用（按天数计算）＋解约金。解约金为 2 万日元或剩余合同金额的 20%，取较低的一个。多付的部分退还。");
        add(l, "不保证结果", "我们不保证一定配对或结婚。");
        add(l, "前受金保全", "没有设立前受金保全措施。" + (m == 1 ? "服务期间只有 1 个月。" : "费用按月收取，不预收全部费用。"));
        add(l, "特别约定", "没有。请仔细阅读本书面的内容。");
        return Json.map("items", l);
    }
    private static String Billing_YMD(LocalDateTime t) { return t.format(DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日")); }
    private static void add(List<Map<String, Object>> l, String k, String v) { l.add(Json.map("k", k, "v", v)); }
    private static String val(Map<String, Object> s, String k) { Object v = s.get(k); return v == null || v.toString().isBlank() ? "（待填写）" : v.toString(); }

    /** 解约试算。 */
    public Map<String, Object> settlement(Row c) {
        LocalDateTime now = clock.now();
        int paid = (int) db.num("select coalesce(sum(o.amount-o.refunded_amount),0) from orders o join subscriptions s on s.id=o.subscription_id where s.contract_id=? and o.status in ('paid','refunding')", c.lng("id"));
        if (c.str("status").equals("cooling") && now.isBefore(c.time("coolingUntil"))) return Json.map("kind", "cooling", "paid", paid, "used", 0, "fee", 0, "refund", paid, "owed", 0, "until", c.time("coolingUntil"));
        long totalDays = ChronoDays(c.time("startAt"), c.time("endAt")), left = Math.max(0, ChronoDays(c.has("pausedAt") ? c.time("pausedAt") : now, c.time("endAt")));
        int total = c.i("total"), remaining = (int) (total * Math.min(left, totalDays) / totalDays), used = total - remaining;
        int fee = Math.min(20_000, remaining / 5), diff = paid - used - fee;
        return Json.map("kind", "midterm", "paid", paid, "used", used, "remaining", remaining, "fee", fee, "refund", Math.max(0, diff), "owed", Math.max(0, -diff));
    }
    private static long ChronoDays(LocalDateTime a, LocalDateTime b) { return java.time.temporal.ChronoUnit.DAYS.between(a.toLocalDate(), b.toLocalDate()); }

    /** 解约：8 天内全额退款立即执行；中途解约的退款由财务审批后退回。 */
    public Map<String, Object> terminate(long contractId, Long staffId) {
        return db.tx(() -> {
            Row c = db.one("select * from mm_contracts where id=? for update", contractId);
            if (c == null || !Set.of("cooling", "serving", "paused").contains(c.str("status"))) throw ApiException.conflict("合同不在可以解约的状态");
            Map<String, Object> s = settlement(c);
            boolean cooling = s.get("kind").equals("cooling");
            db.exec("update mm_contracts set status='terminated', terminated_at=?, terminate_kind=?, settlement=? where id=?", clock.now(), s.get("kind"), Json.str(s), contractId);
            db.exec("update mm_recs set status='canceled' where contract_id=? and status in ('wait_a','wait_b','arranging','scheduled')", contractId);
            billing.endContractSub(contractId, cooling);
            int left = (int) s.get("refund");
            for (Row o : db.list("select o.* from orders o join subscriptions x on x.id=o.subscription_id where x.contract_id=? and o.status in ('paid','refunding') order by o.id desc", contractId)) {
                if (cooling) { billing.giveBack(o.lng("id"), "8 天内无条件解约，全额退款"); continue; } // 法定全额退款，不用审批
                if (o.str("status").equals("refunding")) continue;
                int amt = Math.min(left, o.i("amount") - o.i("refundedAmount"));
                if (amt <= 0) break;
                billing.requestRefund(o.lng("id"), amt, "红娘服务中途解约结算", false, staffId);
                left -= amt;
            }
            if (!cooling && left > 0) log(contractId, null, "还有 " + Billing.yen(left) + " 日元没有提交退款，因为有订单的另一笔退款正在处理。请财务处理完后补退");
            log(contractId, staffId, (cooling ? "8 天内无条件解约，全额退款 " : "中途解约，应退 ") + Billing.yen((int) s.get("refund")) + " 日元");
            notifier.send(c.lng("userId"), "mm_contract_end", "/mm", "text", cooling ? "合同已无条件解约，已付的 " + Billing.yen((int) s.get("paid")) + " 日元将全额退回。"
                : "合同已解约。已提供服务的费用 " + Billing.yen((int) s.get("used")) + " 日元，解约金 " + Billing.yen((int) s.get("fee")) + " 日元，" + ((int) s.get("refund") > 0 ? "应退 " + Billing.yen((int) s.get("refund")) + " 日元，审核后退回。" : "没有需要退还的金额。"));
            return s;
        });
    }

    public void pause(long contractId, long staffId, boolean on) {
        LocalDateTime now = clock.now();
        db.run(() -> {
            Row c = db.one("select * from mm_contracts where id=? for update", contractId);
            if (c == null) throw ApiException.notFound();
            if (on) {
                if (!c.str("status").equals("serving")) throw ApiException.conflict("只有服务中的合同可以暂停");
                db.exec("update mm_contracts set status='paused', paused_at=? where id=?", now, contractId);
                billing.pauseContract(contractId, null);
                log(contractId, staffId, "暂停服务，暂停期间不计合同期，也不扣款");
            } else {
                if (!c.str("status").equals("paused")) throw ApiException.conflict("合同没有在暂停中");
                if (billing.unpaid(c)) throw ApiException.conflict("合同因为没有扣到款而暂停，会员补交后会自动恢复");
                db.exec("update mm_contracts set status='serving', end_at=?, paused_at=null where id=?", c.time("endAt").plus(Duration.between(c.time("pausedAt"), now)), contractId);
                billing.pauseContract(contractId, c.time("pausedAt"));
                log(contractId, staffId, "恢复服务，合同期顺延");
            }
        });
    }

    // ---------------------------------------------------------------- 次数
    /** 当前是第几个服务月（从 1 开始）。暂停过的合同按顺延后的到期日倒推。 */
    int monthNo(Row c) {
        LocalDateTime base = c.time("endAt").minusMonths(c.i("months")), now = c.has("pausedAt") ? c.time("pausedAt") : clock.now();
        int n = 1;
        while (n < c.i("months") && !base.plusMonths(n).isAfter(now)) n++;
        return n;
    }

    /** used 本月已用；limit 本月上限（含上月顺延）。 */
    public Map<String, Object> usage(Row c) {
        if (!c.has("startAt")) return Json.map("month", 0, "used", 0, "limit", c.i("quota"));
        int m = monthNo(c), q = c.i("quota");
        int used = (int) db.num("select count(*) from mm_recs where contract_id=? and valid_month=?", c.lng("id"), m);
        int before = (int) db.num("select count(*) from mm_recs where contract_id=? and valid_month<?", c.lng("id"), m);
        return Json.map("month", m, "used", used, "limit", cfg.b("mm.carryOver") ? Math.max(q, q * m - before) : q);
    }

    // ---------------------------------------------------------------- 候选人与推荐
    private Filters criteria(Row client, Row contract) {
        client.put("filters", contract.obj("criteria").isEmpty() ? client.obj("filters") : contract.obj("criteria"));
        return Filters.of(client, true);
    }

    private void poolSql(StringBuilder s, List<Object> a, Row me, long id) {
        recs.base(s, a, me, false);
        s.append(" and not exists(select 1 from mm_recs r where r.client_id=? and r.target_id=u.id and r.created_at>?)"); a.add(id); a.add(clock.now().minusDays(90));
        s.append(" and not exists(select 1 from reports r where r.target_id=u.id and r.status in ('open','working','appealing'))");
    }

    public Map<String, Object> candidates(Row contract) {
        long id = contract.lng("userId");
        Row me = recs.me(id);
        Filters f = criteria(me, contract);
        StringBuilder s = new StringBuilder("select u.id,u.birth_date,u.pref,u.settings,u.last_active_at,u.verified_at,p.marriage,p.has_children,p.marry_when,p.accept_children,p.smoking,p.stay_plan,p.education,p.income,p.tags,p.answers,p.completeness,u.single_on,u.invite_used from users u join profiles p on p.user_id=u.id");
        List<Object> a = new ArrayList<>();
        poolSql(s, a, me, id);
        f.sql(s, a, clock.today());
        s.append(" order by u.last_active_at desc limit 300");
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> mine = new HashSet<>(db.list("select code from invite_codes where contract_id=?", contract.lng("id")).stream().map(r -> r.str("code")).toList());
        for (Row r : db.list(s.toString(), a.toArray())) {
            List<String> why = new ArrayList<>();
            int score = (int) Math.round(100 * recs.fitness(me, r, f, why));
            boolean cert = Cards.single(r, clock.today());
            out.add(Json.map("id", r.lng("id"), "single", cert, "invited", r.has("inviteUsed") && mine.contains(r.str("inviteUsed")), "score", score, "why", why, "active", Cards.activeLabel(r.time("lastActiveAt"), clock.now()), "education", Dict.label("education", r.str("education")), "marriage", Dict.label("marriage", r.str("marriage")), "marryWhen", Dict.label("marryWhen", r.str("marryWhen"))));
        }
        // 为这位客户邀请来的人排在最前；已通过单身证明的优先，相当于多 5 分
        out.sort(Comparator.comparingInt(x -> -(int) x.get("score") - (Boolean.TRUE.equals(x.get("single")) ? 5 : 0) - (Boolean.TRUE.equals(x.get("invited")) ? 1000 : 0)));
        List<Map<String, Object>> top = out.subList(0, Math.min(50, out.size()));
        Map<Long, Map<String, Object>> b = cards.brief(top.stream().map(x -> (Long) x.get("id")).toList());
        top.forEach(x -> x.put("card", b.get((Long) x.get("id"))));
        return Json.map("total", out.size(), "items", top);
    }

    public long recommend(Row contract, long target, long staffId, String staffName, String reason, String intro) {
        ApiException.check(reason.codePointCount(0, reason.length()) >= 30, "推荐理由至少写 30 个字");
        long cid = contract.lng("id"), client = contract.lng("userId");
        return db.tx(() -> {
            Row c = db.one("select * from mm_contracts where id=? for update", cid);
            if (!Set.of("cooling", "serving").contains(c.str("status"))) throw ApiException.conflict("合同不在服务中，不能推荐");
            Map<String, Object> u = usage(c);
            long going = db.num("select count(*) from mm_recs where contract_id=? and status in ('wait_a','wait_b')", cid);
            if ((int) u.get("used") + going >= (int) u.get("limit")) throw ApiException.conflict("本月的有效推荐次数已用完，或正在征询的人数已达上限");
            StringBuilder s = new StringBuilder("select u.*, p.* from users u join profiles p on p.user_id=u.id");
            List<Object> a = new ArrayList<>();
            Row me = recs.me(client);
            poolSql(s, a, me, client);
            s.append(" and u.id=?"); a.add(target);
            Row t = db.one(s.toString(), a.toArray());
            if (t == null) throw ApiException.conflict("这位会员现在不能推荐（可能已屏蔽、暂停、有未结案的投诉，或 90 天内推荐过）");
            int score = (int) Math.round(100 * recs.fitness(me, t, criteria(me, c), null));
            LocalDateTime now = clock.now();
            long id = db.insert("insert into mm_recs(contract_id,client_id,target_id,staff_id,reason,intro,score,status,expires_at,created_at) values(?,?,?,?,?,?,?,'wait_a',?,?)", cid, client, target, staffId, reason, intro, score, now.plusDays(cfg.i("mm.replyDays")), now);
            log(cid, staffId, "推荐 " + no(target) + "：" + reason);
            notifier.send(client, "mm_rec", "/mm", "staff", staffName, "days", cfg.i("mm.replyDays"));
            return id;
        });
    }

    private String no(long userId) { return db.one("select member_no from users where id=?", userId).str("memberNo"); }

    /** A 或 B 的回复。双方都同意时计 1 次有效推荐。 */
    public void reply(long userId, long recId, boolean accept, String reason) {
        LocalDateTime now = clock.now();
        db.run(() -> {
            Row r = db.one("select * from mm_recs where id=? for update", recId);
            if (r == null) throw ApiException.notFound();
            boolean isA = r.lng("clientId") == userId && r.str("status").equals("wait_a"), isB = r.lng("targetId") == userId && r.str("status").equals("wait_b");
            if (!isA && !isB) throw ApiException.conflict("这个推荐已经回复过，或已过期");
            if (!r.time("expiresAt").isAfter(now)) throw ApiException.conflict("回复时间已过");
            long cid = r.lng("contractId"), a = r.lng("clientId"), b = r.lng("targetId");
            String col = isA ? "a_replied_at" : "b_replied_at", who = isA ? "客户" : no(b);
            if (!accept) {
                db.exec("update mm_recs set status='declined',decline_by=?,decline_reason=?," + col + "=? where id=?", isA ? "a" : "b", reason, now, recId);
                log(cid, null, who + " 暂不考虑" + (reason == null ? "" : "（" + reason + "）"));
                if (isB) notifier.send(a, "mm_declined", "/mm"); // 只说没有继续，不透露对方的原因
                return;
            }
            events.log("mm_rec_accepted", userId, null, "side", isA ? "a" : "b");
            if (isA) {
                db.exec("update mm_recs set status='wait_b',a_replied_at=?,expires_at=? where id=?", now, now.plusDays(cfg.i("mm.replyDays")), recId);
                log(cid, null, "客户愿意见面，开始征询 " + no(b));
                notifier.send(b, "mm_intro", "/mm", "days", cfg.i("mm.replyDays"));
                return;
            }
            Row c = db.one("select * from mm_contracts where id=? for update", cid);
            db.exec("update mm_recs set status='arranging',b_replied_at=?,expires_at=null,valid_month=? where id=?", now, monthNo(c), recId);
            log(cid, null, no(b) + " 愿意见面，计 1 次有效推荐，待安排见面");
            notifier.send(a, "mm_agreed", "/mm");
            notifier.send(b, "mm_agreed", "/mm");
            if (!db.exists("select 1 from threads where user_id=? and kind='mm' and staff_id is not null", b)) chat.staffThread(b, "mm", r.lng("staffId"));
        });
    }

    private Row active(long recId, String... st) {
        Row r = db.one("select * from mm_recs where id=? for update", recId);
        if (r == null) throw ApiException.notFound();
        if (!List.of(st).contains(r.str("status"))) throw ApiException.conflict("当前状态不能这样操作");
        return r;
    }

    public void meet(long recId, long staffId, LocalDateTime at, String place) {
        ApiException.check(at.isAfter(clock.now()), "见面时间须在现在之后");
        db.run(() -> {
            Row r = active(recId, "arranging", "scheduled");
            db.exec("update mm_recs set status='scheduled',meet_at=?,meet_place=?,reminded=0 where id=?", at, place, recId);
            log(r.lng("contractId"), staffId, "见面时间：" + at.format(MDHM) + "，地点：" + place);
            for (long u : new long[]{r.lng("clientId"), r.lng("targetId")}) {
                notifier.send(u, "mm_meet", "/mm", "time", at.format(MDHM), "place", place);
                chat.append(chat.staffThread(u, "mm", null), "system", null, "见面已安排：" + at.format(MDHM) + "，" + place + "。首次见面请约在公共场所，不要借钱或转账。", List.of(), Json.map("type", "meeting", "at", at, "place", place));
            }
        });
    }

    /** 回访：结果和说明必填。 */
    public void result(long recId, long staffId, String result, String note) {
        db.run(() -> {
            Row r = active(recId, "scheduled", "met");
            if (r.time("meetAt").isAfter(clock.now())) throw ApiException.conflict("还没到见面时间");
            db.exec("update mm_recs set status='reviewed',result=?,result_note=?,reviewed_at=? where id=?", result, note, clock.now(), recId);
            log(r.lng("contractId"), staffId, "回访 " + no(r.lng("targetId")) + "：" + (result.equals("continue") ? "双方愿意继续接触" : "没有继续") + "。" + note);
        });
    }

    // ---------------------------------------------------------------- 定时任务
    public void tick() {
        LocalDateTime now = clock.now();
        Db.each("红娘推荐过期", db.list("select id,contract_id,status,target_id from mm_recs where status in ('wait_a','wait_b') and expires_at<=?", now), r ->
            db.run(() -> { if (db.exec("update mm_recs set status='expired' where id=? and status in ('wait_a','wait_b') and expires_at<=?", r.lng("id"), now) == 1) log(r.lng("contractId"), null, (r.str("status").equals("wait_a") ? "客户" : no(r.lng("targetId"))) + " 没有在期限内回复，按暂不考虑处理"); }));
        db.exec("update mm_recs set status='met' where status='scheduled' and meet_at<=?", now);
        db.exec("update mm_contracts set status='serving' where status='cooling' and cooling_until<=?", now);
        Db.each("红娘合同到期", db.list("select * from mm_contracts where status in ('serving','cooling') and end_at<=?", now), c -> db.run(() -> {
            db.exec("update mm_contracts set status='ended' where id=?", c.lng("id"));
            billing.endContractSub(c.lng("id"), false);
            log(c.lng("id"), null, "合同到期");
            notifier.send(c.lng("userId"), "mm_contract_end", "/mm", "text", "红娘服务合同已到期，感谢你的信任。想继续服务可以联系红娘。");
        }));
    }

    /** 见面前一天 18:00 提醒双方。 */
    public int remindMeetings() {
        LocalDate d = clock.today().plusDays(1);
        List<Row> l = db.list("select * from mm_recs where status='scheduled' and reminded=0 and meet_at>=? and meet_at<?", d.atStartOfDay(), d.plusDays(1).atStartOfDay());
        for (Row r : l) db.run(() -> {
            db.exec("update mm_recs set reminded=1 where id=?", r.lng("id"));
            for (long u : new long[]{r.lng("clientId"), r.lng("targetId")}) notifier.send(u, "mm_remind", "/mm", "time", r.time("meetAt").toLocalTime().toString(), "place", r.str("meetPlace"));
        });
        return l.size();
    }

    // ---------------------------------------------------------------- 会员看到的红娘页
    public Map<String, Object> home(long userId, boolean verified) {
        Row c = db.one("select c.*, s.name staff_name from mm_contracts c join staff s on s.id=c.staff_id where c.user_id=? and c.status<>'withdrawn' order by c.id desc limit 1", userId);
        Row consult = db.one("select id,slot_at,mode,message,status,meeting_info from mm_consults where user_id=? and status<>'canceled' order by id desc limit 1", userId);
        List<Map<String, Object>> list = new ArrayList<>();
        for (Row r : db.list("select r.*, s.name staff_name from mm_recs r join staff s on s.id=r.staff_id where (r.client_id=? or (r.target_id=? and r.a_replied_at is not null and r.status not in ('declined') )) and r.status<>'canceled' order by field(r.status,'wait_a','wait_b','scheduled','arranging','met','reviewed','expired','declined'), r.id desc limit 30", userId, userId)) {
            boolean isA = r.lng("clientId") == userId;
            String st = r.str("status");
            if (!isA && st.equals("expired")) continue;
            long peer = r.lng(isA ? "targetId" : "clientId");
            boolean visible = !Set.of("declined", "expired").contains(st) && vis.canView(userId, peer);
            Map<String, Object> m = Json.map("id", r.lng("id"), "side", isA ? "a" : "b", "status", st, "staff", r.str("staffName"), "text", isA ? r.str("reason") : r.has("intro") ? r.str("intro") : r.str("staffName") + "觉得你们合适，想介绍你们认识。",
                "at", r.time("createdAt"), "expiresAt", r.time("expiresAt"), "meetAt", r.time("meetAt"), "place", r.str("meetPlace"), "canReply", isA && st.equals("wait_a") || !isA && st.equals("wait_b"));
            if (visible) m.put("peer", cards.full(peer, userId));
            else m.put("peerName", db.one("select nickname from profiles where user_id=?", peer).str("nickname"));
            list.add(m);
        }
        Row t = db.one("select id from threads where user_id=? and kind='mm'", userId);
        return Json.map("verified", verified, "prices", Json.map("MM", cfg.i("prices.MM")), "billing", cfg.b("billing.enabled"), "mm", cfg.map("mm"), "trial", cfg.map("trial"), "target", cfg.map("target"), "consult", consult, "recs", list, "threadId", t == null ? null : t.lng("id"),
            "contract", c == null ? null : Json.map("id", c.lng("id"), "no", c.str("no"), "status", c.str("status"), "staff", c.str("staffName"), "kind", c.str("kind"), "months", c.i("months"), "startAt", c.time("startAt"), "endAt", c.time("endAt"), "coolingUntil", c.time("coolingUntil"), "unpaid", billing.unpaid(c), "usage", usage(c)));
    }
}
