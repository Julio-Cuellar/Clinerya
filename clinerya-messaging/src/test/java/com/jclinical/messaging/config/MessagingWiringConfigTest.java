package com.jclinical.messaging.config;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.jclinical.messaging.alerts.DeadLetterDepthMonitor;
import com.jclinical.messaging.alerts.LoggingMessagingAlerts;
import com.jclinical.messaging.alerts.MessagingAlerts;
import com.jclinical.messaging.outbox.OutboxRelay;
import com.jclinical.messaging.outbox.OutboxRelayScheduler;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Cableado de los beans de B15 (defaults de lote/tope y cola vigiladas) sin levantar Spring. */
class MessagingWiringConfigTest {

    @Test
    void outboxBeansUseTheSmallBatchDefaultsAndTheHardCap() {
        OutboxConfig config = new OutboxConfig();
        MessagingAlerts alerts = config.messagingAlerts();
        OutboxRelay relay = config.outboxRelay(config.outboxStore(mock(JdbcTemplate.class)), (id, key, payload) -> {
        }, JsonMapper.builder().build(), alerts, 5);

        OutboxRelayScheduler scheduler = config.outboxRelayScheduler(relay, mock(PlatformTransactionManager.class), 1, 500);

        assertTrue(alerts instanceof LoggingMessagingAlerts);
        assertEquals(1, ReflectionTestUtils.getField(scheduler, "batchSize"));
        assertEquals(20, ReflectionTestUtils.getField(scheduler, "maxPerCycle"));
        assertNotNull(config.domainEventPublisher(config.outboxStore(mock(JdbcTemplate.class)), JsonMapper.builder().build()));
    }

    @Test
    void theMonitorWatchesTheConfiguredQueuesTrimmingBlanks() {
        AmqpAdmin admin = mock(AmqpAdmin.class);
        when(admin.getQueueInfo("payments.dlq")).thenReturn(new QueueInformation("payments.dlq", 2, 0));
        when(admin.getQueueInfo("otra.dlq")).thenReturn(new QueueInformation("otra.dlq", 1, 0));
        List<String> alerted = new ArrayList<>();
        MessagingAlerts alerts = new MessagingAlerts() {
            @Override
            public void outboxEventDead(UUID eventId, String routingKey, int attempts, String reason) {
            }

            @Override
            public void queueNotEmpty(String queue, int depth) {
                alerted.add(queue);
            }
        };

        DeadLetterDepthMonitor monitor = new MessagingAlertsConfig()
                .deadLetterDepthMonitor(admin, alerts, " payments.dlq , ,otra.dlq ");
        monitor.sample();

        assertEquals(List.of("payments.dlq", "otra.dlq"), alerted);
    }
}
