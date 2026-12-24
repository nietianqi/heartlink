package jp.heartlink.auth;

import jakarta.servlet.http.*;
import jp.heartlink.common.*;
import org.springframework.core.MethodParameter;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.*;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.method.support.*;
import org.springframework.web.servlet.HandlerInterceptor;

/** 会员端登录检查。Controller 方法里写 Member me 就能拿到当前会员。 */
@Component
public class MemberInterceptor implements HandlerInterceptor, HandlerMethodArgumentResolver {
    private final Sessions sessions;
    public MemberInterceptor(Sessions sessions) { this.sessions = sessions; }

    private static <A extends java.lang.annotation.Annotation> A ann(HandlerMethod h, Class<A> a) {
        A x = h.getMethodAnnotation(a);
        return x != null ? x : h.getBeanType().getAnnotation(a);
    }

    @Override public boolean preHandle(HttpServletRequest q, HttpServletResponse s, Object handler) {
        if (!(handler instanceof HandlerMethod h)) return true;
        Row r = sessions.find(Sessions.cookie(q, Sessions.SID));
        if (r != null) q.setAttribute("member", new Member(r));
        if (ann(h, Open.class) != null) return true;
        if (r == null) throw new ApiException(401, "login", "请先登录");
        AnyState any = ann(h, AnyState.class);
        if ("appeal".equals(r.str("scope")) && (any == null || !any.appeal())) throw new ApiException(403, "banned", "账号已停用");
        String st = r.str("status");
        if (any == null && !st.equals("open") && !st.equals("onboarding")) throw new ApiException(403, st, "当前状态不能使用这个功能");
        return true;
    }

    @Override public boolean supportsParameter(MethodParameter p) { return p.getParameterType() == Member.class; }
    @Override public Object resolveArgument(MethodParameter p, ModelAndViewContainer m, NativeWebRequest w, WebDataBinderFactory f) {
        return w.getAttribute("member", RequestAttributes.SCOPE_REQUEST);
    }
}
