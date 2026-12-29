package jp.heartlink.notify;

import jp.heartlink.common.*;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;

/** 通知的唯一出口：站内通知全部保留；推送按会员设置和夜间免打扰规则排队；邮件、短信进发件箱。 */
@Component
public class Notifier {
    /** 站内/推送/邮件；group 对应会员的通知开关；night=true 的安全类通知夜间也推送。 */
    public record Tpl(String title, String body, boolean inApp, boolean push, boolean email, String group, boolean night) {}

    /** 全部通知的标题和正文，检查日文时用。 */
    public static List<String> templates() { return TPL.values().stream().flatMap(t -> java.util.stream.Stream.of(t.title(), t.body())).distinct().toList(); }
    private static Tpl t(String title, String body, String channels, String group) {
        return new Tpl(title, body, channels.contains("i"), channels.contains("p"), channels.contains("e"), group, group.equals("safety"));
    }

    public static final Map<String, Tpl> TPL = new LinkedHashMap<>();
    static {
        TPL.put("photo_ok", t("照片已通过审核", "你的照片已通过审核，现在会展示给其他会员。", "ip", "account"));
        TPL.put("photo_reject", t("照片未通过审核", "你的照片未通过：{reason}。请重新上传。", "ipe", "account"));
        TPL.put("profile_ok", t("资料已通过审核", "你的资料已通过审核，可以开始浏览推荐了。", "ipe", "account"));
        TPL.put("profile_reject", t("资料未通过审核", "你的资料未通过：{reason}。请修改后重新提交。", "ipe", "account"));
        TPL.put("age_ok", t("年龄确认已完成", "年龄确认已完成，现在可以喜欢和聊天了。", "ipe", "account"));
        TPL.put("age_resubmit", t("需要补拍证件", "需要补拍：{reason}。", "ipe", "account"));
        TPL.put("age_failed", t("年龄确认未通过", "年龄确认未通过，账号已停用。如有疑问请联系客服。", "e", "account"));
        TPL.put("likes_digest", t("有人喜欢你", "今天有 {n} 个人喜欢了你。", "ip", "match"));
        TPL.put("match", t("配对成功", "你和{name}互相喜欢了，去打个招呼吧。", "ip", "match"));
        TPL.put("message", t("新消息", "{name}给你发来一条消息。", "p", "match"));
        TPL.put("mm_message", t("红娘消息", "{name}给你发来一条消息。", "p", "mm"));
        TPL.put("support_message", t("客服回复", "客服回复了你的咨询。", "ip", "account"));
        TPL.put("mm_rec", t("红娘推荐", "{staff}为你推荐了一位会员，请在 {days} 天内回复。", "ipe", "mm"));
        TPL.put("mm_intro", t("红娘为你介绍", "有一位会员想认识你，红娘写了介绍，请在 {days} 天内回复。", "ipe", "mm"));
        TPL.put("mm_declined", t("红娘推荐有回复", "这次推荐没有继续，红娘会接着为你找。", "ip", "mm"));
        TPL.put("mm_agreed", t("双方都愿意见面", "对方也愿意见面，红娘会和你协调时间和地点。", "ip", "mm"));
        TPL.put("mm_meet", t("见面已安排", "{time} 在{place}见面。首次见面请约在公共场所，不要借钱或转账。", "ipe", "mm"));
        TPL.put("mm_remind", t("明天见面", "明天 {time} 在{place}见面。首次见面请约在公共场所，不要借钱或转账。", "ip", "mm"));
        TPL.put("mm_canceled", t("见面取消", "对方目前不方便继续，这次见面已取消。红娘会和你联系，接着为你找。", "ipe", "mm"));
        TPL.put("mm_unpaid", t("红娘服务已暂停", "这个月的费用没有扣款成功，红娘服务已暂停。请在“红娘”页补交，付款后立即恢复，合同期会顺延。", "ipe", "mm"));
        TPL.put("mm_consult", t("红娘咨询已确认", "{staff}已确认你的预约：{time}。{info}", "ipe", "mm"));
        TPL.put("mm_offer", t("红娘服务合同", "红娘已发来概要书面和合同书面，请查看并确认。", "ipe", "mm"));
        TPL.put("mm_contract_end", t("红娘服务合同", "{text}", "ie", "mm"));
        TPL.put("single_ask", t("有人想认识你", "{staff}受一位会员委托，想介绍你们认识。你不用付费，请在 {days} 天内回复。", "ipe", "mm"));
        TPL.put("single_refused", t("这次牵线没有开始", "红娘看过双方条件后，没有去问对方：{why}。没有收费。", "ip", "mm"));
        TPL.put("single_declined", t("这次牵线没有成功", "对方这次没有同意见面，没有收费。可以再看看其他人。", "ip", "mm"));
        TPL.put("single_agreed", t("对方同意见面了", "对方愿意和你见面。请在 {days} 天内付款，付款后红娘开始安排。", "ipe", "mm"));
        TPL.put("single_start", t("红娘开始安排见面", "双方都愿意见面，红娘会和你确认时间和地点。", "ip", "mm"));
        TPL.put("single_canceled", t("牵线已取消", "{text}", "ipe", "mm"));
        TPL.put("marry_check", t("请确认成婚记录", "红娘记录了你的喜讯，请在“红娘”页核对并确认。", "ipe", "mm"));
        TPL.put("marry_due", t("成婚费付款提醒", "成婚费 {amount} 日元的付款期限是 {date}，请在“红娘”页付款。", "ipe", "mm"));
        TPL.put("meetup_joined", t("活动报名成功", "{title}：{time}，{place}。", "ipe", "account"));
        TPL.put("meetup_soon", t("明天有活动", "{title}：明天 {time}，{place}。请带上能确认本人的证件。", "ip", "account"));
        TPL.put("meetup_canceled", t("活动取消", "{title}（{time}）已取消：{why}。{refund}", "ipe", "account"));
        TPL.put("meetup_pick", t("活动里有想再联系的人吗", "{title}结束了。在 {time} 前选出想继续认识的人，双方都选了就能聊天。", "ip", "account"));
        TPL.put("super_note", t("有人给你留了一句话", "有人对你超级喜欢，还附了一句话。", "ip", "match"));
        TPL.put("note_reject", t("附的话没有通过审核", "你附的话没有通过：{reason}。这次超级喜欢仍然有效，只是不显示这句话。", "ip", "account"));
        TPL.put("vip_gift", t("你得到了 VIP", "你得到了 {days} 天 VIP（{why}）。{when}", "ip", "account"));
        TPL.put("sub_expiring", t("会员快到期了", "你的 {plan} 将于 {date}到期，不会自动续费。想继续使用可以重新购买。", "ip", "account"));
        TPL.put("report_result", t("举报处理结果", "{text}", "i", "account"));
        TPL.put("peer_banned", t("安全提醒", "与你聊过天的一位会员（{name}）已因违反社区准则被停用。如果对方向你借过钱或介绍过投资，请不要再联系，并可以联系客服。", "ip", "safety"));
        TPL.put("sanction", t("社区准则处理通知", "{text}", "ipe", "safety"));
        TPL.put("banned", t("账号已停用", "你的账号因违反社区准则已停用。如有异议，可以在 7 天内登录页面提交一次申诉。", "e", "safety"));
        TPL.put("appeal_result", t("申诉结果", "{text}", "ie", "safety"));
        TPL.put("safety_tip", t("见面安全提示", "准备见面时，请约在人多的公共场所，告诉朋友行程，不要借钱、转账或投资。", "ip", "safety"));
        TPL.put("renew_reminder", t("自动续费提醒", "你的 {plan} 将于 {date}自动续费 {amount} 日元，可在会员管理中取消。", "ipe", "account"));
        TPL.put("pay_failed", t("续费扣款失败", "续费扣款失败，请在 {date}前更新付款方式，否则会员权益将停止。", "ipe", "account"));
        TPL.put("pay_closed", t("付款没有完成", "订单 {no} 没有付款成功，也没有扣款。需要的话请重新购买。", "ip", "account"));
        TPL.put("sub_ended", t("会员已到期", "你的 {plan} 已到期，已有的配对和聊天记录会保留。", "ip", "account"));
        TPL.put("receipt", t("付款收据", "{text}", "ie", "account"));
        TPL.put("refunded", t("退款已处理", "订单 {no} 已退款 {amount} 日元，将按原付款方式退回。", "ie", "account"));
        TPL.put("delete_requested", t("账号将在 7 天后注销", "账号将于 {date} 注销，期间登录即可撤回。", "e", "account"));
        TPL.put("deleted", t("账号已注销", "你的账号已注销，资料、照片和聊天记录已删除。", "e", "account"));
        TPL.put("waitlist_open", t("可以继续注册了", "你排队的名额已开放，请在 7 天内登录 HeartLink 完成注册。", "ie", "account"));
        TPL.put("cert_ok", t("证明已通过审核", "你的{what}已通过审核，标识已经显示在你的资料上。", "ip", "account"));
        TPL.put("cert_reject", t("证明没有通过审核", "你的{what}没有通过：{reason}。可以重新提交。", "ipe", "account"));
        TPL.put("meet_both", t("你们都想见面了", "你和{name}都想见面。去聊天里约个时间和地点吧。", "ip", "match"));
        TPL.put("date_new", t("想约你见面", "{name}想约你见面：{time}。请在聊天里回复。", "ip", "match"));
        TPL.put("date_yes", t("见面约好了", "{name}同意了：{time}，{place}。请约在人多的公共场所，不要借钱或转账。", "ip", "match"));
        TPL.put("date_no", t("这次没有约成", "{name}这次不方便，可以在聊天里再约别的时间。", "ip", "match"));
        TPL.put("date_off", t("见面取消了", "{name}取消了 {time} 的见面。", "ipe", "match"));
        TPL.put("date_end", t("见面取消了", "原定 {time} 的见面已取消，请不要前往。", "ipe", "match"));
        TPL.put("date_remind", t("明天见面", "明天 {time} 和{name}见面，地点：{place}。出门前把行程告诉朋友。", "ip", "match"));
        TPL.put("steady_ask", t("想和你确定交往", "{name}想和你确定认真交往。请在聊天里回复，不着急。", "ip", "match"));
        TPL.put("steady_yes", t("你们确定交往了", "{name}同意了，你们开始认真交往。双方都不再出现在推荐里。", "ip", "match"));
        TPL.put("steady_wait", t("对方想再了解一下", "{name}想再多了解一段时间。可以继续聊天和见面。", "ip", "match"));
        TPL.put("steady_check", t("最近还顺利吗", "你和{name}认真交往 {days} 天了。有好消息欢迎告诉我们；不合适时，也可以随时恢复推荐。", "ip", "match"));
        TPL.put("steady_end", t("交往状态已结束", "你的交往状态已经结束，资料重新开始展示，今日推荐也恢复了。", "ip", "match"));
        TPL.put("steady_gone", t("对方已注销账号", "和你认真交往的会员已经注销账号。你的资料保持暂停展示，想重新认识人时，可以在“设置”里恢复。", "ip", "account"));
        TPL.put("story_ask", t("请看看你们的故事", "{name}写了你们的故事，想公开在 HeartLink 的网站上。你同意以后才会公开。", "ip", "account"));
        TPL.put("story_no", t("故事没有公开", "{name}暂时不想公开这篇故事，内容没有显示给别人。", "ip", "account"));
        TPL.put("story_ok", t("你们的故事已公开", "谢谢你们愿意分享。想撤下时，随时可以在“我们的故事”里操作。", "ip", "account"));
        TPL.put("story_reject", t("故事需要修改", "还不能公开：{reason}。修改后可以重新提交。", "ip", "account"));
        TPL.put("story_off", t("故事已撤下", "你们的故事已经从公开页面撤下。", "ip", "account"));
        TPL.put("date_after", t("见面怎么样", "昨天和{name}的见面怎么样？告诉我们，只有你自己能看到。", "ip", "match"));
    }

    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Crypto crypto;
    private final Realtime realtime;

    public Notifier(Db db, AppClock clock, Cfg cfg, Crypto crypto, Realtime realtime) { this.db = db; this.clock = clock; this.cfg = cfg; this.crypto = crypto; this.realtime = realtime; }

    public void send(long userId, String type, String link, Object... vars) { sendText(userId, type, link, null, vars); }

    /** text 不为空时代替模板正文（会员开启“推送显示消息内容”时用）。 */
    public void sendText(long userId, String type, String link, String text, Object... vars) {
        Tpl t = TPL.get(type);
        Object ov = cfg.map("templates").get(type);
        String title = t.title, body = t.body;
        if (ov instanceof Map<?, ?> m) {
            if (m.get("title") instanceof String s && !s.isBlank()) title = s;
            if (m.get("body") instanceof String s && !s.isBlank()) body = s;
        }
        Map<String, Object> v = Json.map(vars);
        String tpl = body;
        body = text != null ? text : Lang.fill("zh", tpl, v); // 站内通知存中文，看的时候再按界面语言翻译
        LocalDateTime now = clock.now();
        Row u = db.one("select email_enc, settings, lang from users where id=?", userId);
        if (u == null) return; // 账号已经删除，例如注销以后才批准的退款
        if (t.inApp) {
            db.exec("insert into notifications(user_id,type,title,body,link,created_at) values(?,?,?,?,?,?)", userId, type, title, body, link, now);
            realtime.to(userId, Json.map("t", "notice", "type", type));
        }
        if ("ja".equals(u.str("lang"))) { title = Lang.ja(title); if (text == null) body = Lang.fill("ja", tpl, v); }
        if (t.push && pushOn(u.obj("settings"), t.group) && db.exists("select 1 from push_subs where user_id=?", userId))
            queue("push", userId, null, type, title, body, link, t.night ? now : afterQuiet(now));
        if (t.email && u.has("emailEnc")) queue("email", userId, u.str("emailEnc"), type, "【HeartLink】" + title, body, link, now);
    }

    /** 开关只管配对消息、红娘、活动；账号与安全通知始终发送。 */
    private static boolean pushOn(Map<String, Object> settings, String group) {
        if (!Set.of("match", "mm", "promo").contains(group)) return true;
        Object n = settings.get("notify");
        Object v = n instanceof Map<?, ?> m ? m.get(group) : null;
        return v == null ? !group.equals("promo") : Boolean.TRUE.equals(v);
    }

    /** 23:00–8:00 不推送，顺延到 8:00。 */
    static LocalDateTime afterQuiet(LocalDateTime t) {
        if (t.getHour() >= 23) return t.toLocalDate().plusDays(1).atTime(LocalTime.of(8, 0));
        if (t.getHour() < 8) return t.toLocalDate().atTime(LocalTime.of(8, 0));
        return t;
    }

    public void queue(String channel, Long userId, String toEnc, String kind, String subject, String body, String link, LocalDateTime at) {
        db.exec("insert into outbox(channel,user_id,to_enc,kind,subject,body_enc,link,send_after,created_at) values(?,?,?,?,?,?,?,?,?)",
            channel, userId, toEnc, kind, subject, crypto.enc(body), link, at, clock.now());
    }
}
