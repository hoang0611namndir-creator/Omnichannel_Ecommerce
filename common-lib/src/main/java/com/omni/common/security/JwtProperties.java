package com.omni.common.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Cấu hình JWT ({@code omni.jwt.*}). Secret KHÔNG có giá trị mặc định (CON-09):
 * thiếu biến môi trường JWT_SECRET thì service dừng ngay khi khởi động.
 *
 * @param secret     khóa HMAC-SHA256, tối thiểu 32 byte, dùng chung Identity / Gateway / các service
 * @param issuer     claim iss
 * @param accessTtl  thời hạn access token
 * @param refreshTtl thời hạn refresh token
 */
@ConfigurationProperties(prefix = "omni.jwt")
public record JwtProperties(
        String secret,
        @DefaultValue("omni-identity") String issuer,
        @DefaultValue("15m") Duration accessTtl,
        @DefaultValue("7d") Duration refreshTtl) {

    public JwtProperties {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("Thiếu omni.jwt.secret (biến môi trường JWT_SECRET)");
        }
        if (secret.getBytes(java.nio.charset.StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("JWT_SECRET phải dài tối thiểu 32 byte");
        }
    }
}
