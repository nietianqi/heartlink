package jp.heartlink.admin;

import jakarta.servlet.http.*;
import jp.heartlink.auth.Sessions;
import jp.heartlink.common.*;
import org.springframework.core.MethodParameter;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.*;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.method.support.*;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.List;

/** 后台登录与角色检查。 */
@Component
public class StaffInterceptor implements HandlerInterceptor, HandlerMethodArgumentResolver {
    public static final String COOKIE = "hl_admin";
    private final Db db;
    private final AppClock clock;
    private final Crypto crypto;

    public StaffInterceptor(Db db, AppClock clock, Crypto crypto) { this.db = db; this.clock = clock; this.crypto = crypto; }

    Row session(HttpServletRequest q) {
        String t = Sessions.cookie(q, COOKIE);
        return t == null ? null : db.one("select s.*, x.stage from staff_sessions x join staff s on s.id=x.staff_id where x.token_hash=? and x.expires_at>? and s.active=1", crypto.hash("staff", t), clock.now());
    }

    @Override public boolean preHandle(HttpServletRequest q, HttpServletResponse s, Object handler) {
        if (!(handler instanceof HandlerMethod h)) return true;
        Role role = h.getMethodAnnotation(Role.class);
        if (role == null) role = h.getBeanType().getAnnotation(Role.class);
        List<String> allow = role == null ? List.of() : List.of(role.value());
        if (allow.contains(Role.PUBLIC)) return true;
        Row r = session(q);
        if (r == null || !r.str("stage").equals("full")) throw new ApiException(401, "login", "请先登录");
        Staff st = new Staff(r.lng("id"), r.str("login"), r.str("name"), r.str("role"), r.bool("isLead"), q.getRemoteAddr());
        if (!st.admin() && !allow.contains(Role.ANY) && !allow.contains(st.role())) throw ApiException.forbidden("你的角色没有这个权限");
        q.setAttribute("staff", st);
        return true;
    }

    @Override public boolean supportsParameter(MethodParameter p) { return p.getParameterType() == Staff.class; }
    @Override public Object resolveArgument(MethodParameter p, ModelAndViewContainer m, NativeWebRequest w, WebDataBinderFactory f) { return w.getAttribute("staff", RequestAttributes.SCOPE_REQUEST); }
}
