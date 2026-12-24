package jp.heartlink.common;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.Collection;
import java.util.List;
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

    public <T> T tx(Supplier<T> fn) { return tx.execute(s -> fn.get()); }

    public void run(Runnable fn) { tx.executeWithoutResult(s -> fn.run()); }

    /** 事务提交后再执行（发实时消息用），没有事务则立即执行。 */
    public static void afterCommit(Runnable r) {
        if (TransactionSynchronizationManager.isSynchronizationActive())
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { r.run(); }
            });
        else r.run();
    }
}
