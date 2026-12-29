package jp.heartlink.admin;

import jp.heartlink.billing.Billing;
import jp.heartlink.common.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.regex.*;

/** B05 订单与退款、B06 配置、B07 后台账号与日志。 */
@RestController
@RequestMapping("/admin-api")
public class OpsController {
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Billing billing;
    private final Audit audit;
    private final Crypto crypto;

    public OpsController(Db db, AppClock clock, Cfg cfg, Billing billing, Audit audit, Crypto crypto) { this.db = db; this.clock = clock; this.cfg = cfg; this.billing = billing; this.audit = audit; this.crypto = crypto; }

    // ---------------------------------------------------------------- 订单
    private static LocalDate day(String s, LocalDate def) { try { return s == null || s.isBlank() ? def : LocalDate.parse(s); } catch (java.time.format.DateTimeParseException e) { throw ApiException.bad("日期无效"); } }

    @Role({Role.SUPPORT, Role.FINANCE, Role.OPS}) @GetMapping("/orders")
    public Object orders(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "") String status, @RequestParam(required = false) String from, @RequestParam(required = false) String to, @RequestParam(defaultValue = "0") int page) {
        LocalDate a = day(from, clock.today().minusDays(30)), b = day(to, clock.today());
        String w = " from orders where created_at>=? and created_at<? and (?='' or status=?) and (?='' or no=? or member_no=?)";
        Object[] args = {a.atStartOfDay(), b.plusDays(1).atStartOfDay(), status, status, q, q, q};
        Row sum = db.one("select count(*) n, coalesce(sum(if(status in ('paid','refunding','refunded'),amount,0)),0) paid, coalesce(sum(refunded_amount),0) refunded" + w, args);
        Object[] more = Arrays.copyOf(args, args.length + 1);
        more[args.length] = Math.max(0, page) * 50;
        return Json.map("total", sum.i("n"), "paid", sum.dbl("paid"), "refunded", sum.dbl("refunded"), "items", db.list("select id,no,user_id,member_no,kind,item,amount,status,provider,provider_payment_id,method_label,failure,created_at,paid_at,refunded_amount" + w + " order by id desc limit 50 offset ?", more));
    }

    @Role({Role.FINANCE, Role.OPS}) @GetMapping("/orders/export")
    public ResponseEntity<byte[]> export(Staff s, @RequestParam String from, @RequestParam String to) {
        LocalDate a = day(from, clock.today()), b = day(to, clock.today());
        StringBuilder x = new StringBuilder("\uFEFF订单号,会员号,类型,商品,金额（含税）,状态,支付服务商交易号,下单时间,付款时间,已退金额\r\n");
        for (Row r : db.list("select * from orders where created_at>=? and created_at<? order by id", a.atStartOfDay(), b.plusDays(1).atStartOfDay()))
            x.append(String.join(",", csv(r.str("no")), csv(r.str("memberNo")), csv(r.str("kind")), csv(r.str("item")), r.str("amount"), csv(r.str("status")), csv(r.str("providerPaymentId")), csv(r.time("createdAt").toString()), csv(r.has("paidAt") ? r.time("paidAt").toString() : ""), r.str("refundedAmount"))).append("\r\n");
        audit.log(s, "导出订单", null, "from", a.toString(), "to", b.toString());
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=orders-" + a + "_" + b + ".csv").contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).body(x.toString().getBytes(StandardCharsets.UTF_8));
    }
    /** 防止表格软件把内容当公式执行。 */
    static String csv(String v) {
        String t = v == null ? "" : v;
        if (!t.isEmpty() && "=+-@\t\r".indexOf(t.charAt(0)) >= 0) t = "'" + t;
        return "\"" + t.replace("\"", "\"\"") + "\"";
    }

    @Role({Role.SUPPORT, Role.FINANCE, Role.OPS}) @GetMapping("/refunds")
    public Object refunds() {
        return db.list("select r.*, o.no, o.member_no, o.item, o.amount order_amount, a.name requested_name, b.name decided_name from refunds r join orders o on o.id=r.order_id left join staff a on a.id=r.requested_by left join staff b on b.id=r.decided_by order by (r.status in ('requested','failed')) desc, r.id desc limit 200");
    }
    @Role(Role.SUPPORT) @PostMapping("/orders/{id}/refund")
    public Object request(Staff s, @PathVariable long id, @RequestBody Body b) {
        long r = billing.requestRefund(id, b.num("amount", "退款金额", 1, 10_000_000, true), b.text("reason", "原因", 500, true), !Boolean.FALSE.equals(b.get("revoke")), s.id());
        audit.log(s, "申请退款", "refund#" + r, "order", id, "amount", b.get("amount"), "reason", b.get("reason"));
        return Json.map("id", r);
    }
    @Role({Role.FINANCE, Role.OPS}) @PostMapping("/refunds/{id}/decide")
    public Object decide(Staff s, @PathVariable long id, @RequestBody Body b) {
        boolean ok = b.oneOf("action", "approve", "reject").equals("approve");
        String note = b.text("note", "说明", 500, !ok);
        billing.decideRefund(id, ok, note, s.id());
        audit.log(s, ok ? "批准退款" : "驳回退款", "refund#" + id, "note", note);
        return Json.map("ok", true);
    }

    // ---------------------------------------------------------------- 配置
    @Role(Role.OPS) @GetMapping("/config")
    public Object config() {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : Cfg.defaults().keySet()) out.put(k, cfg.get(k));
        Map<String, Object> tpl = new LinkedHashMap<>();
        jp.heartlink.notify.Notifier.TPL.forEach((k, t) -> tpl.put(k, Json.map("title", t.title(), "body", t.body())));
        return Json.map("values", out, "templates", tpl, "changes", db.list("select staff_name,target,detail,created_at from audit_logs where action='修改配置' order by id desc limit 30"));
    }

    @Role(Role.OPS) @PutMapping("/config/{key}")
    public Object setConfig(Staff s, @PathVariable String key, @RequestBody Body b) {
        ApiException.check(Cfg.defaults().containsKey(key), "没有这个配置项");
        ApiException.check(b.flag("confirm"), "修改配置须二次确认");
        Object v = b.get("value"), before = cfg.get(key);
        validate(key, Cfg.defaults().get(key), v);
        cfg.set(key, v, s.id());
        audit.log(s, "修改配置", key, "before", before, "after", v);
        return Json.map("value", cfg.get(key));
    }

    private static final Set<String> PRICES = Set.of("super.price", "single.price", "trial.price", "target.price", "target.successFee", "meetups.price");
    private static final Map<String, int[]> RANGES = Map.ofEntries(Map.entry("terms.remindDays", new int[]{1, 30}), Map.entry("terms.leaveMonths", new int[]{1, 60}), Map.entry("invite.rewardDays", new int[]{0, 90}), Map.entry("invite.perMember", new int[]{0, 1000}),
        Map.entry("single.replyDays", new int[]{1, 14}), Map.entry("single.payDays", new int[]{1, 14}), Map.entry("single.openMax", new int[]{1, 20}), Map.entry("trial.quota", new int[]{1, 20}), Map.entry("target.months", new int[]{1, 12}), Map.entry("target.quota", new int[]{1, 50}),
        Map.entry("target.refundDays", new int[]{0, 365}), Map.entry("target.payDays", new int[]{1, 90}), Map.entry("target.reportDays", new int[]{1, 60}), Map.entry("meetups.pickHours", new int[]{1, 336}), Map.entry("meetups.pickMax", new int[]{1, 50}), Map.entry("mm.maxClients", new int[]{1, 200}), Map.entry("steady.checkDays", new int[]{7, 365}), Map.entry("stories.minDays", new int[]{0, 365}));

    /** 类型必须和默认值一致；数字不能为负（-1 表示不限的额度除外）；正则必须能编译。 */
    private void validate(String path, Object def, Object v) {
        if (def instanceof Map<?, ?> d) {
            ApiException.check(v instanceof Map, path + " 的格式不正确");
            ((Map<?, ?>) v).forEach((k, x) -> { if (d.get(k) != null) validate(path + "." + k, d.get(k), x); else ApiException.check(path.equals("templates"), "没有配置项 " + path + "." + k); });
        } else if (def instanceof Number) ApiException.check(v instanceof Number n && n.doubleValue() >= (path.startsWith("quotas") ? -1 : 0), path + " 须是不小于 0 的数字");
        else if (def instanceof Boolean) ApiException.check(v instanceof Boolean, path + " 须是开或关");
        else if (def instanceof String) ApiException.check(v instanceof String t && t.length() <= 300, path + " 须是文字");
        else if (def instanceof List<?>) {
            ApiException.check(v instanceof List, path + " 的格式不正确");
            if (path.startsWith("rejects.")) ApiException.check(!((List<?>) v).isEmpty() && ((List<?>) v).size() <= 12 && ((List<?>) v).stream().allMatch(x -> x instanceof String t && !t.isBlank() && t.length() <= 40), "驳回原因每项须有 1–12 条，每条最多 40 字");
            if (path.equals("openPrefs")) ApiException.check(Dict.prefs().keySet().containsAll((List<?>) v) && ((List<?>) v).stream().allMatch(p -> !Dict.prefs().get(p).isEmpty()), "只能开放已录入区市的都道府县");
            if (path.equals("risk.rules")) for (Object r : (List<?>) v) {
                ApiException.check(r instanceof Map<?, ?> m && m.get("code") instanceof String && m.get("label") instanceof String && List.of("fraud", "contact").contains(m.get("kind")), "风险规则缺少名称或类型");
                for (String p : Json.strings(((Map<?, ?>) r).get("patterns"))) try { Pattern.compile(p); } catch (PatternSyntaxException e) { throw ApiException.bad("正则写错了：" + p); }
            }
        }
        if (PRICES.contains(path) || path.startsWith("prices.")) ApiException.check(((Number) v).intValue() >= 50, "价格不能低于 50 日元（支付服务商的最低金额）");
        if (RANGES.get(path) instanceof int[] r) ApiException.check(((Number) v).intValue() >= r[0] && ((Number) v).intValue() <= r[1], path + " 应在 " + r[0] + "–" + r[1] + " 之间");
        if (path.equals("billing.enabled") && Boolean.TRUE.equals(v)) ApiException.check(!cfg.s("seller.name").isBlank() && !cfg.s("seller.address").isBlank(), "请先填写经营者信息（特商法表记）再打开付费功能");
    }

    // ---------------------------------------------------------------- 后台账号与日志
    @Role({}) @GetMapping("/staff")
    public Object staff() { return db.list("select id,login,name,role,is_lead,active,totp_ready,created_at,last_login_at from staff order by id"); }

    private static String pass(Body b, boolean required) {
        String p = b.text("password", "初始密码", 100, required);
        ApiException.check(p == null || p.length() >= 10, "密码至少 10 位");
        return p;
    }
    @Role({}) @PostMapping("/staff")
    public Object addStaff(Staff s, @RequestBody Body b) {
        String login = b.text("login", "账号", 40, true), role = b.oneOf("role", "reviewer", "matchmaker", "support", "ops", "finance", "admin");
        long id = db.insert("insert into staff(login,name,role,is_lead,pass_hash,created_at) values(?,?,?,?,?,?)", login, b.text("name", "姓名", 40, true), role, b.flag("lead"), Crypto.passHash(pass(b, true)), clock.now());
        audit.log(s, "新增后台账号", login, "role", role);
        return Json.map("id", id);
    }
    @Role({}) @PutMapping("/staff/{id}")
    public Object editStaff(Staff s, @PathVariable long id, @RequestBody Body b) {
        Row old = db.one("select login,role,is_lead,active from staff where id=?", id);
        if (old == null) throw ApiException.notFound();
        String role = b.oneOf("role", "reviewer", "matchmaker", "support", "ops", "finance", "admin");
        boolean active = b.flag("active");
        ApiException.check(id != s.id() || active && role.equals("admin"), "不能停用自己或去掉自己的管理员角色");
        String p = pass(b, false);
        db.run(() -> {
            db.exec("update staff set name=?,role=?,is_lead=?,active=? where id=?", b.text("name", "姓名", 40, true), role, b.flag("lead"), active, id);
            if (p != null) db.exec("update staff set pass_hash=? where id=?", Crypto.passHash(p), id);
            if (b.flag("resetTotp")) db.exec("update staff set totp_enc=null,totp_ready=0 where id=?", id);
            if (!active || p != null || b.flag("resetTotp") || !role.equals(old.str("role"))) db.exec("delete from staff_sessions where staff_id=?", id);
        });
        audit.log(s, "修改后台账号", old.str("login"), "before", old, "after", Json.map("role", role, "lead", b.flag("lead"), "active", active, "passwordChanged", p != null, "totpReset", b.flag("resetTotp")));
        return Json.map("ok", true);
    }
    @Role({}) @GetMapping("/audit")
    public Object auditLogs(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "0") int page) {
        String like = "%" + q.replaceAll("[%_\\\\]", "") + "%";
        return Json.map("total", db.num("select count(*) from audit_logs where ?='' or staff_name like ? or action like ? or target like ?", q, like, like, like),
            "items", db.list("select * from audit_logs where ?='' or staff_name like ? or action like ? or target like ? order by id desc limit 50 offset ?", q, like, like, like, Math.max(0, page) * 50));
    }
}
