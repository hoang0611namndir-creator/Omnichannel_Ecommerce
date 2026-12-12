package com.omni.identity.service;


import com.omni.identity.entity.RefreshToken;
import com.omni.identity.repository.RefreshTokenRepository;
import com.omni.common.api.BusinessException;
import com.omni.common.event.EventTypes;
import com.omni.common.outbox.OutboxService;
import com.omni.common.security.Roles;
import com.omni.identity.exception.IdentityErrorCode;
import com.omni.common.audit.AuditLogger;
import com.omni.identity.dto.AuthDtos.LoginRequest;
import com.omni.identity.dto.AuthDtos.RegisterRequest;
import com.omni.identity.dto.AuthDtos.TokenResponse;
import com.omni.identity.entity.User;
import com.omni.identity.dto.UserDtos.UserResponse;
import com.omni.identity.repository.UserRepository;
import com.omni.identity.repository.UserRoleRepository;
import com.omni.identity.entity.UserStatus;
import com.omni.identity.util.ClientInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    /** FR-IAM-009: sai 5 lần liên tiếp → khóa 15 phút. */
    static final int MAX_FAILED_LOGINS = 5;
    static final Duration LOCK_DURATION = Duration.ofMinutes(15);

    private final UserRepository users;
    private final UserRoleRepository userRoles;
    private final RefreshTokenRepository refreshTokens;
    private final TokenService tokenService;
    private final PasswordEncoder passwordEncoder;
    private final OutboxService outbox;
    private final AuditLogger audit;
    private final TokenRevocationService revocation;
    /** Hash giả để so khi email không tồn tại → thời gian phản hồi như nhau, không dò được email. */
    private final String dummyHash;

    public AuthService(UserRepository users, UserRoleRepository userRoles, RefreshTokenRepository refreshTokens,
                       TokenService tokenService, PasswordEncoder passwordEncoder, OutboxService outbox,
                       AuditLogger audit, TokenRevocationService revocation) {
        this.revocation = revocation;
        this.users = users;
        this.userRoles = userRoles;
        this.refreshTokens = refreshTokens;
        this.tokenService = tokenService;
        this.passwordEncoder = passwordEncoder;
        this.outbox = outbox;
        this.audit = audit;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    // ------------------------------------------------------------------ đăng ký

    @Transactional
    public UserResponse register(RegisterRequest req, ClientInfo client) {
        String email = User.normalizeEmail(req.email());
        String phone = blankToNull(req.phone());
        if (users.existsByEmailAndDeletedAtIsNull(email)) {
            throw new BusinessException(IdentityErrorCode.EMAIL_ALREADY_EXISTS);
        }
        if (phone != null && users.existsByPhoneAndDeletedAtIsNull(phone)) {
            throw new BusinessException(IdentityErrorCode.PHONE_ALREADY_EXISTS);
        }

        User user = new User();
        user.setEmail(email);
        user.setPhone(phone);
        user.setFullName(req.fullName().trim());
        user.setPasswordHash(passwordEncoder.encode(req.password()));
        // Chưa làm xác minh email (one_time_tokens) → kích hoạt luôn. Xem CLAUDE.md.
        user.setStatus(UserStatus.ACTIVE);
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            // 2 request đăng ký cùng email chạy song song: unique index chặn ở DB
            throw new BusinessException(IdentityErrorCode.EMAIL_ALREADY_EXISTS);
        }

        Map<String, Short> roleIds = userRoles.findRoleIds(Set.of(Roles.CUSTOMER));
        userRoles.assign(user.getId(), roleIds.get(Roles.CUSTOMER), null);

        outbox.append("User", user.getId(), EventTypes.USER_REGISTERED, Map.of(
                "userId", user.getId(),
                "email", user.getEmail(),
                "fullName", user.getFullName(),
                "phone", phone == null ? "" : phone));
        audit.log(user.getId(), "USER_REGISTERED", "User", user.getId(), null,
                Map.of("email", email), client.ipAddress());
        return UserResponse.of(user, Set.of(Roles.CUSTOMER));
    }

    // ------------------------------------------------------------------ đăng nhập

    /** noRollbackFor: lần đăng nhập sai vẫn phải lưu failed_login_count. */
    @Transactional(noRollbackFor = BusinessException.class)
    public TokenResponse login(LoginRequest req, ClientInfo client) {
        Instant now = Instant.now();
        User user = users.findByEmailAndDeletedAtIsNull(User.normalizeEmail(req.email())).orElse(null);
        if (user == null) {
            passwordEncoder.matches(req.password(), dummyHash);
            throw new BusinessException(IdentityErrorCode.INVALID_CREDENTIALS);
        }
        if (user.getStatus() == UserStatus.DISABLED) {
            throw new BusinessException(IdentityErrorCode.ACCOUNT_DISABLED);
        }
        if (user.getStatus() == UserStatus.LOCKED || user.isLockedAt(now)) {
            throw new BusinessException(IdentityErrorCode.ACCOUNT_LOCKED);
        }
        if (!passwordEncoder.matches(req.password(), user.getPasswordHash())) {
            int failed = user.getFailedLoginCount() + 1;
            if (failed >= MAX_FAILED_LOGINS) {
                user.setFailedLoginCount(0);
                user.setLockedUntil(now.plus(LOCK_DURATION));
                audit.log(null, "ACCOUNT_LOCKED", "User", user.getId(), null,
                        Map.of("lockedUntil", user.getLockedUntil().toString()), client.ipAddress());
                log.warn("Khóa tài khoản {} đến {} do sai mật khẩu {} lần", user.getId(), user.getLockedUntil(), failed);
            } else {
                user.setFailedLoginCount(failed);
            }
            throw new BusinessException(IdentityErrorCode.INVALID_CREDENTIALS);
        }

        user.setFailedLoginCount(0);
        user.setLockedUntil(null);
        user.setLastLoginAt(now);
        return issueTokens(user, UUID.randomUUID(), client, now);
    }

    // ------------------------------------------------------------------ refresh (xoay vòng)

    /** noRollbackFor: khi phát hiện dùng lại token, việc thu hồi cả family phải được commit. */
    @Transactional(noRollbackFor = BusinessException.class)
    public TokenResponse refresh(String refreshTokenValue, ClientInfo client) {
        Instant now = Instant.now();
        RefreshToken current = refreshTokens.findByHashForUpdate(tokenService.hash(refreshTokenValue))
                .orElseThrow(() -> new BusinessException(IdentityErrorCode.INVALID_REFRESH_TOKEN));

        if (current.isRevoked()) {
            if (RefreshToken.REASON_ROTATED.equals(current.getRevokedReason())) {
                int revoked = refreshTokens.revokeFamily(current.getFamilyId(),
                        RefreshToken.REASON_REUSE_DETECTED, now);
                revocation.revokeAllAccessTokens(current.getUserId()); // nghi bị đánh cắp → chặn cả access token
                audit.log(null, "REFRESH_TOKEN_REUSE_DETECTED", "User", current.getUserId(), null,
                        Map.of("familyId", current.getFamilyId().toString(), "revoked", revoked),
                        client.ipAddress());
                log.warn("Refresh token bị dùng lại, thu hồi family {} của user {}",
                        current.getFamilyId(), current.getUserId());
                throw new BusinessException(IdentityErrorCode.REFRESH_TOKEN_REUSED);
            }
            throw new BusinessException(IdentityErrorCode.INVALID_REFRESH_TOKEN);
        }
        if (current.isExpiredAt(now)) {
            throw new BusinessException(IdentityErrorCode.INVALID_REFRESH_TOKEN);
        }

        User user = users.findByIdAndDeletedAtIsNull(current.getUserId())
                .orElseThrow(() -> new BusinessException(IdentityErrorCode.INVALID_REFRESH_TOKEN));
        if (user.getStatus() != UserStatus.ACTIVE && user.getStatus() != UserStatus.PENDING_VERIFICATION) {
            refreshTokens.revokeFamily(current.getFamilyId(), RefreshToken.REASON_ADMIN, now);
            revocation.revokeAllAccessTokens(user.getId());
            throw new BusinessException(IdentityErrorCode.ACCOUNT_DISABLED);
        }

        TokenResponse response = issueTokens(user, current.getFamilyId(), client, now);
        RefreshToken next = refreshTokens.findByTokenHash(tokenService.hash(response.refreshToken())).orElseThrow();
        current.revoke(RefreshToken.REASON_ROTATED, now);
        current.setReplacedById(next.getId());
        return response;
    }

    // ------------------------------------------------------------------ đăng xuất

    /**
     * Idempotent: token không tồn tại / đã thu hồi vẫn trả thành công.
     * Nếu request kèm access token (Bearer) thì chặn luôn token đó trên Gateway — đăng xuất có hiệu lực ngay.
     */
    @Transactional
    public void logout(String refreshTokenValue, String accessTokenJti, Instant accessTokenExpiresAt) {
        refreshTokens.findByHashForUpdate(tokenService.hash(refreshTokenValue))
                .filter(t -> !t.isRevoked())
                .ifPresent(t -> t.revoke(RefreshToken.REASON_LOGOUT, Instant.now()));
        revocation.revokeAccessToken(accessTokenJti, accessTokenExpiresAt);
    }

    // ------------------------------------------------------------------ nội bộ

    private TokenResponse issueTokens(User user, UUID familyId, ClientInfo client, Instant now) {
        Set<String> roles = userRoles.findRoleCodes(user.getId());
        String accessToken = tokenService.issueAccessToken(user, roles, now);

        String refreshValue = tokenService.newRefreshTokenValue();
        RefreshToken refresh = new RefreshToken();
        refresh.setUserId(user.getId());
        refresh.setTokenHash(tokenService.hash(refreshValue));
        refresh.setFamilyId(familyId);
        refresh.setExpiresAt(tokenService.refreshExpiry(now));
        refresh.setIpAddress(client.ipAddress());
        refresh.setUserAgent(client.userAgent());
        refreshTokens.saveAndFlush(refresh);

        return new TokenResponse(accessToken, refreshValue, "Bearer", tokenService.accessTtlSeconds(),
                UserResponse.of(user, roles));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
