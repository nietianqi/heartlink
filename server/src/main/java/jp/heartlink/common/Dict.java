package jp.heartlink.common;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** shared/dict.json：前后端共用的选项字典。 */
@SuppressWarnings("unchecked")
public final class Dict {
    private static final Map<String, Object> D;
    static {
        try (InputStream in = Dict.class.getResourceAsStream("/dict.json")) {
            D = Json.obj(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) { throw new IllegalStateException(e); }
    }

    public static Map<String, String> of(String name) { return (Map<String, String>) D.get(name); }
    public static List<String> tags() { return (List<String>) D.get("tags"); }
    public static Map<String, List<String>> prefs() { return (Map<String, List<String>>) D.get("prefs"); }
    public static boolean has(String name, String code) { return code != null && of(name).containsKey(code); }
    public static String label(String name, String code) { return code == null ? null : of(name).get(code); }
    /** 学历、年收入是有顺序的选项。 */
    public static int order(String name, String code) { return code == null ? -1 : new ArrayList<>(of(name).keySet()).indexOf(code); }

    private Dict() {}
}
