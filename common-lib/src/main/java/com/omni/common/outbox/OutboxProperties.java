package com.omni.common.outbox;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Cấu hình Transactional Outbox ({@code omni.outbox.*}).
 *
 * @param enabled        bật outbox cho service (cần bảng outbox_events)
 * @param pollIntervalMs chu kỳ quét bảng outbox
 * @param batchSize      số event tối đa mỗi lần quét
 * @param maxAttempts    quá số lần này thì đánh dấu FAILED, không thử nữa
 */
@ConfigurationProperties(prefix = "omni.outbox")
public record OutboxProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("1000") long pollIntervalMs,
        @DefaultValue("50") int batchSize,
        @DefaultValue("10") int maxAttempts) {
}
