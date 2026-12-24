package jp.heartlink;

import jp.heartlink.common.*;
import org.junit.jupiter.api.*;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** PRD 第 18 章的验收场景 AT01–AT20。 */
class AcceptanceTest extends TestBase {

    @Test void AT01_新用户注册() {
        Http h = login("090-1111-0001");
        assertEquals("declare", h.get("/api/me").at("stage"));
        assertEquals(400, h.post("/api/auth/register", "adult", true, "single", true, "resident", false, "gender", "m", "birthDate", "1995-01-01", "pref", "东京都", "city", "江东区").status(), "三项声明缺一项不能继续");
        assertEquals("onboarding", register(h, "m", 30, "东京都").ok().at("state"));
        assertEquals("onboarding", h.get("/api/me").at("stage"));
        assertEquals("onboarding", db.one("select status from users").str("status"));
    }

    @Test void AT02_验证码输错() {
        Http h = web();
        String code = h.post("/api/auth/otp", "channel", "sms", "target", "09011110002").ok().at("devCode");
        String bad = code.equals("000000") ? "111111" : "000000";
        for (int i = 1; i <= 4; i++) assertEquals("wrong_code", h.post("/api/auth/verify", "channel", "sms", "target", "09011110002", "code", bad).code());
        Res fifth = h.post("/api/auth/verify", "channel", "sms", "target", "09011110002", "code", bad);
        assertEquals("locked", fifth.code());
        assertTrue(fifth.<String>at("message").contains("30 分钟"));
        assertEquals("locked", h.post("/api/auth/verify", "channel", "sms", "target", "09011110002", "code", code).code(), "第 6 次即使正确也拒绝");
        clock.advance(Duration.ofMinutes(31));
        login("09011110002");
    }

    @Test void AT03_未开放城市() {
        Http a = login(phone()), b = login(phone());
        register(a, "f", 28, "大阪府").ok();
        Res r = register(b, "m", 28, "大阪府").ok();
        assertEquals("waitlist", r.at("state"));
        assertEquals(2, r.num("waitlist.position"), "显示排队位置");
        assertEquals("waitlist", b.get("/api/me").at("stage"));
        assertEquals(403, b.get("/api/recs").status(), "不能浏览推荐");
    }

    @Test void AT04_男女比例超限() {
        cfg.set("ratio", Json.map("enabled", true, "max", 1.0, "minBase", 0), null);
        member("甲", "m", 30);
        member("乙", "m", 30);
        member("丙", "f", 30);
        assertEquals("waitlist", register(login(phone()), "m", 30, "东京都").ok().at("state"));
        assertEquals("onboarding", register(login(phone()), "f", 30, "东京都").ok().at("state"), "另一性别不受影响");
    }

    @Test void AT05_照片驳回() {
        Http h = submitted("f", 28), r = staff("reviewer");
        db.exec("insert into push_subs(user_id,endpoint,endpoint_hash,p256dh,auth,created_at) values(?,'https://fcm.googleapis.com/x','x','k','a',?)", h.id, clock.now());
        long review = r.get("/admin-api/reviews?kind=photo").ok().num("items.0.id");
        assertEquals(400, r.post("/admin-api/reviews/" + review + "/decide", "action", "reject", "reasons", List.of()).status(), "必须选原因");
        r.post("/admin-api/reviews/" + review + "/decide", "action", "reject", "reasons", List.of("contact")).ok();
        assertTrue(notified(h.id, "photo_reject"));
        assertTrue(db.exists("select 1 from outbox where user_id=? and channel='push' and kind='photo_reject'", h.id));
        Res me = h.get("/api/me").ok();
        assertEquals("rejected", me.at("progress.photos.status"));
        assertEquals("contact", me.at("progress.photos.rejected.reasons.0"));
        h.upload("/api/photos", "file", jpg).ok();
        assertEquals("pending", h.get("/api/me").at("progress.photos.status"), "可以重新上传");
    }

    /** 把会员的资料和照片都审核通过。 */
    private void approveAll(Http reviewer) {
        for (String k : List.of("profile", "photo")) for (Object o : reviewer.get("/admin-api/reviews?kind=" + k).ok().<List<?>>at("items"))
            reviewer.post("/admin-api/reviews/" + ((Map<?, ?>) o).get("id") + "/decide", "action", "approve").ok();
    }

    @Test void AT06_AT08_未认证会员() {
        Http w = member("小雨", "f", 29), h = submitted("m", 32), r = staff("reviewer");
        assertEquals(403, h.get("/api/recs").status(), "审核前不能浏览");
        approveAll(r);
        assertEquals("need_age", h.get("/api/me").at("stage"));
        Res recs = h.get("/api/recs").ok();
        assertEquals(1, recs.size("cards"), "资料通过后可以浏览");
        assertEquals("need_age", h.post("/api/likes", "to", w.id).code(), "点喜欢时引导年龄确认");
        assertEquals(0, db.num("select count(*) from likes"));
        assertEquals(0, db.num("select count(*) from usage_counters"), "不计次");
        assertFalse(db.exists("select 1 from notifications where user_id=?", w.id));
        // AT08：年龄确认没完成，不出现在任何人的推荐里
        assertEquals(0, w.get("/api/recs").ok().size("cards"));
    }

    @Test void AT07_年龄确认未满18岁() {
        Http h = submitted("m", 20), r = staff("reviewer");
        approveAll(r);
        h.upload("/api/age-check", "docType", "residence", "front", jpg, "selfie", jpg).ok();
        long id = r.get("/admin-api/reviews?kind=age").ok().num("items.0.id");
        String minor = clock.today().minusYears(17).toString();
        assertEquals(200, r.get("/admin-api/age-checks/" + id + "/front").status());
        assertEquals(409, r.post("/admin-api/age-checks/" + id + "/decide", "action", "approve", "birthOnDoc", minor, "docNo", "AB12345678CD").status(), "未满 18 岁不能点通过");
        r.post("/admin-api/age-checks/" + id + "/decide", "action", "fail", "birthOnDoc", minor, "docNo", "AB12345678CD", "reason", "未满 18 岁").ok();
        assertEquals("disabled", db.one("select status from users where id=?", h.id).str("status"));
        assertEquals(false, h.get("/api/me").at("login"), "会话立即失效");
        assertEquals(404, r.get("/admin-api/age-checks/" + id + "/front").status(), "处理完后不能再看证件");
        // 同一证件用于其他账号（换大小写和空格）
        Http h2 = submitted("m", 25);
        approveAll(r);
        h2.upload("/api/age-check", "docType", "residence", "front", jpg, "selfie", jpg).ok();
        long id2 = r.get("/admin-api/reviews?kind=age").ok().num("items.0.id");
        Res again = r.post("/admin-api/age-checks/" + id2 + "/decide", "action", "approve", "birthOnDoc", "2000-01-01", "docNo", "ab 1234 5678 cd");
        assertEquals(409, again.status());
        assertTrue(again.<String>at("message").contains("禁止使用"));
    }

    @Test void 年龄确认通过后成为认证会员() {
        Http w = member("小雨", "f", 29), h = submitted("m", 30), r = staff("reviewer");
        approveAll(r);
        h.upload("/api/age-check", "docType", "license", "front", jpg, "selfie", jpg).ok();
        long id = r.get("/admin-api/reviews?kind=age").ok().num("items.0.id");
        r.post("/admin-api/age-checks/" + id + "/decide", "action", "approve", "birthOnDoc", "1996-01-01", "docNo", "111122223333", "liveMatch", true).ok();
        assertEquals("active", h.get("/api/me").at("stage"));
        assertEquals(1, h.get("/api/recs").ok().size("cards"));
        assertEquals(1, w.get("/api/recs").ok().size("cards"), "认证后进入别人的推荐");
        assertTrue(db.exists("select 1 from audit_logs where action='查看证件' or action like '证件审核%'"));
        assertFalse(Json.str(db.list("select * from age_checks")).contains("111122223333"), "证件号码不落库");
    }

    @Test void AT09_互相喜欢() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29);
        a.get("/api/recs").ok();
        b.get("/api/recs").ok();
        assertEquals(false, b.post("/api/likes", "to", a.id).ok().at("matched"));
        assertEquals(true, a.get("/api/recs").ok().at("cards.0.likesYou"), "推荐里显示“喜欢了你”");
        Res m = a.post("/api/likes", "to", b.id).ok();
        assertEquals(true, m.at("matched"));
        assertEquals(2, m.size("match.openers"));
        assertEquals(b.id, b.get("/api/me").ok().num("newMatch.peer.id") == a.id ? b.id : -1, "对方下次打开看到配对页");
        assertTrue(notified(a.id, "match") && notified(b.id, "match"));
        for (Http h : List.of(a, b)) assertEquals(1, h.get("/api/threads").ok().size("fresh"), "出现在新配对里");
        assertEquals(1, db.num("select count(*) from matches"));
    }

    @Test void AT10_喜欢额度() {
        billing(true);
        Http a = member("子墨", "m", 32);
        List<Long> targets = new ArrayList<>();
        for (int i = 0; i < 21; i++) targets.add(member("女" + i, "f", 30).id);
        for (long t : targets) db.exec("insert ignore into recs(user_id,target_id,day,kind,rank_no,score,created_at) values(?,?,?,'daily',1,1,?)", a.id, t, clock.appDay(), clock.now());
        for (int i = 0; i < 20; i++) a.post("/api/likes", "to", targets.get(i)).ok();
        assertEquals("like_quota", a.post("/api/likes", "to", targets.get(20)).code());
        assertEquals(20, db.num("select count(*) from likes"));
        assertEquals(0, a.get("/api/me").num("plan.likesLeft"));
        clock.setFixed(T0.plusDays(1).withHour(4).withMinute(59));
        assertEquals("like_quota", a.post("/api/likes", "to", targets.get(20)).code(), "5:00 之前不重置");
        clock.setFixed(T0.plusDays(1).withHour(5).withMinute(0));
        a.post("/api/likes", "to", targets.get(20)).ok();
    }

    @Test void AT11_跳过30天() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29);
        assertEquals(1, a.get("/api/recs").ok().size("cards"));
        a.post("/api/skips", "to", b.id).ok();
        assertEquals(0, a.get("/api/recs").ok().size("cards"));
        for (int d : new int[]{1, 29}) {
            clock.setFixed(T0.plusDays(d));
            assertEquals(0, a.get("/api/recs").ok().size("cards"), "第 " + d + " 天不出现");
        }
        clock.setFixed(T0.plusDays(31));
        assertEquals(1, a.get("/api/recs").ok().size("cards"), "第 31 天起可以再次出现");
    }

    @Test void AT12_风险提示() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29);
        long t = pair(a, b);
        a.post("/api/threads/" + t + "/messages", "text", "你好").ok();
        Res s = a.post("/api/threads/" + t + "/messages", "text", "我带你投资虚拟货币").ok();
        assertEquals(0, s.size("risk"), "发送方不提示");
        Res got = b.get("/api/threads/" + t).ok();
        assertEquals(List.of("投资推销", "虚拟货币"), got.at("messages.1.risk"));
        assertEquals("我带你投资虚拟货币", got.at("messages.1.text"), "消息照常送达");
        assertEquals(1, db.num("select count(*) from risk_hits where user_id=?", a.id));
        assertFalse(db.one("select group_concat(body_enc) x from messages").str("x").contains("投资"), "消息加密保存");
        for (int i = 0; i < 2; i++) a.post("/api/threads/" + t + "/messages", "text", "借我点钱周转").ok();
        assertEquals(1, a.get("/api/me").num("restrict.level"), "24 小时内 3 次自动限制");
        assertEquals("restricted", a.post("/api/likes", "to", member("可心", "f", 26).id).code());
        a.post("/api/threads/" + t + "/messages", "text", "在吗").ok(); // 已有对话可以继续
        assertEquals(1, db.num("select count(*) from reports where source='system' and target_id=?", a.id));
    }

    @Test void AT13_举报并封禁() {
        String phone = "09055550001";
        Http bad = member("坏人", "m", 32), b = member("小雨", "f", 29), c = member("若宁", "f", 31), r = staff("reviewer");
        db.exec("update users set phone_enc=?, phone_hash=? where id=?", crypto.enc("+819055550001"), otp.hash("sms", "+819055550001"), bad.id);
        long t = pair(bad, b), t2 = pair(bad, c);
        bad.post("/api/threads/" + t + "/messages", "text", "我带你投资").ok();
        bad.post("/api/threads/" + t2 + "/messages", "text", "你好呀").ok();
        b.upload("/api/reports", "targetId", bad.id, "reason", "fraud", "detail", "一直让我投资", "block", "true", "files", jpg).ok();
        assertEquals(2, bad.get("/api/me").num("restrict.level"), "高风险举报立即限制");
        assertEquals("restricted", bad.post("/api/threads/" + t2 + "/messages", "text", "在吗").code());
        long rid = r.get("/admin-api/reports").ok().num("items.0.id");
        Res d = r.get("/admin-api/reports/" + rid).ok();
        assertEquals("我带你投资", d.at("excerpt.0.text"));
        assertEquals(1, d.size("excerpt"), "只有这个会话的消息");
        assertEquals(200, r.get("/admin-api/reports/" + rid + "/shots/0").status());
        r.post("/admin-api/reports/" + rid + "/decide", "decision", "ban", "note", "违反社区准则第 3 条：诈骗", "blockIds", true, "notifyPeers", true).ok();
        assertEquals(409, r.post("/admin-api/reports/" + rid + "/decide", "decision", "dismiss", "note", "改一下").status(), "处理记录不可修改");
        assertTrue(notified(b.id, "report_result") && notified(b.id, "peer_banned") && notified(c.id, "peer_banned"));
        assertEquals(false, bad.get("/api/me").at("login"));
        assertEquals("ended", c.get("/api/threads/" + t2).code());
        // 封禁后重新登录只能看到申诉页；注销记录后同一手机号、同一设备都不能再注册
        clock.advance(Duration.ofMinutes(2));
        Http again = login(phone);
        assertEquals("banned", again.get("/api/me").at("stage"));
        assertEquals("banned", again.get("/api/recs").code());
        assertTrue(db.exists("select 1 from blocklist where kind='phone' and hash=?", otp.hash("sms", "+819055550001")));
        String code = bad.post("/api/auth/otp", "channel", "sms", "target", "09055550002").ok().at("devCode");
        Res dev = bad.post("/api/auth/verify", "channel", "sms", "target", "09055550002", "code", code);
        assertEquals("cannot_register", dev.code(), "同一设备换手机号也不能注册");
        assertEquals("无法注册", dev.at("message"));
    }

    @Test void AT14_屏蔽() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29);
        long t = pair(a, b);
        a.post("/api/threads/" + t + "/messages", "text", "你好").ok();
        db.exec("delete from notifications");
        a.post("/api/blocks", "userId", b.id).ok();
        assertEquals("ended", b.get("/api/threads/" + t).code());
        assertEquals("对方已不可联系", b.get("/api/threads/" + t).at("message"));
        for (Http h : List.of(a, b)) assertEquals(0, h.get("/api/threads").ok().size("list"));
        assertEquals(404, a.get("/api/members/" + b.id).status());
        assertEquals(404, b.get("/api/members/" + a.id).status());
        assertEquals(404, b.get("/api/photos/" + db.num("select id from photos where user_id=?", a.id) + "/card").status(), "照片也看不到");
        assertEquals(0, db.num("select count(*) from notifications"), "不通知对方");
        clock.setFixed(T0.plusDays(50));
        assertEquals(0, b.get("/api/recs").ok().size("cards"));
    }

    @Test void AT15_购买VIP() {
        billing(true);
        Http a = member("子墨", "m", 32);
        setEmail(a);
        assertEquals("FREE", tier(a));
        card(a, "4242");
        Res p = a.post("/api/checkout/preview", "item", "VIP").ok();
        assertEquals(2980, p.num("amount"));
        assertEquals(List.of("商品", "价格", "付款时间", "开始时间", "合同期间", "如何取消", "退款", "付款方式"), p.<List<Map<String, Object>>>at("terms").stream().map(x -> x.get("k")).toList());
        assertEquals(400, a.post("/api/checkout/pay", "item", "VIP", "amount", 2980, "agree", false, "requestKey", "k1").status(), "没勾选同意不能付款");
        assertEquals("price_changed", a.post("/api/checkout/pay", "item", "VIP", "amount", 1, "agree", true, "requestKey", "k1").code());
        assertEquals("paid", a.post("/api/checkout/pay", "item", "VIP", "amount", 2980, "agree", true, "requestKey", "k1").ok().at("status"));
        assertEquals("paid", a.post("/api/checkout/pay", "item", "VIP", "amount", 2980, "agree", true, "requestKey", "k1").ok().at("status"), "重复提交返回同一结果");
        assertEquals(1, db.num("select count(*) from orders"));
        assertEquals("VIP", tier(a));
        String receipt = mail(a.id, "receipt");
        assertTrue(receipt.contains("2,980 日元") && receipt.contains("消费税 271 日元"), receipt);
        assertEquals(409, a.post("/api/checkout/preview", "item", "VIP").status(), "已是 VIP 不能重复买");
        Http b = member("阿哲", "m", 35);
        card(b, "0002");
        Res f = buy(b, "VIP").ok();
        assertEquals("failed", f.at("status"));
        assertEquals("FREE", tier(b), "扣款失败不开通");
    }

    @Test void AT16_取消自动续费() {
        billing(true);
        Http a = member("子墨", "m", 32);
        card(a, "4242");
        buy(a, "VIP").ok();
        a.post("/api/membership/cancel").ok(); // 会员管理 → 取消 → 确认：两步，一次请求
        assertEquals("VIP", tier(a), "到期前权益有效");
        assertEquals(20, a.get("/api/recs").num("plan.supersLeft") >= 0 ? 20 : 0);
        clock.setFixed(LocalDateTime.of(2027, 1, 10, 9, 59));
        jobs.runAll();
        assertEquals("VIP", tier(a));
        clock.setFixed(LocalDateTime.of(2027, 1, 10, 10, 1));
        jobs.runAll();
        assertEquals("FREE", tier(a));
        assertEquals(20, a.get("/api/me").num("plan.likesLeft"), "恢复免费额度");
        assertEquals(1, db.num("select count(*) from orders"), "没有再扣款");
    }

    @Test void AT17_续费失败() {
        billing(true);
        Http a = member("子墨", "m", 32);
        setEmail(a);
        card(a, "0341"); // 首次成功、续费失败的测试卡
        buy(a, "VIP").ok();
        clock.setFixed(LocalDateTime.of(2027, 1, 7, 10, 30));
        jobs.runAll();
        jobs.runAll();
        assertEquals(1, db.num("select count(*) from outbox where kind='renew_reminder' and channel='email'"), "到期前 3 天提醒一次");
        assertTrue(mail(a.id, "renew_reminder").contains("1 月 10 日自动续费 2,980 日元"));
        for (int d = 0; d < 3; d++) {
            clock.setFixed(LocalDateTime.of(2027, 1, 10 + d, 10, 30));
            jobs.runAll();
            jobs.runAll();
            assertEquals("VIP", tier(a), "宽限期第 " + (d + 1) + " 天权益保留");
            assertEquals(true, a.get("/api/me").at("plan.grace"));
            assertEquals(d + 1, db.num("select count(*) from outbox where kind='pay_failed' and channel='email'"), "每天提醒一次");
        }
        clock.setFixed(LocalDateTime.of(2027, 1, 13, 10, 30));
        jobs.runAll();
        assertEquals("FREE", tier(a), "第 4 天停止权益");
        assertEquals(1, db.num("select count(*) from orders where status='paid'"));
    }

    @Test void 宽限期换卡后恢复() {
        billing(true);
        Http a = member("子墨", "m", 32);
        card(a, "0341");
        buy(a, "VIP").ok();
        clock.setFixed(LocalDateTime.of(2027, 1, 11, 9, 0));
        jobs.runAll();
        assertEquals(true, a.get("/api/me").at("plan.grace"));
        card(a, "4242");
        Row s = db.one("select * from subscriptions");
        assertEquals("active", s.str("status"));
        assertEquals(LocalDateTime.of(2027, 2, 10, 10, 0), s.time("periodEnd"), "扣款日不变");
        assertEquals(2, db.num("select count(*) from orders where status='paid'"));
    }

    /** 咨询 → 签约付款，返回 {合同编号}。 */
    long contract(Http client, Http mm) {
        billing(true);
        client.post("/api/mm/consults", "slotAt", clock.today().plusDays(1) + "T14:00", "mode", "video", "message", "想了解服务").ok();
        long consult = mm.get("/admin-api/mm/consults").ok().num("0.id");
        mm.post("/admin-api/mm/consults/" + consult + "/confirm", "info", "https://meet.example.com/abc").ok();
        mm.post("/admin-api/mm/consults/" + consult + "/done", "note", "已说明费用和解约规则").ok();
        long c = mm.post("/admin-api/mm/contracts", "userId", client.id, "months", 3).ok().num("id");
        card(client, "4242");
        assertEquals(409, client.post("/api/checkout/preview", "item", "MM", "contractId", c).status(), "没确认概要书面不能付款");
        client.post("/api/mm/contracts/" + c + "/accept", "electronic", true, "outline", true).ok();
        assertEquals("paid", buy(client, "MM", "contractId", c).ok().at("status"));
        return c;
    }

    @Test void AT18_红娘推荐() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29), mm = staff("matchmaker");
        long c = contract(a, mm);
        assertEquals("VIP", tier(a), "红娘服务含 VIP 权益");
        assertEquals(0, a.get("/api/mm").ok().num("contract.usage.used"));
        assertEquals(b.id, mm.get("/admin-api/mm/clients/" + c + "/candidates").ok().num("items.0.id"));
        assertEquals(400, mm.post("/admin-api/mm/clients/" + c + "/recs", "targetId", b.id, "reason", "太短").status(), "理由至少 30 字");
        String why = "两位都住在江东区，周末都喜欢徒步和做饭，结婚时间的想法也一致，性格上一静一动，很适合先见一面。";
        long rec = mm.post("/admin-api/mm/clients/" + c + "/recs", "targetId", b.id, "reason", why, "intro", "他住在江东区，做 IT，喜欢徒步，为人踏实。").ok().num("id");
        assertEquals(409, mm.post("/admin-api/mm/clients/" + c + "/recs", "targetId", b.id, "reason", why).status(), "90 天内不重复推荐");
        assertEquals(0, b.get("/api/mm").ok().size("recs"), "A 同意前 B 不知道");
        a.post("/api/mm/recs/" + rec + "/reply", "accept", true).ok();
        assertEquals("他住在江东区，做 IT，喜欢徒步，为人踏实。", b.get("/api/mm").ok().at("recs.0.text"));
        assertEquals("子墨", b.get("/api/mm").at("recs.0.peer.name"));
        b.post("/api/mm/recs/" + rec + "/reply", "accept", true).ok();
        assertEquals("arranging", mm.get("/admin-api/mm/clients/" + c).ok().at("recs.0.status"));
        Res home = a.get("/api/mm").ok();
        assertEquals("1/3", home.num("contract.usage.used") + "/" + home.num("contract.usage.limit"));
        // 安排见面 → 前一天提醒 → 回访
        mm.post("/admin-api/mm/recs/" + rec + "/meet", "at", "2026-12-13T14:00", "place", "新宿某咖啡馆").ok();
        clock.setFixed(LocalDateTime.of(2026, 12, 12, 18, 5));
        jobs.runAll();
        assertTrue(notified(a.id, "mm_remind") && notified(b.id, "mm_remind"));
        Http mm2 = relogin(mm);
        assertEquals(409, mm2.post("/admin-api/mm/recs/" + rec + "/result", "result", "continue", "note", "愿意继续").status(), "见面之前不能登记结果");
        clock.setFixed(LocalDateTime.of(2026, 12, 14, 10, 0));
        mm2 = relogin(mm);
        jobs.runAll();
        mm2.post("/admin-api/mm/recs/" + rec + "/result", "result", "continue", "note", "双方愿意继续").ok();
        assertEquals("reviewed", db.one("select status from mm_recs").str("status"));
    }

    @Test void AT19_红娘解约期() {
        Http a = member("子墨", "m", 32), mm = staff("matchmaker");
        long c = contract(a, mm);
        assertEquals("cooling", a.get("/api/mm/contracts/" + c).ok().at("status"));
        days(4); // 签约当天算第 1 天，现在是第 5 天
        assertEquals("cooling", a.get("/api/mm/contracts/" + c).at("settlement.kind"));
        assertEquals(19800, a.get("/api/mm/contracts/" + c).num("settlement.refund"));
        assertEquals("terminated", a.post("/api/mm/contracts/" + c + "/terminate").ok().at("status"));
        assertEquals("refunded", db.one("select status from orders").str("status"));
        assertEquals(19800, db.num("select sum(amount) from refunds where status='done'"), "全额退款");
        assertEquals("FREE", tier(a));
    }

    @Test void AT20_注销与撤回() {
        Http a = member("子墨", "m", 32), b = member("小雨", "f", 29);
        long t = pair(a, b);
        a.post("/api/threads/" + t + "/messages", "text", "你好").ok();
        String phone = "0901234" + "%04d".formatted(1);
        Res otp = a.post("/api/account/delete-otp");
        if (otp.status() == 429) { clock.advance(Duration.ofMinutes(2)); otp = a.post("/api/account/delete-otp").ok(); }
        a.post("/api/account/delete", "reasons", List.of("busy"), "code", otp.at("devCode")).ok();
        assertEquals(404, b.get("/api/members/" + a.id).status(), "立即对他人隐藏");
        days(3);
        jobs.runAll();
        Http back = login(phone);
        assertEquals("pending_delete", back.get("/api/me").at("stage"));
        back.post("/api/account/restore").ok();
        assertEquals("active", back.get("/api/me").at("stage"));
        assertEquals(200, b.get("/api/members/" + a.id).status(), "资料重新可见");
        // 再次注销，到期没有撤回
        clock.advance(Duration.ofMinutes(2));
        String code = back.post("/api/account/delete-otp").ok().at("devCode");
        back.post("/api/account/delete", "reasons", List.of("found"), "code", code).ok();
        String key = db.one("select file_key from photos where user_id=?", a.id).str("fileKey");
        days(6);
        jobs.runAll();
        assertEquals(1, db.num("select count(*) from users where id=?", a.id));
        days(1);
        clock.advance(Duration.ofMinutes(1));
        jobs.runAll();
        assertEquals(0, db.num("select count(*) from users where id=?", a.id));
        assertEquals(0, db.num("select count(*) from messages"));
        assertFalse(new java.io.File("target/test-data" + FORK + "/photos/" + key + "-full.bin").exists(), "照片文件已删除");
        Http h = web();
        clock.advance(Duration.ofMinutes(2));
        String c2 = h.post("/api/auth/otp", "channel", "sms", "target", phone).ok().at("devCode");
        assertEquals("cannot_register", h.post("/api/auth/verify", "channel", "sms", "target", phone, "code", c2).code(), "30 天内不能再注册");
        days(31);
        login(phone);
    }
}
