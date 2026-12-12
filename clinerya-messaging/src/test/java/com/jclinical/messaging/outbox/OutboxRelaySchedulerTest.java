package com.jclinical.messaging.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.jclinical.core.events.DomainEventRoutingKeys;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B15 / R-14: lote pequeno en bucle. {@code batch-size=1} repetido mientras haya filas, con tope de 20
 * publicaciones por ciclo, y cada publicacion en su propia transaccion para que un ACK seguido de un
 * rollback solo pueda duplicar UN evento.
 */
class OutboxRelaySchedulerTest {

    private final InMemoryOutboxStore store = new InMemoryOutboxStore();
    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();
    private final OutboxDomainEventPublisher publisher =
            new OutboxDomainEventPublisher(store, objectMapper, Clock.systemUTC());
    private final OutboxRelayTest.RecordingSender sender = new OutboxRelayTest.RecordingSender();
    private final CountingTransactionManager transactions = new CountingTransactionManager();
    private final OutboxRelay relay = new OutboxRelay(store, sender, objectMapper);

    private OutboxRelayScheduler scheduler(int batchSize, int maxPerCycle) {
        return new OutboxRelayScheduler(relay, new TransactionTemplate(transactions), batchSize, maxPerCycle);
    }

    private void publish(int count) {
        for (int i = 0; i < count; i++) {
            publisher.publish(DomainEventRoutingKeys.APPOINTMENT_SCHEDULED, OutboxDomainEventPublisherTest.scheduledEvent());
        }
    }

    @Test
    void deliversAtMostTwentyEventsPerCycleOneByOne() {
        publish(30);

        scheduler(1, 20).relayPending();

        assertEquals(20, sender.routingKeys.size());
        assertEquals(10, store.claimBatch(100).size());
        assertEquals(20, transactions.committed, "una transaccion por publicacion");
    }

    @Test
    void theCapCannotBeRaisedAboveTwentyByConfiguration() {
        publish(30);

        scheduler(1, 500).relayPending();

        assertEquals(20, sender.routingKeys.size());
    }

    @Test
    void theBatchDefaultsToOneEventPerTransaction() {
        assertEquals(1, OutboxRelayScheduler.DEFAULT_BATCH_SIZE);
        assertEquals(20, OutboxRelayScheduler.MAX_PUBLICATIONS_PER_CYCLE);
    }

    @Test
    void stopsTheCycleAtTheFirstBrokerFailure() {
        publish(5);
        sender.failNext = true;

        scheduler(1, 20).relayPending();

        assertTrue(sender.routingKeys.isEmpty());
        assertEquals(1, transactions.committed, "el ciclo se corta; el siguiente reintenta el mismo evento");
        assertEquals(1, store.failed.size());
    }

    @Test
    void stopsWhenThereIsNothingPending() {
        scheduler(1, 20).relayPending();

        assertEquals(1, transactions.committed);
    }

    @Test
    void continuesPastADeadEventWithinTheSameCycle() {
        store.append(new OutboxEvent(UUID.randomUUID(), "legacy.event", "com.jclinical.core.events.NoLongerExists",
                "{}", java.time.LocalDateTime.now()));
        publish(2);

        scheduler(1, 20).relayPending();

        assertEquals(2, sender.routingKeys.size());
        assertEquals(1, store.dead.size());
    }

    static final class CountingTransactionManager implements PlatformTransactionManager {
        int committed;
        final List<String> log = new ArrayList<>();

        @Override
        public TransactionStatus getTransaction(org.springframework.transaction.TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
            committed++;
        }

        @Override
        public void rollback(TransactionStatus status) {
            log.add("rollback");
        }
    }
}
