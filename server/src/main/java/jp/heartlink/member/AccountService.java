package jp.heartlink.member;

import jp.heartlink.auth.*;
import jp.heartlink.common.*;
import jp.heartlink.notify.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.*;

/** 注销与撤回、配对解除、申诉。 */
@Component
public class AccountService {
    /** 会员注销、被封禁，或屏蔽了 otherId：和对方不能再继续接触。why 只写进红娘的服务记录。 */
    /** 配对马上要解除，还没有改状态。 */
    public record MatchEnding(long a, long b, Long by) {}
    public record Unreachable(long userId, Long otherId, String why) {}

    private final Db db;
    private final AppClock clock;
    private final Notifier notifier;
    private final Sessions sessions;
    private final Realtime realtime;
    private final Storage storage;
    private final PhotoController photos;
    private final Cards cards;
    private final ApplicationEventPublisher bus;

    public AccountService(Db db, AppClock clock, Notifier notifier, Sessions sessions, Realtime realtime, Storage storage, PhotoController photos, Cards cards, ApplicationEventPublisher bus) {
        this.db = db; this.clock = clock; this.notifier = notifier; this.sessions = sessions; this.realtime = realtime; this.storage = storage; this.photos = photos; this.cards = cards; this.bus = bus;
    }

    public Map<String, Object> deleteBlockers(long id) {
        return Json.map("subscription", db.one("select plan, period_end from subscriptions where user_id=? and status in ('active','grace') and auto_renew=1 and plan<>'MM' limit 1", id),
            "contract", db.one("select no from mm_contracts where user_id=? and status in ('cooling','serving','paused') limit 1", id),
            "marriage", db.one("select fee from mm_marriages where user_id=? and status='confirmed' limit 1", id));
    }

    public void needNoBlockers(long id) {
        Map<String, Object> b = deleteBlockers(id);
        if (b.get("subscription") != null) throw new ApiException(409, "has_subscription", "请先在会员管理中取消自动续费");
        if (b.get("contract") != null) throw new ApiException(409, "has_contract", "红娘服务合同还在生效，请先办理解约");
        if (b.get("marriage") != null) throw new ApiException(409, "has_fee", "成婚费还没有付，请先在“红娘”页付款，或联系红娘");
    }

    public void requestDelete(Member me, List<String> reasons) {
        LocalDateTime now = clock.now();
        db.run(() -> {
            // MySQL 按从左到右的顺序赋值，要先记下原状态
            db.exec("update users set status_before_delete=status, status='pending_delete', delete_requested_at=?, delete_reasons=? where id=?", now, Json.str(reasons), me.id());
            bus.publishEvent(new Unreachable(me.id(), null, "申请注销账号"));
            notifier.send(me.id(), "delete_requested", "/", "date", (now.getMonthValue()) + " 月 " + now.plusDays(7).getDayOfMonth() + " 日");
        });
        sessions.closeAll(me.id());
        realtime.kick(me.id());
    }

    public void restore(Member me) {
        if (!me.status().equals("pending_delete")) throw ApiException.conflict("账号没有在注销中");
        db.exec("update users set status=status_before_delete, status_before_delete=null, delete_requested_at=null, delete_reasons=null where id=? and status='pending_delete'", me.id());
    }

    /** 7 天后真正删除：资料、照片、聊天、喜欢记录；按法律保留交易、年龄核验和违规处理记录。 */
    public int purgeDue() {
        LocalDateTime now = clock.now();
        List<Row> due = db.list("select * from users where status='pending_delete' and delete_requested_at<=?", now.minusDays(7));
        return Db.each("删除到期注销的账号", due, u -> {
            long id = u.lng("id");
            List<String> photoKeys = db.list("select file_key k from photos where user_id=?", id).stream().map(r -> r.str("k")).toList();
            List<Row> ids = db.list("select front_key, selfie_key from age_checks where user_id=? and images_deleted_at is null", id);
            List<Row> certs = db.list("select file_keys, id_key from certs where user_id=? and images_deleted_at is null", id);
            db.run(() -> {
                notifier.send(id, "deleted", null);
                db.exec("insert into age_records(member_no,doc_type,result,method,decided_by,decided_at) select ?,doc_type,status,method,decided_by,decided_at from age_checks where user_id=? and decided_at is not null", u.str("memberNo"), id);
                // 同一手机号、邮箱 30 天内不能再注册，防止刷新免费额度
                for (String k : new String[]{"phone", "email"}) if (u.has(k + "Hash")) db.exec("insert into blocklist(kind,hash,reason,until_at,created_at) values(?,?,'deleted',?,?)", k, u.str(k + "Hash"), now.plusDays(30), now);
                db.exec("update reports set reporter_id=null where reporter_id=?", id);
                // 只留一条不带身份的统计：是不是因为找到对象离开。已经按“提前离开”统计过的不重复算
                boolean found = !db.exists("select 1 from subscriptions where user_id=? and left_at is not null", id) && (u.strings("deleteReasons").contains("found") || db.exists("select 1 from mm_marriages where user_id=? and status in ('confirmed','paid')", id));
                db.exec("insert into events(name,user_id,gender,props,created_at) values('account_deleted',null,?,?,?)", u.str("gender"), Json.str(Json.map("found", found, "reasons", u.strings("deleteReasons"))), now);
                // 正在认真交往的另一方：很可能是两个人在一起了，所以不自动恢复推荐，改成暂停展示，由本人决定
                for (Row p : db.list("select u.id from users u join matches m on m.id=u.steady_match_id where (m.a_id=? or m.b_id=?) and u.id<>?", id, id, id)) {
                    db.exec("update users set steady_match_id=null, paused=1 where id=?", p.lng("id"));
                    notifier.send(p.lng("id"), "steady_gone", "/");
                }
                db.exec("delete from threads where user_id=? or match_id in (select id from matches where a_id=? or b_id=?)", id, id, id);
                db.exec("delete from users where id=?", id); // 其余表随外键一起删除
            });
            photoKeys.forEach(photos::purgeFiles);
            for (Row r : ids) { storage.delete(Storage.Bucket.IDS, r.str("frontKey")); storage.delete(Storage.Bucket.IDS, r.str("selfieKey")); }
            for (Row r : certs) { r.strings("fileKeys").forEach(k -> storage.delete(Storage.Bucket.IDS, k)); storage.delete(Storage.Bucket.IDS, r.str("idKey")); }
        });
    }

    /** 解除配对：会话从双方列表中移除。by 为空表示系统操作。 */
    public void endMatch(long a, long b, Long by, String reason) {
        LocalDateTime now = clock.now();
        bus.publishEvent(new MatchEnding(a, b, by));
        db.exec("update matches set status='ended',ended_at=?,ended_by=?,end_reason=? where a_id=? and b_id=? and status='active'", now, by, reason, Math.min(a, b), Math.max(a, b));
        db.exec("update likes set status='removed' where status in ('active','matched') and ((from_id=? and to_id=?) or (from_id=? and to_id=?))", a, b, b, a);
        for (long u : new long[]{a, b}) realtime.to(u, Json.map("t", "threads"));
    }

    /** 根据双方共同的兴趣和对方的居住地生成 2 条开场话题。 */
    public List<String> openers(long me, long peer) {
        List<String> mine = db.one("select tags from profiles where user_id=?", me).strings("tags"), theirs = db.one("select tags from profiles where user_id=?", peer).strings("tags");
        List<String> out = new ArrayList<>();
        theirs.stream().filter(mine::contains).findFirst().ifPresent(t -> out.add("看到你也喜欢" + t + "，最近有什么推荐吗？"));
        if (out.isEmpty() && !theirs.isEmpty()) out.add("看到你喜欢" + theirs.getFirst() + "，是怎么开始的？");
        Map<String, Object> c = cards.brief(List.of(peer)).get(peer);
        if (c != null) out.add("在" + (c.get("city") != null ? c.get("city") : c.get("pref")) + "住了多久啦？");
        if (out.size() < 2) out.add("你好，很高兴认识你！");
        return out.subList(0, 2);
    }

    // ---- 申诉：处理结果出来 7 天内可以申诉一次
    private Row lastCase(long id) {
        return db.one("select id,no,decision,decision_note,decided_at,appeal_at,appeal_result,appeal_note from reports where target_id=? and decision in ('warn','restrict','ban') order by decided_at desc limit 1", id);
    }

    public Map<String, Object> appealInfo(long id) {
        Row r = lastCase(id);
        if (r == null) return null;
        return Json.map("no", r.str("no"), "decision", r.str("decision"), "note", r.str("decisionNote"), "decidedAt", r.time("decidedAt"), "can", !r.has("appealAt") && r.time("decidedAt").isAfter(clock.now().minusDays(7)),
            "appealedAt", r.time("appealAt"), "result", r.str("appealResult"), "resultNote", r.str("appealNote"));
    }

    public void appeal(long id, String text) {
        Row r = lastCase(id);
        if (r == null || r.has("appealAt") || r.time("decidedAt").isBefore(clock.now().minusDays(7))) throw ApiException.conflict("没有可以申诉的处理，或已超过 7 天申诉期");
        db.exec("update reports set status='appealing',appeal_text=?,appeal_at=? where id=? and appeal_at is null", text, clock.now(), r.lng("id"));
    }
}
