package com.omni.common.event;

import java.time.Instant;
import java.util.UUID;

/**
 * Vỏ bọc chuẩn cho mọi event trên RabbitMQ (COM-07).
 * <p>
 * Consumer đọc payload dạng {@code EventEnvelope<JsonNode>} rồi tự convert sang DTO của mình,
 * nhờ vậy producer có thể thêm field mới mà không làm hỏng consumer cũ.
 *
 * @param eventId       duy nhất toàn cục — consumer dùng để chống xử lý trùng
 * @param eventType     routing key, vd. {@code order.created} (xem {@link EventTypes})
 * @param eventVersion  phiên bản schema của payload
 * @param occurredAt    thời điểm nghiệp vụ xảy ra (UTC)
 * @param correlationId nối log xuyên suốt các service
 * @param producer      tên service phát (spring.application.name)
 */
public record EventEnvelope<T>(
        UUID eventId,
        String eventType,
        int eventVersion,
        Instant occurredAt,
        String correlationId,
        String producer,
        T payload) {
}
