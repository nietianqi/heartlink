package jp.heartlink.common;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import jp.heartlink.admin.StaffInterceptor;
import jp.heartlink.auth.MemberInterceptor;
import jp.heartlink.site.Site;
import org.apache.catalina.connector.ClientAbortException;
import org.apache.catalina.connector.Connector;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.core.MethodParameter;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.config.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import tools.jackson.databind.JacksonModule;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Configuration
public class WebConfig implements WebMvcConfigurer {
    private final MemberInterceptor member;
    private final StaffInterceptor staff;

    public WebConfig(MemberInterceptor member, StaffInterceptor staff) { this.member = member; this.staff = staff; }

    @Bean static JacksonModule hlTime() { return Json.module(); }

    /** 管理后台走单独端口，对外可以绑定不同域名或只对公司网络开放。 */
    @Bean static WebServerFactoryCustomizer<TomcatServletWebServerFactory> adminPort(AppProps p, @Value("${server.address:}") String address) {
        return f -> {
            if (p.adminPort() <= 0) return;
            Connector c = new Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL);
            c.setPort(p.adminPort());
            if (!address.isEmpty()) c.setProperty("address", address); // 和会员端口监听同一个地址
            f.addAdditionalConnectors(c);
        };
    }

    @Override public void addInterceptors(InterceptorRegistry r) {
        r.addInterceptor(member).addPathPatterns("/api/**");
        r.addInterceptor(staff).addPathPatterns("/admin-api/**");
    }

    @Override public void addArgumentResolvers(List<HandlerMethodArgumentResolver> l) { l.add(member); l.add(staff); }

    /** 端口隔离、防跨站请求、安全响应头、限流、静态页面。 */
    @Component
    @Order(Ordered.HIGHEST_PRECEDENCE + 10)
    static class EdgeFilter extends OncePerRequestFilter {
        private final AppProps p;
        private final Site site;
        private final Map<String, long[]> buckets = new ConcurrentHashMap<>();
        EdgeFilter(AppProps p, Site site) { this.p = p; this.site = site; }

        @Override protected void doFilterInternal(HttpServletRequest q, HttpServletResponse s, FilterChain chain) throws ServletException, IOException {
            String path = q.getRequestURI();
            boolean adminPort = q.getLocalPort() == p.adminPort();
            boolean isAdminApi = path.startsWith("/admin-api/"), isApi = path.startsWith("/api/") || path.equals("/ws");
            boolean mock = q.getServletContext().getServerInfo().contains("Mock");
            if (!mock && (isAdminApi && !adminPort || isApi && adminPort)) { s.sendError(404); return; }

            s.setHeader("X-Content-Type-Options", "nosniff");
            s.setHeader("X-Frame-Options", "DENY");
            s.setHeader("Referrer-Policy", "same-origin");
            s.setHeader("Permissions-Policy", "camera=(self), microphone=(), geolocation=()");
            s.setHeader("Content-Security-Policy", "default-src 'self'; img-src 'self' blob: data:; style-src 'self' 'unsafe-inline'; "
                + (adminPort ? "" : "script-src 'self' https://js.stripe.com; frame-src https://js.stripe.com https://hooks.stripe.com; connect-src 'self' ws: wss: https://api.stripe.com; ")
                + "object-src 'none'; base-uri 'self'; form-action 'self' https://checkout.stripe.com; frame-ancestors 'none'");
            if (p.https()) s.setHeader("Strict-Transport-Security", "max-age=31536000");

            if (isApi) {
                Lang.set(Lang.of(q));
                try { api(path, q, s, chain, mock); } finally { Lang.set(null); }
                return;
            }
            if (isAdminApi) { api(path, q, s, chain, mock); return; }
            if (!Set.of("GET", "HEAD").contains(q.getMethod())) { s.setHeader("Allow", "GET, HEAD"); s.sendError(405); return; }
            if (adminPort) { // 管理后台不让搜索引擎收录
                s.setHeader("X-Robots-Tag", "noindex, nofollow");
                if (path.equals("/robots.txt")) { s.setContentType("text/plain;charset=UTF-8"); s.getWriter().write("User-agent: *\nDisallow: /\n"); return; }
            } else if (site.serve(path, q, s)) {
                if (s.getStatus() < 300 && allow(q.getRemoteAddr() + ":view", 30)) site.viewed(path, q);
                return;
            }
            serveStatic(path, adminPort, q, s);
        }

        private void api(String path, HttpServletRequest q, HttpServletResponse s, FilterChain chain, boolean mock) throws ServletException, IOException {
            if (!path.startsWith("/api/photos/") && !path.startsWith("/api/likes/blur/")) s.setHeader("Cache-Control", "no-store"); // 图片接口自己设置缓存
            boolean write = !q.getMethod().equals("GET") && !q.getMethod().equals("HEAD");
            // 自定义请求头不能由其他网站的表单带上；支付回调靠签名校验
            if (write && !path.equals("/api/pay/stripe/webhook") && q.getHeader("X-HL") == null) { fail(s, 403, "csrf", "请求来源无效，请刷新页面"); return; }
            if (!mock && !allow(q.getRemoteAddr() + (path.startsWith("/api/auth/") ? ":auth" : ""), path.startsWith("/api/auth/") ? p.rateLimit() / 10 : p.rateLimit())) {
                fail(s, 429, "rate_limited", "操作太频繁，请稍后再试");
                return;
            }
            chain.doFilter(q, s);
        }

        /** 每个 IP 每分钟的请求上限。 */
        private boolean allow(String key, int perMinute) {
            long minute = System.currentTimeMillis() / 60_000;
            if (buckets.size() > 50_000) buckets.clear();
            long[] b = buckets.compute(key, (k, v) -> v == null || v[0] != minute ? new long[]{minute, 1} : new long[]{minute, v[1] + 1});
            return b[1] <= perMinute;
        }

        private void serveStatic(String path, boolean admin, HttpServletRequest q, HttpServletResponse s) throws IOException {
            Path root = Path.of(admin ? p.adminDir() : p.webDir()).toAbsolutePath().normalize();
            Path f = root.resolve(path.substring(1)).normalize();
            if (!f.startsWith(root)) { s.sendError(404); return; }
            boolean page = !Files.isRegularFile(f);
            if (page) {
                if (admin ? path.startsWith("/assets/") : !site.isApp(path)) { if (admin) s.sendError(404); else site.notFound(path, q, s); return; }
                f = root.resolve("index.html"); // 单页应用
            }
            if (!Files.isRegularFile(f)) {
                s.setStatus(404);
                s.setContentType("text/plain;charset=UTF-8");
                s.getWriter().write("前端还没有构建：请在 app 目录运行 npm run build，或用 npm run dev 开发。");
                return;
            }
            String n = f.getFileName().toString();
            if (n.endsWith(".html")) { // App 外壳：里面没有内容，不收录；X-Shell 告诉 Service Worker 可以把它存成离线外壳
                s.setHeader("X-Robots-Tag", "noindex");
                if (n.equals("index.html")) s.setHeader("X-Shell", "1");
            }
            s.setContentType(n.endsWith(".js") ? "text/javascript;charset=UTF-8" : n.endsWith(".css") ? "text/css;charset=UTF-8" : n.endsWith(".html") ? "text/html;charset=UTF-8"
                : n.endsWith(".svg") ? "image/svg+xml" : n.endsWith(".png") ? "image/png" : n.endsWith(".webp") ? "image/webp" : n.endsWith(".ico") ? "image/x-icon" : n.endsWith(".txt") ? "text/plain;charset=UTF-8" : n.endsWith(".webmanifest") ? "application/manifest+json" : "application/octet-stream");
            s.setHeader("Cache-Control", path.startsWith("/assets/") && !page ? "public, max-age=31536000, immutable" : n.matches(".+\\.(png|webp|ico|svg)") ? "public, max-age=86400" : "no-cache");
            s.setContentLengthLong(Files.size(f));
            if (!q.getMethod().equals("HEAD")) Files.copy(f, s.getOutputStream());
        }
    }

    static void fail(HttpServletResponse s, int status, String code, String msg) throws IOException {
        s.setStatus(status);
        s.setContentType("application/json;charset=UTF-8");
        s.getWriter().write(Json.str(Json.map("code", code, "message", Lang.t(msg))));
    }

    /** 界面语言是日文时，把接口返回里程序写的文字换成日文。会员自己写的内容和要原样传回来的选项值（地名、兴趣）不动，由 App 显示时再查。 */
    @RestControllerAdvice
    static class Translate implements ResponseBodyAdvice<Object> {
        private static final Set<String> KEEP = Set.of("name", "staff", "staffName", "nickname", "occupation", "bio", "idealNote", "ideal", "hometown", "company", "text", "preview", "pref", "prefs", "openPrefs", "idealPrefs", "travelPref", "city", "tags", "allTags", "fields", "draft", "place", "area", "peerName", "partner");
        @Override public boolean supports(MethodParameter p, Class<? extends HttpMessageConverter<?>> c) { return true; }
        @Override public Object beforeBodyWrite(Object b, MethodParameter p, MediaType t, Class<? extends HttpMessageConverter<?>> c, ServerHttpRequest q, ServerHttpResponse s) {
            return Lang.ja() && !(b instanceof byte[]) ? walk(b) : b;
        }
        private static Object walk(Object o) {
            return switch (o) {
                case String s -> Lang.ja(s);
                case Map<?, ?> m -> { Map<Object, Object> r = new LinkedHashMap<>(); m.forEach((k, v) -> r.put(k, KEEP.contains(String.valueOf(k)) ? v : walk(v))); yield r; }
                case List<?> l -> { List<Object> r = new ArrayList<>(l.size()); for (Object x : l) r.add(walk(x)); yield r; }
                case String[] a -> Arrays.stream(a).map(Lang::ja).toList();
                case null -> null;
                default -> o;
            };
        }
    }

    @RestControllerAdvice
    static class Errors {
        private static ResponseEntity<Object> of(int status, String code, String msg, Map<String, Object> extra) {
            Map<String, Object> b = Json.map("code", code, "message", msg);
            if (extra != null) b.putAll(extra);
            return ResponseEntity.status(status).body(b);
        }
        @ExceptionHandler ResponseEntity<Object> api(ApiException e) { return of(e.status, e.code, e.getMessage(), e.extra); }
        @ExceptionHandler ResponseEntity<Object> dup(DuplicateKeyException e) { return of(409, "conflict", "已经提交过了，请刷新后再看", null); }
        @ExceptionHandler ResponseEntity<Object> big(MaxUploadSizeExceededException e) { return of(413, "too_large", "文件太大，单张不能超过 10 MB", null); }
        @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class})
        ResponseEntity<Object> bad(Exception e) { return of(400, "invalid", "请求格式不正确", null); }
        @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class, HttpRequestMethodNotSupportedException.class}) ResponseEntity<Object> none(Exception e) { return of(404, "not_found", "接口不存在", null); }
        /** 内容还没传完，对方就关掉或离开了页面。不是服务器出错，不记日志；连接已断，也不用回复。 */
        @ExceptionHandler({AsyncRequestNotUsableException.class, ClientAbortException.class}) void left(IOException e, HttpServletResponse s) {}
        @ExceptionHandler ResponseEntity<Object> any(Exception e) {
            String id = Crypto.hex(4);
            LoggerFactory.getLogger("jp.heartlink.error").error("[{}] 未处理的异常", id, e);
            return of(500, "server_error", "系统出错了，请稍后再试（编号 " + id + "）", null);
        }
    }
}
