package com.omni.common.outbox;

import com.omni.common.event.EventEnvelope;
import com.omni.common.messaging.Messaging;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageBuilderSupport;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Định kỳ quét {@code outbox_events} (status = PENDING) và đẩy lên exchange {@code ecommerce.events}.
 * <ul>
 *   <li>{@code FOR UPDATE SKIP LOCKED}: chạy nhiều instance cùng lúc không gửi trùng một batch.</li>
 *   <li>Publisher confirm: chỉ đánh dấu PUBLISHED khi broker đã xác nhận nhận message.</li>
 *   <li>Vẫn có thể gửi trùng (vd. crash sau confirm, trước commit) → consumer BẮT BUỘC idempotent
 *       (xem {@link com.omni.common.inbox.IdempotentConsumer}). Đây là at-least-once delivery.</li>
 * </ul>
 * Yêu cầu: {@code spring.rabbitmq.publisher-confirm-type: correlated} (hoặc simple).
 */
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private static final String SELECT_PENDING = """
            SELECT id, event_type, event_version, payload::text AS payload, correlation_id, attempts, created_at
            FROM outbox_events
            WHERE status = 'PENDING'
            ORDER BY created_at
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """;
    private static final String MARK_PUBLISHED = """
            UPDATE outbox_events SET status = 'PUBLISHED', published_at = now(), attempts = attempts + 1, last_error = NULL
            WHERE id = :id
            """;
    private static final String MARK_FAILED_ATTEMPT = """
            UPDATE outbox_events SET attempts = attempts + 1, last_error = :error,
                   status = CASE WHEN attempts + 1 >= :maxAttempts THEN 'FAILED' ELSE 'PENDING' END
            WHERE id = :id
            """;
    private static final long CONFIRM_TIMEOUT_MS = 5_000;

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final OutboxProperties props;
    private final String producer;

    public OutboxPublisher(NamedParameterJdbcTemplate jdbc, TransactionTemplate tx, RabbitTemplate rabbitTemplate,
                           ObjectMapper objectMapper, OutboxProperties props, String producer) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.props = props;
        this.producer = producer;
    }

    @Scheduled(fixedDelayString = "${omni.outbox.poll-interval-ms:1000}")
    public void publishPending() {
        try {
            tx.executeWithoutResult(status -> publishBatch());
        } catch (RuntimeException ex) {
            log.warn("Outbox: lỗi khi quét/gửi batch: {}", ex.getMessage());
        }
    }

    private void publishBatch() {
        List<OutboxRow> rows = jdbc.query(SELECT_PENDING,
                new MapSqlParameterSource("limit", props.batchSize()), ROW_MAPPER);
        for (OutboxRow row : rows) {
            try {
                send(row);
                jdbc.update(MARK_PUBLISHED, new MapSqlParameterSource("id", row.id()));
            } catch (RuntimeException ex) {
                log.warn("Outbox: gửi event {} ({}) thất bại lần {}: {}",
                        row.id(), row.eventType(), row.attempts() + 1, ex.getMessage());
                jdbc.update(MARK_FAILED_ATTEMPT, new MapSqlParameterSource()
                        .addValue("id", row.id())
                        .addValue("error", truncate(ex.toString(), 2000))
                        .addValue("maxAttempts", props.maxAttempts()));
                // Dừng batch để giữ thứ tự event; broker lỗi thì các event sau cũng sẽ lỗi
                return;
            }
        }
    }

    private void send(OutboxRow row) {
        JsonNode payload = objectMapper.readTree(row.payload());
        EventEnvelope<JsonNode> envelope = new EventEnvelope<>(row.id(), row.eventType(), row.eventVersion(),
                row.createdAt(), row.correlationId(), producer, payload);

        MessageBuilderSupport<Message> builder = MessageBuilder.withBody(objectMapper.writeValueAsBytes(envelope))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding("UTF-8")
                .setMessageId(row.id().toString())
                .setType(row.eventType())
                .setAppId(producer)
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        if (row.correlationId() != null) {
            builder.setHeader(Messaging.CORRELATION_HEADER, row.correlationId());
        }
        Message message = builder.build();

        rabbitTemplate.invoke(ops -> {
            ops.send(Messaging.EVENTS_EXCHANGE, row.eventType(), message);
            ops.waitForConfirmsOrDie(CONFIRM_TIMEOUT_MS);
            return null;
        });
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private record OutboxRow(UUID id, String eventType, int eventVersion, String payload,
                             String correlationId, int attempts, Instant createdAt) {
    }

    private static final RowMapper<OutboxRow> ROW_MAPPER = (rs, i) -> new OutboxRow(
            rs.getObject("id", UUID.class),
            rs.getString("event_type"),
            rs.getInt("event_version"),
            rs.getString("payload"),
            rs.getString("correlation_id"),
            rs.getInt("attempts"),
            rs.getObject("created_at", OffsetDateTime.class).toInstant());
}
