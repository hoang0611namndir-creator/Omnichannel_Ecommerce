package com.omni.gateway.security;

import com.omni.gateway.web.CorrelationIdWebFilter;
import com.omni.gateway.web.ErrorResponseWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Kiểm tra JWT ở cửa vào:
 * <ul>
 *   <li>Có {@code Authorization: Bearer ...} nhưng sai chữ ký / hết hạn / sai issuer → 401 ngay, không đi tiếp.</li>
 *   <li>Hợp lệ → gắn {@code X-User-Id}, {@code X-User-Roles} cho service phía sau (để log/trace;
 *       service vẫn tự xác thực JWT — không tin header này để phân quyền).</li>
 *   <li>Token đúng nhưng đã bị THU HỒI (đăng xuất, đăng xuất mọi thiết bị, đổi mật khẩu...) → 401 ngay,
 *       không chờ hết hạn — tra danh sách chặn trên Redis.</li>
 *   <li>Không có token → cho qua: route công khai (đăng ký, xem sản phẩm...) do service quyết định.</li>
 * </ul>
 * Header X-User-* do client gửi đã bị CorrelationIdWebFilter xóa trước đó.
 */
@Component
public class JwtRelayWebFilter implements WebFilter, Ordered {

    public static final String USER_ID_ATTR = JwtRelayWebFilter.class.getName() + ".userId";
    private static final Logger log = LoggerFactory.getLogger(JwtRelayWebFilter.class);
    private static final String BEARER = "Bearer ";
    // Khớp với Identity (TokenRevocationService, TokenService)
    static final String USER_KEY_PREFIX = "revoked_before:";
    static final String JTI_KEY_PREFIX = "revoked_jti:";
    static final String CLAIM_IAT_MS = "iat_ms";

    private final NimbusReactiveJwtDecoder decoder;
    private final ErrorResponseWriter writer;
    private final ReactiveStringRedisTemplate redis;

    public JwtRelayWebFilter(@Value("${omni.jwt.secret}") String secret,
                             @Value("${omni.jwt.issuer:omni-identity}") String issuer,
                             ErrorResponseWriter writer, ReactiveStringRedisTemplate redis) {
        this.redis = redis;
        byte[] key = secret.getBytes(StandardCharsets.UTF_8);
        if (key.length < 32) {
            throw new IllegalStateException("JWT_SECRET phải dài tối thiểu 32 byte");
        }
        this.decoder = NimbusReactiveJwtDecoder.withSecretKey(new SecretKeySpec(key, "HmacSHA256"))
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
        this.decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuer));
        this.writer = writer;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String header = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            return chain.filter(exchange);
        }
        String token = header.substring(BEARER.length()).trim();

        return decoder.decode(token)
                .flatMap(jwt -> isRevoked(exchange, jwt).flatMap(revoked -> {
                    if (revoked) {
                        log.info("[{}] Token đã bị thu hồi (user {}, jti {})", CorrelationIdWebFilter.of(exchange),
                                jwt.getSubject(), jwt.getId());
                        return writer.write(exchange, HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED",
                                "Phiên đăng nhập đã bị thu hồi, vui lòng đăng nhập lại");
                    }
                    return chain.filter(relay(exchange, jwt));
                }))
                .onErrorResume(org.springframework.security.oauth2.jwt.JwtException.class, ex -> {
                    log.debug("[{}] JWT không hợp lệ: {}", CorrelationIdWebFilter.of(exchange), ex.getMessage());
                    return writer.write(exchange, HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED",
                            "Chưa đăng nhập hoặc token không hợp lệ");
                });
    }

    /**
     * Danh sách chặn trên Redis (Identity ghi khi thu hồi phiên):
     * {@code revoked_before:<userId>} — token cấp trước mốc này bị chặn; {@code revoked_jti:<jti>} — chặn đúng 1 token.
     * Redis lỗi → cho qua (fail-open, giống rate limit): token vẫn đúng chữ ký và còn hạn.
     */
    private Mono<Boolean> isRevoked(ServerWebExchange exchange, Jwt jwt) {
        Object iatMsClaim = jwt.getClaims().get(CLAIM_IAT_MS);
        long issuedAtMs = iatMsClaim instanceof Number n ? n.longValue()
                : jwt.getIssuedAt() == null ? 0 : jwt.getIssuedAt().toEpochMilli();
        Mono<Boolean> userRevoked = redis.opsForValue().get(USER_KEY_PREFIX + jwt.getSubject())
                .map(before -> issuedAtMs < Long.parseLong(before))
                .defaultIfEmpty(false);
        Mono<Boolean> tokenRevoked = jwt.getId() == null ? Mono.just(false)
                : redis.hasKey(JTI_KEY_PREFIX + jwt.getId()).defaultIfEmpty(false);
        return Mono.zip(userRevoked, tokenRevoked, (a, b) -> a || b)
                .onErrorResume(ex -> {
                    log.warn("[{}] Redis lỗi, bỏ qua kiểm tra token bị thu hồi: {}",
                            CorrelationIdWebFilter.of(exchange), ex.getMessage());
                    return Mono.just(false);
                });
    }

    private ServerWebExchange relay(ServerWebExchange exchange, Jwt jwt) {
        List<String> roles = jwt.getClaimAsStringList("roles");
        exchange.getAttributes().put(USER_ID_ATTR, jwt.getSubject());
        return exchange.mutate()
                .request(r -> r.headers(h -> {
                    h.set("X-User-Id", jwt.getSubject());
                    h.set("X-User-Roles", roles == null ? "" : String.join(",", roles));
                }))
                .build();
    }

    @Override
    public int getOrder() {
        // Sau CorrelationIdWebFilter, trước RateLimitWebFilter (để rate limit theo user)
        return Ordered.HIGHEST_PRECEDENCE + 5;
    }
}
