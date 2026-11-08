package com.omni.identity.audit;

import com.omni.common.web.CorrelationId;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

/** Ghi audit_logs (bảng chỉ-thêm, trigger chặn UPDATE/DELETE) — FR-ADM-002. */
@Component
public class AuditLogger {

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public AuditLogger(NamedParameterJdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public void log(UUID actorId, String action, String targetType, Object targetId,
                    Object before, Object after, String ipAddress) {
        jdbc.update("""
                INSERT INTO audit_logs (actor_id, actor_type, action, target_type, target_id,
                                        before_data, after_data, ip_address, correlation_id)
                VALUES (:actorId, :actorType, :action, :targetType, :targetId,
                        CAST(:before AS jsonb), CAST(:after AS jsonb), :ip, :correlationId)
                """, new MapSqlParameterSource()
                .addValue("actorId", actorId)
                .addValue("actorType", actorId == null ? "SYSTEM" : "USER")
                .addValue("action", action)
                .addValue("targetType", targetType)
                .addValue("targetId", targetId == null ? null : targetId.toString())
                .addValue("before", before == null ? null : objectMapper.writeValueAsString(before))
                .addValue("after", after == null ? null : objectMapper.writeValueAsString(after))
                .addValue("ip", ipAddress)
                .addValue("correlationId", CorrelationId.current()));
    }
}
