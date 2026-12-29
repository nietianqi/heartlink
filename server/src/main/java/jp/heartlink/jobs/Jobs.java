package jp.heartlink.jobs;

import jp.heartlink.billing.Billing;
import jp.heartlink.chat.*;
import jp.heartlink.common.*;
import jp.heartlink.discover.*;
import jp.heartlink.matchmaker.*;
import jp.heartlink.meetup.Meetups;
import jp.heartlink.member.*;
import jp.heartlink.notify.*;
import jp.heartlink.site.Site;
import org.slf4j.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.*;

/** 定时任务。每天的任务用 job_runs 记录执行日，多台服务器或重启都不会重复执行。 */
@Component
public class Jobs {
    private static final Logger log = LoggerFactory.getLogger(Jobs.class);
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final AppProps props;
    private final RecService recs;
    private final LikeService likes;
    private final Waitlist waitlist;
    private final AccountService accounts;
    private final Billing billing;
    private final MmService mm;
    private final Singles singles;
    private final Marriages marriages;
    private final Meetups meetups;
    private final ChatService chat;
    private final DatePlans dates;
    private final Steady steady;
    private final Notifier notifier;
    private final Outbox outbox;
    private final Storage storage;
    private final Site site;

    public Jobs(Db db, AppClock clock, Cfg cfg, AppProps props, RecService recs, LikeService likes, Waitlist waitlist, AccountService accounts, Billing billing, MmService mm, Singles singles, Marriages marriages, Meetups meetups, ChatService chat, DatePlans dates, Steady steady, Notifier notifier, Outbox outbox, Storage storage, Site site) {
        this.db = db; this.clock = clock; this.cfg = cfg; this.props = props; this.recs = recs; this.likes = likes; this.waitlist = waitlist; this.accounts = accounts; this.billing = billing; this.mm = mm; this.singles = singles; this.marriages = marriages; this.meetups = meetups; this.chat = chat; this.dates = dates; this.steady = steady; this.notifier = notifier; this.outbox = outbox; this.storage = storage; this.site = site;
    }

    private interface Task { void run() throws Exception; }
    private void safe(String name, Task t) {
        long t0 = System.currentTimeMillis();
        try {
            t.run();
            if (System.currentTimeMillis() - t0 > 5000) log.info("任务 {} 用时 {} 毫秒", name, System.currentTimeMillis() - t0);
        } catch (Exception e) { log.error("任务 {} 失败", name, e); }
    }

    /** 抢到当天的执行权才运行。 */
    private void daily(String name, LocalTime at, String day, Task t) {
        if (clock.now().toLocalTime().isBefore(at)) return;
        db.exec("insert ignore into job_runs(name,last_key,last_at) values(?,'',?)", name, clock.now());
        if (db.exec("update job_runs set last_key=?, last_at=? where name=? and last_key<>?", day, clock.now(), name, day) == 1) safe(name, t);
    }

    @Scheduled(fixedDelay = 3000, initialDelay = 5000) public void send() { if (props.jobs()) safe("outbox", outbox::flush); }
    @Scheduled(fixedDelay = 60_000, initialDelay = 15_000) public void minute() { if (props.jobs()) runAll(); }

    /** 所有到点的任务各跑一遍；测试里直接调用。 */
    public void runAll() {
        safe("billing", billing::tick);
        safe("stale-orders", billing::closeStale);
        safe("matchmaker", mm::tick);
        safe("singles", singles::tick);
        safe("meetups", meetups::tick);
        safe("likes", likes::expireLikes);
        safe("waitlist", waitlist::release);
        safe("purge", accounts::purgeDue);
        safe("safety-tips", this::safetyTips);
        String today = clock.today().toString();
        daily("recs", LocalTime.of(5, 0), clock.appDay().toString(), recs::generateAll);
        daily("cleanup", LocalTime.of(3, 0), today, this::cleanup);
        daily("search-engines", LocalTime.of(4, 0), today, site::announce);
        daily("likes-digest", LocalTime.of(20, 0), today, this::likesDigest);
        daily("meeting-reminder", LocalTime.of(18, 0), today, mm::remindMeetings);
        daily("single-reminder", LocalTime.of(18, 0), today, singles::remind);
        daily("meetup-reminder", LocalTime.of(18, 0), today, meetups::remind);
        daily("marriage-fee", LocalTime.of(12, 0), today, marriages::remind);
        daily("date-reminder", LocalTime.of(18, 0), today, dates::remind);
        daily("date-after", LocalTime.of(12, 0), today, dates::after);
        daily("steady-check", LocalTime.of(12, 0), today, steady::check);
        safe("review-alert", this::reviewAlert);
    }

    /** 每天最多一次汇总：今天有几个人喜欢了你。 */
    void likesDigest() {
        LocalDateTime now = clock.now();
        for (Row r : db.list("select l.to_id, count(*) n from likes l join users u on u.id=l.to_id where l.status='active' and l.created_at>? and u.status='open' group by l.to_id", now.minusHours(24))) notifier.send(r.lng("toId"), "likes_digest", "/likes", "n", r.i("n"));
    }

    /** 配对满 7 天时发一次见面安全提示。 */
    void safetyTips() {
        for (long id : db.ids("select id from matches where status='active' and safety_tip_at is null and first_message_at is not null and created_at<=? limit 200", clock.now().minusDays(7))) db.run(() -> chat.safetyTip(id));
    }

    /** 审核积压、支付和通知失败时写错误日志，由日志监控发出告警。 */
    void reviewAlert() {
        long late = db.num("select count(*) from reviews where status='pending' and created_at<? and created_at>=?", clock.now().minusHours(cfg.i("review.photoHours")), clock.now().minusHours(cfg.i("review.photoHours")).minusMinutes(1));
        if (late > 0) log.warn("[告警] 有 {} 张审核单刚刚超过时限", late);
        long dead = db.num("select count(*) from outbox where sent_at is null and attempts>=5 and created_at>?", clock.now().minusHours(1));
        if (dead > 20) log.warn("[告警] 1 小时内有 {} 条通知发送失败", dead);
    }

    void cleanup() {
        LocalDateTime now = clock.now();
        // 证件图像：审核结束后按期限删除，核验记录保留
        for (Row r : db.list("select id,front_key,selfie_key from age_checks where decided_at<? and images_deleted_at is null", now.minusDays(cfg.i("review.idImageDays")))) {
            storage.delete(Storage.Bucket.IDS, r.str("frontKey"));
            storage.delete(Storage.Bucket.IDS, r.str("selfieKey"));
            db.exec("update age_checks set images_deleted_at=?, front_key=null, selfie_key=null where id=?", now, r.lng("id"));
        }
        for (Row r : db.list("select id,file_keys,id_key from certs where (decided_at<? or status='canceled') and images_deleted_at is null", now.minusDays(cfg.i("review.idImageDays")))) {
            r.strings("fileKeys").forEach(k -> storage.delete(Storage.Bucket.IDS, k));
            storage.delete(Storage.Bucket.IDS, r.str("idKey"));
            db.exec("update certs set images_deleted_at=?, file_keys='[]', id_key=null where id=?", now, r.lng("id"));
        }
        db.exec("delete from otps where created_at<?", now.minusDays(2));
        db.exec("delete from otp_attempts where created_at<?", now.minusDays(1));
        db.exec("delete from otp_locks where locked_until<?", now.minusDays(1));
        db.exec("delete from sessions where expires_at<?", now);
        db.exec("delete from staff_sessions where expires_at<?", now);
        db.exec("delete from outbox where created_at<?", now.minusDays(90));
        db.exec("delete from recs where day<?", clock.today().minusDays(90));
        db.exec("delete from profile_views where viewed_at<?", now.minusDays(90));
        db.exec("delete from blocklist where until_at<?", now);
        db.exec("delete from card_setups where created_at<?", now.minusDays(1));
        db.exec("delete from provider_events where received_at<?", now.minusDays(90));
        db.exec("delete from audit_logs where created_at<?", now.minusYears(3).minusDays(1));
    }
}
