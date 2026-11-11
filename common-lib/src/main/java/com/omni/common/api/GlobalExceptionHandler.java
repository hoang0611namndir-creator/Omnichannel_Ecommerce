package com.omni.common.api;

import com.omni.common.web.CorrelationId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.List;
import java.util.Map;

/** Chuyển mọi exception thành ErrorResponse {code, message, details?, correlationId}. */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ErrorResponse> handleBusiness(BusinessException ex) {
        return build(ex.getErrorCode(), ex.getMessage(), ex.getDetails());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex) {
        List<Map<String, String>> details = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> Map.of("field", e.getField(),
                        "message", e.getDefaultMessage() == null ? "không hợp lệ" : e.getDefaultMessage()))
                .toList();
        return build(CommonErrorCode.VALIDATION_ERROR, null, details);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ErrorResponse> handleMethodValidation(HandlerMethodValidationException ex) {
        List<String> details = ex.getAllErrors().stream()
                .map(e -> e.getDefaultMessage() == null ? "không hợp lệ" : e.getDefaultMessage())
                .toList();
        return build(CommonErrorCode.VALIDATION_ERROR, null, details);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MissingRequestHeaderException.class})
    public ResponseEntity<ErrorResponse> handleMalformed(Exception ex) {
        return build(CommonErrorCode.MALFORMED_REQUEST, null, null);
    }

    /** Tham số sai kiểu, vd. /products/abc khi cần UUID, ?sort=XYZ không thuộc enum. */
    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class,
            MissingServletRequestPartException.class, MultipartException.class})
    public ResponseEntity<ErrorResponse> handleBadParameter(Exception ex) {
        if (ex instanceof MaxUploadSizeExceededException) {
            return build(CommonErrorCode.PAYLOAD_TOO_LARGE, null, null);
        }
        String name = ex instanceof MethodArgumentTypeMismatchException m ? m.getName()
                : ex instanceof MissingServletRequestParameterException m ? m.getParameterName()
                : ex instanceof MissingServletRequestPartException m ? m.getRequestPartName() : null;
        return build(CommonErrorCode.VALIDATION_ERROR, null,
                name == null ? null : List.of(Map.of("field", name, "message", "thiếu hoặc sai định dạng")));
    }

    /** Hai người cùng sửa một bản ghi (@Version) → người sau nhận 409. */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ErrorResponse> handleOptimisticLock(OptimisticLockingFailureException ex) {
        return build(CommonErrorCode.STATE_CONFLICT, "Dữ liệu đã bị thay đổi bởi thao tác khác, vui lòng tải lại", null);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNotFound(NoResourceFoundException ex) {
        return build(CommonErrorCode.RESOURCE_NOT_FOUND, null, null);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMethod(HttpRequestMethodNotSupportedException ex) {
        return build(CommonErrorCode.METHOD_NOT_ALLOWED, null, null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex) {
        log.error("Lỗi không mong đợi", ex);
        // Không trả stack trace / message nội bộ ra ngoài
        return build(CommonErrorCode.INTERNAL_ERROR, null, null);
    }

    private ResponseEntity<ErrorResponse> build(ErrorCode code, String message, Object details) {
        return ResponseEntity.status(code.status())
                .body(ErrorResponse.of(code, message, details, CorrelationId.current()));
    }
}
