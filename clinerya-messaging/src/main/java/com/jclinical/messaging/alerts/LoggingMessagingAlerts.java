package com.jclinical.messaging.alerts;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

/**
 * Alertas como lineas de log estructuradas ({@code ALERT name=... key=value}) a nivel ERROR. Nunca incluye
 * payloads: solo ids, claves de ruteo, nombres de cola y contadores.
 */
public class LoggingMessagingAlerts implements MessagingAlerts {

    /** Logger dedicado para que el monitoreo filtre por el. */
    public static final String LOGGER_NAME = "com.jclinical.messaging.alerts";

    private static final Logger ALERT_LOG = LoggerFactory.getLogger(LOGGER_NAME);

    @Override
    public void outboxEventDead(UUID eventId, String routingKey, int attempts, String reason) {
        ALERT_LOG.error("ALERT name=outbox_event_dead eventId={} routingKey={} attempts={} reason={}",
                eventId, routingKey, attempts, reason);
    }

    @Override
    public void outboxCriticalRetry(UUID eventId, String routingKey, int attempts, int maxAttempts,
                                    long backoffSeconds) {
        ALERT_LOG.error("ALERT name=outbox_critical_retry eventId={} routingKey={} attempts={} maxAttempts={} backoffSeconds={}",
                eventId, routingKey, attempts, maxAttempts, backoffSeconds);
    }

    @Override
    public void queueNotEmpty(String queue, int depth) {
        ALERT_LOG.error("ALERT name=queue_not_empty queue={} depth={}", queue, depth);
    }
}
