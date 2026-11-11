package com.omni.order.repository;

import com.omni.common.web.CorrelationId;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.omni.common.api.PageResponse;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * saga_instances (FR-SAGA-001): theo dõi Saga PLACE_ORDER của từng đơn.
 * <pre>
 * STARTED (đã giữ kho, chờ thanh toán)
 *   ├─ payment.succeeded → COMPLETED   (commit kho, CONFIRMED)
 *   └─ payment.failed / hết hạn / khách hủy → COMPENSATED (bù: nhả kho, CANCELLED)
 * </pre>
 * Mỗi bước được nối vào cột steps (JSONB) để xem lại lịch sử.
 */
@Repository
public class SagaRepository {

    public static final String PLACE_ORDER = "PLACE_ORDER";

    private final NamedParameterJdbcTemplate jdbc;

    public SagaRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void start(UUID orderId, String firstStep) {
        String cid = CorrelationId.current();
        jdbc.update("""
                INSERT INTO saga_instances (saga_type, order_id, state, current_step, steps, correlation_id)
                VALUES (:type, :orderId, 'STARTED', :step,
                        jsonb_build_array(jsonb_build_object('step', 'RESERVE_STOCK', 'status', 'DONE', 'at', now()),
                                          jsonb_build_object('step', CAST(:step AS text), 'status', 'WAITING', 'at', now())),
                        :cid)
                """, new MapSqlParameterSource()
                .addValue("type", PLACE_ORDER)
                .addValue("orderId", orderId)
                .addValue("step", firstStep)
                .addValue("cid", cid == null ? UUID.randomUUID().toString() : cid));
    }

    /**
     * Chuyển saga đang chạy (hoặc đang chờ người xử lý) của đơn sang trạng thái kết thúc + ghi bước.
     * Không có saga phù hợp thì bỏ qua.
     */
    public void finish(UUID orderId, String state, String step, String detail) {
        jdbc.update("""
                UPDATE saga_instances
                SET state = :state, current_step = :step, updated_at = now(), version = version + 1,
                    last_error = CASE WHEN CAST(:state AS text) = 'COMPLETED' THEN NULL ELSE CAST(:detail AS text) END,
                    steps = steps || jsonb_build_array(jsonb_build_object('step', CAST(:step AS text), 'status', 'DONE',
                                                                          'detail', CAST(:detail AS text), 'at', now()))
                WHERE order_id = :orderId AND saga_type = :type
                  AND state IN ('STARTED','IN_PROGRESS','COMPENSATING','MANUAL_INTERVENTION')
                """, new MapSqlParameterSource()
                .addValue("orderId", orderId)
                .addValue("type", PLACE_ORDER)
                .addValue("state", state)
                .addValue("step", step)
                .addValue("detail", detail));
    }

    public record SagaView(UUID id, UUID orderId, String orderCode, String orderStatus, String state,
                           String currentStep, String steps, String lastError, String correlationId,
                           Instant createdAt, Instant updatedAt) {
    }

    /** Màn hình vận hành (FR-SAGA-010): lọc theo state, saga lỗi/chờ xử lý lên đầu. */
    public PageResponse<SagaView> list(String state, UUID orderId, int page, int size) {
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("limit", size).addValue("offset", (long) page * size);
        List<String> where = new ArrayList<>();
        if (state != null) {
            where.add("s.state = :state");
            p.addValue("state", state);
        }
        if (orderId != null) {
            where.add("s.order_id = :orderId");
            p.addValue("orderId", orderId);
        }
        String sql = """
                SELECT s.id, s.order_id, o.order_code, o.status AS order_status, s.state, s.current_step,
                       s.steps::text AS steps, s.last_error, s.correlation_id, s.created_at, s.updated_at,
                       count(*) OVER () AS total
                FROM saga_instances s JOIN orders o ON o.id = s.order_id
                %s
                ORDER BY CASE s.state WHEN 'MANUAL_INTERVENTION' THEN 0 WHEN 'FAILED' THEN 1 ELSE 2 END,
                         s.updated_at DESC, s.id
                LIMIT :limit OFFSET :offset
                """.formatted(where.isEmpty() ? "" : "WHERE " + String.join(" AND ", where));
        long[] total = {0};
        List<SagaView> items = jdbc.query(sql, p, (rs, i) -> {
            total[0] = rs.getLong("total");
            return new SagaView(rs.getObject("id", UUID.class), rs.getObject("order_id", UUID.class),
                    rs.getString("order_code"), rs.getString("order_status"), rs.getString("state"),
                    rs.getString("current_step"), rs.getString("steps"), rs.getString("last_error"),
                    rs.getString("correlation_id"), rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                    rs.getObject("updated_at", OffsetDateTime.class).toInstant());
        });
        return PageResponse.of(items, page, size, total[0]);
    }

    public Optional<String> stateOf(UUID orderId) {
        return jdbc.query("""
                SELECT state FROM saga_instances WHERE order_id = :orderId AND saga_type = :type
                ORDER BY created_at DESC LIMIT 1
                """, Map.of("orderId", orderId, "type", PLACE_ORDER), (rs, i) -> rs.getString(1))
                .stream().findFirst();
    }
}
