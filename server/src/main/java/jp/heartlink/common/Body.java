package jp.heartlink.common;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 请求体。取值时顺便校验类型和长度，不合格直接返回 400。 */
public class Body extends LinkedHashMap<String, Object> {
    public boolean has(String k) { return get(k) != null; }

    public String text(String k, String label, int max, boolean required) {
        Object v = get(k);
        String s = v == null ? "" : v.toString().strip();
        if (s.isEmpty()) { ApiException.check(!required, "请填写" + label); return null; }
        ApiException.check(s.codePointCount(0, s.length()) <= max, label + "最多 " + max + " 个字");
        return s;
    }

    public String choice(String k, String label, String dict, boolean required) {
        Object v = get(k);
        if (v == null || v.toString().isEmpty()) { ApiException.check(!required, "请选择" + label); return null; }
        ApiException.check(Dict.has(dict, v.toString()), label + "的选项无效");
        return v.toString();
    }

    public String oneOf(String k, String... allowed) {
        Object v = get(k);
        ApiException.check(v != null && List.of(allowed).contains(v.toString()), "参数 " + k + " 无效");
        return v.toString();
    }

    public Integer num(String k, String label, int min, int max, boolean required) {
        Object v = get(k);
        if (v == null || "".equals(v)) { ApiException.check(!required, "请填写" + label); return null; }
        int n;
        try { n = v instanceof Number x ? x.intValue() : Integer.parseInt(v.toString()); } catch (NumberFormatException e) { throw ApiException.bad(label + "必须是数字"); }
        ApiException.check(n >= min && n <= max, label + "应在 " + min + "–" + max + " 之间");
        return n;
    }

    public long id(String k) {
        if (get(k) instanceof Number n && n.longValue() > 0) return n.longValue();
        throw ApiException.bad("参数 " + k + " 无效");
    }

    public boolean flag(String k) { return Boolean.TRUE.equals(get(k)); }

    public LocalDate date(String k, String label) {
        try { return LocalDate.parse(String.valueOf(get(k))); } catch (DateTimeParseException e) { throw ApiException.bad("请填写正确的" + label); }
    }

    public LocalDateTime time(String k, String label) {
        String s = String.valueOf(get(k));
        try {
            return s.length() > 16 && (s.endsWith("Z") || s.matches(".*[+-]\\d\\d:\\d\\d$")) ? OffsetDateTime.parse(s).atZoneSameInstant(AppClock.JST).toLocalDateTime() : LocalDateTime.parse(s);
        } catch (DateTimeParseException e) { throw ApiException.bad("请填写正确的" + label); }
    }

    public List<String> strings(String k, int max) {
        Object v = get(k);
        if (v == null) return List.of();
        ApiException.check(v instanceof List<?> l && l.size() <= max && l.stream().allMatch(x -> x instanceof String), "参数 " + k + " 无效");
        return Json.strings(v).stream().distinct().toList();
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> obj(String k) {
        Object v = get(k);
        ApiException.check(v == null || v instanceof Map, "参数 " + k + " 无效");
        return v == null ? new LinkedHashMap<>() : (Map<String, Object>) v;
    }
}
