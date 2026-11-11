package com.omni.gateway.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;

import java.net.ConnectException;
import java.util.concurrent.TimeoutException;

/**
 * Chuyển lỗi tại Gateway (không có route, service chết, quá thời gian...) sang format chung.
 * Lỗi do service phía sau trả về (4xx/5xx có body) KHÔNG đi qua đây — được chuyển nguyên cho client.
 */
@Component
@Order(-2) // chạy trước DefaultErrorWebExceptionHandler của Spring Boot
public class GatewayErrorHandler implements WebExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GatewayErrorHandler.class);

    private final ErrorResponseWriter writer;

    public GatewayErrorHandler(ErrorResponseWriter writer) {
        this.writer = writer;
    }

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        String path = exchange.getRequest().getPath().value();
        String correlationId = CorrelationIdWebFilter.of(exchange);

        if (hasCause(ex, ConnectException.class)) {
            log.warn("[{}] Không kết nối được service cho {}: {}", correlationId, path, ex.getMessage());
            return writer.write(exchange, HttpStatus.SERVICE_UNAVAILABLE, "UPSTREAM_UNAVAILABLE",
                    "Dịch vụ tạm thời không khả dụng");
        }
        if (hasCause(ex, TimeoutException.class)) {
            log.warn("[{}] Quá thời gian chờ service cho {}", correlationId, path);
            return writer.write(exchange, HttpStatus.GATEWAY_TIMEOUT, "UPSTREAM_TIMEOUT",
                    "Dịch vụ phản hồi quá chậm");
        }
        if (ex instanceof ResponseStatusException rse) {
            return writeStatus(exchange, rse.getStatusCode());
        }
        log.error("[{}] Lỗi không mong đợi tại Gateway cho {}", correlationId, path, ex);
        return writer.write(exchange, HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Lỗi hệ thống");
    }

    private Mono<Void> writeStatus(ServerWebExchange exchange, HttpStatusCode statusCode) {
        HttpStatus status = HttpStatus.resolve(statusCode.value());
        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        return switch (status) {
            case NOT_FOUND -> writer.write(exchange, status, "RESOURCE_NOT_FOUND", "Không tìm thấy tài nguyên");
            case METHOD_NOT_ALLOWED -> writer.write(exchange, status, "METHOD_NOT_ALLOWED",
                    "Phương thức không được hỗ trợ");
            case SERVICE_UNAVAILABLE, BAD_GATEWAY -> writer.write(exchange, HttpStatus.SERVICE_UNAVAILABLE,
                    "UPSTREAM_UNAVAILABLE", "Dịch vụ tạm thời không khả dụng");
            case GATEWAY_TIMEOUT -> writer.write(exchange, status, "UPSTREAM_TIMEOUT", "Dịch vụ phản hồi quá chậm");
            default -> status.is4xxClientError()
                    ? writer.write(exchange, status, "MALFORMED_REQUEST", "Request không hợp lệ")
                    : writer.write(exchange, HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Lỗi hệ thống");
        };
    }

    private static boolean hasCause(Throwable ex, Class<? extends Throwable> type) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (type.isInstance(t)) {
                return true;
            }
        }
        return false;
    }
}
