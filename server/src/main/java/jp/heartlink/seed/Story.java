package jp.heartlink.seed;

import jp.heartlink.billing.Billing;
import jp.heartlink.chat.ChatService;
import jp.heartlink.common.*;
import jp.heartlink.discover.Values;
import jp.heartlink.matchmaker.MmService;
import org.springframework.stereotype.Component;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.time.*;
import java.util.*;
import java.util.List;

/**
 * SEED=full 时的演示内容：更多会员，以及喜欢、配对、聊天、约见面、证明、红娘合同和待审核任务。
 * 人物、对话和图片都是虚构的，只用来看界面效果；自动测试用 SEED=true，不写这些。
 */
@Component
class Story {
    // 列的顺序和 Seed.M 相同，编号接着 17 往下排
    static final Object[][] MORE = {
        {"文博", "m", 34, "东京都", "板桥区", "机械工程师", 177, "master", "600_800", "single", "1_2y", "no", "骑行,做饭,自驾", "在板桥住了六年，做工厂设备的设计。周末沿着荒川骑车，回来自己做饭。性格慢热，但是答应的事一定会做到。"},
        {"楚河", "m", 41, "东京都", "港区", "金融机构职员", 176, "master", "gt1000", "divorced", "1_2y", "no", "读书,游泳,温泉", "离异五年，孩子和妈妈住在国内，每个假期都会回去看他。生活规律，每周游泳两次。想找一个能安心说话的人。"},
        {"一凡", "m", 28, "千叶县", "松户市", "厨师", 175, "vocational", "400_600", "single", "right_one", "sometimes", "美食探店,音乐,钓鱼", "在日本料理店学了五年，现在负责一家小店的后厨。休息日喜欢去海边钓鱼，钓到什么就做什么。"},
        {"知远", "m", 37, "神奈川县", "横滨市", "研究员", 179, "doctor", "800_1000", "single", "soon", "no", "看展,网球,读书", "在横滨做材料研究。平时话不多，聊到喜欢的东西会停不下来。希望两年内结婚，一起商量以后的生活。"},
        {"家齐", "m", 39, "埼玉县", "埼玉市", "贸易公司职员", 172, "bachelor", "600_800", "widowed", "right_one", "no", "园艺,做饭,羽毛球", "妻子几年前因病离开，现在和上小学的儿子一起生活。阳台上种了番茄和罗勒。愿意慢慢认识，不着急。"},
        {"时安", "m", 30, "东京都", "墨田区", "前端工程师", 174, "bachelor", "600_800", "single", "1_2y", "no", "画画,咖啡,追剧", "写网页的，远程办公比较多。会自己冲咖啡，正在学水彩。想认识一个可以一起散步、聊聊日常的人。"},
        {"星野", "m", 33, "千叶县", "浦安市", "旅行社职员", 171, "bachelor", "400_600", "single", "right_one", "no", "旅行,摄影,学语言", "带团跑遍了日本四十多个县，最喜欢冬天的青森。朋友说我很会照顾人。希望对方也喜欢出门走走。"},
        {"怀瑾", "m", 35, "东京都", "大田区", "税务师事务所职员", 173, "master", "600_800", "single", "soon", "no", "跑步,做饭,茶道", "在税务师事务所上班，三月最忙，其他时候都能准时下班。喜欢自己做上海菜。希望找到想认真结婚的人。"},
        {"立夏", "f", 30, "东京都", "江户川区", "幼儿园老师", 162, "bachelor", "300_400", "single", "1_2y", "no", "手工,唱歌,烘焙", "在保育园工作四年，喜欢小朋友，也很有耐心。休息日做手工、和朋友唱歌。希望对方善良，遇事愿意商量。"},
        {"静姝", "f", 34, "神奈川县", "川崎市", "人事", 164, "master", "600_800", "single", "1_2y", "no", "瑜伽,读书,看展", "做人事工作八年，见过很多人，还是觉得真诚最难得。每周练瑜伽。想找价值观接近、能好好沟通的人。"},
        {"南乔", "f", 37, "东京都", "港区", "律师事务所助理", 167, "master", "800_1000", "divorced", "right_one", "no", "旅行,美食探店,游泳", "离异，没有孩子。工作节奏快，下班以后喜欢安静地吃顿饭。希望遇到成熟、尊重彼此空间的人。"},
        {"念一", "f", 27, "千叶县", "柏市", "大学院毕业后就职一年", 160, "master", "300_400", "single", "right_one", "no", "动漫,乐器,宠物", "去年从大学院毕业，刚开始工作。会弹一点钢琴，养了两只仓鼠。想先从朋友做起，慢慢了解。"},
        {"清越", "f", 32, "东京都", "世田谷区", "翻译", 165, "master", "400_600", "single", "soon", "no", "读书,咖啡,学语言", "自由翻译，中日英三种语言。喜欢旧书店和安静的咖啡馆。希望两年内结婚，对方愿意长期留在日本。"},
        {"佳禾", "f", 39, "埼玉县", "所泽市", "美容师", 163, "vocational", "400_600", "divorced", "1_2y", "no", "园艺,做饭,温泉", "离异，女儿上初中，和我一起生活。自己开了一间小美容室。希望对方踏实，能接受我们母女俩。"},
        {"月白", "f", 29, "神奈川县", "横滨市", "数据分析师", 166, "master", "600_800", "single", "1_2y", "no", "骑行,滑雪,摄影", "在横滨做数据分析。冬天每个月都去滑雪，夏天骑车。喜欢有话直说的人，也愿意听你说。"},
        {"采薇", "f", 31, "东京都", "北区", "中文教师", 161, "bachelor", "300_400", "single", "right_one", "no", "茶道,画画,志愿活动", "在语言学校教中文，周末去社区做志愿翻译。喜欢喝茶、画画。希望找一个性格温和、有责任心的人。"},
        {"书仪", "f", 35, "东京都", "练马区", "研究助理", 168, "doctor", "400_600", "single", "soon", "no", "羽毛球,电影,读书", "读完博士留在学校做研究。每周和同事打羽毛球。希望能遇到愿意一起规划以后的人，在哪里工作可以商量。"},
        {"小满", "f", 26, "埼玉县", "川越市", "营养师", 159, "bachelor", "300_400", "single", "right_one", "no", "做饭,跑步,追剧", "在医院做营养师，给病人配餐，也喜欢给朋友做饭。性格开朗，最近开始练跑步，目标是跑完十公里。"},
    };

    private final Db db;
    private final AppClock clock;
    private final Crypto crypto;
    private final Storage storage;
    private final ChatService chat;
    private final MmService mm;
    private final Billing billing;
    private final Cfg cfg;

    Story(Db db, AppClock clock, Crypto crypto, Storage storage, ChatService chat, MmService mm, Billing billing, Cfg cfg) {
        this.db = db; this.clock = clock; this.crypto = crypto; this.storage = storage; this.chat = chat; this.mm = mm; this.billing = billing; this.cfg = cfg;
    }

    /** ids：昵称 → 会员编号。 */
    void write(Map<String, Long> ids) {
        LocalDateTime now = clock.now();
        Random r = new Random(20);
        ids.forEach((name, id) -> details(name, id, r));
        String me = "子墨";

        // ---- 喜欢和访客
        for (String x : List.of("知夏", "安然", "清越", "月白")) like(ids.get(x), ids.get(me), x.equals("月白"), "active", now.minusHours(3 + r.nextInt(60)));
        for (String x : List.of("沐言", "立夏")) like(ids.get(me), ids.get(x), false, "active", now.minusHours(5 + r.nextInt(40)));
        for (String x : List.of("阿哲", "时安", "怀瑾")) like(ids.get(x), ids.get("小雨"), x.equals("怀瑾"), "active", now.minusHours(4 + r.nextInt(50)));
        for (String x : List.of("知夏", "安然", "清越", "静姝", "采薇")) visit(ids.get(x), ids.get(me), now.minusHours(2 + r.nextInt(150)));
        for (String x : List.of("子墨", "景行", "文博", "怀瑾", "知远")) visit(ids.get(x), ids.get("小雨"), now.minusHours(2 + r.nextInt(150)));

        // ---- 配对和聊天
        long a = match(ids.get(me), ids.get("小雨"), now.minusDays(6));
        talk(a, now.minusDays(6), 1, me, ids, "小雨", "你好，看到你也喜欢徒步，最近去了哪里？", "你好！上个月去了高尾山，人有点多，不过红叶很好看。", "我也常去，下次可以试试走六号路，沿着小溪，人少一些。", "六号路我还没走过。你一般几点出发？",
            "早上七点多，下山正好吃荞麦面。", "哈哈，这个安排我喜欢。你平时自己做饭吗？", "几乎每天做，番茄牛腩是拿手菜。", "那我带甜点，有机会交换一下。");
        wants(a, now.minusDays(1), now.minusHours(20));
        chatSystem(a, "你们都想见面了。可以在这里约个时间和地点。", now.minusHours(20));
        LocalDateTime sat = clock.today().with(java.time.temporal.TemporalAdjusters.next(DayOfWeek.SATURDAY)).atTime(14, 0);
        plan(a, ids.get("小雨"), sat, "coffee", "上野站公园口附近的咖啡店", "accepted", now.minusHours(18));
        chatSystem(a, "见面约好了：" + sat.format(java.time.format.DateTimeFormatter.ofPattern("M 月 d 日 H:mm")) + "，上野站公园口附近的咖啡店", now.minusHours(18));

        long b = match(ids.get(me), ids.get("若宁"), now.minusDays(2));
        talk(b, now.minusDays(2), 1, "若宁", ids, me, "你好，请问你平时会去看展吗？", "会的，上个月去了上野的西洋美术馆。你呢？", "我也去了！印象最深的是睡莲那一间。");

        long c = match(ids.get(me), ids.get("青禾"), now.minusDays(20));
        talk(c, now.minusDays(20), 2, me, ids, "青禾", "你好，你家的柴犬叫什么名字？", "叫年糕，三岁了，特别爱吃红薯。", "名字真可爱。你轮班的时候谁照顾它？", "邻居阿姨会帮忙遛一遛，她也很喜欢年糕。");
        wants(c, now.minusDays(12), now.minusDays(11));
        plan(c, ids.get(me), clock.today().minusDays(2).atTime(15, 0), "walk", "代代木公园原宿门", "done", now.minusDays(9));

        match(ids.get(me), ids.get("思齐"), now.minusHours(5)); // 刚配对，还没说话

        long d = match(ids.get("景行"), ids.get("月白"), now.minusDays(9));
        talk(d, now.minusDays(9), 1, "景行", ids, "月白", "你好，看资料你也骑车，平时在哪一带骑？", "多摩川沿线比较多，你在川崎应该也很近。", "对，我一般跑步，正想买辆车试试。", "入门的话不用买太贵的，我可以给你参考。");
        long e = match(ids.get("怀瑾"), ids.get("清越"), now.minusDays(4));
        talk(e, now.minusDays(4), 1, "清越", ids, "怀瑾", "你好，你说会做上海菜，最拿手的是哪一道？", "红烧肉和葱油拌面，都是跟外婆学的。", "我是杭州人，听起来很亲切。");
        plan(e, ids.get("怀瑾"), sat.plusDays(1).withHour(12), "meal", "银座站附近的商场餐厅", "proposed", now.minusHours(6));
        long f = match(ids.get("家齐"), ids.get("佳禾"), now.minusDays(13));
        talk(f, now.minusDays(13), 1, "佳禾", ids, "家齐", "你好，我女儿上初中，你家孩子多大了？", "儿子小学四年级，最近迷上了昆虫。", "哈哈，我女儿小时候也是。");

        // ---- 证明：几位已通过，几位待审核
        for (String x : List.of("小雨", "子墨", "清越", "怀瑾", "静姝", "知远", "书仪")) approved(ids.get(x), "single", x.equals("静姝") ? "notary" : "dokushin", "single", now.minusDays(3 + r.nextInt(30)));
        for (String x : List.of("若宁", "向北", "知远", "书仪", "月白", "子墨", "静姝")) approved(ids.get(x), "education", "diploma", null, now.minusDays(3 + r.nextInt(30)));
        for (String x : List.of("明远", "楚河", "南乔", "怀瑾", "静姝")) approved(ids.get(x), "income", "gensen", null, now.minusDays(3 + r.nextInt(30)));
        waiting(ids.get("安然"), "single", "dokushin", "独身証明書", now.minusHours(20));
        waiting(ids.get("时安"), "education", "diploma", "毕业证书", now.minusHours(9));
        waiting(ids.get("文博"), "income", "gensen", "源泉徴収票", now.minusHours(3));

        // ---- 举报一件
        long rid = db.insert("insert into reports(no,source,reporter_id,target_id,target_no,thread_id,reason,detail,screenshots,risk,status,created_at,due_at) select ?,'member',?,id,member_no,null,'spam',?,'[]','normal','open',?,? from users where id=?",
            Crypto.hex(16), ids.get("采薇"), "一直推荐自己店里的课程，说了不需要还在发。", now.minusHours(4), now.plusHours(20), ids.get("一凡"));
        db.exec("update reports set no=? where id=?", "RP-%06d".formatted(rid), rid);

        steady(ids, now);
        matchmaker(ids, now);
    }

    /** 认真交往的两对、标明是演示的故事、设置了照片隐私的会员，以及几条注销原因。 */
    private void steady(Map<String, Long> ids, LocalDateTime now) {
        long a = couple(ids, "承宇", "语桐", 118, 62, now, "你好，你也住在总武线附近吗？", "对，我在船桥，你呢？", "市川，坐车十几分钟。周末常去海边走走。", "三番濑海滨公园我也常去，傍晚很安静。", "那下次一起去看日落？", "好呀，记得带件外套，风有点大。");
        long b = couple(ids, "星野", "念一", 90, 41, now, "你好，看到你养猫，它几岁了？", "两岁，叫芝麻，很黏人。你带团是不是经常出差？", "一个月两三次。每次都会想带点当地的点心回来。", "那以后芝麻负责看家，我负责吃点心。");
        story(a, ids.get("承宇"), ids.get("语桐"), "C 和 Y", "（演示）从总武线的两站路开始", "这是演示数据，不是真实会员的故事。\n\n第一次聊天发现我们只隔着几站路，见面约在海边的公园。聊了几次以后，我们把以后住在哪里、要不要孩子、过年怎么安排都说清楚了。\n\n确定交往那天没有什么仪式，就是在回家的车上说：那我们就不再认识别人了吧。", "published", now);
        story(b, ids.get("星野"), ids.get("念一"), "X 和 N", "（演示）他每次出差都带点心回来", "这是演示数据，不是真实会员的故事。\n\n认识的时候他常常不在东京，我们就约好每周通一次电话。后来他每次回来都带当地的点心，我才知道他一直记得我说过的话。现在我们打算明年春天去见双方父母。", "pending", now);
        for (String x : List.of("安然", "知夏", "月白", "采薇")) db.exec("update users set settings=json_set(settings,'$.photos','matched') where id=? and (select count(*) from photos p where p.user_id=users.id and p.status='approved')>1", ids.get(x));
        for (String[] x : new String[][]{{"m", "busy"}, {"f", "few"}, {"m", "few"}, {"f", "found"}}) db.insert("insert into events(name,user_id,gender,props,created_at) values('account_deleted',null,?,?,?)", x[0], Json.str(Json.map("found", x[1].equals("found"), "reasons", List.of(x[1]))), now.minusDays(4 + x[1].length()));
    }

    private long couple(Map<String, Long> ids, String x, String y, int met, int since, LocalDateTime now, String... lines) {
        long a = ids.get(x), b = ids.get(y);
        for (long u : new long[]{a, b}) db.exec("update users set created_at=?, verified_at=? where id=?", now.minusDays(met + 9), now.minusDays(met + 7), u);
        long m = match(a, b, now.minusDays(met));
        talk(m, now.minusDays(met), 0, x, ids, y, lines);
        plan(m, a, now.minusDays(met - 12).withHour(14).withMinute(0), "walk", "车站前", "done", now.minusDays(met - 6));
        LocalDateTime at = now.minusDays(since - 1);
        chatSystem(m, "你们确定认真交往了。交往期间，双方都不会出现在推荐里，也不会收到新的喜欢。", at);
        db.exec("update matches set steady_by=?, steady_at=?, steady_check_at=? where id=?", a, at, now.plusDays(9), m);
        db.exec("update users set steady_match_id=? where id in (?,?)", m, a, b);
        db.insert("insert into events(name,user_id,gender,props,created_at) values('steady_start',?,'m',?,?)", a, Json.str(Json.map("match", m)), at);
        return m;
    }

    private void story(long match, long a, long b, String names, String title, String body, String status, LocalDateTime now) {
        boolean open = status.equals("published");
        db.insert("insert into stories(match_id,author_id,partner_id,lang,names,pref,met_on,title,body,status,author_ok_at,partner_ok_at,reviewed_at,published_at,created_at,updated_at) select ?,?,?,'zh',?,'千叶县',date(created_at),?,?,?,?,?,?,?,?,? from matches where id=?",
            match, a, b, names, title, body, status, now.minusDays(3), now.minusDays(2), open ? now.minusDays(1) : null, open ? now.minusDays(1) : null, now.minusDays(3), now.minusDays(1), match);
    }

    /** 语言、日语水平、价值观问答。 */
    private void details(String name, long id, Random r) {
        List<String> langs = new ArrayList<>(List.of("mandarin", "japanese"));
        if (r.nextInt(4) == 0) langs.add(1, "cantonese");
        if (r.nextInt(3) == 0) langs.add("english");
        String jp = List.of("翻译", "日语教师", "旅行社职员").contains(db.one("select occupation from profiles where user_id=?", id).str("occupation")) ? "native" : r.nextInt(3) == 0 ? "daily" : "business";
        Map<String, String> ans = new LinkedHashMap<>();
        int n = name.equals("嘉树") || name.equals("可心") ? 0 : 7 + r.nextInt(6); // 留两位没有回答的，方便看空的状态
        List<Values.Q> qs = new ArrayList<>(Values.all());
        for (int i = 0; i < Math.min(n, qs.size()); i++) {
            List<String> o = new ArrayList<>(qs.get(i).o().keySet());
            ans.put(qs.get(i).id(), o.get(r.nextInt(10) < 6 ? 0 : r.nextInt(o.size())));
        }
        db.exec("update profiles set languages=?, japanese=?, answers=? where user_id=?", Json.str(langs), jp, ans.isEmpty() ? null : Json.str(ans), id);
    }

    private void like(long from, long to, boolean sup, String status, LocalDateTime at) {
        db.insert("insert into likes(from_id,to_id,is_super,status,created_at,expires_at,blur_token) values(?,?,?,?,?,?,?)", from, to, sup, status, at, at.plusDays(30), Crypto.hex(16));
    }

    private void visit(long from, long to, LocalDateTime at) {
        db.exec("insert ignore into profile_views(viewer_id,target_id,day,stealth,viewed_at) values(?,?,?,0,?)", from, to, AppClock.appDay(at), at);
    }

    private long match(long x, long y, LocalDateTime at) {
        long a = Math.min(x, y), b = Math.max(x, y);
        like(a, b, false, "matched", at.minusHours(9));
        like(b, a, false, "matched", at);
        long id = db.insert("insert into matches(a_id,b_id,status,created_at,seen_a,seen_b) values(?,?,'active',?,1,1)", a, b, at);
        long t = db.insert("insert into threads(kind,match_id,created_at) values('match',?,?)", id, at);
        for (long u : new long[]{a, b}) db.exec("insert into thread_members(thread_id,user_id) values(?,?)", t, u);
        db.insert("insert into events(name,user_id,gender,props,created_at) values('match',?,'m',?,?)", a, Json.str(Json.map("match", id)), at);
        return id;
    }

    private long thread(long match) { return db.num("select id from threads where match_id=?", match); }

    /** 两个人轮流说话；最后 unread 条对另一方是未读。 */
    private void talk(long match, LocalDateTime at, int unread, String first, Map<String, Long> ids, String second, String... lines) {
        long t = thread(match);
        for (int i = 0; i < lines.length; i++) {
            at = at.plusMinutes(37 + 53L * i);
            long who = ids.get(i % 2 == 0 ? first : second), other = ids.get(i % 2 == 0 ? second : first), id = say(t, "member", who, lines[i], at);
            db.exec("update thread_members set last_read_id=? where thread_id=? and user_id=?", id, t, who);
            if (i < lines.length - unread) db.exec("update thread_members set last_read_id=? where thread_id=? and user_id=?", id, t, other);
            if (i == 0) db.exec("update matches set first_message_at=? where id=?", at, match);
        }
    }

    private void chatSystem(long match, String text, LocalDateTime at) { say(thread(match), "system", null, text, at); }

    private long say(long t, String sender, Long who, String text, LocalDateTime at) {
        long id = db.insert("insert into messages(thread_id,sender,sender_id,body_enc,risk,created_at) values(?,?,?,?,'[]',?)", t, sender, who, crypto.enc(text), at);
        db.exec("update threads set last_message_id=?, last_message_at=? where id=?", id, at, t);
        return id;
    }

    private void wants(long match, LocalDateTime a, LocalDateTime b) { db.exec("update matches set meet_a=?, meet_b=? where id=?", a, b, match); }

    private void plan(long match, long who, LocalDateTime at, String kind, String place, String status, LocalDateTime made) {
        db.insert("insert into date_plans(match_id,proposer_id,meet_at,kind,place,status,replied_at,asked,created_at) values(?,?,?,?,?,?,?,?,?)", match, who, at, kind, place, status, status.equals("proposed") ? null : made.plusHours(2), status.equals("done"), made);
    }

    private void approved(long id, String kind, String doc, String claim, LocalDateTime at) {
        String v = claim != null ? claim : db.one("select " + kind + " v from profiles where user_id=?", id).str("v");
        LocalDate on = at.toLocalDate().minusDays(12);
        db.insert("insert into certs(user_id,kind,doc_type,claim,file_keys,status,issued_on,created_at,decided_at,images_deleted_at) values(?,?,?,?,'[]','approved',?,?,?,?)", id, kind, doc, v, on, at.minusDays(1), at, at);
        if (kind.equals("single")) db.exec("update users set single_on=? where id=?", on, id);
        else db.exec("update users set " + (kind.equals("education") ? "edu" : "income") + "_verified=1 where id=?", id);
    }

    private void waiting(long id, String kind, String doc, String title, LocalDateTime at) {
        String key = id + "/" + Crypto.hex(12);
        Row u = db.one("select p.nickname,p.marriage,p.education,p.income,u.birth_date from users u join profiles p on p.user_id=u.id where u.id=?", id);
        storage.write(Storage.Bucket.IDS, key + "-1", Images.jpeg(paper(title, "氏名：" + u.str("nickname"), "生年月日：" + u.date("birthDate"), "発行日：" + at.toLocalDate().minusDays(9)), 0.88));
        storage.write(Storage.Bucket.IDS, key + "-id", Images.jpeg(paper("本人確認書類", "氏名：" + u.str("nickname"), "生年月日：" + u.date("birthDate")), 0.88));
        db.insert("insert into certs(user_id,kind,doc_type,claim,file_keys,id_key,status,created_at) values(?,?,?,?,?,?,'reviewing',?)", id, kind, doc, u.str(kind.equals("single") ? "marriage" : kind), Json.str(List.of(key + "-1")), key + "-id", at);
    }

    /** 一眼能看出是样例的文件图片，不仿照任何真实证件。 */
    private static BufferedImage paper(String title, String... lines) {
        BufferedImage im = new BufferedImage(1000, 700, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = im.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(0xFBFAF6)); g.fillRect(0, 0, 1000, 700);
        g.setColor(new Color(0xC9C4B8)); g.setStroke(new BasicStroke(3)); g.drawRect(30, 30, 940, 640);
        g.setColor(new Color(0x33302B)); g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 46)); g.drawString(title, 90, 140);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 34));
        for (int i = 0; i < lines.length; i++) g.drawString(lines[i], 90, 240 + i * 70);
        g.setColor(new Color(0xD9, 0x53, 0x4F, 70)); g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 120)); g.rotate(-0.35, 500, 420); g.drawString("SAMPLE", 230, 520);
        g.dispose();
        return im;
    }

    /** 红娘：明远已签约，一条推荐见过面、一条等回复；沐言约了咨询。 */
    private void matchmaker(Map<String, Long> ids, LocalDateTime now) {
        long staff = db.num("select id from staff where role='matchmaker' limit 1"), client = ids.get("明远");
        String name = db.one("select name from staff where id=?", staff).str("name");
        db.insert("insert into mm_consults(user_id,slot_at,mode,message,status,staff_id,meeting_info,note,created_at,confirmed_at,done_at) values(?,?,'video','工作时间比较自由，希望找到能互相体谅的人。','done',?,'视频会议','希望对方 30–38 岁，愿意长期在日本。',?,?,?)", client, now.minusDays(9), staff, now.minusDays(12), now.minusDays(11), now.minusDays(9));
        db.insert("insert into mm_consults(user_id,slot_at,mode,message,status,created_at) values(?,?,'video','孩子六岁，想先了解一下流程。','booked',?)", ids.get("沐言"), clock.today().plusDays(3).atTime(19, 0), now.minusHours(7));
        db.exec("insert into payment_methods(user_id,provider,customer_id,method_id,brand,last4,updated_at) values(?,'mock','demo','demo','Visa（测试）','4242',?)", client, now);
        long id = mm.offer(client, staff, mm.kind("base", null));
        db.exec("update mm_contracts set e_consent_at=?, outline_at=? where id=?", now, now, id);
        billing.checkout(db.one("select * from users where id=?", client), new Billing.Want("MM", 1, 1, id), cfg.i("prices.MM"), "demo-mm");
        db.exec("update mm_contracts set wishes='性格温和，愿意长期在日本生活；有没有孩子都可以商量。', dealbreakers='不接受吸烟。', interviewed_at=? where id=?", now, id);
        long t = chat.staffThread(client, "mm", staff);
        say(t, "staff", staff, "您好，我是" + name + "。上次聊到您希望对方性格温和，这周我会先从东京和埼玉的会员里看。", now.plusSeconds(1));
        say(t, "member", client, "好的，谢谢。工作日晚上和周末都方便。", now.plusSeconds(2));
        db.exec("update threads set needs_reply_since=? where id=?", now, t);
        long one = mm.recommend(db.one("select * from mm_contracts where id=?", id), ids.get("若宁"), staff, name, "若宁在医院药局工作，性格安静，喜欢看展和读书。你们都打算长期在日本，也都希望慢慢了解再决定。", "明远自己做中日贸易，时间比较自由，喜欢读书和温泉。他说话稳重，希望找到能互相体谅的人。");
        mm.reply(client, one, true, null);
        mm.recommend(db.one("select * from mm_contracts where id=?", id), ids.get("南乔"), staff, name, "南乔在律师事务所工作，也有过一段婚姻，没有孩子。她看重彼此的空间，和您说的“互相体谅”很接近。", "明远自己做中日贸易，时间比较自由，离异三年，没有孩子。他喜欢自驾和温泉。");
    }
}
