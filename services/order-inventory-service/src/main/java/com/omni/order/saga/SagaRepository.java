package com.omni.order.saga;

import com.omni.common.web.CorrelationId;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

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

    /** Chuyển saga đang chạy của đơn sang trạng thái kết thúc + ghi bước. Không có saga đang chạy thì bỏ qua. */
    public void finish(UUID orderId, String state, String step, String detail) {
        jdbc.update("""
                UPDATE saga_instances
                SET state = :state, current_step = :step, updated_at = now(), version = version + 1,
                    last_error = CASE WHEN CAST(:state AS text) = 'COMPLETED' THEN NULL ELSE CAST(:detail AS text) END,
                    steps = steps || jsonb_build_array(jsonb_build_object('step', CAST(:step AS text), 'status', 'DONE',
                                                                          'detail', CAST(:detail AS text), 'at', now()))
                WHERE order_id = :orderId AND saga_type = :type AND state IN ('STARTED','IN_PROGRESS','COMPENSATING')
                """, new MapSqlParameterSource()
                .addValue("orderId", orderId)
                .addValue("type", PLACE_ORDER)
                .addValue("state", state)
                .addValue("step", step)
                .addValue("detail", detail));
    }
}
