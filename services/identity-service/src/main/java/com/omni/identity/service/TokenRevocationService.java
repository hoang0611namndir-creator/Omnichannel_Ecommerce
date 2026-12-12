package com.omni.identity.service;

import com.omni.common.security.JwtProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Danh sách chặn access token trên Redis — để thu hồi phiên có hiệu lực NGAY, không phải chờ JWT hết hạn.
 * Gateway đọc 2 loại key này ở mỗi request có Bearer token:
 * <ul>
 *   <li>{@code revoked_before:<userId>} = epoch mili giây: mọi token của user có {@code iat_ms} nhỏ hơn bị từ chối
 *       (đăng xuất mọi thiết bị, admin thu hồi, đổi/đặt lại mật khẩu, refresh token bị dùng lại, đổi vai trò).</li>
 *   <li>{@code revoked_jti:<jti>}: chặn đúng 1 token (đăng xuất phiên hiện tại).</li>
 * </ul>
 * Key tự hết hạn sau thời gian sống của access token (lúc đó token cũ đã hết hạn tự nhiên).
 * Ghi Redis SAU KHI transaction commit; Redis lỗi chỉ ghi log — việc thu hồi refresh token trong DB vẫn có hiệu lực.
 */
@Service
public class TokenRevocationService {

    public static final String USER_KEY_PREFIX = "revoked_before:";
    public static final String JTI_KEY_PREFIX = "revoked_jti:";
    private static final Logger log = LoggerFactory.getLogger(TokenRevocationService.class);

    private final StringRedisTemplate redis;
    private final Duration userKeyTtl;

    public TokenRevocationService(StringRedisTemplate redis, JwtProperties props) {
        this.redis = redis;
        this.userKeyTtl = props.accessTtl().plusMinutes(1);
    }

    /** Chặn mọi access token của user cấp trước thời điểm này. */
    public void revokeAllAccessTokens(UUID userId) {
        String at = String.valueOf(System.currentTimeMillis());
        afterCommit(() -> redis.opsForValue().set(USER_KEY_PREFIX + userId, at, userKeyTtl));
    }

    /** Chặn đúng 1 access token (theo claim jti) tới khi nó hết hạn. */
    public void revokeAccessToken(String jti, Instant expiresAt) {
        if (jti == null || expiresAt == null) {
            return;
        }
        Duration ttl = Duration.between(Instant.now(), expiresAt).plusSeconds(5);
        if (ttl.isNegative()) {
            return;
        }
        afterCommit(() -> redis.opsForValue().set(JTI_KEY_PREFIX + jti, "1", ttl));
    }

    private void afterCommit(Runnable write) {
        Runnable safe = () -> {
            try {
                write.run();
            } catch (RuntimeException e) {
                log.error("Không ghi được danh sách chặn token lên Redis: {}", e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    safe.run();
                }
            });
        } else {
            safe.run();
        }
    }
}
