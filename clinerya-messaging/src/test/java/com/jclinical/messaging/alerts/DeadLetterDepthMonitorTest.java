package com.jclinical.messaging.alerts;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** B15 / §9: alerta si la profundidad de la DLQ de {@code payment.*} (o del buzon unconsumed) es mayor que 0. */
class DeadLetterDepthMonitorTest {

    private final AmqpAdmin admin = mock(AmqpAdmin.class);
    private final List<String> alerted = new ArrayList<>();
    private final MessagingAlerts alerts = new MessagingAlerts() {
        @Override
        public void outboxEventDead(UUID eventId, String routingKey, int attempts, String reason) {
        }

        @Override
        public void queueNotEmpty(String queue, int depth) {
            alerted.add(queue + "=" + depth);
        }
    };

    @Test
    void alertsWhenThePaymentsDlqHasMessages() {
        when(admin.getQueueInfo("payments.dlq")).thenReturn(new QueueInformation("payments.dlq", 3, 0));
        when(admin.getQueueInfo("domain.unconsumed")).thenReturn(new QueueInformation("domain.unconsumed", 0, 0));

        new DeadLetterDepthMonitor(admin, alerts, List.of("payments.dlq", "domain.unconsumed")).sample();

        assertEquals(List.of("payments.dlq=3"), alerted);
    }

    @Test
    void staysQuietWhenQueuesAreEmpty() {
        when(admin.getQueueInfo("payments.dlq")).thenReturn(new QueueInformation("payments.dlq", 0, 0));

        new DeadLetterDepthMonitor(admin, alerts, List.of("payments.dlq")).sample();

        assertTrue(alerted.isEmpty());
    }

    @Test
    void alertsOnEveryCycleWhileTheQueueIsNotEmpty() {
        when(admin.getQueueInfo("payments.dlq")).thenReturn(new QueueInformation("payments.dlq", 1, 0));
        DeadLetterDepthMonitor monitor = new DeadLetterDepthMonitor(admin, alerts, List.of("payments.dlq"));

        monitor.sample();
        monitor.sample();

        assertEquals(2, alerted.size());
    }

    @Test
    void aMissingQueueOrABrokerErrorDoesNotBreakTheOtherQueues() {
        when(admin.getQueueInfo("payments.dlq")).thenReturn(null);
        when(admin.getQueueInfo("domain.events.dlq")).thenThrow(new IllegalStateException("broker caido"));
        when(admin.getQueueInfo("domain.unconsumed")).thenReturn(new QueueInformation("domain.unconsumed", 2, 0));

        new DeadLetterDepthMonitor(admin, alerts, List.of("payments.dlq", "domain.events.dlq", "domain.unconsumed")).sample();

        assertEquals(List.of("domain.unconsumed=2"), alerted);
    }

    @Test
    void theAlertSinkWritesStructuredErrorLogsWithoutAnyPayload() {
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger)
                org.slf4j.LoggerFactory.getLogger(LoggingMessagingAlerts.LOGGER_NAME);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            UUID id = UUID.fromString("11111111-2222-3333-4444-555555555555");
            new LoggingMessagingAlerts().queueNotEmpty("payments.dlq", 4);
            new LoggingMessagingAlerts().outboxEventDead(id, "payment.codi.confirmed", 5, "NACK");
        } finally {
            logger.detachAppender(appender);
        }

        assertEquals(2, appender.list.size());
        assertEquals(ch.qos.logback.classic.Level.ERROR, appender.list.get(0).getLevel());
        assertEquals("ALERT name=queue_not_empty queue=payments.dlq depth=4", appender.list.get(0).getFormattedMessage());
        assertEquals("ALERT name=outbox_event_dead eventId=11111111-2222-3333-4444-555555555555 "
                + "routingKey=payment.codi.confirmed attempts=5 reason=NACK", appender.list.get(1).getFormattedMessage());
    }
}
