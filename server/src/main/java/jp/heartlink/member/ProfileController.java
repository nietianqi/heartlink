package jp.heartlink.member;

import jp.heartlink.auth.Member;
import jp.heartlink.common.*;
import jp.heartlink.safety.RiskEngine;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.*;

/** 资料引导与编辑。选择项立即生效；文字先进草稿，审核通过后才对外展示。 */
@RestController
@RequestMapping("/api/profile")
public class ProfileController {
    static final List<String> TEXTS = List.of("nickname", "occupation", "bio", "idealNote", "hometown");
    private static final Map<String, String> TEXT_LABEL = Map.of("nickname", "昵称", "occupation", "职业", "bio", "自我介绍", "idealNote", "对理想的另一半的说明", "hometown", "家乡");
    private static final Map<String, Integer> TEXT_MAX = Map.of("nickname", 12, "occupation", 20, "bio", 500, "idealNote", 200, "hometown", 20);
    private static final Set<String> HIDEABLE = Set.of("height", "education", "occupation", "income", "marriage", "stay", "hometown", "smoking", "acceptChildren", "marryWhen", "languages");

    private final Db db;
    private final AppClock clock;
    private final Crypto crypto;
    private final RiskEngine risk;
    private final MemberState state;
    private final Events events;
    private final Cfg cfg;
    private final Reviews reviews;

    public ProfileController(Db db, AppClock clock, Crypto crypto, RiskEngine risk, MemberState state, Events events, Cfg cfg, Reviews reviews) {
        this.db = db; this.clock = clock; this.crypto = crypto; this.risk = risk; this.state = state; this.events = events; this.cfg = cfg; this.reviews = reviews;
    }

    @GetMapping
    public Map<String, Object> mine(Member me) {
        ApiException.check(me.gender() != null, "请先完成注册");
        Row p = db.one("select * from profiles where user_id=?", me.id());
        Map<String, Object> out = new LinkedHashMap<>(p.without("userId", "companyKey"));
        out.put("company", crypto.dec(p.str("companyEnc")));
        out.remove("companyEnc");
        Map<String, Object> draft = p.obj("draft");
        for (String k : TEXTS) out.put(k, draft.containsKey(k) ? draft.get(k) : p.get(k));
        out.remove("draft");
        out.put("live", p.has("nickname"));
        out.put("gender", me.gender());
        out.put("birthDate", me.birthDate());
        out.put("age", AppClock.age(me.birthDate(), clock.today()));
        out.put("pref", me.r.str("pref"));
        out.put("city", me.r.str("city"));
        out.put("missing", missing(out, me.id()));
        out.put("review", db.one("select status,reasons,note,created_at,decided_at from reviews where user_id=? and kind='profile' and status<>'canceled' order by id desc limit 1", me.id()));
        out.put("photos", db.list("select id,pos,status,reasons,note from photos where user_id=? order by pos,id", me.id()));
        return out;
    }

    private static final String[][] OPTIONAL = {{"bio", "自我介绍", "20"}, {"occupation", "职业", "10"}, {"income", "年收入", "5"}, {"languages", "会说的语言", "5"}, {"smoking", "是否吸烟", "5"}, {"drinking", "是否饮酒", "5"},
        {"acceptChildren", "是否接受对方有子女", "5"}, {"yearsInJapan", "在日年限", "5"}, {"stayPlan", "在日计划", "5"}, {"idealAgeMin", "理想的另一半", "10"}};

    /** 还可以补充哪些内容（按加分从高到低）。 */
    private List<String> missing(Map<String, Object> p, long userId) {
        List<String> m = new ArrayList<>();
        for (String[] o : OPTIONAL) if (p.get(o[0]) == null) m.add(o[1]);
        if (Json.strings(p.get("tags")).size() < 3) m.add("兴趣标签");
        if (db.num("select count(*) from photos where user_id=? and status<>'rejected'", userId) < 3) m.add("更多照片");
        return m;
    }

    void updateCompleteness(long userId) {
        Row p = db.one("select * from profiles where user_id=?", userId);
        Map<String, Object> draft = p.obj("draft");
        int s = 10;
        for (String[] o : OPTIONAL) if (p.has(o[0]) || draft.get(o[0]) != null) s += Integer.parseInt(o[2]);
        if (p.strings("tags").size() >= 3) s += 5;
        s += (int) Math.min(3, db.num("select count(*) from photos where user_id=? and status<>'rejected'", userId)) * 10 / 3;
        db.exec("update profiles set completeness=? where user_id=?", Math.min(100, s), userId);
    }

    @PutMapping
    public Map<String, Object> save(Member me, @RequestBody Body b) {
        ApiException.check(me.gender() != null, "请先完成注册");
        db.run(() -> apply(me, b));
        return mine(new Member(db.one("select * from users where id=?", me.id())));
    }

    private void apply(Member me, Body b) {
        long id = me.id();
        LocalDateTime now = clock.now();
        Row p = db.one("select * from profiles where user_id=? for update", id);
        List<String> set = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        for (String[] c : new String[][]{{"marriage", "婚史"}, {"hasChildren", "是否有子女"}, {"education", "学历"}, {"marryWhen", "希望何时结婚"}, {"income", "年收入"}, {"smoking", "是否吸烟"}, {"drinking", "是否饮酒"}, {"acceptChildren", "是否接受对方有子女"}, {"stayPlan", "在日计划"}, {"japanese", "日语水平"}})
            if (b.containsKey(c[0])) { set.add(snake(c[0]) + "=?"); args.add(b.choice(c[0], c[1], c[0], false)); }
        if (b.containsKey("education") && !Objects.equals(b.get("education"), p.get("education"))) CertController.reset(db, id, "education");
        if (b.containsKey("income") && !Objects.equals(b.get("income"), p.get("income"))) CertController.reset(db, id, "income");
        if (b.containsKey("marriage") && !Objects.equals(b.get("marriage"), p.get("marriage"))) CertController.reset(db, id, "single");
        if (b.containsKey("languages")) {
            List<String> l = b.strings("languages", 6);
            ApiException.check(l.stream().allMatch(x -> Dict.has("languages", x)), "语言的选项无效");
            set.add("languages=?"); args.add(l.isEmpty() ? null : Json.str(l));
        }
        if (b.containsKey("height")) { set.add("height=?"); args.add(b.num("height", "身高", 130, 220, false)); }
        if (b.containsKey("yearsInJapan")) { set.add("years_in_japan=?"); args.add(b.num("yearsInJapan", "在日年限", 0, 70, false)); }
        if (b.containsKey("idealAgeMin") || b.containsKey("idealAgeMax")) {
            Integer lo = b.num("idealAgeMin", "最小年龄", 18, 80, true), hi = b.num("idealAgeMax", "最大年龄", 18, 80, true);
            ApiException.check(lo <= hi, "年龄范围的最小值不能大于最大值");
            set.add("ideal_age_min=?"); args.add(lo);
            set.add("ideal_age_max=?"); args.add(hi);
        }
        if (b.containsKey("idealPrefs")) {
            List<String> l = b.strings("idealPrefs", 47);
            ApiException.check(Dict.prefs().keySet().containsAll(l), "居住地无效");
            set.add("ideal_prefs=?"); args.add(Json.str(l));
        }
        if (b.containsKey("tags")) {
            List<String> l = b.strings("tags", 8);
            ApiException.check(new HashSet<>(Dict.tags()).containsAll(l), "兴趣标签无效");
            set.add("tags=?"); args.add(Json.str(l));
        }
        if (b.containsKey("hiddenFields")) {
            List<String> l = b.strings("hiddenFields", 20);
            ApiException.check(HIDEABLE.containsAll(l), "参数 hiddenFields 无效");
            set.add("hidden_fields=?"); args.add(Json.str(l));
        }
        if (b.containsKey("company")) {
            String c = b.text("company", "公司名", 60, false);
            set.add("company_enc=?"); args.add(crypto.enc(c));
            set.add("company_key=?"); args.add(companyKey(c));
        }
        if (b.containsKey("pref")) {
            String pref = b.text("pref", "居住地", 20, true), city = b.text("city", "区市", 40, true);
            ApiException.check(cfg.strings("openPrefs").contains(pref), "这个地区还没有开放，开放后可以修改");
            ApiException.check(Dict.prefs().get(pref).contains(city), "请选择区市");
            db.exec("update users set pref=?, city=? where id=?", pref, city, id);
        }
        // 文字：先检查，再存草稿
        Map<String, Object> draft = p.obj("draft");
        for (String k : TEXTS) if (!draft.containsKey(k) && p.has(k)) draft.put(k, p.get(k)); // 草稿以已生效的内容为基础
        boolean changed = false;
        for (String k : TEXTS) if (b.containsKey(k)) {
            String v = b.text(k, TEXT_LABEL.get(k), TEXT_MAX.get(k), false);
            if (k.equals("nickname")) ApiException.check(v != null && v.length() >= 2, "昵称至少 2 个字");
            if (k.equals("bio") && v != null) ApiException.check(v.codePointCount(0, v.length()) >= 30, "自我介绍至少写 30 个字，让对方更了解你");
            if (v != null && !risk.check(v).isEmpty()) throw new ApiException(422, "risky_text", TEXT_LABEL.get(k) + "里不能写联系方式、外部链接或投资推销内容，请修改");
            Object before = draft.containsKey(k) ? draft.get(k) : p.get(k);
            if (!Objects.equals(before, v)) changed = true;
            draft.put(k, v);
        }
        set.add("draft=?"); args.add(Json.str(draft));
        set.add("updated_at=?"); args.add(now);
        args.add(id);
        db.exec("update profiles set " + String.join(",", set) + " where user_id=?", args.toArray());
        updateCompleteness(id);
        if (changed && me.status().equals("open")) reviews.submitProfile(id, draft);
    }

    /** 资料引导最后一步：检查必填项，提交审核。 */
    @PostMapping("/submit")
    public Map<String, Object> submit(Member me) {
        if (!me.status().equals("onboarding")) throw ApiException.conflict("资料已经提交过了");
        Row p = db.one("select * from profiles where user_id=?", me.id());
        Map<String, Object> d = p.obj("draft");
        List<String> miss = new ArrayList<>();
        if (d.get("nickname") == null) miss.add("昵称");
        for (String[] c : new String[][]{{"height", "身高"}, {"marriage", "婚史"}, {"education", "学历"}, {"marryWhen", "希望何时结婚"}}) if (!p.has(c[0])) miss.add(c[1]);
        if (!db.exists("select 1 from photos where user_id=? and status<>'rejected'", me.id())) miss.add("本人照片");
        if (!miss.isEmpty()) throw new ApiException(400, "missing", "还没有填写：" + String.join("、", miss), "missing", miss);
        db.run(() -> {
            db.exec("update users set status='open' where id=? and status='onboarding'", me.id());
            reviews.submitProfile(me.id(), d);
            state.refresh(me.id());
        });
        events.log("profile_submitted", me.id(), me.gender());
        return Json.map("ok", true);
    }

    static String snake(String s) { return s.replaceAll("([A-Z])", "_$1").toLowerCase(); }

    /** 公司名归一化：去掉“株式会社”等前后缀和空格，大小写、全半角一致。 */
    public String companyKey(String name) {
        if (name == null) return null;
        String n = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFKC).toLowerCase()
            .replaceAll("株式会社|有限会社|合同会社|股份有限公司|有限公司|\\(株\\)|co\\.?,? ?ltd\\.?|inc\\.?|[\\s・.,]", "");
        return n.isEmpty() ? null : crypto.hash("company", n);
    }
}
