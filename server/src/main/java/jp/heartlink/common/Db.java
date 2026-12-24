package jp.heartlink.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** 很薄的一层 SQL 封装：参数一律用 ? 占位，查询返回 Row。 */
@Component
public class Db {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public Db(JdbcTemplate jdbc, PlatformTransactionManager tm) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(tm);
    }

    private static final RowMapper<Row> MAPPER = (rs, n) -> {
        var md = rs.getMetaData();
        Row r = new Row();
        for (int c = 1; c <= md.getColumnCount(); c++) {
            Object v = rs.getObject(c);
            if (v instanceof Timestamp t) v = t.toLocalDateTime();
            else if (v instanceof java.sql.Date d) v = d.toLocalDate();
            else if (v != null && "JSON".equals(md.getColumnTypeName(c))) v = Json.parse(v.toString());
            r.put(camel(md.getColumnLabel(c)), v);
        }
        return r;
    };

    static String camel(String s) {
        if (s.indexOf('_') < 0) return s;
        StringBuilder b = new StringBuilder();
        boolean up = false;
        for (char ch : s.toCharArray()) {
            if (ch == '_') up = true;
            else { b.append(up ? Character.toUpperCase(ch) : ch); up = false; }
        }
        return b.toString();
    }

    public List<Row> list(String sql, Object... args) { return jdbc.query(sql, MAPPER, args); }

    public Row one(String sql, Object... args) {
        List<Row> l = list(sql, args);
        return l.isEmpty() ? null : l.getFirst();
    }

    public long num(String sql, Object... args) {
        Long v = jdbc.queryForObject(sql, Long.class, args);
        return v == null ? 0 : v;
    }

    public boolean exists(String sql, Object... args) { return num("select exists(" + sql + ")", args) == 1; }

    public List<Long> ids(String sql, Object... args) { return jdbc.queryForList(sql, Long.class, args); }

    public int exec(String sql, Object... args) { return jdbc.update(sql, args); }

    public long insert(String sql, Object... args) {
        var kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            return ps;
        }, kh);
        return kh.getKey() == null ? 0 : kh.getKey().longValue();
    }

    /** 用于 in (...)：只接受数字 id，不会有注入问题。 */
    public static String in(Collection<Long> ids) {
        return ids.isEmpty() ? "0" : ids.stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    private static final Logger log = LoggerFactory.getLogger(Db.class);
    /** 当前线程的事务里登记的“提交后再做”的事；不在事务里时为 null。 */
    private static final ThreadLocal<List<Runnable>> HOOKS = new ThreadLocal<>();

    /**
     * 在事务里执行；已经在事务里时加入外层事务。
     * 两个事务互相等待对方的锁时（死锁），MySQL 会把其中一个整体撤销，这里自动重做，最多 3 次。
     * 所以 fn 里只读写数据库；调用外部服务、发消息要用 afterCommit。
     */
    public <T> T tx(Supplier<T> fn) {
        if (HOOKS.get() != null) return tx.execute(s -> fn.get());
        for (int i = 1; ; i++) {
            try { return once(fn); }
            catch (ConcurrencyFailureException e) {
                if (i == 3 || !(e.getMostSpecificCause() instanceof SQLException x && x.getErrorCode() == 1213)) throw e;
                log.warn("数据库死锁，重做第 {} 次", i);
            }
        }
    }
    private <T> T once(Supplier<T> fn) {
        List<Runnable> hooks = new ArrayList<>();
        HOOKS.set(hooks);
        T out;
        try { out = tx.execute(s -> fn.get()); }
        finally { HOOKS.remove(); }
        // 这时已经提交并归还了数据库连接，可以放心调用外部服务
        for (Runnable r : hooks) safe("事务提交后的操作", r);
        return out;
    }

    public void run(Runnable fn) { tx(() -> { fn.run(); return null; }); }

    /** 事务提交后再执行（发实时消息、调用支付服务用），没有事务则立即执行。其中一件失败不影响其他，也不影响已提交的结果。 */
    public static void afterCommit(Runnable r) {
        List<Runnable> hooks = HOOKS.get();
        if (hooks != null) hooks.add(r);
        else safe("事务提交后的操作", r);
    }

    private static boolean safe(String what, Runnable r) {
        try { r.run(); return true; }
        catch (RuntimeException e) { log.error("{}失败", what, e); return false; }
    }

    /** 逐条处理：某一条出错时记录日志，继续处理后面的。返回成功的条数。 */
    public static int each(String what, List<Row> rows, Consumer<Row> fn) {
        int n = 0;
        for (Row r : rows) if (safe(what + " #" + r.get("id"), () -> fn.accept(r))) n++;
        return n;
    }
}
