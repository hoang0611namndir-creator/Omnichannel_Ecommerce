package com.omni.notification.messaging;

import com.omni.common.web.CorrelationId;
import com.omni.notification.service.NotificationService;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

/**
 * Nghe MỌI event (routing key "#") trên queue bền notification.all-events.
 * UC-07: khi Notification tắt, event tích lại trong queue — Order/Payment không bị ảnh hưởng vì chỉ ghi outbox;
 * bật lại thì xử lý dồn, mỗi event gửi đúng 1 email nhờ notification_logs UNIQUE(event_id, channel).
 */
@Component
public class AllEventsListener {

    public static final String QUEUE = "notification.all-events";

    private final ObjectMapper objectMapper;
    private final NotificationService service;

    public AllEventsListener(ObjectMapper objectMapper, NotificationService service) {
        this.objectMapper = objectMapper;
        this.service = service;
    }

    @RabbitListener(queues = QUEUE)
    public void onMessage(Message message) {
        JsonNode envelope = objectMapper.readTree(message.getBody());
        CorrelationId.set(envelope.path("correlationId").asString(null));
        try {
            service.handle(UUID.fromString(envelope.path("eventId").asString()),
                    envelope.path("eventType").asString(), envelope.path("payload"));
        } finally {
            CorrelationId.clear();
        }
    }
}
