package com.omni.common.api;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Format lỗi thống nhất toàn hệ thống: {code, message, details?, correlationId}. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponse(String code, String message, Object details, String correlationId) {

    public static ErrorResponse of(ErrorCode errorCode, String message, Object details, String correlationId) {
        return new ErrorResponse(errorCode.code(),
                message != null ? message : errorCode.defaultMessage(), details, correlationId);
    }
}
