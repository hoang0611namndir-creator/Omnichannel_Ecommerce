package com.omni.payment.repository;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** webhook_events: UNIQUE(provider, provider_event_id) — webhook gửi lại bị chặn ở DB (FR-PAY-008). */
@Repository
public class WebhookEventRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public WebhookEventRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return id dòng mới; rỗng nếu (provider, eventId) đã có → webhook trùng. */
    public Optional<UUID> insertIfNew(String provider, String providerEventId, String eventType, String payloadJson,
                                      UUID paymentId) {
        List<UUID> ids = jdbc.queryForList("""
                INSERT INTO webhook_events (provider, provider_event_id, event_type, signature_valid, payload, payment_id)
                VALUES (:provider, :eventId, :type, true, CAST(:payload AS jsonb),
                        (SELECT id FROM payments WHERE id = :paymentId))
                ON CONFLICT (provider, provider_event_id) DO NOTHING
                RETURNING id
                """, new MapSqlParameterSource()
                .addValue("provider", provider)
                .addValue("eventId", providerEventId)
                .addValue("type", eventType)
                .addValue("payload", payloadJson)
                .addValue("paymentId", paymentId), UUID.class);
        return ids.stream().findFirst();
    }

    /** status: PROCESSED | IGNORED | FAILED */
    public void finish(UUID id, String status, String error) {
        jdbc.update("""
                UPDATE webhook_events SET status = :status, error = :error, processed_at = now() WHERE id = :id
                """, new MapSqlParameterSource().addValue("id", id).addValue("status", status).addValue("error", error));
    }
}
