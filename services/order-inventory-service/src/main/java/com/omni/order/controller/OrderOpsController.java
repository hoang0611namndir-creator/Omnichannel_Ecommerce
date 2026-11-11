package com.omni.order.controller;

import com.omni.common.api.PageResponse;
import com.omni.common.audit.AuditLogger;
import com.omni.common.messaging.DeadLetterService;
import com.omni.common.messaging.DeadLetterService.DeadLetter;
import com.omni.common.messaging.DeadLetterService.QueueStats;
import com.omni.common.security.AuthUser;
import com.omni.order.dto.OrderDtos.CancelRequest;
import com.omni.order.dto.OrderDtos.OrderDetail;
import com.omni.order.messaging.PaymentEventsListener;
import com.omni.order.repository.SagaRepository;
import com.omni.order.repository.SagaRepository.SagaView;
import com.omni.order.service.OrderLifecycleService;
import com.omni.order.service.OrderQueryService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Vận hành Saga (FR-SAGA-010) — ORDER_STAFF, ADMIN. Mọi thao tác thủ công đều ghi audit.
 * <ul>
 *   <li>GET  /orders/ops/sagas?state=MANUAL_INTERVENTION — saga lỗi/kẹt lên đầu</li>
 *   <li>POST /orders/ops/sagas/{orderId}/compensate — kích hoạt bù: nhả kho, hủy đơn, hoàn tiền nếu đã thu</li>
 *   <li>GET  /orders/ops/dlq — số message trong queue + DLQ, xem 20 message lỗi đầu</li>
 *   <li>POST /orders/ops/dlq/replay — đưa message trong DLQ về lại queue để xử lý lại (consumer idempotent)</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/orders/ops")
public class OrderOpsController {

    public record DlqView(QueueStats stats, List<DeadLetter> messages) {
    }

    private final SagaRepository sagas;
    private final OrderLifecycleService lifecycle;
    private final OrderQueryService query;
    private final DeadLetterService deadLetters;
    private final AuditLogger audit;

    public OrderOpsController(SagaRepository sagas, OrderLifecycleService lifecycle, OrderQueryService query,
                              DeadLetterService deadLetters, AuditLogger audit) {
        this.sagas = sagas;
        this.lifecycle = lifecycle;
        this.query = query;
        this.deadLetters = deadLetters;
        this.audit = audit;
    }

    @GetMapping("/sagas")
    public PageResponse<SagaView> sagas(@RequestParam(required = false)
                                        @Pattern(regexp = "STARTED|IN_PROGRESS|COMPENSATING|COMPLETED|COMPENSATED|FAILED|MANUAL_INTERVENTION")
                                        String state,
                                        @RequestParam(required = false) UUID orderId,
                                        @RequestParam(defaultValue = "0") @Min(0) int page,
                                        @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return sagas.list(state, orderId, page, size);
    }

    @PostMapping("/sagas/{orderId}/compensate")
    public OrderDetail compensate(@PathVariable UUID orderId, @Valid @RequestBody(required = false) CancelRequest req) {
        return query.toDetail(lifecycle.compensateSaga(orderId, AuthUser.current().id(),
                req == null ? null : req.reason()));
    }

    @GetMapping("/dlq")
    public DlqView dlq(@RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        String q = PaymentEventsListener.QUEUE;
        return new DlqView(deadLetters.stats(q), deadLetters.peek(q, limit));
    }

    @PostMapping("/dlq/replay")
    public Map<String, Integer> replay(@RequestParam(defaultValue = "100") @Min(1) @Max(1000) int limit) {
        int moved = deadLetters.replay(PaymentEventsListener.QUEUE, limit);
        audit.log(AuthUser.current().id(), "DLQ_REPLAYED", "Queue", null, null,
                Map.of("queue", PaymentEventsListener.QUEUE, "messages", moved), null);
        return Map.of("replayed", moved);
    }
}
