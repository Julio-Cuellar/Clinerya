package com.jclinical.messaging.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.messaging.outbox.JdbcOutboxStore;
import com.jclinical.messaging.outbox.OutboxDomainEventPublisher;
import com.jclinical.messaging.outbox.OutboxEventSender;
import com.jclinical.messaging.outbox.OutboxRelay;
import com.jclinical.messaging.outbox.OutboxRelayScheduler;
import com.jclinical.messaging.outbox.OutboxStore;
import com.jclinical.messaging.alerts.LoggingMessagingAlerts;
import com.jclinical.messaging.alerts.MessagingAlerts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;

@Configuration
public class OutboxConfig {

    @Bean
    public OutboxStore outboxStore(JdbcTemplate jdbcTemplate) {
        return new JdbcOutboxStore(jdbcTemplate);
    }

    @Bean
    public DomainEventPublisherPort domainEventPublisher(OutboxStore outboxStore, ObjectMapper objectMapper) {
        return new OutboxDomainEventPublisher(outboxStore, objectMapper, Clock.systemDefaultZone());
    }

    @Bean
    public MessagingAlerts messagingAlerts() {
        return new LoggingMessagingAlerts();
    }

    @Bean
    public OutboxRelay outboxRelay(OutboxStore outboxStore, OutboxEventSender sender, ObjectMapper objectMapper,
                                   MessagingAlerts alerts,
                                   @Value("${app.messaging.outbox.max-attempts:" + OutboxRelay.DEFAULT_MAX_ATTEMPTS + "}")
                                   int maxAttempts) {
        return new OutboxRelay(outboxStore, sender, objectMapper, alerts, maxAttempts);
    }

    @Bean
    public OutboxRelayScheduler outboxRelayScheduler(
            OutboxRelay outboxRelay,
            PlatformTransactionManager transactionManager,
            @Value("${app.messaging.outbox.batch-size:" + OutboxRelayScheduler.DEFAULT_BATCH_SIZE + "}") int batchSize,
            @Value("${app.messaging.outbox.max-per-cycle:" + OutboxRelayScheduler.MAX_PUBLICATIONS_PER_CYCLE + "}")
            int maxPerCycle) {
        return new OutboxRelayScheduler(outboxRelay, new TransactionTemplate(transactionManager), batchSize, maxPerCycle);
    }
}
