package jp.heartlink.discover;

import jp.heartlink.common.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * 价值观问答（shared/values.json）和合拍度。
 * 合拍度只看两个人都答过的题：选项一样得 1 分；有一方选了“看情况”一类的折中选项得 0.6 分；其余 0 分，按题目的权重加权平均。
 * 双方共同答过的题不到 MIN 道时不显示，避免一两道题就给出百分比。
 */
public final class Values {
    public static final int MIN = 6;
    public record Q(String id, int w, String q, String topic, Map<String, String> o, String soft) {}
    private static final Map<String, Q> ALL = new LinkedHashMap<>();
    static {
        try (InputStream in = Values.class.getResourceAsStream("/values.json")) {
            for (Object x : (List<?>) Json.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8))) {
                @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) x;
                @SuppressWarnings("unchecked") Map<String, String> o = (Map<String, String>) m.get("o");
                ALL.put((String) m.get("id"), new Q((String) m.get("id"), ((Number) m.get("w")).intValue(), (String) m.get("q"), (String) m.get("topic"), o, (String) m.get("soft")));
            }
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    public static Collection<Q> all() { return ALL.values(); }
    public static boolean valid(String id, String a) { Q q = ALL.get(id); return q != null && q.o.containsKey(a); }

    private static double one(Q q, Object a, Object b) { return a.equals(b) ? 1 : a.equals(q.soft) || b.equals(q.soft) ? 0.6 : 0; }

    /** 0–100；共同答过的题不够时返回 null。 */
    public static Integer percent(Map<String, Object> a, Map<String, Object> b) {
        double got = 0;
        int all = 0, n = 0;
        for (Q q : ALL.values()) {
            Object x = a.get(q.id), y = b.get(q.id);
            if (x == null || y == null) continue;
            n++;
            all += q.w;
            got += q.w * one(q, x, y);
        }
        return n < MIN ? null : (int) Math.round(100 * got / all);
    }

    /** 给会员看的结果：一样的写出答案；不一样的只提示话题，不透露对方选了什么。 */
    public static Map<String, Object> compare(Map<String, Object> a, Map<String, Object> b) {
        Integer p = percent(a, b);
        if (p == null) return null;
        List<Object> same = new ArrayList<>(), talk = new ArrayList<>();
        for (Q q : ALL.values()) {
            Object x = a.get(q.id), y = b.get(q.id);
            if (x == null || y == null) continue;
            if (x.equals(y)) same.add(Json.map("q", q.topic, "a", q.o.get((String) x)));
            else talk.add(q.topic);
        }
        return Json.map("percent", p, "same", same, "talk", talk);
    }

    private Values() {}
}
