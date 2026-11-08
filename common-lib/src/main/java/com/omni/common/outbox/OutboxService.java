package com.omni.common.outbox;

import com.omni.common.web.CorrelationId;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

/**
 * Ghi event vào bảng {@code outbox_events} TRONG CÙNG transaction với thay đổi nghiệp vụ.
 * <p>
 * Ví dụ trong OrderService:
 * <pre>
 * &#64;Transactional
 * public Order create(...) {
 *     orderRepository.save(order);
 *     outboxService.append("Order", order.getId(), EventTypes.ORDER_CREATED, new OrderCreatedPayload(...));
 * }
 * </pre>
 * Nếu transaction rollback thì event cũng biến mất → không bao giờ phát event cho dữ liệu không tồn tại.
 * {@link OutboxPublisher} sẽ đọc và đẩy lên RabbitMQ sau.
 */
public class OutboxService {

    private static final String INSERT_SQL = """
            INSERT INTO outbox_events
                (id, aggregate_type, aggregate_id, event_type, event_version, payload, correlation_id)
            VALUES
                (:id, :aggregateType, :aggregateId, :eventType, :eventVersion, CAST(:payload AS jsonb), :correlationId)
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public OutboxService(NamedParameterJdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public UUID append(String aggregateType, Object aggregateId, String eventType, Object payload) {
        return append(aggregateType, aggregateId, eventType, 1, payload);
    }

    /**
     * @return eventId — cũng là {@code eventId} trong EventEnvelope gửi đi
     * @throws org.springframework.transaction.IllegalTransactionStateException nếu gọi ngoài transaction
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID append(String aggregateType, Object aggregateId, String eventType, int eventVersion, Object payload) {
        UUID eventId = UUID.randomUUID();
        jdbc.update(INSERT_SQL, new MapSqlParameterSource()
                .addValue("id", eventId)
                .addValue("aggregateType", aggregateType)
                .addValue("aggregateId", String.valueOf(aggregateId))
                .addValue("eventType", eventType)
                .addValue("eventVersion", eventVersion)
                .addValue("payload", objectMapper.writeValueAsString(payload))
                .addValue("correlationId", CorrelationId.current()));
        return eventId;
    }
}
