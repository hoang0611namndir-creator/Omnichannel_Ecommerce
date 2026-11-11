package com.omni.payment.controller;

import com.omni.common.audit.AuditLogger;
import com.omni.common.messaging.DeadLetterService;
import com.omni.common.messaging.DeadLetterService.DeadLetter;
import com.omni.common.messaging.DeadLetterService.QueueStats;
import com.omni.common.security.AuthUser;
import com.omni.payment.messaging.OrderEventsListener;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * DLQ của queue payment.order-events (FR-SAGA-010) — FINANCE_STAFF, ADMIN.
 * GET /payments/ops/dlq xem; POST /payments/ops/dlq/replay đưa về queue gốc (consumer idempotent), có audit.
 */
@RestController
@RequestMapping("/api/v1/payments/ops")
public class PaymentOpsController {

    public record DlqView(QueueStats stats, List<DeadLetter> messages) {
    }

    private final DeadLetterService deadLetters;
    private final AuditLogger audit;

    public PaymentOpsController(DeadLetterService deadLetters, AuditLogger audit) {
        this.deadLetters = deadLetters;
        this.audit = audit;
    }

    @GetMapping("/dlq")
    public DlqView dlq(@RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        String q = OrderEventsListener.QUEUE;
        return new DlqView(deadLetters.stats(q), deadLetters.peek(q, limit));
    }

    @PostMapping("/dlq/replay")
    public Map<String, Integer> replay(@RequestParam(defaultValue = "100") @Min(1) @Max(1000) int limit) {
        int moved = deadLetters.replay(OrderEventsListener.QUEUE, limit);
        audit.log(AuthUser.current().id(), "DLQ_REPLAYED", "Queue", OrderEventsListener.QUEUE, null,
                Map.of("messages", moved), null);
        return Map.of("replayed", moved);
    }
}
