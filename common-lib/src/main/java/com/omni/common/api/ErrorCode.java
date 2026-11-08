package com.omni.common.api;

import org.springframework.http.HttpStatus;

/**
 * Mã lỗi nghiệp vụ. Mỗi service có thể tự định nghĩa enum riêng implement interface này
 * (vd. OrderErrorCode.OUT_OF_STOCK); GlobalExceptionHandler dùng {@link #status()} làm HTTP status.
 */
public interface ErrorCode {
    String code();

    HttpStatus status();

    String defaultMessage();
}
