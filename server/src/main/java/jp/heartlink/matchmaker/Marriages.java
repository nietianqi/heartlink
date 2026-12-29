package jp.heartlink.matchmaker;

import jp.heartlink.billing.*;
import jp.heartlink.common.*;
import jp.heartlink.notify.Notifier;
import org.springframework.stereotype.Component;

import java.time.*;
import java.util.*;

/**
 * 定向寻偶的成婚费。红娘记录成婚 → 会员在 App 里确认 → 期限内付款；
 * 确认后规定天数内没有登记并分手的，全额退还。只对写明成婚费的合同有效。
 */
@Component
public class Marriages implements Shop {
    private final Db db;
    private final AppClock clock;
    private final Billing billing;
    private final MmService mm;
    private final Notifier notifier;
    private final Events events;

    public Marriages(Db db, AppClock clock, Billing billing, MmService mm, Notifier notifier, Events events) { this.db = db; this.clock = clock; this.billing = billing; this.mm = mm; this.notifier = notifier; this.events = events; }

    private static String what(Row m) { return m.str("kind").equals("registered") ? "已经登记结婚" : "双方书面确认结婚意思"; }

    /** 红娘记录。双方书面确认的，要先拿到双方的书面确认。 */
    public long report(Row contract, long staffId, String kind, LocalDate on, String partner, String note) {
        ApiException.check(!on.isAfter(clock.today()), "日期不能晚于今天");
        return db.tx(() -> {
            Row c = db.one("select * from mm_contracts where id=? for update", contract.lng("id"));
            if (c.i("successFee") <= 0 || !c.has("startAt")) throw ApiException.conflict("这份合同没有约定成婚费");
            ApiException.check(!on.isBefore(c.time("startAt").toLocalDate()), "日期不能早于合同开始的日子");
            if (db.exists("select 1 from mm_marriages where contract_id=? and status in ('reported','confirmed','paid')", c.lng("id"))) throw ApiException.conflict("已经记录过成婚了");
            long id = db.insert("insert into mm_marriages(contract_id,user_id,staff_id,kind,happened_on,partner,note,fee,status,created_at) values(?,?,?,?,?,?,?,?,'reported',?)", c.lng("id"), c.lng("userId"), staffId, kind, on, partner, note, c.i("successFee"), clock.now());
            mm.log(c.lng("id"), staffId, "记录成婚：" + (kind.equals("registered") ? "已经登记结婚" : "双方书面确认结婚意思") + "，" + on + "，对方：" + partner);
            notifier.send(c.lng("userId"), "marry_check", "/mm");
            return id;
        });
    }

    private Row lock(long id, String... st) {
        Row m = db.one("select * from mm_marriages where id=? for update", id);
        if (m == null) throw ApiException.notFound();
        if (!List.of(st).contains(m.str("status"))) throw ApiException.conflict("当前状态不能这样操作");
        return m;
    }

    /** 会员确认，或告诉红娘不对。 */
    public void answer(long userId, long id, boolean yes, String note) {
        db.run(() -> {
            Row m = lock(id, "reported");
            if (m.lng("userId") != userId) throw ApiException.notFound();
            Row c = db.one("select * from mm_contracts where id=?", m.lng("contractId"));
            if (yes) {
                LocalDate d = clock.today();
                db.exec("update mm_marriages set status='confirmed',confirmed_at=?,due_on=?,refund_until=? where id=?", clock.now(), d.plusDays(c.i("payDays")), d.plusDays(c.i("refundDays")), id);
                events.log("marriage_confirmed", userId, null, "kind", m.str("kind"));
            } else db.exec("update mm_marriages set status='withdrawn' where id=?", id);
            mm.log(c.lng("id"), null, yes ? "客户确认成婚，" + d(clock.today().plusDays(c.i("payDays"))) + " 前付成婚费" : "客户说成婚记录不对" + (note == null ? "" : "：" + note));
        });
    }
    private static String d(LocalDate x) { return x.format(Billing.YMD); }

    /** 红娘撤回写错的记录。 */
    public void withdraw(long id, long staffId) {
        db.run(() -> { Row m = lock(id, "reported", "confirmed"); db.exec("update mm_marriages set status='withdrawn' where id=?", id); mm.log(m.lng("contractId"), staffId, "撤回成婚记录"); });
    }

    /** 没有登记并分手：在期限内的全额退还，由财务审批。已经登记结婚的不适用。 */
    public void broken(long id, long staffId, String note) {
        db.run(() -> {
            Row m = lock(id, "confirmed", "paid");
            if (m.str("kind").equals("registered")) throw ApiException.conflict("已经登记结婚的，不适用分手退款");
            boolean paid = m.str("status").equals("paid");
            if (paid && clock.today().isAfter(m.date("refundUntil"))) throw ApiException.conflict("已经过了退款期限（" + d(m.date("refundUntil")) + "）");
            if (paid && db.exists("select 1 from orders where id=? and status='refunding'", m.lng("orderId"))) throw ApiException.conflict("成婚费有一笔退款正在处理，请等财务处理完再记录");
            db.exec("update mm_marriages set status='broken',broken_at=? where id=?", clock.now(), id);
            mm.log(m.lng("contractId"), staffId, "没有登记并分手" + (paid ? "，成婚费全额退还，等财务审批" : "，不用付成婚费") + "。" + note);
            if (paid) {
                Row o = db.one("select * from orders where id=?", m.lng("orderId"));
                int amt = o.i("amount") - o.i("refundedAmount");
                if (amt > 0) billing.requestRefund(o.lng("id"), amt, "成婚确认后 " + db.num("select refund_days from mm_contracts where id=?", m.lng("contractId")) + " 天内没有登记并分手，全额退还成婚费", false, staffId);
            }
        });
    }

    // ---------------------------------------------------------------- 付款
    @Override public String item() { return "MARRY"; }
    @Override public String kind() { return "marry"; }

    @Override public Goods quote(long userId, long ref) {
        Row m = db.one("select m.*, c.no from mm_marriages m join mm_contracts c on c.id=m.contract_id where m.id=? and m.user_id=?", ref, userId);
        if (m == null) throw ApiException.notFound();
        if (!m.str("status").equals("confirmed")) throw ApiException.conflict(m.str("status").equals("paid") ? "成婚费已经付过了" : "现在不用付成婚费");
        return new Goods("成婚费", m.i("fee"), List.of(
            Billing.term("商品", "成婚费（合同 " + m.str("no") + "）"),
            Billing.term("价格", Billing.yen(m.i("fee")) + " 日元（含税）"),
            Billing.term("依据", what(m) + "，" + d(m.date("happenedOn"))),
            Billing.term("付款时间", "现在一次性支付，付款期限是 " + d(m.date("dueOn"))),
            Billing.term("如何取消", "单次付款，没有自动续费"),
            Billing.term("退款", m.str("kind").equals("registered") ? "已经登记结婚，付款后不退款；重复扣款或系统故障时全额退款" : "到 " + d(m.date("refundUntil")) + " 为止，没有登记并分手的，全额退还"),
            billing.cardTerm()));
    }

    @Override public String deliver(Row order, long ref) {
        Row m = db.one("select * from mm_marriages where id=? for update", ref);
        if (m == null || !m.str("status").equals("confirmed")) return "成婚记录已经撤回，不用付款";
        db.exec("update mm_marriages set status='paid',order_id=?,paid_at=? where id=?", order.lng("id"), clock.now(), ref);
        mm.log(m.lng("contractId"), null, "客户已付成婚费 " + Billing.yen(order.i("amount")) + " 日元");
        return null;
    }

    /** 付款期限前 3 天和过期后，各提醒一次。 */
    public void remind() {
        LocalDate t = clock.today();
        for (Row m : db.list("select user_id,due_on,fee from mm_marriages where status='confirmed' and (due_on=? or due_on=?)", t.plusDays(3), t.minusDays(1)))
            notifier.send(m.lng("userId"), "marry_due", "/mm", "date", d(m.date("dueOn")), "amount", Billing.yen(m.i("fee")));
    }

    public List<Row> of(long contractId) { return db.list("select id,kind,happened_on,partner,note,fee,status,confirmed_at,due_on,refund_until,paid_at,broken_at,created_at from mm_marriages where contract_id=? order by id desc", contractId); }
    /** 会员看到的：最近一条没有撤回的。 */
    public Row latest(long userId) { return db.one("select id,kind,happened_on,partner,fee,status,due_on,refund_until,paid_at from mm_marriages where user_id=? and status<>'withdrawn' order by id desc limit 1", userId); }
}
