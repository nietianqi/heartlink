package jp.heartlink.common;

import org.springframework.stereotype.Component;

import java.util.*;

/** 后台可改的业务参数（PRD 里标“建议值”的数字）。这里是默认值，后台修改后存 app_config。 */
@Component
@SuppressWarnings("unchecked")
public class Cfg {
    private final Db db;
    private final AppClock clock;
    private volatile Map<String, Object> cache;
    private volatile long loadedAt;

    public Cfg(Db db, AppClock clock) { this.db = db; this.clock = clock; }

    private static Map<String, Object> rule(String code, String label, String kind, List<String> words, List<String> patterns) {
        return Json.map("code", code, "label", label, "kind", kind, "words", words, "patterns", patterns);
    }

    public static Map<String, Object> defaults() {
        return Json.map(
            "billing", Json.map("enabled", false),
            "quotas", Json.map(
                "FREE", Json.map("recs", 10, "select", 0, "likes", 20, "newchats", 5, "supers", 0, "weight", 1.0),
                "VIP", Json.map("recs", 20, "select", 0, "likes", -1, "newchats", -1, "supers", 5, "weight", 1.2),
                "SVIP", Json.map("recs", 20, "select", 5, "likes", -1, "newchats", -1, "supers", 10, "weight", 1.4)),
            "prices", Json.map("VIP", 2980, "VIP3", 7500, "VIP6", 12900, "SVIP", 5980, "SVIP3", 14900, "SVIP6", 26800, "MM", 19800),
            // 3 个月、6 个月会员；leaveMonths：找到对象提前离开时，多久内只能退一次
            "terms", Json.map("enabled", true, "remindDays", 7, "leaveMonths", 12),
            "super", Json.map("enabled", false, "price", 200, "validDays", 90, "dailyMax", 10, "note", false),
            // required：内测期没有邀请码不能注册；perMember：每位会员最多邀请几人
            "invite", Json.map("enabled", true, "required", false, "rewardDays", 7, "perMember", 10),
            // freeTotal：付费功能打开前，免费试做的总次数；openMax：每人同时进行的次数
            "single", Json.map("enabled", true, "price", 5500, "replyDays", 3, "payDays", 3, "openMax", 3, "freeTotal", 30),
            "trial", Json.map("enabled", false, "price", 12800, "quota", 1),
            "target", Json.map("enabled", false, "price", 39800, "months", 3, "quota", 3, "successFee", 110000, "refundDays", 90, "payDays", 14, "reportDays", 14),
            // cancelDays：活动几天前取消可以全额退款；pickHours：活动结束后多久内可以选想继续认识的人
            "meetups", Json.map("enabled", false, "price", 3300, "cancelDays", 3, "pickHours", 48, "pickMax", 5),
            "partners", Json.map("enabled", false),
            // checkDays：认真交往期间每隔几天问候一次；minDays：交往满几天才能写故事
            "steady", Json.map("enabled", true, "checkDays", 30),
            "stories", Json.map("enabled", true, "minDays", 30),
            "openPrefs", List.of("东京都", "神奈川县", "埼玉县", "千叶县"),
            // minBase：认证会员达到这个人数后才开始限制比例，否则开业第二位会员就会被排队
            "ratio", Json.map("enabled", true, "max", 1.5, "minBase", 50),
            "recs", Json.map("match", 50, "active", 25, "complete", 15, "newcomer", 10, "exposureCap", 50, "skipDays", 30, "likeDays", 30, "rematchDays", 90),
            "review", Json.map("femaleFirst", true, "photoHours", 12, "ageHours", 24, "idImageDays", 30),
            // 审核时可选的驳回原因，原文显示给会员；“其他”固定存在，不在这里配置
            "rejects", Json.map(
                "photo", List.of("不是本人或疑似网图", "看不清脸", "含其他人", "含联系方式或二维码", "裸露或不雅"),
                "profile", List.of("不是本人的真实资料", "含联系方式", "含广告或推销内容", "用语不雅或有攻击性"),
                "age", List.of("证件照片模糊、反光或没有拍全", "看不到出生日期", "证件已过期", "手持证件照看不清本人的脸", "证件类型不在可用范围内"),
                "cert", List.of("照片模糊或没有拍全", "姓名或出生日期和证件不一致", "和资料里填写的内容不一致", "单身证明的开具日期超过 3 个月", "这种文件不能证明这一项"),
                "note", List.of("含联系方式", "含广告或推销内容", "用语不雅或有攻击性")),
            "risk", Json.map("hitLimit", 3, "reportLimit", 2, "rules", List.of(
                rule("invest", "投资推销", "fraud", List.of("投资", "投資", "儲か", "副業", "理财", "炒股", "收益", "翻倍", "稳赚", "外汇", "期货", "带你赚", "返利"), List.of()),
                rule("crypto", "虚拟货币", "fraud", List.of("虚拟货币", "数字货币", "加密货币", "比特币", "以太坊", "USDT", "币圈", "仮想通貨"), List.of()),
                rule("account", "开户", "fraud", List.of("开户", "入金", "交易平台", "内部消息"), List.of()),
                rule("money", "借钱、转账", "fraud", List.of("お金を貸", "お金貸", "振り込", "振込", "送金", "ギフトカード", "借钱", "借我", "借点", "转账", "汇款", "打钱", "周转", "垫付", "礼品卡", "PayPay送", "代购垫"), List.of()),
                rule("link", "外部链接", "contact", List.of(), List.of("https?://\\S+", "www\\.\\S+", "\\b[a-z0-9-]+\\.(com|net|cn|jp|io|top|xyz|vip|cc|me)\\b")),
                rule("contact", "站外联系方式", "contact", List.of("line交換", "ライン交換", "カカオ", "加我line", "加line", "line id", "lineid", "微信号", "加微信", "加我微信", "加v", "vx", "qq号", "whatsapp", "telegram"),
                    List.of("(微信|wechat|wx|line)[：: ]*[a-z0-9_-]{5,}", "0[789]0[- ]?\\d{4}[- ]?\\d{4}", "\\+81[- ]?\\d", "1[3-9]\\d{9}"))),
                "meetWords", List.of("见面", "见个面", "约饭", "吃个饭", "喝咖啡", "喝杯咖啡", "周末有空", "出来玩", "在哪见", "会いましょう", "会いませんか", "お会いし", "ご飯行", "お茶しま")),
            // needSingle：签约前必须先通过单身证明；maxClients：一位红娘同时服务的客户上限
            "mm", Json.map("quota", 3, "months", 3, "replyDays", 3, "carryOver", true, "needSingle", false, "maxClients", 24),
            "seller", Json.map("name", "", "representative", "", "address", "", "phone", "", "email", "", "invoiceNo", "", "datingNo", ""),
            "welcome", Json.map("points", List.of(
                Json.map("title", "实名认证", "text", "发消息前须用证件完成年龄确认，资料人工审核"),
                Json.map("title", "同城推荐", "text", "按城市、年龄和结婚意愿推荐在日华人"),
                Json.map("title", "红娘协助", "text", "需要时由红娘筛选人选、安排见面"))),
            "templates", Json.map());
    }

    private Map<String, Object> all() {
        Map<String, Object> c = cache;
        if (c != null && System.currentTimeMillis() - loadedAt < 30_000) return c;
        Map<String, Object> m = defaults();
        for (Row r : db.list("select cfg_key, value from app_config")) m.put(r.str("cfgKey"), merge(m.get(r.str("cfgKey")), r.get("value")));
        cache = m;
        loadedAt = System.currentTimeMillis();
        return m;
    }

    /** 新版本增加了参数时，旧配置里没有的键用默认值补上。 */
    private static Object merge(Object def, Object val) {
        if (def instanceof Map<?, ?> d && val instanceof Map<?, ?> v) {
            Map<String, Object> out = new LinkedHashMap<>((Map<String, Object>) d);
            v.forEach((k, x) -> out.put((String) k, merge(d.get(k), x)));
            return out;
        }
        return val;
    }

    public Object get(String path) {
        Object cur = all();
        for (String k : path.split("\\.")) cur = cur instanceof Map<?, ?> m ? m.get(k) : null;
        return cur;
    }

    public int i(String path) { return ((Number) get(path)).intValue(); }
    public double d(String path) { return ((Number) get(path)).doubleValue(); }
    public boolean b(String path) { return Boolean.TRUE.equals(get(path)); }
    public String s(String path) { Object v = get(path); return v == null ? "" : v.toString(); }
    public List<String> strings(String path) { return Json.strings(get(path)); }
    public Map<String, Object> map(String path) { return (Map<String, Object>) get(path); }
    public List<Map<String, Object>> maps(String path) { return (List<Map<String, Object>>) get(path); }

    public void set(String key, Object value, Long staffId) {
        db.exec("insert into app_config(cfg_key,value,updated_by,updated_at) values(?,?,?,?) on duplicate key update value=values(value),updated_by=values(updated_by),updated_at=values(updated_at)",
            key, Json.str(value), staffId, clock.now());
        cache = null;
    }

    public void reload() { cache = null; }
}
