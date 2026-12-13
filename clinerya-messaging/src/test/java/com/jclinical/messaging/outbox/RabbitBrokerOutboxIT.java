package com.jclinical.messaging.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.messaging.adapters.RabbitOutboxEventSender;
import com.jclinical.messaging.config.DomainEventsTopologyConfig;
import com.jclinical.messaging.config.RabbitTopologyConfig;
import com.jclinical.messaging.topology.DomainEventRoutingInventory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * IT-12 / IT-12a (parte E14) CONTRA UN RABBITMQ REAL. <b>No se ejecuta en el entorno de desarrollo sin Docker
 * ni broker</b>: solo corre si la variable de entorno {@code CLINERYA_IT_RABBIT_HOST} apunta a un broker
 * AISLADO y desechable (declara y borra colas y exchanges con los nombres reales {@code jclinical.*}); en otro
 * caso JUnit lo reporta como omitido, nunca como aprobado.
 *
 * <pre>
 * CLINERYA_IT_RABBIT_HOST=localhost [CLINERYA_IT_RABBIT_PORT=5672] [CLINERYA_IT_RABBIT_USER=guest]
 * [CLINERYA_IT_RABBIT_PASSWORD=guest]  mvn -o test -pl clinerya-messaging -am -Dtest=RabbitBrokerOutboxIT
 * </pre>
 *
 * Cubre: publicar cada routing key existente (R-01), mensaje sin ruta devuelto, nack real (cola con
 * {@code reject-publish}) y un evento que falla repetidamente sin bloquear al siguiente. El timeout real del
 * confirm y "ACK seguido de rollback de la TX" requieren inyeccion de fallos / PostgreSQL y quedan
 * deshabilitados con su motivo.
 */
@EnabledIfEnvironmentVariable(named = "CLINERYA_IT_RABBIT_HOST", matches = ".+")
class RabbitBrokerOutboxIT {

    record ItPayload(String note) {
    }

    private final TopicExchange domain = new TopicExchange(DomainEventRoutingKeys.DOMAIN_EVENTS_EXCHANGE, true, false);
    private final List<String> queuesToDelete = new ArrayList<>();
    private CachingConnectionFactory connectionFactory;
    private RabbitAdmin admin;
    private RabbitOutboxEventSender sender;

    @BeforeEach
    void connect() {
        connectionFactory = new CachingConnectionFactory(System.getenv("CLINERYA_IT_RABBIT_HOST"),
                Integer.parseInt(System.getenv().getOrDefault("CLINERYA_IT_RABBIT_PORT", "5672")));
        connectionFactory.setUsername(System.getenv().getOrDefault("CLINERYA_IT_RABBIT_USER", "guest"));
        connectionFactory.setPassword(System.getenv().getOrDefault("CLINERYA_IT_RABBIT_PASSWORD", "guest"));
        RabbitTemplate template = new RabbitTopologyConfig()
                .rabbitTemplate(connectionFactory, new RabbitTopologyConfig().jackson2JsonMessageConverter());
        admin = new RabbitAdmin(connectionFactory);
        admin.declareExchange(domain);
        sender = new RabbitOutboxEventSender(template, java.time.Duration.ofSeconds(3));
    }

    @AfterEach
    void cleanUp() {
        queuesToDelete.forEach(admin::deleteQueue);
        connectionFactory.destroy();
    }

    private Queue bound(String suffix, String routingKey) {
        Queue queue = QueueBuilder.nonDurable("it.b15." + suffix + "." + UUID.randomUUID()).autoDelete().build();
        admin.declareQueue(queue);
        admin.declareBinding(BindingBuilder.bind(queue).to(domain).with(routingKey));
        queuesToDelete.add(queue.getName());
        return queue;
    }

    @Test
    void everyExistingRoutingKeyIsRoutedAndConfirmedOnceTheUnconsumedMailboxIsDeclared() {
        DomainEventsTopologyConfig topology = new DomainEventsTopologyConfig();
        Queue mailbox = topology.domainUnconsumedQueue();
        admin.declareQueue(mailbox);
        queuesToDelete.add(mailbox.getName());
        for (Declarable declarable : topology.domainUnconsumedBindings(mailbox, domain).getDeclarables()) {
            admin.declareBinding((Binding) declarable);
        }
        // En el broker real los consumidores declaran sus colas; aqui cada clave consumida recibe una cola temporal.
        DomainEventRoutingInventory.CONSUMED.keySet().forEach(key -> bound("consumed", key));

        for (String key : DomainEventRoutingInventory.allKnownKeys().stream()
                .filter(k -> DomainEventRoutingInventory.CONSUMED.containsKey(k)
                        || DomainEventRoutingInventory.UNCONSUMED.contains(k)).toList()) {
            sender.send(UUID.randomUUID(), key, new ItPayload("n"));
        }
    }

    @Test
    void anUnboundRoutingKeyIsReturnedAndRaisesTheDeliveryFailure() {
        OutboxDeliveryException failure = assertThrows(OutboxDeliveryException.class,
                () -> sender.send(UUID.randomUUID(), "it.b15.sin.ruta." + UUID.randomUUID(), new ItPayload("n")));

        assertEquals(OutboxDeliveryException.Kind.RETURNED, failure.kind());
    }

    @Test
    void aRejectedPublishIsANackFailure() {
        String key = "it.b15.nack." + UUID.randomUUID();
        Queue full = QueueBuilder.nonDurable("it.b15.full." + UUID.randomUUID()).autoDelete()
                .withArgument("x-max-length", 1).withArgument("x-overflow", "reject-publish").build();
        admin.declareQueue(full);
        admin.declareBinding(BindingBuilder.bind(full).to(domain).with(key));
        queuesToDelete.add(full.getName());
        sender.send(UUID.randomUUID(), key, new ItPayload("primero"));

        OutboxDeliveryException failure = assertThrows(OutboxDeliveryException.class,
                () -> sender.send(UUID.randomUUID(), key, new ItPayload("segundo")));

        assertEquals(OutboxDeliveryException.Kind.NACK, failure.kind());
    }

    @Test
    void aRepeatedlyFailingEventDoesNotBlockTheNextOneAgainstARealBroker() {
        ObjectMapper mapper = JsonMapper.builder().findAndAddModules().build();
        InMemoryOutboxStore store = new InMemoryOutboxStore();
        OutboxDomainEventPublisher publisher = new OutboxDomainEventPublisher(store, mapper, Clock.systemUTC());
        String okKey = "it.b15.ok." + UUID.randomUUID();
        Queue okQueue = bound("ok", okKey);
        publisher.publish("it.b15.sin.ruta." + UUID.randomUUID(), new ItPayload("veneno"));
        publisher.publish(okKey, new ItPayload("sano"));
        OutboxRelay relay = new OutboxRelay(store, sender, mapper,
                new com.jclinical.messaging.alerts.LoggingMessagingAlerts(), 2);

        assertEquals(0, relay.relayBatch(1).delivered());
        assertEquals(1, relay.relayBatch(1).dead());
        assertEquals(1, relay.relayBatch(1).delivered());

        assertEquals(1, store.published.size());
        assertEquals(1, store.dead.size());
        assertEquals(1, admin.getQueueInfo(okQueue.getName()).getMessageCount());
    }

    @Test
    @Disabled("IT-12 E14 (timeout del confirm): requiere inyectar un broker que no responde (toxiproxy/pausa del "
            + "contenedor), no disponible sin Docker. Cubierto a nivel unitario por RabbitOutboxEventSenderConfirmTest.")
    void aConfirmTimeoutAgainstARealBrokerKeepsTheOutboxRow() {
        assertTrue(false, "pendiente de ejecutar con Docker");
    }

    @Test
    @Disabled("IT-12 E14 (ACK seguido de rollback de la TX): requiere PostgreSQL real (Testcontainers) y el "
            + "broker; sin Docker no se puede ejecutar. La garantia es al-menos-una-vez: el consumidor es idempotente (I6).")
    void anAckFollowedByATransactionRollbackRedeliversTheEvent() {
        assertTrue(false, "pendiente de ejecutar con Docker");
    }
}
