package com.omni.payment.repository;


import com.omni.payment.entity.PaymentStatus;
import com.omni.common.web.CorrelationId;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** payment_status_history — bảng chỉ-thêm (FR-PAY-019). */
@Repository
public class PaymentJournal {

    public enum Source { WEBHOOK, SYSTEM, STAFF, EXPIRY_JOB }

    public record Entry(String fromStatus, String toStatus, String source, String referenceId, Instant at) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public PaymentJournal(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void record(UUID paymentId, PaymentStatus from, PaymentStatus to, Source source, String referenceId) {
        jdbc.update("""
                INSERT INTO payment_status_history (payment_id, from_status, to_status, source, reference_id, correlation_id)
                VALUES (:paymentId, :from, :to, :source, :ref, :cid)
                """, new MapSqlParameterSource()
                .addValue("paymentId", paymentId)
                .addValue("from", from == null ? null : from.name())
                .addValue("to", to.name())
                .addValue("source", source.name())
                .addValue("ref", referenceId)
                .addValue("cid", CorrelationId.current()));
    }

    public List<Entry> find(UUID paymentId) {
        return jdbc.query("""
                SELECT from_status, to_status, source, reference_id, created_at FROM payment_status_history
                WHERE payment_id = :id ORDER BY created_at
                """, Map.of("id", paymentId), (rs, i) -> new Entry(rs.getString("from_status"),
                rs.getString("to_status"), rs.getString("source"), rs.getString("reference_id"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant()));
    }
}
