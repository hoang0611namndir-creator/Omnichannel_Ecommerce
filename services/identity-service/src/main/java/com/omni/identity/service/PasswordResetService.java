package com.omni.identity.service;

import com.omni.common.api.BusinessException;
import com.omni.common.audit.AuditLogger;
import com.omni.common.event.EventTypes;
import com.omni.common.outbox.OutboxService;
import com.omni.identity.entity.RefreshToken;
import com.omni.identity.entity.User;
import com.omni.identity.entity.UserStatus;
import com.omni.identity.exception.IdentityErrorCode;
import com.omni.identity.repository.OneTimeTokenRepository;
import com.omni.identity.repository.OneTimeTokenRepository.OneTimeToken;
import com.omni.identity.repository.RefreshTokenRepository;
import com.omni.identity.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * FR-IAM-013: quên / đặt lại mật khẩu bằng token có thời hạn, dùng một lần.
 * <ol>
 *   <li>{@code forgot}: luôn trả 202 dù email có tồn tại hay không (không cho dò email). Nếu có: sinh token
 *       256 bit, DB lưu SHA-256, vô hiệu các link cũ, ghi outbox {@code user.password-reset-requested}
 *       → Notification gửi email chứa link.</li>
 *   <li>{@code reset}: token đúng + chưa dùng + chưa hết hạn → đổi mật khẩu, đánh dấu đã dùng, mở khóa đăng nhập,
 *       thu hồi MỌI refresh token (đăng xuất mọi thiết bị).</li>
 * </ol>
 */
@Service
public class PasswordResetService {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);

    private final UserRepository users;
    private final OneTimeTokenRepository tokens;
    private final RefreshTokenRepository refreshTokens;
    private final TokenService tokenService;
    private final PasswordEncoder passwordEncoder;
    private final OutboxService outbox;
    private final AuditLogger audit;
    private final TokenRevocationService revocation;
    private final Duration ttl;
    private final String resetUrl;

    public PasswordResetService(UserRepository users, OneTimeTokenRepository tokens,
                                RefreshTokenRepository refreshTokens, TokenService tokenService,
                                PasswordEncoder passwordEncoder, OutboxService outbox, AuditLogger audit,
                                TokenRevocationService revocation,
                                @Value("${omni.identity.reset-password.ttl:30m}") Duration ttl,
                                @Value("${omni.identity.reset-password.url}") String resetUrl) {
        this.users = users;
        this.tokens = tokens;
        this.refreshTokens = refreshTokens;
        this.tokenService = tokenService;
        this.passwordEncoder = passwordEncoder;
        this.outbox = outbox;
        this.audit = audit;
        this.revocation = revocation;
        this.ttl = ttl;
        this.resetUrl = resetUrl;
    }

    @Transactional
    public void forgot(String email, String ip) {
        User user = users.findByEmailAndDeletedAtIsNull(User.normalizeEmail(email)).orElse(null);
        if (user == null || user.getStatus() == UserStatus.DISABLED) {
            log.info("Yêu cầu quên mật khẩu cho email không hợp lệ — không làm gì (vẫn trả 202)");
            return;
        }
        Instant expiresAt = Instant.now().plus(ttl);
        String token = tokenService.newRefreshTokenValue(); // 256 bit ngẫu nhiên, base64url
        tokens.invalidateUnused(user.getId(), OneTimeTokenRepository.RESET_PASSWORD);
        tokens.insert(user.getId(), OneTimeTokenRepository.RESET_PASSWORD, tokenService.hash(token), expiresAt);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", user.getId());
        payload.put("email", user.getEmail());
        payload.put("fullName", user.getFullName());
        payload.put("resetUrl", resetUrl + (resetUrl.contains("?") ? "&" : "?") + "token=" + token);
        payload.put("expiresAt", expiresAt.toString());
        outbox.append("User", user.getId(), EventTypes.PASSWORD_RESET_REQUESTED, payload);
        audit.log(user.getId(), "PASSWORD_RESET_REQUESTED", "User", user.getId(), null, null, ip);
    }

    /** noRollbackFor: không cần — lỗi token không thay đổi gì. */
    @Transactional
    public void reset(String token, String newPassword, String ip) {
        Instant now = Instant.now();
        OneTimeToken t = tokens.lockByHash(tokenService.hash(token), OneTimeTokenRepository.RESET_PASSWORD)
                .filter(x -> x.usedAt() == null && x.expiresAt().isAfter(now))
                .orElseThrow(() -> new BusinessException(IdentityErrorCode.INVALID_RESET_TOKEN));
        User user = users.findByIdAndDeletedAtIsNull(t.userId())
                .filter(u -> u.getStatus() != UserStatus.DISABLED)
                .orElseThrow(() -> new BusinessException(IdentityErrorCode.INVALID_RESET_TOKEN));

        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setFailedLoginCount(0);
        user.setLockedUntil(null);
        users.saveAndFlush(user);
        tokens.markUsed(t.id());
        int revoked = refreshTokens.revokeAllOfUser(user.getId(), RefreshToken.REASON_PASSWORD_RESET, now);
        revocation.revokeAllAccessTokens(user.getId());
        audit.log(user.getId(), "PASSWORD_RESET", "User", user.getId(), null,
                Map.of("revokedSessions", revoked), ip);
    }
}
