package jp.heartlink.common;

import tools.jackson.core.JsonGenerator;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.StdSerializer;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Json {
    /** 接口里的时间统一带 +09:00，手机时区不同也不会看错。 */
    static class JstTime extends StdSerializer<LocalDateTime> {
        JstTime() { super(LocalDateTime.class); }
        @Override public void serialize(LocalDateTime v, JsonGenerator g, SerializationContext c) {
            g.writeString(v.withNano(v.getNano() / 1_000_000 * 1_000_000) + (v.getSecond() == 0 && v.getNano() == 0 ? ":00" : "") + "+09:00");
        }
    }

    public static SimpleModule module() {
        SimpleModule m = new SimpleModule("hl-time");
        m.addSerializer(LocalDateTime.class, new JstTime());
        return m;
    }

    public static final JsonMapper MAPPER = JsonMapper.builder().addModule(module()).build();

    public static String str(Object o) { return MAPPER.writeValueAsString(o); }

    public static Object parse(String s) { return s == null ? null : MAPPER.readValue(s, Object.class); }

    public static Map<String, Object> obj(String s) { return s == null ? new LinkedHashMap<>() : MAPPER.readValue(s, new TypeReference<LinkedHashMap<String, Object>>() {}); }

    public static List<String> strings(Object o) {
        if (o == null) return List.of();
        if (o instanceof String s) return MAPPER.readValue(s, new TypeReference<List<String>>() {});
        return ((List<?>) o).stream().map(String::valueOf).toList();
    }

    /** J.map("a", 1, "b", 2)，允许值为 null。 */
    public static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private Json() {}
}
