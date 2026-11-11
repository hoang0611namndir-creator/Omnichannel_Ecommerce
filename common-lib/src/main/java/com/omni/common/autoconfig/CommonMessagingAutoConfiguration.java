package com.omni.common.autoconfig;

import com.omni.common.messaging.DeadLetterService;
import com.omni.common.messaging.Messaging;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.json.JsonMapper;

/**
 * Khai báo exchange chung {@code ecommerce.events} + DLX {@code ecommerce.dlx}
 * và converter JSON để {@code @RabbitListener} nhận thẳng {@code EventEnvelope<JsonNode>}.
 */
@AutoConfiguration
@ConditionalOnClass(RabbitTemplate.class)
public class CommonMessagingAutoConfiguration {

    @Bean
    public TopicExchange omniEventsExchange() {
        return Messaging.eventsExchange();
    }

    @Bean
    public TopicExchange omniDeadLetterExchange() {
        return Messaging.deadLetterExchange();
    }

    @Bean
    @ConditionalOnMissingBean(MessageConverter.class)
    public MessageConverter omniJsonMessageConverter(JsonMapper jsonMapper) {
        return new JacksonJsonMessageConverter(jsonMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public DeadLetterService omniDeadLetterService(RabbitTemplate rabbitTemplate) {
        return new DeadLetterService(rabbitTemplate);
    }
}
