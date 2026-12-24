package jp.heartlink.common;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 一行查询结果，列名已转成驼峰；JSON 列已解析。 */
public class Row extends LinkedHashMap<String, Object> {
    public String str(String k) { Object v = get(k); return v == null ? null : v.toString(); }
    public long lng(String k) { Object v = get(k); return v == null ? 0 : ((Number) v).longValue(); }
    public Long lngOrNull(String k) { Object v = get(k); return v == null ? null : ((Number) v).longValue(); }
    public int i(String k) { return (int) lng(k); }
    public Integer iOrNull(String k) { Object v = get(k); return v == null ? null : ((Number) v).intValue(); }
    public double dbl(String k) { Object v = get(k); return v == null ? 0 : v instanceof BigDecimal b ? b.doubleValue() : ((Number) v).doubleValue(); }
    public boolean bool(String k) { Object v = get(k); return v instanceof Boolean b ? b : v instanceof Number n && n.longValue() != 0; }
    public LocalDateTime time(String k) { return (LocalDateTime) get(k); }
    public LocalDate date(String k) { return (LocalDate) get(k); }
    public boolean has(String k) { return get(k) != null; }
    @SuppressWarnings("unchecked") public Map<String, Object> obj(String k) { Object v = get(k); return v == null ? new LinkedHashMap<>() : (Map<String, Object>) v; }
    public List<String> strings(String k) { return Json.strings(get(k)); }
    public Row with(String k, Object v) { put(k, v); return this; }
    public Row without(String... ks) { for (String k : ks) remove(k); return this; }
}
