package jp.heartlink.seed;

import jp.heartlink.billing.Billing;
import jp.heartlink.common.*;
import jp.heartlink.matchmaker.Marriages;
import jp.heartlink.matchmaker.MmService;
import jp.heartlink.matchmaker.Singles;
import org.springframework.stereotype.Component;

import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/**
 * SEED=full 时的演示内容（接在 Story 后面）：打开全部服务，写入邀请、单次牵线、红娘体验、定向寻偶、线下活动、附言和合作方的例子。
 * 活动、合作方和人物都是虚构的。
 */
@Component
class Growth {
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Crypto crypto;
    private final MmService mm;
    private final Singles singles;
    private final Marriages marriages;
    private final Billing billing;

    Growth(Db db, AppClock clock, Cfg cfg, Crypto crypto, MmService mm, Singles singles, Marriages marriages, Billing billing) {
        this.db = db; this.clock = clock; this.cfg = cfg; this.crypto = crypto; this.mm = mm; this.singles = singles; this.marriages = marriages; this.billing = billing;
    }

    void write(Map<String, Long> ids) {
        for (String k : List.of("terms", "invite", "single", "trial", "target", "meetups", "partners", "super")) {
            Map<String, Object> m = new LinkedHashMap<>(cfg.map(k));
            m.put("enabled", true);
            if (k.equals("super")) m.put("note", true);
            cfg.set(k, m, null);
        }
        LocalDateTime now = clock.now();
        Row s = db.one("select id,name from staff where role='matchmaker' order by id limit 1");
        long staff = s.lng("id"), ops = db.num("select id from staff where role='ops' limit 1");
        invites(ids, ops, now);
        notes(ids, now);
        singles(ids, staff, s.str("name"), now);
        contracts(ids, staff, now);
        meetups(ids, ops, now);
        partners(ids, now);
        db.exec("update outbox set sent_at=created_at where sent_at is null"); // 演示会员的邮箱和手机号是虚构的，不真的发送
    }

    private void invites(Map<String, Long> ids, long ops, LocalDateTime now) {
        db.insert("insert into invite_codes(code,note,max_uses,used,expires_at,active,created_by,created_at) values('TOKYO2026','东京华人社群群主转发',50,0,?,1,?,?)", now.plusDays(60), ops, now.minusDays(25));
        db.insert("insert into invite_codes(code,note,max_uses,used,expires_at,active,created_by,created_at) values('SAITAMA','埼玉徒步群',10,0,null,1,?,?)", ops, now.minusDays(18));
        long me = ids.get("子墨");
        db.exec("update users set invite_code='ZM26HK' where id=?", me);
        for (String x : List.of("时安", "小满", "一凡")) db.exec("update users set invited_by=?, invite_used='ZM26HK', invite_rewarded_at=? where id=?", me, x.equals("一凡") ? null : now.minusDays(20), ids.get(x));
        // 名额和“完成认证”的人数都按真实的注册记录算，后台的数字才对得上
        db.exec("update users set invite_used='SAITAMA', invite_rewarded_at=created_at where invite_used is null and pref='埼玉县'");
        db.exec("update users set invite_used='TOKYO2026', invite_rewarded_at=created_at where invite_used is null and pref='东京都' order by id desc limit 9");
        db.exec("update invite_codes c set c.used=(select count(*) from users u where u.invite_used=c.code)");
        for (String x : List.of("时安", "小满")) {
            db.insert("insert into vip_gifts(user_id,days,hours,reason,note,ends_at,created_at) values(?,7,0,'invite','邀请的朋友完成认证',?,?)", me, now.minusDays(x.equals("时安") ? 13 : 6), now.minusDays(20));
            db.insert("insert into vip_gifts(user_id,days,hours,reason,note,ends_at,created_at) values(?,7,0,'invited','通过朋友邀请加入',?,?)", ids.get(x), now.minusDays(13), now.minusDays(20));
        }
    }

    private void notes(Map<String, Long> ids, LocalDateTime now) {
        db.exec("update likes set note='我也喜欢徒步，下次可以一起走高尾山六号路吗？', note_status='approved' where from_id=? and to_id=? and is_super=1", ids.get("月白"), ids.get("子墨"));
        Row l = db.one("select id from likes where from_id=? and to_id=? and is_super=1", ids.get("怀瑾"), ids.get("小雨"));
        String t = "看到你也在学做菜，我会做葱油拌面，想和你交换菜谱。";
        db.exec("update likes set note=?, note_status='pending' where id=?", t, l.lng("id"));
        db.insert("insert into reviews(user_id,kind,like_id,payload,checks,status,reasons,created_at) values(?,'note',?,?,'{}','pending','[]',?)", ids.get("怀瑾"), l.lng("id"), Json.str(Json.map("note", t)), now.minusHours(2));
    }

    private long single(Map<String, Long> ids, String from, String to, String message, LocalDateTime at) {
        db.exec("insert ignore into recs(user_id,target_id,day,kind,rank_no,score,state,created_at) values(?,?,?,'daily',1,80,'skipped',?)", ids.get(from), ids.get(to), AppClock.appDay(at).minusDays(1), at.minusDays(1)); // 推荐过的人才能请红娘去问
        long id = db.insert("insert into mm_singles(from_id,to_id,message,price,status,created_at) values(?,?,?,?,'requested',?)", ids.get(from), ids.get(to), message, cfg.i("single.price"), at);
        singles.log(id, null, from + " 请红娘去问 " + to, null);
        return id;
    }

    private void card(long user) { db.exec("insert ignore into payment_methods(user_id,provider,customer_id,method_id,brand,last4,updated_at) values(?,'mock','demo','demo','Visa（测试）','4242',?)", user, clock.now()); }

    private void singles(Map<String, Long> ids, long staff, String name, LocalDateTime now) {
        // 对方已同意，等发起的人付款
        long a = single(ids, "子墨", "安然", "我们都喜欢做饭，想约她喝杯咖啡聊聊。", now.minusDays(2));
        singles.ask(a, staff, name, "这位会员 32 岁，住在东京，做软件开发，喜欢徒步和做饭，打算长期在日本。他看了你的资料，想认真认识一下。", 15);
        singles.reply(ids.get("安然"), a, true, null);
        // 正在问对方
        long b = single(ids, "子墨", "采薇", null, now.minusHours(20));
        singles.ask(b, staff, name, "这位会员 32 岁，性格开朗，周末常去徒步，希望一两年内结婚。", 10);
        // 等会员回复
        long c = single(ids, "静姝", "子墨", "看他的资料很踏实，想请您帮忙问问。", now.minusHours(9));
        singles.ask(c, staff, name, "静姝 34 岁，在川崎做人事工作，每周练瑜伽，说话很温和。她觉得你们的生活节奏接近，想约你见一面。", 20);
        // 还没有红娘接手
        single(ids, "时安", "立夏", "想认识她，但是不知道怎么开口。", now.minusHours(5));
        // 已付款并约好见面
        long d = single(ids, "景行", "书仪", "都在学校附近工作，平时也打羽毛球。", now.minusDays(4));
        singles.ask(d, staff, name, "这位会员做事认真，周末打羽毛球，希望两年内结婚。", 15);
        singles.reply(ids.get("书仪"), d, true, null);
        card(ids.get("景行"));
        billing.checkout(db.one("select * from users where id=?", ids.get("景行")), new Billing.Want("SINGLE", 1, 1, d), cfg.i("single.price"), "demo-single");
        singles.meet(d, staff, clock.today().with(TemporalAdjusters.next(DayOfWeek.SUNDAY)).atTime(15, 0), "池袋站东口附近的咖啡店", 20);
        // 已完成
        long e = single(ids, "知远", "南乔", "想找能一起规划以后的人。", now.minusDays(16));
        db.exec("update mm_singles set staff_id=?, price=0, status='reviewed', asked_at=?, replied_at=?, meet_at=?, meet_place='银座站附近的商场餐厅', result='continue', result_note='双方都愿意继续见面。', closed_at=? where id=?", staff, now.minusDays(15), now.minusDays(14), now.minusDays(9), now.minusDays(7), e);
        singles.log(e, staff, "分别回访，双方都愿意继续", 25);
    }

    private long client(Map<String, Long> ids, String name, String kind, long staff, LocalDateTime now) {
        long u = ids.get(name);
        db.insert("insert into mm_consults(user_id,slot_at,mode,message,status,staff_id,meeting_info,note,created_at,confirmed_at,done_at) values(?,?,'video',null,'done',?,'视频会议',?,?,?,?)", u, now.minusDays(4), staff, kind.equals("target") ? "希望对方会照顾人，能接受每个假期回国看孩子。" : "想先试一个月，看看合不合适。", now.minusDays(6), now.minusDays(5), now.minusDays(4));
        db.exec("update users set single_on=coalesce(single_on,?) where id=?", clock.today().minusDays(40), u);
        card(u);
        MmService.Kind k = mm.kind(kind, null);
        long id = mm.offer(u, staff, k);
        db.exec("update mm_contracts set e_consent_at=?, outline_at=? where id=?", now, now, id);
        billing.checkout(db.one("select * from users where id=?", u), new Billing.Want("MM", 1, 1, id), cfg.i(kind + ".price"), "demo-" + kind);
        db.exec("update mm_contracts set interviewed_at=? where id=?", now, id);
        return id;
    }

    private void contracts(Map<String, Long> ids, long staff, LocalDateTime now) {
        long t = client(ids, "家齐", "trial", staff, now);
        db.exec("update mm_contracts set wishes='希望对方喜欢孩子，住在埼玉或东京北边。' where id=?", t);
        long g = client(ids, "楚河", "target", staff, now);
        db.exec("update mm_contracts set wishes='35 岁以上，能接受孩子在国内，愿意长期住在东京。', dealbreakers='不接受吸烟。' where id=?", g);
        db.insert("insert into mm_logs(contract_id,staff_id,body,minutes,created_at) values(?,?,'访谈一小时，确认了条件和时间安排',60,?)", g, staff, now);
        db.insert("insert into invite_codes(code,note,max_uses,used,expires_at,active,contract_id,created_by,created_at) values('MMTG7K2Q','朋友介绍的一位女士，本人同意联系',1,0,?,1,?,?,?)", now.plusDays(30), g, staff, now);
    }

    private long meetup(String title, String body, String pref, String area, String place, LocalDateTime at, int hours, int price, Integer early, int cap, int from, int to, String status, long ops) {
        return db.insert("insert into meetups(title,body,pref,area,place,start_at,end_at,close_at,price,early_price,early_until,cap_m,cap_f,age_min,age_max,status,asked,created_by,created_at) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            title, body, pref, area, place, at, at.plusHours(hours), at.minusDays(1), price, early, early == null ? null : at.minusDays(7), cap, cap, from, to, status, status.equals("done"), ops, at.minusDays(24).isBefore(clock.now()) ? at.minusDays(24) : clock.now());
    }

    private void join(long meetup, List<String> who, Map<String, Long> ids, int price, boolean in, LocalDateTime at) {
        int n = 0;
        for (String x : who) {
            long u = ids.get(x);
            db.insert("insert into meetup_signups(meetup_id,user_id,gender,tag_no,status,pay,price,checked_in_at,created_at) values(?,?,?,?,'joined',?,?,?,?)", meetup, u, db.one("select gender from users where id=?", u).str("gender"), ++n, price > 0 ? "onsite" : "free", price, in ? at : null, at.minusDays(6));
        }
    }

    private void meetups(Map<String, Long> ids, long ops, LocalDateTime now) {
        LocalDate sat = clock.today().with(TemporalAdjusters.next(DayOfWeek.SATURDAY)).plusWeeks(1);
        long a = meetup("新宿咖啡聊天会", "八位男生、八位女生，分成四桌，每 15 分钟换一次座位，由主持人带着聊。\n费用含一杯饮料和点心。请提前 10 分钟到，凭会员号签到。", "东京都", "新宿站附近", "新宿三丁目站 C5 出口旁的咖啡店 2 楼（演示地址）", sat.atTime(14, 0), 2, cfg.i("meetups.price"), 2800, 8, 26, 42, "open", ops);
        join(a, List.of("阿哲", "文博", "时安", "向北", "知远", "知夏", "若宁", "立夏", "采薇", "月白", "小满"), ids, 2800, false, now.plusDays(1));
        long b = meetup("高尾山新年徒步", "走一号路上山，全程大约三小时，适合平时不常运动的人。\n请穿防滑的鞋，自带水。雨天取消，前一天中午前通知。", "东京都", "高尾山口站", "京王线高尾山口站检票口外（演示地址）", sat.plusDays(8).atTime(9, 30), 5, 0, null, 10, 24, 45, "open", ops);
        join(b, List.of("子墨", "景行", "怀瑾", "安然", "清越", "沐言"), ids, 0, false, now.plusDays(1));
        LocalDateTime y = clock.today().minusDays(1).atTime(18, 30);
        long c = meetup("上野周末晚餐会", "六位男生、六位女生，一起吃饭聊天。", "东京都", "上野站附近", "上野站公园口附近的餐厅（演示地址）", y, 2, cfg.i("meetups.price"), null, 6, 25, 40, "done", ops);
        join(c, List.of("子墨", "阿哲", "怀瑾", "星野", "清越", "静姝", "思齐", "佳禾", "采薇"), ids, cfg.i("meetups.price"), true, y);
        for (String x : List.of("清越", "采薇")) db.exec("insert into meetup_picks(meetup_id,from_id,to_id,created_at) values(?,?,?,?)", c, ids.get(x), ids.get("子墨"), now.minusHours(3));
    }

    private void partners(Map<String, Long> ids, LocalDateTime now) {
        Object[][] l = {
            {"樱桥行政书士事务所（演示）", "visa", "coop", "办理结婚签证、家属签证和永住申请，可以用中文沟通。", "会员首次咨询 30 分钟免费", "东京都 新宿区", 30000},
            {"青叶翻译（演示）", "translate", "ad", "单身证明、户口本、毕业证书的中日翻译，附翻译证明。", "会员每份减 500 日元", "线上办理", 20000},
            {"海风婚礼策划（演示）", "wedding", "ad", "双语婚礼策划，可以安排国内亲友来日本参加。", null, "神奈川县 横滨市", 30000}};
        long first = 0;
        for (int i = 0; i < l.length; i++) {
            Object[] x = l[i];
            long id = db.insert("insert into partners(name,kind,label,intro,offer,area,url,monthly_fee,active,sort,created_at,updated_at) values(?,?,?,?,?,?,null,?,1,?,?,?)", x[0], x[1], x[2], x[3], x[4], x[5], x[6], i, now.minusDays(10), now.minusDays(10));
            if (i == 0) first = id;
        }
        Row u = db.one("select id,member_no from users where id=?", ids.get("安然"));
        db.insert("insert into partner_leads(partner_id,user_id,member_no,name_enc,contact_enc,message_enc,consent_at,status,created_at) values(?,?,?,?,?,?,?,'new',?)", first, u.lng("id"), u.str("memberNo"), crypto.enc("安女士"), crypto.enc("demo@example.invalid"), crypto.enc("想问一下从工作签证换成结婚签证需要准备什么。"), now.minusHours(6), now.minusHours(6));
    }
}
