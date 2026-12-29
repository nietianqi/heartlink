package jp.heartlink;

import jp.heartlink.common.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** 红娘体验、定向寻偶和成婚费、线下活动。 */
class ServiceTest extends TestBase {
    void set(String key, Object... kv) { Map<String, Object> m = new LinkedHashMap<>(cfg.map(key)); m.putAll(Json.map(kv)); cfg.set(key, m, null); }

    /** 签约前须先做过咨询。 */
    private void consulted(Http h, Http mm) { db.exec("insert into mm_consults(user_id,slot_at,mode,status,staff_id,created_at,done_at) values(?,?,'video','done',?,?,?)", h.id, clock.now(), mm.id, clock.now(), clock.now()); }

    private long sign(Http h, Http mm, String kind) {
        billing(true);
        consulted(h, mm);
        long c = mm.post("/admin-api/mm/contracts", "userId", h.id, "kind", kind).ok().num("id");
        card(h, "4242");
        h.post("/api/mm/contracts/" + c + "/accept", "electronic", true, "outline", true).ok();
        assertEquals("paid", buy(h, "MM", "contractId", c).ok().at("status"));
        return c;
    }

    @Test void 红娘体验一个月_只能用一次_不续费() {
        Http a = member("子墨", "m", 32), mm = staff("matchmaker");
        assertEquals(400, mm.post("/admin-api/mm/contracts", "userId", a.id, "kind", "trial").status(), "没有开放");
        assertEquals(1, mm.get("/admin-api/mm/kinds").ok().size("items"));
        set("trial", "enabled", true);
        assertEquals(12800, mm.get("/admin-api/mm/kinds").ok().num("items.1.fee"));
        long c = sign(a, mm, "trial");
        assertEquals("serving", mm.get("/admin-api/mm/consults").ok().at("0.contract"));
        Row o = db.one("select * from orders where user_id=?", a.id);
        assertEquals(12800, o.i("amount"));
        assertEquals("serving", db.one("select status from mm_contracts where id=?", c).str("status"), "不属于特定继续的服务，没有 8 天解约期");
        String doc = a.get("/api/mm/contracts/" + c).ok().toString();
        assertTrue(doc.contains("共 1 次有效推荐") && doc.contains("12,800 日元（含税）。没有入会费、成婚费"), doc);
        stay();
        clock.setFixed(T0.plusMonths(1).plusHours(2));
        jobs.runAll();
        assertEquals(1, db.num("select count(*) from orders where user_id=?", a.id));
        assertEquals("ended", db.one("select status from mm_contracts where id=?", c).str("status"));
        mm = relogin(mm);
        assertEquals(409, mm.post("/admin-api/mm/contracts", "userId", a.id, "kind", "trial").status());
    }

    @Test void 定向寻偶的合同写明成婚费_站外人选用邀请码() {
        set("target", "enabled", true);
        Http a = member("子墨", "m", 32), mm = staff("matchmaker");
        long c = sign(a, mm, "target");
        Row k = db.one("select * from mm_contracts where id=?", c);
        assertEquals(119400, k.i("total"));
        assertEquals("cooling", k.str("status"));
        String doc = a.get("/api/mm/contracts/" + c).ok().toString();
        assertTrue(doc.contains("成婚费") && doc.contains("110,000 日元") && doc.contains("90 天内没有登记并分手的，全额退还") && doc.contains("没有入会费。"), doc);
        assertEquals(400, mm.post("/admin-api/mm/clients/" + c + "/codes", "note", "大学同学").status(), "须先得到本人同意");
        String code = mm.post("/admin-api/mm/clients/" + c + "/codes", "note", "大学同学", "consent", true).ok().at("codes.0.code");
        Http w = login(phone());
        w.post("/api/auth/register", "adult", true, "single", true, "resident", true, "gender", "f", "birthDate", clock.today().minusYears(30).toString(), "pref", "东京都", "city", "江东区", "invite", code).ok();
        assertEquals(1, db.num("select used from invite_codes where code=?", code));
        // 每两周沟通一次进展
        Http me = relogin(mm);
        assertEquals("0", todo(me, "定向寻偶：该沟通进展了"));
        days(15);
        me = relogin(mm);
        assertEquals("1", todo(me, "定向寻偶：该沟通进展了"));
        me.post("/admin-api/mm/clients/" + c + "/report", "text", "这两周看了 12 位，约了 2 位", "minutes", 90).ok();
        assertEquals("0", todo(me, "定向寻偶：该沟通进展了"));
        assertEquals(1.5, ((Number) me.get("/admin-api/mm/clients/" + c).ok().at("hours")).doubleValue());
    }
    private static String todo(Http h, String label) {
        for (Object o : (List<?>) h.get("/admin-api/dashboard").ok().at("todo")) if (label.equals(((Map<?, ?>) o).get("label"))) return ((Map<?, ?>) o).get("count").toString();
        return null;
    }

    @Test void 成婚费_会员确认后付款_90天内分手全额退() {
        set("target", "enabled", true);
        Http a = member("子墨", "m", 32), mm = staff("matchmaker"), fin = staff("finance");
        long c = sign(a, mm, "target");
        stay();
        days(60);
        jobs.runAll();
        mm = relogin(mm);
        String on = clock.today().toString();
        assertEquals(400, mm.post("/admin-api/mm/clients/" + c + "/marriages", "kind", "agreed", "on", on, "partner", "M-10099").status(), "须有书面确认");
        long m = mm.post("/admin-api/mm/clients/" + c + "/marriages", "kind", "agreed", "on", on, "partner", "M-10099", "written", true).ok().num("marriages.0.id");
        assertEquals(409, a.post("/api/checkout/preview", "item", "MARRY", "ref", m).status(), "会员没确认前不能收");
        a.post("/api/mm/marriages/" + m, "yes", true).ok();
        card(a, "4242");
        assertEquals("paid", buy(a, "MARRY", "ref", m).ok().at("status"));
        assertEquals(110000, db.num("select amount from orders where kind='marry'"));
        days(30);
        mm = relogin(mm);
        mm.post("/admin-api/mm/clients/" + c + "/marriages/" + m, "action", "broken", "note", "双方书面说明").ok();
        fin = relogin(fin);
        long rf = db.num("select max(id) from refunds");
        fin.post("/admin-api/refunds/" + rf + "/decide", "action", "approve").ok();
        assertEquals("refunded", db.one("select status from orders where kind='marry'").str("status"));
    }

    @Test void 会员说成婚记录不对时不用付() {
        set("target", "enabled", true);
        Http a = member("子墨", "m", 32), mm = staff("matchmaker");
        long c = sign(a, mm, "target");
        long m = mm.post("/admin-api/mm/clients/" + c + "/marriages", "kind", "registered", "on", clock.today().toString(), "partner", "M-10099").ok().num("marriages.0.id");
        a.post("/api/mm/marriages/" + m, "yes", false, "note", "还没有登记").ok();
        assertEquals("withdrawn", db.one("select status from mm_marriages where id=?", m).str("status"));
        assertEquals(409, a.post("/api/checkout/preview", "item", "MARRY", "ref", m).status());
        // 基础套餐没有成婚费
        db.exec("update mm_contracts set success_fee=0 where id=?", c);
        assertEquals(409, mm.post("/admin-api/mm/clients/" + c + "/marriages", "kind", "registered", "on", clock.today().toString(), "partner", "M-10099").status());
    }

    @Test void 红娘客户数上限和单身证明要求() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), mm = staff("matchmaker");
        consulted(a, mm);
        consulted(b, mm);
        set("mm", "needSingle", true, "maxClients", 1);
        assertEquals(409, mm.post("/admin-api/mm/contracts", "userId", a.id, "months", 3).status(), "没有单身证明");
        db.exec("update users set single_on=? where id in (?,?)", clock.today(), a.id, b.id);
        mm.post("/admin-api/mm/contracts", "userId", a.id, "months", 3).ok();
        assertEquals(409, mm.post("/admin-api/mm/contracts", "userId", b.id, "months", 3).status(), "超过客户上限");
    }

    // ---------------------------------------------------------------- 线下活动
    private long event(Http ops, Object... more) {
        Map<String, Object> m = Json.map("title", "上野散步茶会", "body", "先散步，再喝茶。", "pref", "东京都", "area", "上野", "place", "上野公园某茶室 2 楼", "startAt", clock.today().plusDays(10) + "T14:00", "endAt", clock.today().plusDays(10) + "T17:00", "closeAt", clock.today().plusDays(9) + "T20:00", "price", 3300, "capM", 2, "capF", 2);
        m.putAll(Json.map(more));
        Object[] kv = m.entrySet().stream().flatMap(e -> java.util.stream.Stream.of(e.getKey(), e.getValue())).toArray();
        long id = ops.post("/admin-api/meetups", kv).ok().num("id");
        ops.post("/admin-api/meetups/" + id + "/publish").ok();
        return id;
    }

    @Test void 活动报名付款_签到_互相选中后可以聊天() {
        billing(true);
        set("meetups", "enabled", true);
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), ops = staff("ops");
        long id = event(ops);
        Res e = a.get("/api/meetups/" + id).ok();
        assertFalse(e.toString().contains("某茶室"), "没报名看不到详细地点");
        assertEquals(409, a.post("/api/meetups/" + id + "/join").status(), "要付款");
        for (Http h : List.of(a, b)) { card(h, "4242"); assertEquals("paid", buy(h, "EVENT", "ref", id).ok().at("status")); }
        assertEquals("上野公园某茶室 2 楼", a.get("/api/meetups/" + id).ok().at("ticket.place"));
        assertEquals(409, a.post("/api/checkout/preview", "item", "EVENT", "ref", id).status(), "不能重复报名");
        assertEquals(400, ops.post("/admin-api/meetups/" + id + "/check-in", "signupId", 1, "on", true).status(), "没到时间不能签到");
        String face = "/api/photos/" + db.num("select id from photos where user_id=? limit 1", b.id) + "/card";
        assertEquals(404, a.get(face).status(), "只是都报了名，还看不到对方的照片");
        clock.setFixed(T0.plusDays(10).withHour(13));
        ops = relogin(ops);
        for (Object p : (List<?>) ops.get("/admin-api/meetups/" + id).ok().at("people")) ops.post("/admin-api/meetups/" + id + "/check-in", "signupId", ((Map<?, ?>) p).get("id"), "on", true).ok();
        clock.setFixed(T0.plusDays(10).withHour(17).plusMinutes(5));
        jobs.runAll();
        assertTrue(notified(a.id, "meetup_pick"));
        assertEquals(b.id, a.get("/api/meetups/" + id + "/people").ok().num("items.0.id"));
        assertEquals(200, a.get(face).status(), "都到场后，选人时能看到照片和资料");
        assertEquals(200, a.get("/api/members/" + b.id).status());
        assertNull(a.post("/api/meetups/" + id + "/picks", "to", b.id, "on", true).ok().at("matched"));
        assertFalse(b.get("/api/meetups/" + id + "/people").ok().toString().contains("\"picked\":true"), "不告诉对方谁选了自己");
        long t = b.post("/api/meetups/" + id + "/picks", "to", a.id, "on", true).ok().num("matched");
        a.post("/api/threads/" + t + "/messages", "text", "今天很开心").ok();
        clock.setFixed(T0.plusDays(13));
        assertEquals(409, a.get("/api/meetups/" + id + "/people").status(), "超过 48 小时不能再选");
    }

    @Test void 活动取消和退款() {
        billing(true);
        set("meetups", "enabled", true);
        Http a = member("子墨", "m", 32), b = member("晨光", "m", 30), c = member("一凡", "m", 28), ops = staff("ops");
        long id = event(ops);
        for (Http h : List.of(a, b, c)) card(h, "4242");
        buy(a, "EVENT", "ref", id).ok();
        buy(b, "EVENT", "ref", id).ok();
        assertEquals("男性名额已满", c.post("/api/checkout/preview", "item", "EVENT", "ref", id).at("message"));
        a.post("/api/meetups/" + id + "/cancel").ok();
        assertEquals("refunded", db.one("select status from orders where user_id=?", a.id).str("status"), "3 天前取消全额退");
        buy(c, "EVENT", "ref", id).ok();
        assertEquals(409, ops.put("/admin-api/meetups/" + id, "title", "上野散步茶会", "body", "x", "pref", "东京都", "area", "上野", "place", "别的地方", "startAt", clock.today().plusDays(10) + "T14:00", "endAt", clock.today().plusDays(10) + "T17:00", "closeAt", clock.today().plusDays(9) + "T20:00", "price", 3300, "capM", 2, "capF", 2).status(), "有人报名后不能改地点");
        days(8);
        b.post("/api/meetups/" + id + "/cancel").ok();
        assertEquals("paid", db.one("select status from orders where user_id=?", b.id).str("status"), "3 天内取消不退");
        ops = relogin(ops);
        ops.post("/admin-api/meetups/" + id + "/cancel", "why", "台风", "confirm", true).ok();
        assertEquals("refunded", db.one("select status from orders where user_id=?", c.id).str("status"), "主办方取消全额退");
        assertTrue(notified(c.id, "meetup_canceled"));
    }

    @Test void 内测期报名现场付款_年龄和认证检查() {
        set("meetups", "enabled", true);
        Http a = member("子墨", "m", 32), old = member("家齐", "m", 55), ops = staff("ops");
        Http raw = submitted("m", 30);
        db.exec("update users set profile_status='approved' where id=?", raw.id);
        long id = event(ops, "ageMin", 25, "ageMax", 45);
        assertEquals(403, raw.post("/api/meetups/" + id + "/join").status(), "没有年龄确认不能报名");
        assertEquals(409, old.post("/api/meetups/" + id + "/join").status(), "年龄不符");
        assertEquals("onsite", a.post("/api/meetups/" + id + "/join").ok().at("ticket.pay"));
        assertEquals(3300, a.get("/api/meetups/" + id).ok().num("ticket.price"));
        assertEquals(409, a.post("/api/meetups/" + id + "/join").status());
    }

    // ---------------------------------------------------------------- 退款的边角情况
    private long meetup(Http ops) {
        set("meetups", "enabled", true);
        String d = clock.today().plusDays(10).toString();
        long id = ops.post("/admin-api/meetups", "title", "咖啡会", "body", "聊天", "pref", "东京都", "area", "新宿", "place", "新宿某店", "startAt", d + "T14:00", "endAt", d + "T16:00", "closeAt", d + "T12:00", "price", 3300, "capM", 5, "capF", 5).ok().num("id");
        ops.post("/admin-api/meetups/" + id + "/publish").ok();
        return id;
    }

    @Test void 部分退款还没审批时活动取消_剩下的也要退() {
        billing(true);
        Http ops = staff("ops"), sup = staff("support"), fin = staff("finance"), a = member("子墨", "m", 32), b = member("明轩", "m", 33);
        long id = meetup(ops);
        for (Http h : List.of(a, b)) { card(h, "4242"); buy(h, "EVENT", "ref", id).ok(); }
        long oa = db.num("select id from orders where user_id=?", a.id), ob = db.num("select id from orders where user_id=?", b.id);
        long ra = sup.post("/admin-api/orders/" + oa + "/refund", "amount", 1000, "reason", "迟到补偿", "revoke", false).ok().num("id"), rb = sup.post("/admin-api/orders/" + ob + "/refund", "amount", 1000, "reason", "迟到补偿", "revoke", false).ok().num("id");
        ops.post("/admin-api/meetups/" + id + "/cancel", "why", "台风", "confirm", true).ok();
        fin.post("/admin-api/refunds/" + ra + "/decide", "action", "approve").ok();
        fin.post("/admin-api/refunds/" + rb + "/decide", "action", "reject", "note", "不符合").ok();
        for (long o : List.of(oa, ob)) assertEquals("3300 refunded", db.one("select concat(refunded_amount,' ',status) x from orders where id=?", o).str("x"));
    }

    @Test void 注销以后才批准的退款也能完成() {
        billing(true);
        Http sup = staff("support"), fin = staff("finance"), a = member("子墨", "m", 32);
        card(a, "4242");
        set("super", "enabled", true);
        buy(a, "SUPER", "qty", 1).ok();
        long r = sup.post("/admin-api/orders/" + db.num("select id from orders") + "/refund", "amount", 100, "reason", "系统故障").ok().num("id");
        db.exec("update users set status='pending_delete', status_before_delete='open', delete_requested_at=?, delete_reasons='[]' where id=?", clock.now(), a.id);
        days(8);
        jobs.runAll();
        assertEquals(0, db.num("select count(*) from users where id=?", a.id));
        relogin(fin).post("/admin-api/refunds/" + r + "/decide", "action", "approve").ok();
        assertEquals("done", db.one("select status from refunds").str("status"));
    }

    @Test void 冷静期解约_有退款在处理时也全额退() {
        Http a = member("子墨", "m", 32), mm = staff("matchmaker"), sup = staff("support"), fin = staff("finance");
        long c = contract(a, mm), o = db.num("select id from orders");
        long r = sup.post("/admin-api/orders/" + o + "/refund", "amount", 1000, "reason", "补偿", "revoke", false).ok().num("id");
        a.post("/api/mm/contracts/" + c + "/terminate", "confirm", true).ok();
        fin.post("/admin-api/refunds/" + r + "/decide", "action", "approve").ok();
        assertEquals("refunded", db.one("select status from orders where id=?", o).str("status"));
    }

    @Test void 没付的成婚费_付清前不能注销() {
        billing(true);
        Http a = member("子墨", "m", 32);
        long c = db.insert("insert into mm_contracts(no,user_id,staff_id,kind,months,monthly_fee,total,success_fee,refund_days,pay_days,quota,status,special,criteria,start_at,end_at,created_at) values('MM-1',?,1,'target',3,39800,119400,110000,90,14,3,'ended',1,'{}',?,?,?)", a.id, T0.minusMonths(4), T0.minusMonths(1), T0.minusMonths(4));
        db.exec("insert into mm_marriages(contract_id,user_id,staff_id,kind,happened_on,partner,note,fee,status,due_on,refund_until,created_at) values(?,?,1,'registered',?,'M-2','',110000,'confirmed',?,?,?)", c, a.id, T0.toLocalDate(), T0.toLocalDate().plusDays(14), T0.toLocalDate().plusDays(90), T0);
        assertEquals(110000, a.get("/api/account/delete-check").ok().num("marriage.fee"));
    }
}
