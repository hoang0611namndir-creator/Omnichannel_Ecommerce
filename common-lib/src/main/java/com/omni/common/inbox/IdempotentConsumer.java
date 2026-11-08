package com.omni.common.inbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Chống xử lý trùng event (at-least-once → effectively-once) bằng bảng {@code processed_events}.
 * <p>
 * Ghi nhận eventId và chạy xử lý nghiệp vụ trong CÙNG một transaction:
 * <ul>
 *   <li>eventId đã có → bỏ qua (message gửi lại / trùng).</li>
 *   <li>Xử lý ném exception → rollback cả bản ghi processed_events → lần retry sau vẫn xử lý được.</li>
 * </ul>
 * Ví dụ trong listener:
 * <pre>
 * &#64;RabbitListener(queues = "order.payment-events")
 * public void on(EventEnvelope&lt;JsonNode&gt; event) {
 *     idempotentConsumer.runOnce(event.eventId(), "order.payment-events", () -> sagaService.handle(event));
 * }
 * </pre>
 */
public class IdempotentConsumer {

    private static final Logger log = LoggerFactory.getLogger(IdempotentConsumer.class);

    private static final String INSERT_SQL = """
            INSERT INTO processed_events (event_id, consumer) VALUES (:eventId, :consumer)
            ON CONFLICT DO NOTHING
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public IdempotentConsumer(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @param consumer tên logic của consumer (thường là tên queue) — một event có thể được
     *                 nhiều consumer khác nhau trong cùng service xử lý độc lập
     * @return true nếu đã xử lý lần này, false nếu là event trùng và đã bỏ qua
     */
    @Transactional
    public boolean runOnce(UUID eventId, String consumer, Runnable action) {
        int inserted = jdbc.update(INSERT_SQL, new MapSqlParameterSource()
                .addValue("eventId", eventId)
                .addValue("consumer", consumer));
        if (inserted == 0) {
            log.info("Bỏ qua event trùng {} cho consumer {}", eventId, consumer);
            return false;
        }
        action.run();
        return true;
    }
}
