package com.omni.gateway.ratelimit;

import com.omni.gateway.security.JwtRelayWebFilter;
import com.omni.gateway.web.CorrelationIdWebFilter;
import com.omni.gateway.web.ErrorResponseWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.time.Duration;

/**
 * Giới hạn số request theo cửa sổ thời gian cố định, đếm trên Redis
 * (dùng chung được khi chạy nhiều instance Gateway).
 * <ul>
 *   <li>{@code POST /api/v1/auth/login|forgot-password|reset-password}: {@code omni.rate-limit.login-per-minute} lần/phút/client mỗi API — chống dò mật khẩu/spam email.</li>
 *   <li>Mọi {@code /api/**} khác: {@code omni.rate-limit.default-per-second} lần/giây/client.</li>
 * </ul>
 * Client = user id nếu có JWT hợp lệ, không thì theo IP.
 * Redis lỗi → cho qua (fail-open) để không làm sập cả hệ thống chỉ vì rate limit.
 */
@Component
public class RateLimitWebFilter implements WebFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(RateLimitWebFilter.class);
    /** Các API dễ bị dò/spam: đăng nhập, quên mật khẩu, đặt lại mật khẩu — chung hạn mức chặt. */
    private static final java.util.Set<String> STRICT_PATHS = java.util.Set.of(
            "/api/v1/auth/login", "/api/v1/auth/forgot-password", "/api/v1/auth/reset-password");

    private final ReactiveStringRedisTemplate redis;
    private final ErrorResponseWriter writer;
    private final long defaultPerSecond;
    private final long loginPerMinute;

    public RateLimitWebFilter(ReactiveStringRedisTemplate redis, ErrorResponseWriter writer,
                              @Value("${omni.rate-limit.default-per-second:100}") long defaultPerSecond,
                              @Value("${omni.rate-limit.login-per-minute:10}") long loginPerMinute) {
        this.redis = redis;
        this.writer = writer;
        this.defaultPerSecond = defaultPerSecond;
        this.loginPerMinute = loginPerMinute;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getPath().value();
        if (!path.startsWith("/api/") || HttpMethod.OPTIONS.equals(request.getMethod())) {
            return chain.filter(exchange);
        }

        boolean login = HttpMethod.POST.equals(request.getMethod()) && STRICT_PATHS.contains(path);
        Policy policy = login
                ? new Policy("auth:" + path.substring(path.lastIndexOf('/') + 1), loginPerMinute, Duration.ofMinutes(1))
                : new Policy("default", defaultPerSecond, Duration.ofSeconds(1));
        long window = System.currentTimeMillis() / policy.window().toMillis();
        String key = "rl:" + policy.name() + ":" + clientKey(exchange) + ":" + window;

        return redis.opsForValue().increment(key)
                .flatMap(count -> count == 1
                        ? redis.expire(key, policy.window().plusSeconds(1)).thenReturn(count)
                        : Mono.just(count))
                .map(count -> count <= policy.limit())
                .onErrorResume(ex -> {
                    log.warn("[{}] Redis lỗi, bỏ qua rate limit: {}",
                            CorrelationIdWebFilter.of(exchange), ex.getMessage());
                    return Mono.just(true);
                })
                .flatMap(allowed -> {
                    if (allowed) {
                        return chain.filter(exchange);
                    }
                    exchange.getResponse().getHeaders().set("Retry-After",
                            String.valueOf(policy.window().toSeconds()));
                    return writer.write(exchange, HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMIT_EXCEEDED",
                            "Quá nhiều request, vui lòng thử lại sau");
                });
    }

    /** Đã đăng nhập → theo user id (JwtRelayWebFilter đặt); khách → theo IP. */
    private static String clientKey(ServerWebExchange exchange) {
        Object userId = exchange.getAttribute(JwtRelayWebFilter.USER_ID_ATTR);
        if (userId != null) {
            return "user:" + userId;
        }
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        return remote != null && remote.getAddress() != null
                ? "ip:" + remote.getAddress().getHostAddress()
                : "ip:unknown";
    }

    private record Policy(String name, long limit, Duration window) {
    }

    @Override
    public int getOrder() {
        // Sau CorrelationIdWebFilter để lỗi 429 có correlationId
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }
}
