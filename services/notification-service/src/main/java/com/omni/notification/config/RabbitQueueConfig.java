package com.omni.notification.config;

import com.omni.common.messaging.Messaging;
import com.omni.notification.messaging.AllEventsListener;
import org.springframework.amqp.core.Declarables;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Queue notification.all-events nhận mọi routing key ("#") + DLQ notification.all-events.dlq. */
@Configuration
@EnableScheduling
public class RabbitQueueConfig {

    @Bean
    Declarables notificationAllEventsQueue() {
        return Messaging.queueWithDlq(AllEventsListener.QUEUE, "#");
    }
}
