package com.omni.common.security;

import com.omni.common.api.CommonErrorCode;
import com.omni.common.api.ErrorResponse;
import com.omni.common.web.CorrelationId;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Lỗi phân quyền ném ra BÊN TRONG controller (vd. @PreAuthorize) — nếu không bắt ở đây,
 * GlobalExceptionHandler sẽ coi là lỗi 500. Tách riêng vì notification không có Spring Security.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SecurityExceptionAdvice {

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(AccessDeniedException ex) {
        return ResponseEntity.status(CommonErrorCode.ACCESS_DENIED.status())
                .body(ErrorResponse.of(CommonErrorCode.ACCESS_DENIED, null, null, CorrelationId.current()));
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ErrorResponse> handleAuthentication(AuthenticationException ex) {
        return ResponseEntity.status(CommonErrorCode.AUTHENTICATION_REQUIRED.status())
                .body(ErrorResponse.of(CommonErrorCode.AUTHENTICATION_REQUIRED, null, null, CorrelationId.current()));
    }
}
