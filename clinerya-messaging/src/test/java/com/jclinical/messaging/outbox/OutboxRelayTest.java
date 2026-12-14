package com.jclinical.messaging.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.jclinical.core.events.AppointmentCancelledEvent;
import com.jclinical.core.events.AppointmentScheduledEvent;
import com.jclinical.core.events.DomainEventRoutingKeys;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.jclinical.messaging.alerts.MessagingAlerts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * El relay saca los eventos del outbox y los entrega al broker. Garantias:
 * se entregan en orden, con su tipo original, y un broker caido no se salta eventos.
 */
class OutboxRelayTest {

    private final InMemoryOutboxStore store = new InMemoryOutboxStore();
    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();
    private final OutboxDomainEventPublisher publisher =
            new OutboxDomainEventPublisher(store, objectMapper, Clock.systemUTC());
    private final RecordingSender sender = new RecordingSender();
    private final RecordingAlerts alerts = new RecordingAlerts();
    private final OutboxRelay relay = new OutboxRelay(store, sender, objectMapper, alerts, 3);

    @Test
    void deliversTheEventWithItsOriginalTypeAndRoutingKey() {
        AppointmentScheduledEvent event = OutboxDomainEventPublisherTest.scheduledEvent();
        publisher.publish(DomainEventRoutingKeys.APPOINTMENT_SCHEDULED, event);

        int delivered = relay.relay(10);

        assertEquals(1, delivered);
        assertEquals(List.of(DomainEventRoutingKeys.APPOINTMENT_SCHEDULED), sender.routingKeys);
        assertEquals(event, sender.payloads.get(0), "el consumidor recibe el mismo record que se publico");
        assertEquals(List.of(store.pending.get(0).id()), store.published);
    }

    @Test
    void deliversEventsInTheOrderTheyWerePublished() {
        UUID appointmentId = UUID.randomUUID();
        publisher.publish(DomainEventRoutingKeys.APPOINTMENT_SCHEDULED, OutboxDomainEventPublisherTest.scheduledEvent());
        publisher.publish(DomainEventRoutingKeys.APPOINTMENT_CANCELLED,
                new AppointmentCancelledEvent(UUID.randomUUID(), UUID.randomUUID(), appointmentId, LocalDateTime.now(), null, null, null, null));

        relay.relay(10);

        assertEquals(List.of(DomainEventRoutingKeys.APPOINTMENT_SCHEDULED, DomainEventRoutingKeys.APPOINTMENT_CANCELLED),
                sender.routingKeys);
    }

    @Test
    void stopsAtTheFirstBrokerFailureSoNoLaterEventOvertakesIt() {
        publisher.publish(DomainEventRoutingKeys.APPOINTMENT_SCHEDULED, OutboxDomainEventPublisherTest.scheduledEvent());
        publisher.publish(DomainEventRoutingKeys.APPOINTMENT_CANCELLED,
                new AppointmentCancelledEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), LocalDateTime.now(), null, null, null, null));
        sender.failNext = true;

        int delivered = relay.relay(10);

        assertEquals(0, delivered);
        assertTrue(sender.routingKeys.isEmpty(), "tras el fallo no se intenta el siguiente evento");
        UUID first = store.pending.get(0).id();
        assertEquals(List.of(first), List.copyOf(store.failed.keySet()));
        assertTrue(store.published.isEmpty());
        assertTrue(store.dead.isEmpty(), "un broker caido no convierte el evento en muerto");
    }

    @Test
    void anUnreadableEventIsSetAsideAndTheRestKeepFlowing() {
        store.append(new OutboxEvent(UUID.randomUUID(), "legacy.event", "com.jclinical.core.events.NoLongerExists",
                "{}", LocalDateTime.now()));
        publisher.publish(DomainEventRoutingKeys.APPOINTMENT_SCHEDULED, OutboxDomainEventPublisherTest.scheduledEvent());

        int delivered = relay.relay(10);

        assertEquals(1, delivered);
        assertEquals(List.of(store.pending.get(0).id()), List.copyOf(store.dead.keySet()));
        assertEquals(List.of(DomainEventRoutingKeys.APPOINTMENT_SCHEDULED), sender.routingKeys);
    }

    @Test
    void respectsTheBatchSize() {
        for (int i = 0; i < 5; i++) {
            publisher.publish(DomainEventRoutingKeys.APPOINTMENT_SCHEDULED, OutboxDomainEventPublisherTest.scheduledEvent());
        }

        assertEquals(2, relay.relay(2));
        assertEquals(2, sender.routingKeys.size());
    }

    // ---- B15 / E14: fallos por evento, indisponibilidad global y apartado como dead ----

    private OutboxEvent publishScheduled() {
        publisher.publish(DomainEventRoutingKeys.APPOINTMENT_SCHEDULED, OutboxDomainEventPublisherTest.scheduledEvent());
        return store.pending.get(store.pending.size() - 1);
    }

    @Test
    void aRepeatedlyFailingEventIsSetAsideAsDeadWithAnAlertAndTheNextOneIsDelivered() {
        OutboxEvent poison = publishScheduled();
        OutboxEvent healthy = publishScheduled();
        sender.failFor(poison.id(), () -> new OutboxDeliveryException(OutboxDeliveryException.Kind.RETURNED, poison.id(),
                poison.routingKey(), "NO_ROUTE"));

        // ciclos 1 y 2: el relay se detiene en el evento que falla para no alterar el orden
        assertEquals(0, relay.relayBatch(1).delivered());
        assertEquals(0, relay.relayBatch(1).delivered());
        assertTrue(store.dead.isEmpty());
        assertTrue(alerts.dead.isEmpty());
        assertTrue(store.published.isEmpty(), "nada se borra del outbox mientras no haya confirm");

        // ciclo 3: tercer fallo correlacionado -> dead + alerta y el relay sigue con la fila siguiente
        OutboxRelay.Result third = relay.relayBatch(1);
        assertEquals(1, third.dead());
        assertFalse(third.stopped());
        assertEquals(List.of(poison.id()), List.copyOf(store.dead.keySet()));
        assertEquals(List.of(poison.id()), alerts.dead);
        assertEquals(3, store.attempts.get(poison.id()));

        assertEquals(1, relay.relayBatch(1).delivered());
        assertEquals(List.of(healthy.id()), store.published);
        assertFalse(store.published.contains(poison.id()));
    }

    @Test
    void aTimeoutNeverDeletesTheOutboxRow() {
        OutboxEvent event = publishScheduled();
        sender.failFor(event.id(), () -> new OutboxDeliveryException(OutboxDeliveryException.Kind.TIMEOUT, event.id(),
                event.routingKey(), "sin confirm"));

        OutboxRelay.Result result = relay.relayBatch(1);

        assertEquals(0, result.delivered());
        assertTrue(result.stopped());
        assertTrue(store.published.isEmpty(), "markPublished solo tras confirm");
        assertEquals(1, store.claimBatch(10).size(), "la fila sigue pendiente para el siguiente ciclo");
        assertEquals(1, store.attempts.get(event.id()));
    }

    @Test
    void globalBrokerUnavailabilityStopsWithoutCountingAnAttemptAgainstTheEvent() {
        OutboxEvent first = publishScheduled();
        publishScheduled();
        sender.failFor(first.id(), () -> new OutboxBrokerUnavailableException("conexion rechazada", null));

        for (int cycle = 0; cycle < 10; cycle++) {
            OutboxRelay.Result result = relay.relayBatch(1);
            assertTrue(result.stopped());
            assertEquals(0, result.dead());
        }

        assertTrue(store.dead.isEmpty(), "una caida del broker no convierte eventos sanos en dead");
        assertTrue(store.attempts.isEmpty());
        assertTrue(alerts.dead.isEmpty());
        assertEquals(2, store.claimBatch(10).size());
    }

    @Test
    void aDeadEventKeepsItsRowForReplay() {
        OutboxEvent event = publishScheduled();
        sender.failAlways(event.id(), () -> new OutboxDeliveryException(OutboxDeliveryException.Kind.NACK, event.id(),
                event.routingKey(), "overflow"));

        relay.relayBatch(1);
        relay.relayBatch(1);
        relay.relayBatch(1);

        assertTrue(store.dead.containsKey(event.id()));
        assertTrue(store.published.isEmpty());
        assertTrue(store.pending.contains(event), "dead no borra la fila: se revisa y se reintenta a mano");
        assertEquals(0, relay.relayBatch(1).delivered(), "un dead ya no se reclama");
    }

    @Test
    void deliveryResultsReportDeliveredCount() {
        publishScheduled();
        publishScheduled();

        OutboxRelay.Result result = relay.relayBatch(5);

        assertEquals(2, result.delivered());
        assertEquals(2, result.processed());
        assertFalse(result.stopped());
    }

    @Test
    void errorsStoredAndLoggedNeverContainTheEventPayload() {
        String secret = "diagnostico-diabetes-xyz";
        // Jackson cita el valor invalido en su mensaje: "Cannot deserialize value of type UUID from String <secreto>"
        String badJson = "{\"appointmentId\":\"" + secret + "\"}";
        store.append(new OutboxEvent(UUID.randomUUID(), "appointment.scheduled",
                AppointmentScheduledEvent.class.getName(), badJson, LocalDateTime.now()));
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger)
                org.slf4j.LoggerFactory.getLogger(OutboxRelay.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        ch.qos.logback.classic.Level previous = logger.getLevel();
        logger.setLevel(ch.qos.logback.classic.Level.TRACE);
        try {
            relay.relayBatch(1);
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previous);
        }

        StringBuilder logged = new StringBuilder();
        for (ch.qos.logback.classic.spi.ILoggingEvent event : appender.list) {
            logged.append(event.getFormattedMessage());
            for (var t = event.getThrowableProxy(); t != null; t = t.getCause()) {
                logged.append(t.getMessage());
            }
        }
        assertFalse(logged.toString().contains(secret), logged.toString());
        assertEquals(1, store.dead.size());
        assertFalse(store.dead.values().iterator().next().contains(secret), "last_error sin payload");
    }

    @Test
    void failureReasonsPersistedNeverContainThePayloadEither() {
        OutboxEvent event = publishScheduled();
        sender.failFor(event.id(), () -> new IllegalStateException("fallo con " + event.payload()));

        relay.relayBatch(1);

        String stored = store.failed.get(event.id());
        assertFalse(stored.contains(event.payload()), stored);
    }

    @Test
    void criticalEventsBackOffAlertBeforeDeadAndCanBeReplayedOnceByEventId() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-13T20:00:00Z"));
        OutboxRelay criticalRelay = new OutboxRelay(store, sender, objectMapper, alerts, 5, clock);
        publisher.publish(DomainEventRoutingKeys.PAYMENT_CODI_QUEUED,
                OutboxDomainEventPublisherTest.scheduledEvent());
        OutboxEvent event = store.pending.get(0);
        sender.failAlways(event.id(), () -> new OutboxDeliveryException(OutboxDeliveryException.Kind.NACK,
                event.id(), event.routingKey(), "NO_ROUTE"));

        for (int attempt = 1; attempt <= 5; attempt++) {
            store.now = LocalDateTime.ofInstant(clock.instant(), ZoneId.of("UTC"));
            OutboxRelay.Result result = criticalRelay.relayBatch(1);
            if (attempt < 5) {
                assertTrue(result.stopped());
                assertFalse(store.dead.containsKey(event.id()));
                if (attempt == 4) {
                    assertEquals(List.of(event.id()), alerts.criticalRetry);
                }
                clock.advanceSeconds(1L << attempt);
            } else {
                assertEquals(1, result.dead());
            }
        }

        assertEquals(5, store.attempts.get(event.id()));
        assertTrue(store.dead.containsKey(event.id()));
        sender.failForever.remove(event.id());
        store.now = LocalDateTime.ofInstant(clock.instant(), ZoneId.of("UTC"));
        assertEquals(1, criticalRelay.replayDead(event.id()));
        assertEquals(0, store.attempts.get(event.id()));
        assertEquals(0, criticalRelay.relayBatch(1).delivered(), "el replay espera su backoff inicial");
        clock.advanceSeconds(2);
        store.now = LocalDateTime.ofInstant(clock.instant(), ZoneId.of("UTC"));
        assertEquals(1, criticalRelay.relayBatch(1).delivered());
        assertEquals(List.of(event.id()), sender.sentEventIds);
        assertEquals(0, criticalRelay.replayDead(event.id()), "repetir replay sobre un evento pendiente no duplica");
    }

    @Test
    void ordinaryEventsKeepTheExistingImmediateRetryAndDeadPolicy() {
        OutboxEvent event = publishScheduled();
        sender.failAlways(event.id(), () -> new OutboxDeliveryException(OutboxDeliveryException.Kind.NACK,
                event.id(), event.routingKey(), "NO_ROUTE"));

        relay.relayBatch(1);
        relay.relayBatch(1);
        assertEquals(1, relay.relayBatch(1).dead());

        assertEquals(3, store.attempts.get(event.id()));
        assertTrue(store.dead.containsKey(event.id()));
        assertTrue(alerts.criticalRetry.isEmpty());
    }

    static final class RecordingAlerts implements MessagingAlerts {
        final List<UUID> dead = new ArrayList<>();
        final List<UUID> criticalRetry = new ArrayList<>();

        @Override
        public void outboxCriticalRetry(UUID eventId, String routingKey, int attempts, int maxAttempts,
                                        long backoffSeconds) {
            criticalRetry.add(eventId);
        }

        @Override
        public void outboxEventDead(UUID eventId, String routingKey, int attempts, String reason) {
            dead.add(eventId);
        }

        @Override
        public void queueNotEmpty(String queue, int depth) {
        }
    }

    static final class RecordingSender implements OutboxEventSender {
        final List<UUID> sentEventIds = new ArrayList<>();
        final List<String> routingKeys = new ArrayList<>();
        final List<Object> payloads = new ArrayList<>();
        boolean failNext;
        private final java.util.Map<UUID, java.util.function.Supplier<RuntimeException>> failures = new java.util.HashMap<>();
        private final java.util.Set<UUID> failForever = new java.util.HashSet<>();

        /** Falla una vez por llamada mientras el relay insista (se consume al dispararse). */
        void failFor(UUID id, java.util.function.Supplier<RuntimeException> failure) {
            failures.put(id, failure);
            failForever.add(id);
        }

        void failAlways(UUID id, java.util.function.Supplier<RuntimeException> failure) {
            failFor(id, failure);
        }

        @Override
        public void send(java.util.UUID eventId, String routingKey, Object payload) {
            if (failForever.contains(eventId)) {
                throw failures.get(eventId).get();
            }
            if (failNext) {
                failNext = false;
                throw new IllegalStateException("broker no disponible");
            }
            routingKeys.add(routingKey);
            payloads.add(payload);
            sentEventIds.add(eventId);
        }
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advanceSeconds(long seconds) {
            instant = instant.plusSeconds(seconds);
        }

        @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return instant; }
    }
}
