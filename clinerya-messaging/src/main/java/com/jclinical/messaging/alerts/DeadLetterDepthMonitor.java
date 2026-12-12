package com.jclinical.messaging.alerts;

import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.List;

/**
 * Muestrea la profundidad de las colas vigiladas (por defecto {@code payments.dlq},
 * {@code domain.events.dlq} y {@code domain.unconsumed}) y alerta mientras tengan mensajes (B15, §9): un
 * mensaje en la DLQ de {@code payment.*} es un cobro o una confirmacion que no se proceso y requiere
 * revision y replay; uno en {@code domain.unconsumed} es un evento sin consumidor. La alerta se repite en cada
 * muestreo hasta vaciar la cola. Un fallo al consultar una cola no impide revisar las demas.
 */
@Slf4j
public class DeadLetterDepthMonitor {

    private final AmqpAdmin admin;
    private final MessagingAlerts alerts;
    private final List<String> queues;

    public DeadLetterDepthMonitor(AmqpAdmin admin, MessagingAlerts alerts, List<String> queues) {
        this.admin = admin;
        this.alerts = alerts;
        this.queues = List.copyOf(queues);
    }

    /** Consulta cada cola (declaracion pasiva) y alerta si {@code depth > 0}. No lanza excepciones. */
    @Scheduled(
            fixedDelayString = "${app.messaging.alerts.dlq-poll-ms:60000}",
            initialDelayString = "${app.messaging.alerts.dlq-initial-delay-ms:30000}")
    public void sample() {
        for (String queue : queues) {
            try {
                QueueInformation info = admin.getQueueInfo(queue);
                if (info == null) {
                    log.warn("Cola vigilada '{}' no existe todavia en el broker.", queue);
                    continue;
                }
                if (info.getMessageCount() > 0) {
                    alerts.queueNotEmpty(queue, info.getMessageCount());
                }
            } catch (RuntimeException exception) {
                log.warn("No se pudo consultar la cola vigilada '{}': {}", queue, exception.getClass().getSimpleName());
            }
        }
    }
}
