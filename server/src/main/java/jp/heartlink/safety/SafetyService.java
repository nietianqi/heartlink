package jp.heartlink.safety;

import jp.heartlink.auth.*;
import jp.heartlink.billing.Billing;
import jp.heartlink.common.*;
import jp.heartlink.member.AccountService;
import jp.heartlink.notify.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.*;

/** 屏蔽、举报、自动限制、处理决定、封禁和申诉复核。 */
@Component
public class SafetyService {
    private final Db db;
    private final AppClock clock;
    private final Cfg cfg;
    private final Crypto crypto;
    private final Notifier notifier;
    private final Sessions sessions;
    private final Realtime realtime;
    private final AccountService accounts;
    private final Events events;
    private final Billing billing;
    private final ApplicationEventPublisher bus;

    public SafetyService(Db db, AppClock clock, Cfg cfg, Crypto crypto, Notifier notifier, Sessions sessions, Realtime realtime, AccountService accounts, Events events, Billing billing, ApplicationEventPublisher bus) {
        this.db = db; this.clock = clock; this.cfg = cfg; this.crypto = crypto; this.notifier = notifier; this.sessions = sessions; this.realtime = realtime; this.accounts = accounts; this.events = events; this.billing = billing; this.bus = bus;
    }

    // ---------------------------------------------------------------- 屏蔽：双方互不可见，不通知对方
    public void block(long from, long to) {
        ApiException.check(from != to, "不能屏蔽自己");
        db.run(() -> {
            if (!db.exists("select 1 from users where id=?", to)) throw ApiException.notFound();
            db.exec("insert ignore into blocks(from_id,to_id,created_at) values(?,?,?)", from, to, clock.now());
            accounts.endMatch(from, to, from, "block");
            bus.publishEvent(new AccountService.Unreachable(from, to, "屏蔽了对方"));
        });
    }

    // ---------------------------------------------------------------- 举报
    /** 最近 20 条消息的副本；审核员只能看到这些。 */
    private String excerpt(Long threadId, long target) {
        if (threadId == null) return null;
        List<Map<String, Object>> out = new ArrayList<>();
        for (Row m : db.list("select * from messages where thread_id=? and sender='member' order by id desc limit 20", threadId))
            out.addFirst(Json.map("target", m.lng("senderId") == target, "text", crypto.dec(m.str("bodyEnc")), "at", m.time("createdAt"), "risk", m.strings("risk")));
        return crypto.enc(Json.str(out));
    }

    private Long threadOf(long a, long b) {
        Row t = db.one("select t.id from threads t join matches m on m.id=t.match_id where m.a_id=? and m.b_id=? order by m.id desc limit 1", Math.min(a, b), Math.max(a, b));
        return t == null ? null : t.lng("id");
    }

    private long create(String source, Long reporter, long target, Long thread, String reason, String detail, List<String> shots, boolean high) {
        LocalDateTime now = clock.now();
        long id = db.insert("insert into reports(no,source,reporter_id,target_id,target_no,thread_id,reason,detail,screenshots,excerpt_enc,risk,status,created_at,due_at) select ?,?,?,id,member_no,?,?,?,?,?,?,'open',?,? from users where id=?",
            Crypto.hex(16), source, reporter, thread, reason, detail, Json.str(shots), excerpt(thread, target), high ? "high" : "normal", now, now.plusHours(24), target);
        db.exec("update reports set no=? where id=?", "RP-%06d".formatted(id), id);
        return id;
    }

    public void report(Member me, long target, String reason, String detail, List<String> shots, boolean block) {
        LocalDateTime now = clock.now();
        ApiException.check(target != me.id(), "不能举报自己");
        db.run(() -> {
            db.one("select id from users where id=? for update", target);
            if (db.exists("select 1 from reports where reporter_id=? and target_id=? and status in ('open','working')", me.id(), target)) throw ApiException.conflict("你已经举报过这位会员，我们正在处理");
            Long thread = threadOf(me.id(), target);
            boolean high = Set.of("fraud", "minor").contains(reason) || reason.equals("harass") && detail != null && detail.matches("(?s).*(威胁|恐吓|勒索|跟踪|曝光|杀|脅).*");
            create("member", me.id(), target, thread, reason, detail, shots, high);
            if (high) restrict(target, 2, null, "收到高风险举报，等待审核");
            else if (db.num("select count(distinct reporter_id) from reports where target_id=? and source='member' and created_at>? and (decision is null or decision<>'dismiss')", target, now.minusDays(30)) >= cfg.i("risk.reportLimit"))
                restrict(target, 1, null, "被多位会员举报，等待审核");
            if (block) block(me.id(), target);
        });
        events.log("report_submitted", me.id(), me.gender(), "reason", reason);
    }

    /** 命中风险词：记一次；24 小时内达到上限时自动限制并生成待审核任务。 */
    public void riskHit(long userId, long threadId, long peer, List<String> rules) {
        LocalDateTime now = clock.now();
        db.insert("insert into risk_hits(user_id,thread_id,target_id,rules,created_at) values(?,?,?,?,?)", userId, threadId, peer, Json.str(rules), now);
        long n = db.num("select count(*) from risk_hits where user_id=? and created_at>?", userId, now.minusHours(24));
        if (n < cfg.i("risk.hitLimit") || db.exists("select 1 from reports where target_id=? and source='system' and status in ('open','working')", userId)) return;
        create("system", null, userId, threadId, "other", "24 小时内命中风险规则 " + n + " 次：" + String.join("、", rules), List.of(), false);
        restrict(userId, 1, null, "聊天内容多次命中风险规则，等待审核");
    }

    private void restrict(long userId, int level, LocalDateTime until, String reason) {
        // 不会用较轻的限制覆盖较重的限制
        db.exec("update users set restrict_level=greatest(if(restrict_until is not null and restrict_until<=?,0,restrict_level),?), restrict_until=?, restrict_reason=? where id=?", clock.now(), level, until, reason, userId);
        realtime.to(userId, Json.map("t", "me"));
    }

    /** 审核员“驳回并限制账号”：限制并生成待复核任务。 */
    public void systemRestrict(long userId, String why) {
        create("system", null, userId, null, "other", why, List.of(), true);
        restrict(userId, 2, null, "资料审核发现违规内容，等待复核");
    }

    /** 会员管理里直接限制或封禁：同样生成处理记录，被处理方可以申诉。 */
    public void manual(long userId, long staffId, String decision, String note, boolean blockIds, boolean notifyPeers) {
        db.run(() -> decide(create("system", null, userId, null, "other", "后台直接处理", List.of(), false), staffId, decision, note, blockIds, notifyPeers));
    }

    public void unrestrict(long userId) {
        db.exec("update users set restrict_level=0, restrict_until=null, restrict_reason=null where id=?", userId);
        realtime.to(userId, Json.map("t", "me"));
    }

    // ---------------------------------------------------------------- 处理决定
    public void decide(long reportId, long staffId, String decision, String note, boolean blockIds, boolean notifyPeers) {
        LocalDateTime now = clock.now();
        db.run(() -> {
            Row r = db.one("select * from reports where id=? for update", reportId);
            if (r == null) throw ApiException.notFound();
            if (!Set.of("open", "working").contains(r.str("status"))) throw ApiException.conflict("这张举报单已经处理过了，处理记录不能修改");
            long target = r.lng("targetId");
            close(r, staffId, decision, note, now);
            switch (decision) {
                case "dismiss", "warn" -> {
                    if (!db.exists("select 1 from reports where target_id=? and status in ('open','working')", target)) liftAuto(target);
                    if (decision.equals("warn")) notifier.send(target, "sanction", "/safety/appeal", "text", "你的行为违反了社区准则，现给予警告：" + note + "。如有异议，可以在 7 天内申诉一次。");
                }
                case "restrict" -> {
                    db.exec("update users set restrict_level=2, restrict_until=?, restrict_reason=? where id=?", now.plusDays(7), note, target);
                    realtime.to(target, Json.map("t", "me"));
                    notifier.send(target, "sanction", "/safety/appeal", "text", "你的账号被限制聊天 7 天：" + note + "。如有异议，可以在 7 天内申诉一次。");
                }
                case "ban" -> {
                    ban(target, blockIds, notifyPeers);
                    for (Row o : db.list("select * from reports where target_id=? and status in ('open','working')", target)) close(o, staffId, "ban", "与 " + r.str("no") + " 一并处理", now);
                }
                default -> throw ApiException.bad("处理决定无效");
            }
        });
    }

    private void close(Row r, long staffId, String decision, String note, LocalDateTime now) {
        db.exec("update reports set status='closed',decision=?,decision_note=?,decided_by=?,decided_at=?,handler_id=coalesce(handler_id,?) where id=?", decision, note, staffId, now, staffId, r.lng("id"));
        if (r.has("reporterId")) notifier.send(r.lng("reporterId"), "report_result", "/notices", "text",
            decision.equals("dismiss") ? "你提交的举报已核实，暂未发现违反社区准则的行为。感谢你帮助维护社区。" : "你举报的账号已处理，感谢你帮助维护社区。");
    }

    /** 自动限制（没有截止时间的）在审核结束后解除；之前人工给的 7 天限制还没到期时，恢复到原来的截止时间。 */
    private void liftAuto(long userId) {
        if (!db.exists("select 1 from users where id=? and restrict_level>0 and restrict_until is null", userId)) return;
        Row r = db.one("select decided_at, decision_note from reports where target_id=? and decision='restrict' and coalesce(appeal_result,'')<>'revoke' and decided_at>? order by decided_at desc limit 1", userId, clock.now().minusDays(7));
        if (r == null) { unrestrict(userId); return; }
        db.exec("update users set restrict_level=2, restrict_until=?, restrict_reason=? where id=?", r.time("decidedAt").plusDays(7), r.str("decisionNote"), userId);
        realtime.to(userId, Json.map("t", "me"));
    }

    public void ban(long id, boolean blockIds, boolean notifyPeers) {
        LocalDateTime now = clock.now();
        Row u = db.one("select u.*, p.nickname from users u left join profiles p on p.user_id=u.id where u.id=? for update", id);
        if (u == null) throw ApiException.notFound();
        if (u.str("status").equals("banned")) return;
        if (blockIds) {
            for (String k : new String[]{"phone", "email"}) if (u.has(k + "Hash")) db.exec("insert into blocklist(kind,hash,member_no,reason,created_at) values(?,?,?,'banned',?)", k, u.str(k + "Hash"), u.str("memberNo"), now);
            db.exec("insert into blocklist(kind,hash,member_no,reason,created_at) select distinct 'device',device_hash,?,'banned',? from sessions where user_id=? and device_hash is not null", u.str("memberNo"), now, id);
        }
        List<Row> matches = db.list("select if(m.a_id=?,m.b_id,m.a_id) peer, m.status, exists(select 1 from messages x where x.thread_id=t.id) chatted from matches m join threads t on t.match_id=m.id where m.a_id=? or m.b_id=?", id, id, id);
        Set<Long> told = new HashSet<>();
        for (Row m : matches) {
            long peer = m.lng("peer");
            if (notifyPeers && m.bool("chatted") && told.add(peer)) notifier.send(peer, "peer_banned", "/safety", "name", String.valueOf(u.str("nickname")));
            if (m.str("status").equals("active")) accounts.endMatch(id, peer, null, "banned");
        }
        db.exec("update likes set status='removed' where (from_id=? or to_id=?) and status in ('active','matched')", id, id);
        bus.publishEvent(new AccountService.Unreachable(id, null, "账号被停用"));
        billing.stopAll(id); // 不能登录了，不再续费
        db.exec("update users set status='banned', banned_at=?, restrict_level=0, restrict_until=null where id=?", now, id);
        notifier.send(id, "banned", null);
        sessions.closeAll(id);
        Db.afterCommit(() -> realtime.kick(id));
    }

    /** 申诉复核：必须由另一位审核员处理。 */
    public void decideAppeal(long reportId, long staffId, String result, String note) {
        LocalDateTime now = clock.now();
        db.run(() -> {
            Row r = db.one("select * from reports where id=? for update", reportId);
            if (r == null) throw ApiException.notFound();
            if (!r.str("status").equals("appealing")) throw ApiException.conflict("这张单子没有待复核的申诉");
            if (r.lng("decidedBy") == staffId) throw ApiException.forbidden("申诉须由另一位审核员复核");
            long id = r.lng("targetId");
            boolean revoke = result.equals("revoke");
            db.exec("update reports set status='appeal_closed',appeal_result=?,appeal_note=?,appeal_by=?,appeal_decided_at=? where id=?", result, note, staffId, now, reportId);
            if (revoke) {
                if (r.str("decision").equals("ban")) {
                    db.exec("update users set status=if(profile_status='none','onboarding','open'), banned_at=null where id=? and status='banned'", id);
                    db.exec("delete from blocklist where reason='banned' and member_no=?", r.str("targetNo"));
                    // 申诉用的临时登录恢复成正常登录，会员不用重新登录
                    db.exec("update sessions set scope='full' where user_id=? and scope='appeal'", id);
                }
                unrestrict(id);
            }
            notifier.send(id, "appeal_result", "/safety/appeal", "text", (revoke ? "你的申诉已通过，原处理已撤销。" : "你的申诉未通过，维持原处理。") + note);
        });
    }
}
