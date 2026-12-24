package jp.heartlink.safety;

import jp.heartlink.common.Cfg;
import jp.heartlink.common.Json;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** 风险词与联系方式检测，词库在后台“内容与配置”里维护。 */
@Component
public class RiskEngine {
    public record Hit(String code, String label, String kind) {}

    private final Cfg cfg;
    private final Map<String, Pattern> compiled = new ConcurrentHashMap<>();

    public RiskEngine(Cfg cfg) { this.cfg = cfg; }

    /** 全角转半角、转小写；另给一份去掉空格和符号的版本，避免“微 信”“投.资”绕过。 */
    private static String norm(String s) { return Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT); }
    private static String tight(String s) { return s.replaceAll("[\\s.。·,，、_\\-*~|/]+", ""); }

    public List<Hit> check(String text) {
        List<Hit> out = new ArrayList<>();
        if (text == null || text.isBlank()) return out;
        String n = norm(text), t = tight(n);
        for (Map<String, Object> r : cfg.maps("risk.rules")) {
            boolean hit = Json.strings(r.get("words")).stream().filter(w -> !w.isBlank()).map(RiskEngine::norm).anyMatch(w -> n.contains(w) || t.contains(tight(w)))
                || Json.strings(r.get("patterns")).stream().filter(p -> !p.isBlank()).anyMatch(p -> compiled.computeIfAbsent(p, x -> Pattern.compile(x, Pattern.CASE_INSENSITIVE)).matcher(n).find());
            if (hit) out.add(new Hit((String) r.get("code"), (String) r.get("label"), (String) r.get("kind")));
        }
        return out;
    }

    public boolean hasContact(String text) { return check(text).stream().anyMatch(h -> h.kind.equals("contact")); }

    public boolean mentionsMeeting(String text) {
        String t = tight(norm(text));
        return cfg.strings("risk.meetWords").stream().anyMatch(t::contains);
    }
}
