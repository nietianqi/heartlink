package jp.heartlink.seed;

import jp.heartlink.auth.Otp;
import jp.heartlink.common.*;
import jp.heartlink.member.*;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.stereotype.Component;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.time.*;
import java.util.*;
import java.util.List;

/**
 * 启动时的初始数据。
 * 1. 生产环境：设置 ADMIN_LOGIN、ADMIN_PASSWORD 后首次启动会创建第一个管理员。
 * 2. 开发环境：SEED=true 且数据库为空时，写入演示会员和各角色的后台账号（人物、照片都是虚构的）。
 *    SEED=full 时再加上更多会员、聊天、约见面、证明和红娘记录，见 Story。
 */
@Component
public class Seed implements ApplicationRunner {
    /** 仅限本地演示的后台账号密码。 */
    static final String DEV_PASSWORD = "heartlink-dev";
    static final String[][] STAFF = {{"admin", "管理员", "admin"}, {"reviewer", "审核员小周", "reviewer"}, {"reviewer2", "审核主管老吴", "reviewer"}, {"mm", "林老师", "matchmaker"}, {"support", "客服小陈", "support"}, {"ops", "运营小赵", "ops"}, {"finance", "财务小孙", "finance"}};

    private final Db db;
    private final AppClock clock;
    private final Crypto crypto;
    private final Otp otp;
    private final PhotoController photos;
    private final AppProps props;
    private final Cfg cfg;
    private final Story story;
    private final Growth growth;
    private final boolean seed, full;
    private final String login, password;

    public Seed(Db db, AppClock clock, Crypto crypto, Otp otp, PhotoController photos, AppProps props, Cfg cfg, Story story, Growth growth, @Value("${app.seed:false}") String seed, @Value("${ADMIN_LOGIN:}") String login, @Value("${ADMIN_PASSWORD:}") String password) {
        this.db = db; this.clock = clock; this.crypto = crypto; this.otp = otp; this.photos = photos; this.props = props; this.cfg = cfg; this.story = story; this.growth = growth; this.full = seed.equalsIgnoreCase("full"); this.seed = full || seed.equalsIgnoreCase("true"); this.login = login; this.password = password;
    }

    @Override public void run(ApplicationArguments args) {
        boolean noStaff = !db.exists("select 1 from staff");
        if (noStaff && !login.isBlank()) {
            if (password.length() < 10) throw new IllegalStateException("ADMIN_PASSWORD 至少 10 位");
            staff(login, "管理员", "admin", false, password);
            LoggerFactory.getLogger(Seed.class).info("已创建第一个管理员账号，请登录后绑定两步验证，并删除环境变量 ADMIN_PASSWORD");
        } else if (noStaff && seed && !props.prod()) {
            for (String[] s : STAFF) staff(s[0], s[1], s[2], s[0].equals("reviewer2"), DEV_PASSWORD);
        }
        if (seed && !props.prod() && !db.exists("select 1 from users")) db.run(this::demo); // 一次提交，免得后台任务按写到一半的数据生成推荐
    }

    private void staff(String login, String name, String role, boolean lead, String pass) {
        db.insert("insert into staff(login,name,role,is_lead,pass_hash,created_at) values(?,?,?,?,?,?)", login, name, role, lead, Crypto.passHash(pass), clock.now());
    }

    // 昵称、性别、年龄、都县、区市、职业、身高、学历、收入、婚史、结婚时间、吸烟、兴趣、自我介绍
    private static final Object[][] M = {
        {"子墨", "m", 32, "东京都", "江东区", "IT 工程师", 178, "master", "600_800", "single", "1_2y", "no", "徒步,做饭,摄影", "来日本七年，在江东区住了四年。周末常去高尾山徒步，平时自己做饭，最拿手的是番茄牛腩。希望找一个能一起过日子、有话直说的人。"},
        {"阿哲", "m", 35, "东京都", "中野区", "建筑设计师", 175, "master", "800_1000", "single", "1_2y", "no", "看展,摄影,咖啡", "做建筑设计，喜欢看房子也喜欢看展。性格偏安静，熟了以后话会多一些。想认真认识一个人，慢慢了解。"},
        {"景行", "m", 30, "神奈川县", "川崎市", "半导体工程师", 181, "bachelor", "600_800", "single", "soon", "no", "跑步,健身,电影", "在川崎上班，每周跑步三次，去年第一次跑完全马。不抽烟，偶尔喝一点。希望两年内成家，最好对方也喜欢运动。"},
        {"明远", "m", 38, "东京都", "丰岛区", "贸易公司经营", 173, "bachelor", "gt1000", "divorced", "1_2y", "sometimes", "旅行,温泉,读书", "离异三年，没有孩子。自己做中日贸易，时间比较自由。喜欢自驾去泡温泉，希望找到能互相体谅的另一半。"},
        {"书恒", "m", 33, "埼玉县", "川口市", "数据分析师", 176, "master", "600_800", "single", "right_one", "no", "读书,桌游,做饭", "在川口租房，每天通勤四十分钟，路上看书。朋友说我耐心好。周末常约朋友玩桌游，也欢迎你一起来。"},
        {"承宇", "m", 29, "千叶县", "市川市", "物流规划", 180, "bachelor", "400_600", "single", "right_one", "no", "滑雪,露营,音乐", "冬天滑雪夏天露营，一年里大半的周末在户外。性格开朗，愿意先从朋友做起，一起出去走走。"},
        {"向北", "m", 36, "东京都", "江户川区", "大学讲师", 174, "doctor", "600_800", "single", "soon", "no", "读书,羽毛球,烘焙", "在大学教书，生活比较规律。周末打羽毛球，也学着烤面包。希望找到想法接近、愿意一起规划以后的人。"},
        {"嘉树", "m", 31, "东京都", "世田谷区", "游戏美术", 172, "bachelor", "400_600", "single", "right_one", "no", "动漫,游戏,宠物", "做游戏美术，养了一只橘猫。喜欢画画、看动画，也喜欢安静地待在家里。希望对方不讨厌猫。"},
        {"小雨", "f", 29, "东京都", "江东区", "会计", 163, "bachelor", "400_600", "single", "1_2y", "no", "徒步,做饭,旅行", "在会计事务所工作五年。喜欢爬山和做饭，休息日会去逛市场。希望认识踏实、情绪稳定的人，一起把日子过好。"},
        {"若宁", "f", 31, "东京都", "文京区", "药剂师", 165, "master", "600_800", "single", "1_2y", "no", "看展,咖啡,读书", "在医院药局上班，作息规律。周末看展、喝咖啡，最近在学日本茶道。想找能好好聊天的人，不着急，但是认真的。"},
        {"知夏", "f", 27, "神奈川县", "横滨市", "产品经理", 168, "master", "600_800", "single", "right_one", "no", "跑步,电影,旅行", "住在横滨海边，每天早上沿着海跑步。喜欢旅行，去年走完了四国。希望对方有自己的爱好，也愿意分享。"},
        {"思齐", "f", 33, "东京都", "丰岛区", "日语教师", 160, "master", "300_400", "single", "soon", "no", "读书,做饭,温泉", "教日语八年，很喜欢这份工作。性格温和，喜欢做家常菜。希望两年内结婚，对方诚实、顾家就好。"},
        {"青禾", "f", 30, "埼玉县", "川口市", "护士", 162, "vocational", "400_600", "single", "1_2y", "no", "烘焙,宠物,音乐", "护士，轮班工作，所以很珍惜休息日。喜欢烘焙和小动物，家里有一只柴犬。希望对方能理解我的工作时间。"},
        {"沐言", "f", 35, "东京都", "品川区", "市场经理", 166, "bachelor", "800_1000", "divorced", "right_one", "no", "旅行,看展,健身", "离异，有一个六岁的女儿和我一起生活。工作和生活都安排得不错，想找能接受孩子、愿意慢慢来的人。"},
        {"语桐", "f", 28, "千叶县", "船桥市", "软件测试", 164, "bachelor", "400_600", "single", "right_one", "no", "桌游,动漫,露营", "平时上班测软件，周末和朋友玩桌游、露营。慢热，熟了以后很爱笑。希望对方有耐心，也喜欢出去玩。"},
        {"安然", "f", 32, "东京都", "中野区", "平面设计师", 161, "bachelor", "400_600", "single", "1_2y", "no", "摄影,咖啡,做饭", "自由设计师，在家工作，时间比较灵活。喜欢拍照和逛咖啡店。希望找到能互相支持、一起成长的人。"},
        {"可心", "f", 26, "东京都", "新宿区", "酒店前台", 167, "bachelor", "300_400", "single", "right_one", "no", "音乐,电影,烘焙", "在酒店工作，见过很多人，还是最喜欢真诚的人。休息日会去听现场、看电影。希望从轻松的聊天开始。"},
    };

    private void demo() {
        LocalDateTime now = clock.now();
        Random rnd = new Random(7);
        long i = 0;
        List<Object[]> all = new ArrayList<>(Arrays.asList(M));
        if (full) all.addAll(Arrays.asList(Story.MORE));
        Map<String, Long> ids = new LinkedHashMap<>();
        for (Object[] p : all) {
            i++;
            boolean male = p[1].equals("m");
            String phone = "+8190000000%02d".formatted(i);
            LocalDate birth = clock.today().minusYears((int) p[2]).minusDays(30 + rnd.nextInt(300));
            LocalDateTime joined = now.minusDays(5 + rnd.nextInt(40)), active = now.minusMinutes(20 + rnd.nextInt(4000));
            int lo = male ? 24 : 26, hi = male ? 38 : 42;
            long id = db.insert("insert into users(member_no,phone_enc,phone_hash,status,gender,birth_date,pref,city,declaration,profile_status,age_status,live_verified,verified_at,settings,filters,created_at,last_active_at,open_count) values(?,?,?,'open',?,?,?,?,'{}','approved','approved',?,?,'{}','{}',?,?,3)",
                Crypto.hex(8), crypto.enc(phone), otp.hash("sms", phone), p[1], birth, p[3], p[4], rnd.nextInt(4) > 0, joined.plusDays(1), joined, active);
            ids.put((String) p[0], id);
            db.exec("update users set member_no=? where id=?", "M-" + (10000 + id), id);
            db.exec("insert into profiles(user_id,nickname,occupation,bio,ideal_note,hometown,draft,height,marriage,has_children,education,marry_when,income,smoking,drinking,accept_children,years_in_japan,stay_plan,tags,hidden_fields,ideal_age_min,ideal_age_max,ideal_prefs,completeness,updated_at) values(?,?,?,?,?,?,'{}',?,?,?,?,?,?,?,?,?,?,?,?,'[]',?,?,'[]',?,?)",
                id, p[0], p[5], p[13], "希望对方诚实、情绪稳定，愿意一起在日本长期生活。", List.of("上海", "大连", "成都", "福州", "沈阳", "杭州").get(rnd.nextInt(6)), p[6], p[9], List.of("沐言", "家齐", "佳禾").contains(p[0]) ? "with_me" : p[0].equals("楚河") ? "not_with_me" : "no", p[7], p[10], p[8], p[11],
                rnd.nextBoolean() ? "sometimes" : "no", rnd.nextBoolean() ? "yes" : "maybe", 3 + rnd.nextInt(10), "long", Json.str(List.of(((String) p[12]).split(","))), lo, hi, 80 + rnd.nextInt(20), now);
            for (int k = 0; k < 2; k++) {
                BufferedImage im = portrait(male, (int) i * 10 + k);
                String key = photos.store(id, im);
                db.insert("insert into photos(user_id,pos,status,file_key,phash,width,height,checks,reasons,created_at) values(?,?,'approved',?,?,?,?,'{}','[]',?)", id, k, key, Images.phash(im), im.getWidth(), im.getHeight(), joined);
            }
        }
        // 演示环境打开付费功能，方便查看套餐页；经营者信息保持空白
        cfg.set("billing", Json.map("enabled", true), null);
        cfg.set("super", Json.map("enabled", true, "price", 200, "validDays", 90, "dailyMax", 10), null);
        if (full) { story.write(ids); growth.write(ids); }
        LoggerFactory.getLogger(Seed.class).info("已写入 {} 位演示会员：手机号 090-0000-0001 起，验证码显示在登录页", all.size());
    }

    /** 扁平插画头像，代替真人照片。 */
    public static BufferedImage portrait(boolean male, int n) {
        Random r = new Random(n * 7919L);
        int w = 900, h = 1200;
        BufferedImage im = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = im.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        float hue = r.nextFloat();
        Color top = Color.getHSBColor(hue, 0.22f, 0.94f), bottom = Color.getHSBColor(hue + 0.08f, 0.38f, 0.72f);
        g.setPaint(new GradientPaint(0, 0, top, w, h, bottom));
        g.fillRect(0, 0, w, h);
        for (int i = 0; i < 7; i++) { // 远处的光斑
            int d = 90 + r.nextInt(240);
            g.setColor(new Color(255, 255, 255, 26 + r.nextInt(30)));
            g.fillOval(r.nextInt(w) - d / 2, r.nextInt(h * 2 / 3) - d / 2, d, d);
        }
        Color skin = List.of(new Color(0xF4D3B8), new Color(0xEFC7A6), new Color(0xF7DCC6)).get(r.nextInt(3)), shade = new Color(0xE2B08C);
        Color hair = List.of(new Color(0x2B2322), new Color(0x3B2A24), new Color(0x1F1D22), new Color(0x54382A)).get(r.nextInt(4));
        Color cloth = Color.getHSBColor(r.nextFloat(), 0.35f, male ? 0.45f : 0.75f);
        int cx = w / 2 + r.nextInt(60) - 30, cy = 520, fw = male ? 270 : 250, fh = male ? 340 : 325;
        if (!male) { g.setColor(hair); int len = 260 + r.nextInt(260); g.fill(new RoundRectangle2D.Double(cx - fw / 2.0 - 55, cy - 190, fw + 110, 330 + len, 260, 260)); }
        g.setColor(shade);
        g.fill(new RoundRectangle2D.Double(cx - 62, cy + 90, 124, 200, 60, 60));
        g.setColor(cloth);
        g.fill(new RoundRectangle2D.Double(cx - 330, cy + 245, 660, 700, 260, 260));
        g.setColor(male ? Color.WHITE : skin);
        g.fill(new Polygon(new int[]{cx - 95, cx + 95, cx}, new int[]{cy + 243, cy + 243, cy + (male ? 370 : 340)}, 3));
        g.setColor(skin);
        g.fill(new Ellipse2D.Double(cx - 60, cy + 190, 120, 100));
        g.fill(new Ellipse2D.Double(cx - fw / 2.0, cy - fh / 2.0, fw, fh));
        if (male) { g.fillOval(cx - fw / 2 - 22, cy - 20, 44, 70); g.fillOval(cx + fw / 2 - 22, cy - 20, 44, 70); }
        // 头发
        g.setColor(hair);
        Area a = new Area(new Ellipse2D.Double(cx - fw / 2.0 - 18, cy - fh / 2.0 - 45, fw + 36, fh));
        int part = r.nextInt(80) - 40;
        a.subtract(new Area(new Ellipse2D.Double(cx - fw / 2.0 - 6 + part, cy - fh / 2.0 + (male ? 58 : 70), fw + 12, fh + 60)));
        g.fill(a);
        // 眼睛、眉毛、嘴、腮红
        g.setColor(new Color(0x2B2322));
        g.setStroke(new BasicStroke(9, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        boolean smile = r.nextBoolean();
        for (int s : new int[]{-1, 1}) {
            int ex = cx + s * 62;
            if (smile) g.draw(new Arc2D.Double(ex - 24, cy - 6, 48, 36, 20, 140, Arc2D.OPEN));
            else g.fillOval(ex - 12, cy - 6, 24, 28);
            g.setStroke(new BasicStroke(male ? 10 : 6, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(new Arc2D.Double(ex - 32, cy - 48, 64, 34, 30, 120, Arc2D.OPEN));
            g.setStroke(new BasicStroke(9, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        }
        g.setColor(new Color(0xE8, 0x8A, 0x7A, 60));
        g.fillOval(cx - 115, cy + 32, 62, 36);
        g.fillOval(cx + 53, cy + 32, 62, 36);
        g.setColor(new Color(0xB8584A));
        g.draw(new Arc2D.Double(cx - 36, cy + 50, 72, 44, 200, 140, Arc2D.OPEN));
        g.dispose();
        return im;
    }
}
