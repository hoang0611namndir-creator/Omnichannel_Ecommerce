package com.omni.common.autoconfig;

import com.omni.common.inbox.IdempotentConsumer;
import com.omni.common.outbox.OutboxProperties;
import com.omni.common.outbox.OutboxPublisher;
import com.omni.common.outbox.OutboxService;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Outbox/Inbox chỉ bật khi service khai báo (vì không phải DB nào cũng có bảng tương ứng):
 * <pre>
 * omni:
 *   outbox:
 *     enabled: true   # cần bảng outbox_events
 *   inbox:
 *     enabled: true   # cần bảng processed_events
 * </pre>
 */
@AutoConfiguration
@EnableConfigurationProperties(OutboxProperties.class)
public class OutboxAutoConfiguration {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "omni.outbox", name = "enabled", havingValue = "true")
    @EnableScheduling
    static class OutboxConfig {

        @Bean
        public OutboxService outboxService(NamedParameterJdbcTemplate jdbc, ObjectMapper objectMapper) {
            return new OutboxService(jdbc, objectMapper);
        }

        @Bean
        public OutboxPublisher outboxPublisher(NamedParameterJdbcTemplate jdbc,
                                               PlatformTransactionManager transactionManager,
                                               RabbitTemplate rabbitTemplate,
                                               ObjectMapper objectMapper,
                                               OutboxProperties props,
                                               @Value("${spring.application.name}") String producer) {
            return new OutboxPublisher(jdbc, new TransactionTemplate(transactionManager), rabbitTemplate,
                    objectMapper, props, producer);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "omni.audit", name = "enabled", havingValue = "true")
    static class AuditConfig {

        @Bean
        public com.omni.common.audit.AuditLogger auditLogger(NamedParameterJdbcTemplate jdbc,
                                                             ObjectMapper objectMapper) {
            return new com.omni.common.audit.AuditLogger(jdbc, objectMapper);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "omni.inbox", name = "enabled", havingValue = "true")
    static class InboxConfig {

        @Bean
        public IdempotentConsumer idempotentConsumer(NamedParameterJdbcTemplate jdbc) {
            return new IdempotentConsumer(jdbc);
        }
    }
}
