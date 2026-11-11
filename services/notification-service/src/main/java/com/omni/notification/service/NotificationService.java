package com.omni.notification.service;


import com.omni.notification.repository.NotificationRepository;
import com.omni.notification.scheduler.RetryJob;
import com.omni.notification.util.Templates;
import com.omni.common.event.EventTypes;
import com.omni.notification.repository.NotificationRepository.Template;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Event → email. Ánh xạ:
 * <pre>
 * user.registered  → USER_REGISTERED  (+ lưu customer_contacts)
 * user.password-reset-requested → PASSWORD_RESET (link đặt lại mật khẩu)
 * order.created    → ORDER_CREATED    (+ lưu order_contacts để các event sau biết gửi cho ai)
 * order.status-changed → ORDER_STATUS_CHANGED (đang giao, đã giao)
 * order.confirmed  → ORDER_CONFIRMED
 * order.cancelled  → ORDER_CANCELLED  (gồm cả hủy do thanh toán lỗi / hết hạn → không gửi thêm PAYMENT_FAILED)
 * refund.completed → REFUND_COMPLETED (email lấy từ order_contacts)
 * event khác       → bỏ qua
 * </pre>
 * Quy trình: ghi notification_logs (QUEUED, chống trùng) → gửi → SENT; SMTP lỗi → QUEUED + hẹn thử lại.
 * Lỗi gửi KHÔNG ném ra ngoài: message vẫn được ack, việc thử lại do RetryJob lo (không làm tắc queue).
 */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);
    static final String EMAIL = "EMAIL";

    private final NotificationRepository repo;
    private final EmailSender sender;
    private final int maxAttempts;
    private final long backoffSeconds;

    public NotificationService(NotificationRepository repo, EmailSender sender,
                               @Value("${omni.notification.max-attempts}") int maxAttempts,
                               @Value("${omni.notification.retry-interval-ms}") long retryIntervalMs) {
        this.repo = repo;
        this.sender = sender;
        this.maxAttempts = maxAttempts;
        this.backoffSeconds = Math.max(1, retryIntervalMs / 1000);
    }

    private record Mail(String templateType, String recipient, UUID customerId, Map<String, String> vars) {
    }

    public void handle(UUID eventId, String eventType, JsonNode p) {
        Optional<Mail> mail = toMail(eventType, p);
        if (mail.isEmpty()) {
            return;
        }
        Mail m = mail.get();
        Template t = repo.activeTemplate(m.templateType(), EMAIL).orElse(null);
        if (t == null) {
            log.warn("Không có mẫu {} đang dùng — bỏ qua event {}", m.templateType(), eventId);
            return;
        }
        String subject = Templates.render(t.subject(), m.vars());
        String body = Templates.render(t.body(), m.vars());
        Optional<UUID> logId = repo.insertQueued(eventId, eventType, EMAIL, m.customerId(), m.recipient(),
                Templates.mask(m.recipient()), t.id(), subject, body);
        if (logId.isEmpty()) {
            log.info("Event {} đã gửi thông báo trước đó — bỏ qua (chống gửi trùng)", eventId);
            return;
        }
        deliver(logId.get(), m.recipient(), subject, body);
    }

    /** Gửi 1 thư đã có dòng log; dùng chung cho lần đầu và RetryJob. */
    public void deliver(UUID logId, String recipient, String subject, String body) {
        try {
            String messageId = sender.send(recipient, subject, body);
            repo.markSent(logId, messageId);
            log.info("Đã gửi email {} tới {}", subject, Templates.mask(recipient));
        } catch (RuntimeException e) {
            repo.markFailed(logId, truncate(e.getMessage()), maxAttempts, backoffSeconds);
            log.warn("Gửi email tới {} lỗi, sẽ thử lại: {}", Templates.mask(recipient), e.getMessage());
        }
    }

    private Optional<Mail> toMail(String type, JsonNode p) {
        Map<String, String> vars = new HashMap<>();
        UUID orderId = uuid(p, "orderId");
        UUID customerId = uuid(p, "customerId");
        String orderCode = p.path("orderCode").asString("");
        vars.put("orderCode", orderCode);
        if (p.has("amount")) {
            vars.put("amount", Templates.money(p.path("amount").asLong()));
            vars.put("grandTotal", Templates.money(p.path("amount").asLong()));
        }
        switch (type) {
            case EventTypes.USER_REGISTERED -> {
                UUID userId = uuid(p, "userId");
                String email = p.path("email").asString(null);
                String name = p.path("fullName").asString("");
                if (userId == null || email == null) {
                    return Optional.empty();
                }
                repo.upsertCustomer(userId, email, name, blankToNull(p.path("phone").asString(null)));
                vars.put("fullName", name);
                return Optional.of(new Mail("USER_REGISTERED", email, userId, vars));
            }
            case EventTypes.PASSWORD_RESET_REQUESTED -> {
                String email = p.path("email").asString(null);
                String resetUrl = p.path("resetUrl").asString(null);
                if (email == null || resetUrl == null) {
                    return Optional.empty();
                }
                vars.put("fullName", p.path("fullName").asString(""));
                vars.put("resetUrl", resetUrl);
                vars.put("expiresAt", Templates.vnTime(p.path("expiresAt").asString("")));
                return Optional.of(new Mail("PASSWORD_RESET", email, uuid(p, "userId"), vars));
            }
            case EventTypes.ORDER_STATUS_CHANGED -> {
                vars.put("newStatus", statusLabel(p.path("toStatus").asString("")));
                return orderMail("ORDER_STATUS_CHANGED", p, orderId, customerId, vars);
            }
            case EventTypes.ORDER_CREATED -> {
                String email = p.path("contactEmail").asString(null);
                if (orderId == null || email == null) {
                    return Optional.empty();
                }
                repo.saveOrderContact(orderId, orderCode, customerId, email);
                vars.put("expiresAt", Templates.vnTime(p.path("expiresAt").asString("")));
                return Optional.of(new Mail("ORDER_CREATED", email, customerId, vars));
            }
            case EventTypes.ORDER_CONFIRMED -> {
                return orderMail("ORDER_CONFIRMED", p, orderId, customerId, vars);
            }
            case EventTypes.ORDER_CANCELLED -> {
                vars.put("reason", p.path("reason").asString("Không rõ"));
                return orderMail("ORDER_CANCELLED", p, orderId, customerId, vars);
            }
            case EventTypes.REFUND_COMPLETED -> {
                return orderMail("REFUND_COMPLETED", p, orderId, customerId, vars);
            }
            default -> {
                return Optional.empty();
            }
        }
    }

    /** Email lấy từ payload nếu có, không thì tra order_contacts. */
    private Optional<Mail> orderMail(String template, JsonNode p, UUID orderId, UUID customerId, Map<String, String> vars) {
        String email = Optional.ofNullable(p.path("contactEmail").asString(null))
                .or(() -> orderId == null ? Optional.empty() : repo.orderEmail(orderId))
                .orElse(null);
        if (email == null) {
            log.warn("Không tìm được email cho {} của đơn {}", template, orderId);
            return Optional.empty();
        }
        return Optional.of(new Mail(template, email, customerId, vars));
    }

    private static UUID uuid(JsonNode p, String field) {
        String v = p.path(field).asString(null);
        try {
            return v == null ? null : UUID.fromString(v);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String statusLabel(String status) {
        return switch (status) {
            case "SHIPPING" -> "Đang giao hàng";
            case "COMPLETED" -> "Đã giao thành công";
            case "CONFIRMED" -> "Đã xác nhận";
            case "CANCELLED" -> "Đã hủy";
            default -> status;
        };
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static String truncate(String s) {
        return s == null || s.length() <= 1000 ? s : s.substring(0, 1000);
    }
}
