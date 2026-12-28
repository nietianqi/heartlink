package jp.heartlink;

import jp.heartlink.auth.Otp;
import jp.heartlink.billing.FakeStripe;
import jp.heartlink.common.*;
import jp.heartlink.jobs.Jobs;
import jp.heartlink.member.PhotoController;
import jp.heartlink.seed.Seed;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;

import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

/** 测试通过真实的 HTTP 接口进行，数据库为单独的 heartlink_test。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT, properties = {
    "server.port=18${fork:1}80", "app.admin-port=18${fork:1}81", "app.base-url=http://localhost:18${fork:1}80", "app.admin-url=http://localhost:18${fork:1}81", "app.jobs=false", "app.seed=false", "app.rate-limit=1000000",
    "app.storage-dir=target/test-data${fork:1}", "spring.flyway.clean-disabled=false", "app.pay.provider=mock",
    "spring.datasource.url=${TEST_DB_URL:jdbc:mysql://127.0.0.1:3390/heartlink_test${fork:1}?createDatabaseIfNotExist=true&characterEncoding=UTF-8&connectionTimeZone=Asia/Tokyo&forceConnectionTimeZoneToSession=true&allowPublicKeyRetrieval=true&useSSL=false}"})
@Import(TestBase.Conf.class)
abstract class TestBase {
    static { if (System.getProperty("os.name").startsWith("Windows")) System.setProperty("jdk.net.unixdomain.tmpdir", new File("target").getAbsolutePath()); }

    @TestConfiguration static class Conf {
        @Bean @Primary FakeStripe fakeStripe(Db db, AppProps p) { return new FakeStripe(db, p); }
        @Bean FlywayMigrationStrategy fresh() { return f -> { f.clean(); f.migrate(); }; }
    }

    static final String FORK = System.getProperty("fork", "1"), WEB = "http://localhost:18" + FORK + "80", ADMIN = "http://localhost:18" + FORK + "81";
    static final LocalDateTime T0 = LocalDateTime.of(2026, 12, 10, 10, 0);
    @Autowired Db db;
    @Autowired AppClock clock;
    @Autowired Cfg cfg;
    @Autowired Crypto crypto;
    @Autowired Otp otp;
    @Autowired Jobs jobs;
    @Autowired PhotoController photos;
    @Autowired FakeStripe stripe;
    private int seq;
    static byte[] jpg;

    @BeforeEach void reset() {
        for (Row r : db.list("select table_name t from information_schema.tables where table_schema=database() and table_type='BASE TABLE'")) {
            String t = r.str("t");
            if (Set.of("flyway_schema_history", "audit_logs").contains(t)) continue;
            if (db.exists("select 1 from " + t)) db.run(() -> { db.exec("set foreign_key_checks=0"); db.exec("delete from " + t); db.exec("set foreign_key_checks=1"); });
        }
        cfg.reload();
        stripe.reset();
        clock.setFixed(T0);
        seq = 0;
        if (jpg == null) jpg = Images.jpeg(Seed.portrait(true, 1), 0.8);
    }

    // ---------------------------------------------------------------- HTTP
    record Res(int status, Object json, byte[] raw, HttpHeaders headers) {
        @SuppressWarnings("unchecked") <T> T at(String path) {
            Object c = json;
            for (String k : path.split("\\.")) c = c instanceof Map<?, ?> m ? m.get(k) : c instanceof List<?> l && k.matches("\\d+") && Integer.parseInt(k) < l.size() ? l.get(Integer.parseInt(k)) : null;
            return (T) c;
        }
        long num(String path) { Object v = at(path); return v == null ? -1 : ((Number) v).longValue(); }
        int size(String path) { Object v = path.isEmpty() ? json : at(path); return v == null ? -1 : ((List<?>) v).size(); }
        Res ok() { if (status != 200) throw new AssertionError("HTTP " + status + " " + new String(raw, StandardCharsets.UTF_8)); return this; }
        String code() { return at("code"); }
        @Override public String toString() { return status + " " + new String(raw, StandardCharsets.UTF_8); }
    }

    static class Http {
        final String base;
        final CookieManager jar = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        final HttpClient c = HttpClient.newBuilder().cookieHandler(jar).build();
        long id;
        Http(String base) { this.base = base; }

        Res send(HttpRequest.Builder b) {
            try {
                HttpResponse<byte[]> r = c.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
                String ct = r.headers().firstValue("content-type").orElse("");
                return new Res(r.statusCode(), ct.contains("json") && r.body().length > 0 ? Json.parse(new String(r.body(), StandardCharsets.UTF_8)) : null, r.body(), r.headers());
            } catch (IOException | InterruptedException e) { throw new IllegalStateException(e); }
        }
        HttpRequest.Builder req(String p) { return HttpRequest.newBuilder(URI.create(base + p)); }
        Res get(String p) { return send(req(p)); }
        Res call(String method, String p, Object... kv) { return send(req(p).header("X-HL", "1").header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(Json.str(Json.map(kv))))); }
        Res post(String p, Object... kv) { return call("POST", p, kv); }
        Res put(String p, Object... kv) { return call("PUT", p, kv); }
        Res del(String p) { return call("DELETE", p); }
        /** 表单上传：值为 byte[] 时作为图片文件。 */
        Res upload(String p, Object... kv) {
            String bd = "----hl" + System.nanoTime();
            var out = new ByteArrayOutputStream();
            for (int i = 0; i < kv.length; i += 2) {
                boolean f = kv[i + 1] instanceof byte[];
                out.writeBytes(("--" + bd + "\r\nContent-Disposition: form-data; name=\"" + kv[i] + "\"" + (f ? "; filename=\"a.jpg\"\r\nContent-Type: image/jpeg" : "") + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                out.writeBytes(f ? (byte[]) kv[i + 1] : kv[i + 1].toString().getBytes(StandardCharsets.UTF_8));
                out.writeBytes("\r\n".getBytes());
            }
            out.writeBytes(("--" + bd + "--\r\n").getBytes());
            return send(req(p).header("X-HL", "1").header("Content-Type", "multipart/form-data; boundary=" + bd).POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray())));
        }
    }

    static Http web() { return new Http(WEB); }

    String phone() { return "0901234%04d".formatted(++seq); }

    /** 验证码登录。 */
    Http login(String phone) {
        Http h = web();
        String code = h.post("/api/auth/otp", "channel", "sms", "target", phone).ok().at("devCode");
        h.post("/api/auth/verify", "channel", "sms", "target", phone, "code", code).ok();
        return h;
    }

    Res register(Http h, String gender, int age, String pref) {
        return h.post("/api/auth/register", "adult", true, "single", true, "resident", true, "gender", gender, "birthDate", clock.today().minusYears(age).minusDays(10).toString(), "pref", pref, "city", pref.equals("东京都") ? "江东区" : jp.heartlink.common.Dict.prefs().get(pref).getFirst());
    }

    /** 走完整流程到“资料已提交”。 */
    Http submitted(String gender, int age) {
        Http h = login(phone());
        register(h, gender, age, "东京都").ok();
        h.put("/api/profile", "nickname", gender.equals("m") ? "测试男" : "测试女", "height", 170, "marriage", "single", "hasChildren", "no", "education", "bachelor", "marryWhen", "1_2y", "smoking", "no", "tags", List.of("徒步", "做饭", "电影"), "idealAgeMin", 20, "idealAgeMax", 50).ok();
        h.upload("/api/photos", "file", jpg).ok();
        h.post("/api/profile/submit").ok();
        h.id = h.get("/api/me").ok().num("id");
        return h;
    }

    /** 直接写库得到一位认证会员，再真实登录。 */
    Http member(String name, String gender, int age) {
        String p = phone(), e = Otp.normalize("sms", p);
        LocalDateTime now = clock.now();
        long id = db.insert("insert into users(member_no,phone_enc,phone_hash,status,gender,birth_date,pref,city,declaration,profile_status,age_status,verified_at,settings,filters,created_at,last_active_at) values(?,?,?,'open',?,?,'东京都','江东区','{}','approved','approved',?,'{}','{}',?,?)",
            Crypto.hex(8), crypto.enc(e), otp.hash("sms", e), gender, clock.today().minusYears(age).minusDays(10), now, now, now);
        db.exec("update users set member_no=? where id=?", "M-" + (10000 + id), id);
        db.exec("insert into profiles(user_id,nickname,draft,height,marriage,has_children,education,marry_when,smoking,tags,hidden_fields,ideal_age_min,ideal_age_max,ideal_prefs,completeness,updated_at) values(?,?,'{}',170,'single','no','bachelor','1_2y','no','[\"徒步\",\"做饭\"]','[]',20,50,'[]',80,?)", id, name, now);
        BufferedImage im = Images.decode(jpg);
        db.insert("insert into photos(user_id,pos,status,file_key,phash,width,height,checks,reasons,created_at) values(?,0,'approved',?,?,900,1200,'{}','[]',?)", id, photos.store(id, im), Images.phash(im), now);
        Http h = login(p);
        h.id = id;
        return h;
    }

    /** 双方互相喜欢，返回会话编号。 */
    long pair(Http a, Http b) {
        a.get("/api/recs").ok();
        b.get("/api/recs").ok();
        a.post("/api/likes", "to", b.id).ok();
        return b.post("/api/likes", "to", a.id).ok().num("match.threadId");
    }

    /** 某角色的后台登录（密码 + 两步验证）。 */
    Http staff(String role) {
        String login = role + (++seq);
        db.insert("insert into staff(login,name,role,is_lead,pass_hash,created_at) values(?,?,?,0,?,?)", login, role.equals("matchmaker") ? "林老师" : role + "人员", role, HASH, clock.now());
        Http h = new Http(ADMIN);
        String code = h.post("/admin-api/login", "login", login, "password", "test-password").ok().at("devCode");
        h.post("/admin-api/totp", "code", code).ok();
        h.id = h.get("/admin-api/me").ok().num("id");
        return h;
    }
    /** 后台会话 12 小时过期，跨天的测试要重新登录。 */
    Http relogin(Http old) {
        String login = db.one("select login from staff where id=?", old.id).str("login");
        Http h = new Http(ADMIN);
        String code = h.post("/admin-api/login", "login", login, "password", "test-password").ok().at("devCode");
        h.post("/admin-api/totp", "code", code).ok();
        h.id = old.id;
        return h;
    }
    private static final String HASH = Crypto.passHash("test-password");

    void billing(boolean on) { cfg.set("billing", Json.map("enabled", on), null); }

    void card(Http h, String last4) {
        String id = h.post("/api/card/setup").ok().at("id");
        h.post("/api/card/mock", "setup", id, "last4", last4).ok();
        h.post("/api/card/finish", "setup", id).ok();
    }
    Res buy(Http h, String item, Object... more) {
        List<Object> kv = new ArrayList<>(List.of("item", item));
        kv.addAll(List.of(more));
        Res p = h.post("/api/checkout/preview", kv.toArray()).ok();
        kv.addAll(List.of("amount", p.num("amount"), "agree", true, "requestKey", Crypto.hex(8)));
        return h.post("/api/checkout/pay", kv.toArray());
    }

    String tier(Http h) { return h.get("/api/me").ok().at("plan.tier"); }
    boolean notified(long user, String type) { return db.exists("select 1 from notifications where user_id=? and type=?", user, type); }
    /** 发件箱里最近一封某类邮件的正文。 */
    String mail(long user, String kind) {
        Row r = db.one("select body_enc from outbox where user_id=? and kind=? and channel='email' order by id desc limit 1", user, kind);
        return r == null ? null : crypto.dec(r.str("bodyEnc"));
    }
    void setEmail(Http h) { db.exec("update users set email_enc=?, email_hash=? where id=?", crypto.enc("u" + h.id + "@example.com"), otp.hash("email", "u" + h.id + "@example.com"), h.id); }
    /** 会员登录不过期，用在跨几个月的测试里。 */
    void stay() { db.exec("update sessions set expires_at='2099-01-01'"); }
    void days(int n) { clock.advance(Duration.ofDays(n)); }

    /** 咨询 → 签约付款，返回合同编号。 */
    long contract(Http client, Http mm) {
        billing(true);
        client.post("/api/mm/consults", "slotAt", clock.today().plusDays(1) + "T14:00", "mode", "video", "message", "想了解服务").ok();
        long consult = mm.get("/admin-api/mm/consults").ok().num("0.id");
        mm.post("/admin-api/mm/consults/" + consult + "/confirm", "info", "https://meet.example.com/abc").ok();
        mm.post("/admin-api/mm/consults/" + consult + "/done", "note", "已说明费用和解约规则").ok();
        long c = mm.post("/admin-api/mm/contracts", "userId", client.id, "months", 3).ok().num("id");
        card(client, "4242");
        org.junit.jupiter.api.Assertions.assertEquals(409, client.post("/api/checkout/preview", "item", "MM", "contractId", c).status(), "没确认概要书面不能付款");
        client.post("/api/mm/contracts/" + c + "/accept", "electronic", true, "outline", true).ok();
        org.junit.jupiter.api.Assertions.assertEquals("paid", buy(client, "MM", "contractId", c).ok().at("status"));
        return c;
    }
}
