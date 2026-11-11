package com.omni.common.messaging;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.GetResponse;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Quan sát / xử lý lại DLQ (FR-SAGA-010). Service tự expose qua controller có phân quyền + audit.
 * <ul>
 *   <li>{@link #peek}: xem tối đa N message trong DLQ mà KHÔNG lấy ra (basicGet không ack rồi nack requeue).</li>
 *   <li>{@link #replay}: chuyển message từ {@code <queue>.dlq} về lại {@code <queue>} (qua default exchange,
 *       routing key = tên queue → chỉ đúng consumer gốc nhận lại). Consumer idempotent theo eventId nên
 *       phát lại không gây xử lý trùng.</li>
 * </ul>
 */
public class DeadLetterService {

    public record DeadLetter(String eventId, String eventType, String correlationId, String reason, String body) {
    }

    public record QueueStats(String queue, long messages, long dlqMessages) {
    }

    private final RabbitTemplate rabbit;

    public DeadLetterService(RabbitTemplate rabbit) {
        this.rabbit = rabbit;
    }

    public QueueStats stats(String queue) {
        return rabbit.execute(ch -> new QueueStats(queue,
                ch.queueDeclarePassive(queue).getMessageCount(),
                ch.queueDeclarePassive(queue + Messaging.DLQ_SUFFIX).getMessageCount()));
    }

    public List<DeadLetter> peek(String queue, int max) {
        String dlq = queue + Messaging.DLQ_SUFFIX;
        return rabbit.execute(ch -> {
            List<DeadLetter> result = new ArrayList<>();
            long lastTag = -1;
            for (int i = 0; i < max; i++) {
                GetResponse r = ch.basicGet(dlq, false);
                if (r == null) {
                    break;
                }
                lastTag = r.getEnvelope().getDeliveryTag();
                result.add(view(r));
            }
            if (lastTag >= 0) {
                ch.basicNack(lastTag, true, true); // trả lại tất cả, giữ nguyên trong DLQ
            }
            return result;
        });
    }

    /** @return số message đã chuyển về queue gốc */
    public int replay(String queue, int max) {
        String dlq = queue + Messaging.DLQ_SUFFIX;
        Integer moved = rabbit.execute(ch -> {
            int n = 0;
            while (n < max) {
                GetResponse r = ch.basicGet(dlq, false);
                if (r == null) {
                    break;
                }
                ch.basicPublish("", queue, true, r.getProps(), r.getBody());
                ch.basicAck(r.getEnvelope().getDeliveryTag(), false);
                n++;
            }
            return n;
        });
        return moved == null ? 0 : moved;
    }

    private static DeadLetter view(GetResponse r) {
        String body = new String(r.getBody(), StandardCharsets.UTF_8);
        return new DeadLetter(field(body, "eventId"), field(body, "eventType"), field(body, "correlationId"),
                deathReason(r.getProps()), body.length() > 2000 ? body.substring(0, 2000) + "…" : body);
    }

    /** Lấy giá trị chuỗi top-level đơn giản trong JSON envelope (không cần ObjectMapper ở đây). */
    private static String field(String json, String name) {
        String key = "\"" + name + "\"";
        int i = json.indexOf(key);
        if (i < 0) {
            return null;
        }
        int start = json.indexOf('"', json.indexOf(':', i + key.length()) + 1);
        int end = start < 0 ? -1 : json.indexOf('"', start + 1);
        return start < 0 || end < 0 ? null : json.substring(start + 1, end);
    }

    @SuppressWarnings("unchecked")
    private static String deathReason(AMQP.BasicProperties props) {
        Map<String, Object> headers = props.getHeaders();
        if (headers == null || !(headers.get("x-death") instanceof List<?> deaths) || deaths.isEmpty()) {
            return null;
        }
        Object first = deaths.getFirst();
        if (first instanceof Map<?, ?> m) {
            return m.get("reason") + " (queue " + m.get("queue") + ", count " + m.get("count") + ")";
        }
        return null;
    }
}
