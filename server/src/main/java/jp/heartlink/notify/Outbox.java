package jp.heartlink.notify;

import jp.heartlink.common.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;

/** 发件箱：短信、邮件、推送统一从这里发出，失败自动重试（最多 5 次，间隔递增）。 */
@Component
public class Outbox {
    private static final Logger log = LoggerFactory.getLogger(Outbox.class);
    private final Db db;
    private final AppClock clock;
    private final Crypto crypto;
    private final AppProps props;
    private final WebPush push;
    private final JavaMailSender mail;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public Outbox(Db db, AppClock clock, Crypto crypto, AppProps props, WebPush push, ObjectProvider<JavaMailSender> mail, @Value("${spring.mail.host:}") String smtp) {
        this.db = db; this.clock = clock; this.crypto = crypto; this.props = props; this.push = push;
        this.mail = smtp.isBlank() ? null : mail.getIfAvailable();
        if (props.prod()) {
            if (this.mail == null) log.warn("SMTP_HOST 未设置：邮件不会真正发出");
            if ("log".equals(props.sms().provider())) throw new IllegalStateException("生产环境必须配置短信服务（SMS_PROVIDER）");
        }
    }

    public int flush() {
        // 先占住再发送，避免多个进程重复发
        List<Row> due = db.tx(() -> {
            var l = db.list("select * from outbox where sent_at is null and attempts<5 and send_after<=? order by id limit 50 for update skip locked", clock.now());
            for (Row r : l) db.exec("update outbox set attempts=attempts+1, send_after=? where id=?", clock.now().plusMinutes((long) Math.pow(4, r.i("attempts"))), r.lng("id"));
            return l;
        });
        int n = 0;
        for (Row r : due) {
            try {
                deliver(r);
                // 发出后不保留正文
                db.exec("update outbox set sent_at=?, error=null, body_enc='' where id=?", clock.now(), r.lng("id"));
                n++;
            } catch (Exception e) {
                String m = String.valueOf(e.getMessage());
                log.warn("发送失败 outbox#{} {}: {}", r.lng("id"), r.str("channel"), m);
                db.exec("update outbox set error=? where id=?", m.substring(0, Math.min(290, m.length())), r.lng("id"));
            }
        }
        return n;
    }

    private void deliver(Row r) throws Exception {
        String body = crypto.dec(r.str("bodyEnc"));
        switch (r.str("channel")) {
            case "sms" -> sms(crypto.dec(r.str("toEnc")), body);
            case "email" -> {
                if (mail == null) { log.info("[开发] 邮件已生成（{}），未配置 SMTP，不实际发送", r.str("kind")); return; }
                var m = new SimpleMailMessage();
                m.setFrom(props.mailFrom());
                m.setTo(crypto.dec(r.str("toEnc")));
                m.setSubject(r.str("subject"));
                m.setText(body + (r.has("link") ? "\n\n" + props.baseUrl() + r.str("link") : "") + "\n\n—\nHeartLink\n本邮件由系统自动发送。／このメールは自動送信です。");
                mail.send(m);
            }
            case "push" -> {
                if (!push.enabled()) return;
                String payload = Json.str(Json.map("title", r.str("subject"), "body", body, "link", r.str("link"), "tag", r.str("kind")));
                for (Row s : db.list("select * from push_subs where user_id=?", r.lng("userId"))) {
                    int code = push.send(s.str("endpoint"), s.str("p256dh"), s.str("auth"), payload);
                    if (code == 404 || code == 410) db.exec("delete from push_subs where id=?", s.lng("id"));
                    else if (code >= 400) throw new IllegalStateException("push " + code);
                }
            }
            default -> throw new IllegalStateException("unknown channel");
        }
    }

    private void sms(String to, String body) throws Exception {
        var c = props.sms();
        if ("twilio".equals(c.provider())) {
            String form = "To=" + enc(to) + "&From=" + enc(c.twilioFrom()) + "&Body=" + enc(body);
            var q = HttpRequest.newBuilder(URI.create("https://api.twilio.com/2010-04-01/Accounts/" + c.twilioSid() + "/Messages.json")).timeout(Duration.ofSeconds(10))
                .header("Authorization", "Basic " + Base64.getEncoder().encodeToString((c.twilioSid() + ":" + c.twilioToken()).getBytes()))
                .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form)).build();
            int code = http.send(q, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (code >= 400) throw new IllegalStateException("twilio " + code);
        } else log.info("[开发] 短信已生成，未配置短信服务，不实际发送");
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
}
