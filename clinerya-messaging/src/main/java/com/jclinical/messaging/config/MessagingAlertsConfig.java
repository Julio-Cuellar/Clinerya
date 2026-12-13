package com.jclinical.messaging.config;

import com.jclinical.messaging.alerts.DeadLetterDepthMonitor;
import com.jclinical.messaging.alerts.MessagingAlerts;
import com.jclinical.messaging.topology.DomainEventsTopologyNames;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Arrays;
import java.util.List;

/**
 * Cableado del monitor de profundidad de colas. {@code app.messaging.alerts.watched-queues} (lista separada
 * por comas) permite agregar las DLQ de otros modulos; por defecto vigila {@code payments.dlq},
 * {@code domain.events.dlq} y {@code domain.unconsumed}. Requiere {@code @EnableScheduling} (ya presente por
 * el relay del outbox).
 */
@Configuration
public class MessagingAlertsConfig {

    @Bean
    public DeadLetterDepthMonitor deadLetterDepthMonitor(
            AmqpAdmin amqpAdmin,
            MessagingAlerts alerts,
            @Value("${app.messaging.alerts.watched-queues:" + DomainEventsTopologyNames.PAYMENTS_DLQ + ","
                    + DomainEventsTopologyNames.DOMAIN_EVENTS_DLQ + "," + DomainEventsTopologyNames.UNCONSUMED_QUEUE + "}")
            String watchedQueues) {
        List<String> queues = Arrays.stream(watchedQueues.split(",")).map(String::trim).filter(q -> !q.isEmpty()).toList();
        return new DeadLetterDepthMonitor(amqpAdmin, alerts, queues);
    }
}
