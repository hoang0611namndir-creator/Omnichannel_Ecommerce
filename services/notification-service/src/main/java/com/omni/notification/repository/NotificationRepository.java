package com.omni.notification.repository;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Bảng notification_templates, notification_logs, customer_contacts, order_contacts (JDBC). */
@Repository
public class NotificationRepository {

    public record Template(UUID id, String subject, String body) {
    }

    public record PendingMail(UUID id, UUID eventId, String recipient, String subject, String body, int attempts) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public NotificationRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Template> activeTemplate(String type, String channel) {
        return jdbc.query("""
                SELECT id, subject, body FROM notification_templates
                WHERE type = :type AND channel = :channel AND locale = 'vi' AND is_active
                """, Map.of("type", type, "channel", channel),
                (rs, i) -> new Template(rs.getObject("id", UUID.class), rs.getString("subject"), rs.getString("body")))
                .stream().findFirst();
    }

    /**
     * Ghi log trạng thái QUEUED TRƯỚC khi gửi. UNIQUE(event_id, channel) → event bị giao lại (at-least-once)
     * sẽ không chèn được dòng thứ 2 → không gửi email lần 2 (FR-NOT-007).
     * @return id dòng mới; rỗng nếu event này đã được xử lý.
     */
    public Optional<UUID> insertQueued(UUID eventId, String eventType, String channel, UUID customerId,
                                       String recipient, String masked, UUID templateId, String subject, String body) {
        List<UUID> ids = jdbc.queryForList("""
                INSERT INTO notification_logs (event_id, event_type, channel, customer_id, recipient_masked, template_id,
                                               recipient, subject, body)
                VALUES (:eventId, :eventType, :channel, :customerId, :masked, :templateId, :recipient, :subject, :body)
                ON CONFLICT (event_id, channel) DO NOTHING
                RETURNING id
                """, new MapSqlParameterSource()
                .addValue("eventId", eventId)
                .addValue("eventType", eventType)
                .addValue("channel", channel)
                .addValue("customerId", customerId)
                .addValue("masked", masked)
                .addValue("templateId", templateId)
                .addValue("recipient", recipient)
                .addValue("subject", subject)
                .addValue("body", body), UUID.class);
        return ids.stream().findFirst();
    }

    public void markSent(UUID id, String providerMessageId) {
        jdbc.update("""
                UPDATE notification_logs SET status = 'SENT', attempts = attempts + 1, sent_at = now(),
                       provider_message_id = :msgId, last_error = NULL, next_retry_at = NULL,
                       body = NULL  -- chỉ cần body để thử lại; gửi xong thì xóa (link đặt lại mật khẩu, PII)
                WHERE id = :id
                """, new MapSqlParameterSource().addValue("id", id).addValue("msgId", providerMessageId));
    }

    /** Gửi lỗi: còn lượt → QUEUED + hẹn giờ thử lại (giãn cách tăng dần); hết lượt → FAILED. */
    public void markFailed(UUID id, String error, int maxAttempts, long backoffSeconds) {
        jdbc.update("""
                UPDATE notification_logs
                SET attempts = attempts + 1, last_error = :error,
                    status = CASE WHEN attempts + 1 >= :max THEN 'FAILED' ELSE 'QUEUED' END,
                    next_retry_at = CASE WHEN attempts + 1 >= :max THEN NULL
                                         ELSE now() + make_interval(secs => :backoff * power(2, attempts)) END
                WHERE id = :id
                """, new MapSqlParameterSource().addValue("id", id).addValue("error", error)
                .addValue("max", maxAttempts).addValue("backoff", backoffSeconds));
    }

    /** Thư chờ thử lại đã đến hạn; SKIP LOCKED để nhiều instance không gửi trùng. Gọi trong transaction. */
    public List<PendingMail> lockDueRetries(int limit) {
        return jdbc.query("""
                SELECT id, event_id, recipient, subject, body, attempts FROM notification_logs
                WHERE status = 'QUEUED' AND next_retry_at IS NOT NULL AND next_retry_at <= now()
                ORDER BY next_retry_at LIMIT :limit
                FOR UPDATE SKIP LOCKED
                """, Map.of("limit", limit), (rs, i) -> new PendingMail(rs.getObject("id", UUID.class),
                rs.getObject("event_id", UUID.class), rs.getString("recipient"), rs.getString("subject"),
                rs.getString("body"), rs.getInt("attempts")));
    }

    // ---------------------------------------------------------------- read model liên hệ

    public void upsertCustomer(UUID customerId, String email, String fullName, String phone) {
        jdbc.update("""
                INSERT INTO customer_contacts (customer_id, email, full_name, phone) VALUES (:id, :email, :name, :phone)
                ON CONFLICT (customer_id) DO UPDATE
                    SET email = EXCLUDED.email, full_name = EXCLUDED.full_name, phone = EXCLUDED.phone, updated_at = now()
                """, new MapSqlParameterSource().addValue("id", customerId).addValue("email", email)
                .addValue("name", fullName).addValue("phone", phone));
    }

    public void saveOrderContact(UUID orderId, String orderCode, UUID customerId, String email) {
        jdbc.update("""
                INSERT INTO order_contacts (order_id, order_code, customer_id, email) VALUES (:id, :code, :customer, :email)
                ON CONFLICT (order_id) DO NOTHING
                """, new MapSqlParameterSource().addValue("id", orderId).addValue("code", orderCode)
                .addValue("customer", customerId).addValue("email", email));
    }

    public Optional<String> orderEmail(UUID orderId) {
        return jdbc.queryForList("SELECT email FROM order_contacts WHERE order_id = :id", Map.of("id", orderId),
                String.class).stream().findFirst();
    }

    public Optional<String> customerName(UUID customerId) {
        if (customerId == null) {
            return Optional.empty();
        }
        return jdbc.queryForList("SELECT full_name FROM customer_contacts WHERE customer_id = :id",
                Map.of("id", customerId), String.class).stream().findFirst();
    }
}
