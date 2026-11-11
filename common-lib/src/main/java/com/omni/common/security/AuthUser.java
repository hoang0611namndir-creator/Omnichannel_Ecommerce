package com.omni.common.security;

import com.omni.common.api.BusinessException;
import com.omni.common.api.CommonErrorCode;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Người dùng đang gọi API, lấy từ JWT đã xác thực.
 * <pre>
 * UUID customerId = AuthUser.current().id();
 * </pre>
 */
public record AuthUser(UUID id, String email, Set<String> roles) {

    public static final String CLAIM_EMAIL = "email";
    public static final String CLAIM_ROLES = "roles";

    /** @throws BusinessException UNAUTHORIZED nếu request không có JWT hợp lệ */
    public static AuthUser current() {
        return currentOptional().orElseThrow(() -> new BusinessException(CommonErrorCode.AUTHENTICATION_REQUIRED));
    }

    /** Rỗng với khách vãng lai (không gửi JWT). */
    public static Optional<AuthUser> currentOptional() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken token) {
            return Optional.of(fromJwt(token.getToken()));
        }
        return Optional.empty();
    }

    public static AuthUser fromJwt(Jwt jwt) {
        List<String> roles = jwt.getClaimAsStringList(CLAIM_ROLES);
        return new AuthUser(UUID.fromString(jwt.getSubject()), jwt.getClaimAsString(CLAIM_EMAIL),
                roles == null ? Set.of() : Set.copyOf(roles));
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }
}
