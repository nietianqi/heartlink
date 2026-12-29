package jp.heartlink.notify;

import jp.heartlink.auth.Sessions;
import jp.heartlink.common.*;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.*;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;
import org.springframework.web.socket.config.annotation.*;
import org.springframework.web.socket.handler.*;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * WebSocket：只推“有新东西了”的信号，内容由前端按最后一条消息的编号拉取，断线重连后不会丢消息。
 * 首版单机部署；多台服务器时在 to() 里改为经 Redis 发布订阅转发。
 */
@Component
public class Realtime extends TextWebSocketHandler implements HandshakeInterceptor {
    private final Map<Long, Set<WebSocketSession>> online = new ConcurrentHashMap<>();
    private final Sessions sessions;
    private final AppProps props;

    public Realtime(Sessions sessions, AppProps props) { this.sessions = sessions; this.props = props; }

    public void to(long userId, Map<String, Object> event) {
        Db.afterCommit(() -> {
            for (WebSocketSession s : online.getOrDefault(userId, Set.of())) {
                try { s.sendMessage(new TextMessage(Json.str(event))); }
                catch (Exception e) { LoggerFactory.getLogger(Realtime.class).debug("ws send failed", e); }
            }
        });
    }

    /** 正在前台使用 App。手机切到后台后连接可能还留着，这时仍要发推送，所以看最近一次前台心跳。 */
    public boolean isOnline(long userId) {
        long since = System.currentTimeMillis() - 60_000;
        for (WebSocketSession s : online.getOrDefault(userId, Set.of())) if ((Long) s.getAttributes().getOrDefault("front", 0L) > since) return true;
        return false;
    }

    public void kick(long userId) {
        for (WebSocketSession s : online.getOrDefault(userId, Set.of())) try { s.close(CloseStatus.POLICY_VIOLATION); } catch (IOException ignored) { /* 已断开 */ }
    }

    @Override public boolean beforeHandshake(ServerHttpRequest q, ServerHttpResponse s, WebSocketHandler h, Map<String, Object> attrs) {
        Row r = q instanceof ServletServerHttpRequest sq ? sessions.find(Sessions.cookie(sq.getServletRequest(), Sessions.SID)) : null;
        if (r == null || !"full".equals(r.str("scope"))) { s.setStatusCode(HttpStatus.UNAUTHORIZED); return false; }
        attrs.put("uid", r.lng("id"));
        return true;
    }
    @Override public void afterHandshake(ServerHttpRequest q, ServerHttpResponse s, WebSocketHandler h, Exception e) {}

    @Override public void afterConnectionEstablished(WebSocketSession s) {
        WebSocketSession safe = new ConcurrentWebSocketSessionDecorator(s, 5000, 64 * 1024);
        s.getAttributes().put("safe", safe);
        s.getAttributes().put("front", System.currentTimeMillis());
        online.computeIfAbsent((Long) s.getAttributes().get("uid"), k -> ConcurrentHashMap.newKeySet()).add(safe);
    }
    @Override public void afterConnectionClosed(WebSocketSession s, CloseStatus st) {
        online.computeIfPresent((Long) s.getAttributes().get("uid"), (k, set) -> { set.remove(s.getAttributes().get("safe")); return set.isEmpty() ? null : set; });
    }
    @Override protected void handleTextMessage(WebSocketSession s, TextMessage m) throws IOException {
        // 前端每 25 秒发一次：ping 表示在前台，away 表示页面已切到后台
        boolean away = "away".equals(m.getPayload());
        s.getAttributes().put("front", away ? 0L : System.currentTimeMillis());
        if (!away) ((WebSocketSession) s.getAttributes().get("safe")).sendMessage(new TextMessage("pong"));
    }

    /** 手机断网或被系统挂起时不会正常断开：90 秒没有任何消息就清理。 */
    @Bean static ServletServerContainerFactoryBean wsLimits() {
        var c = new ServletServerContainerFactoryBean();
        c.setMaxSessionIdleTimeout(90_000L);
        c.setMaxTextMessageBufferSize(1024);
        return c;
    }

    @Configuration
    @EnableWebSocket
    static class Config implements WebSocketConfigurer {
        private final Realtime rt;
        Config(Realtime rt) { this.rt = rt; }
        @Override public void registerWebSocketHandlers(WebSocketHandlerRegistry r) {
            var reg = r.addHandler(rt, "/ws").addInterceptors(rt);
            if (rt.props.prod()) reg.setAllowedOrigins(rt.props.baseUrl());
            else reg.setAllowedOriginPatterns("http://localhost:*", "http://127.0.0.1:*", rt.props.baseUrl());
        }
    }
}
