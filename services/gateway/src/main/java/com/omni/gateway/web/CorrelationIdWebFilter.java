package com.omni.gateway.web;

import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Chạy ĐẦU TIÊN cho mọi request vào Gateway:
 * <ol>
 *   <li>Gán X-Correlation-Id (nhận của client nếu hợp lệ, không thì sinh mới) và chuyển xuống service.</li>
 *   <li>Xóa mọi header {@code X-User-*} client tự gửi — chỉ Gateway được gắn các header này
 *       (sau khi xác thực JWT), tránh giả danh người dùng khác.</li>
 * </ol>
 */
@Component
public class CorrelationIdWebFilter implements WebFilter, Ordered {

    public static final String HEADER = "X-Correlation-Id";
    public static final String ATTR = CorrelationIdWebFilter.class.getName() + ".id";
    private static final String USER_HEADER_PREFIX = "x-user-";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String incoming = exchange.getRequest().getHeaders().getFirst(HEADER);
        String correlationId = isValid(incoming) ? incoming : UUID.randomUUID().toString();

        ServerHttpRequest request = exchange.getRequest().mutate()
                .headers(headers -> {
                    removeUserHeaders(headers);
                    headers.set(HEADER, correlationId);
                })
                .build();
        ServerWebExchange mutated = exchange.mutate().request(request).build();
        mutated.getAttributes().put(ATTR, correlationId);

        // Đặt ngay trước khi gửi response để không bị header từ service phía sau ghi đè/nhân đôi
        mutated.getResponse().beforeCommit(() -> {
            mutated.getResponse().getHeaders().set(HEADER, correlationId);
            return Mono.empty();
        });
        return chain.filter(mutated);
    }

    public static String of(ServerWebExchange exchange) {
        Object id = exchange.getAttribute(ATTR);
        return id != null ? id.toString() : null;
    }

    private static void removeUserHeaders(HttpHeaders headers) {
        List<String> toRemove = headers.headerNames().stream()
                .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(USER_HEADER_PREFIX))
                .toList();
        toRemove.forEach(headers::remove);
    }

    /** Chỉ nhận giá trị ngắn, ký tự an toàn — tránh log injection. */
    private static boolean isValid(String value) {
        return value != null && value.length() <= 64 && value.matches("[A-Za-z0-9._-]+");
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
