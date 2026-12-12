package com.omni.identity.service;


import com.omni.identity.entity.User;
import com.omni.identity.repository.UserRepository;
import com.omni.identity.repository.UserRoleRepository;
import com.omni.common.api.BusinessException;
import com.omni.common.api.PageResponse;
import com.omni.common.security.Roles;
import com.omni.identity.exception.IdentityErrorCode;
import com.omni.common.audit.AuditLogger;
import com.omni.identity.entity.RefreshToken;
import com.omni.identity.repository.RefreshTokenRepository;
import com.omni.identity.dto.UserDtos.ChangePasswordRequest;
import com.omni.identity.dto.UserDtos.UpdateProfileRequest;
import com.omni.identity.dto.UserDtos.UserResponse;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class UserService {

    private final UserRepository users;
    private final UserRoleRepository userRoles;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder passwordEncoder;
    private final AuditLogger audit;
    private final TokenRevocationService revocation;

    public UserService(UserRepository users, UserRoleRepository userRoles, RefreshTokenRepository refreshTokens,
                       PasswordEncoder passwordEncoder, AuditLogger audit, TokenRevocationService revocation) {
        this.revocation = revocation;
        this.users = users;
        this.userRoles = userRoles;
        this.refreshTokens = refreshTokens;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public UserResponse get(UUID userId) {
        User user = load(userId);
        return UserResponse.of(user, userRoles.findRoleCodes(userId));
    }

    @Transactional
    public UserResponse updateProfile(UUID userId, UpdateProfileRequest req) {
        User user = load(userId);
        if (req.fullName() != null) {
            user.setFullName(req.fullName().trim());
        }
        if (req.phone() != null && !req.phone().equals(user.getPhone())) {
            if (users.existsByPhoneAndDeletedAtIsNull(req.phone())) {
                throw new BusinessException(IdentityErrorCode.PHONE_ALREADY_EXISTS);
            }
            user.setPhone(req.phone());
        }
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(IdentityErrorCode.PHONE_ALREADY_EXISTS);
        }
        return UserResponse.of(user, userRoles.findRoleCodes(userId));
    }

    /** Đổi mật khẩu → thu hồi mọi refresh token (đăng xuất các thiết bị khác). */
    @Transactional
    public void changePassword(UUID userId, ChangePasswordRequest req, String ip) {
        User user = load(userId);
        if (!passwordEncoder.matches(req.currentPassword(), user.getPasswordHash())) {
            throw new BusinessException(IdentityErrorCode.WRONG_CURRENT_PASSWORD);
        }
        user.setPasswordHash(passwordEncoder.encode(req.newPassword()));
        refreshTokens.revokeAllOfUser(userId, RefreshToken.REASON_PASSWORD_CHANGED, Instant.now());
        revocation.revokeAllAccessTokens(userId);
        audit.log(userId, "PASSWORD_CHANGED", "User", userId, null, null, ip);
    }

    // ------------------------------------------------------------------ ADMIN

    @Transactional(readOnly = true)
    public PageResponse<UserResponse> search(String q, int page, int size) {
        Page<User> result = users.search(q == null ? "" : q.trim(),
                PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt")));
        Map<UUID, Set<String>> roles = userRoles.findRoleCodes(result.map(User::getId).getContent());
        List<UserResponse> items = result.getContent().stream()
                .map(u -> UserResponse.of(u, roles.getOrDefault(u.getId(), Set.of())))
                .toList();
        return PageResponse.of(items, page, size, result.getTotalElements());
    }

    /** Thay toàn bộ vai trò của user (chỉ ADMIN), có audit trước/sau. */
    @Transactional
    public UserResponse assignRoles(UUID adminId, UUID userId, Set<String> requested, String ip) {
        User user = load(userId);
        Set<String> codes = requested.stream().map(String::trim).map(String::toUpperCase)
                .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));
        Map<String, Short> roleIds = userRoles.findRoleIds(codes);
        if (roleIds.size() != codes.size()) {
            List<String> unknown = codes.stream().filter(c -> !roleIds.containsKey(c)).toList();
            throw new BusinessException(IdentityErrorCode.ROLE_NOT_FOUND, null, unknown);
        }
        if (Objects.equals(adminId, userId) && !codes.contains(Roles.ADMIN)) {
            throw new BusinessException(IdentityErrorCode.CANNOT_REMOVE_OWN_ADMIN);
        }

        Set<String> before = userRoles.findRoleCodes(userId);
        userRoles.removeAllExcept(userId, new ArrayList<>(roleIds.values()));
        roleIds.values().forEach(roleId -> userRoles.assign(userId, roleId, adminId));
        Set<String> after = userRoles.findRoleCodes(userId);

        audit.log(adminId, "ROLE_ASSIGNED", "User", userId,
                Map.of("roles", before), Map.of("roles", after), ip);
        if (!before.equals(after)) {
            // Token cũ mang vai trò cũ → chặn ngay; user refresh/đăng nhập lại để nhận token có vai trò mới
            revocation.revokeAllAccessTokens(userId);
        }
        return UserResponse.of(user, after);
    }

    private User load(UUID userId) {
        return users.findByIdAndDeletedAtIsNull(userId)
                .orElseThrow(() -> new BusinessException(IdentityErrorCode.USER_NOT_FOUND));
    }

    /** Thu hồi mọi refresh token của user (tự làm hoặc ADMIN làm), có audit. Trả số phiên bị thu hồi. */
    @Transactional
    public int revokeSessions(UUID actorId, UUID userId, String ip) {
        load(userId);
        String reason = actorId.equals(userId) ? RefreshToken.REASON_REVOKE_ALL : RefreshToken.REASON_ADMIN;
        int revoked = refreshTokens.revokeAllOfUser(userId, reason, Instant.now());
        revocation.revokeAllAccessTokens(userId); // chặn luôn access token đang dùng (không chờ hết hạn)
        audit.log(actorId, "SESSIONS_REVOKED", "User", userId, null, Map.of("revoked", revoked, "reason", reason), ip);
        return revoked;
    }
}
