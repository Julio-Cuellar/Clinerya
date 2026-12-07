package com.jclinical.billing.infra.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.billing.domain.ports.out.TransactionRunnerPort;
import com.jclinical.billing.infra.adapters.out.persistence.BillingOutboxRow;
import com.jclinical.billing.infra.adapters.out.persistence.BillingOutboxStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BillingOutboxDispatcherTest {

    private static final TransactionRunnerPort DIRECT = new TransactionRunnerPort() {
        @Override
        public <T> T inTransaction(java.util.function.Supplier<T> work) {
            return work.get();
        }
    };

    private static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");

    private final List<BillingOutboxRow> due = new ArrayList<>();
    private final List<String> log = new ArrayList<>();
    private final List<Object> published = new ArrayList<>();
    private final List<Instant> nextAttempts = new ArrayList<>();
    private RuntimeException brokerFailure;
    private int claimedLimit;

    private final BillingOutboxStore store = new BillingOutboxStore() {
        @Override
        public List<BillingOutboxRow> claimDue(int limit, Instant now) {
            claimedLimit = limit;
            return List.copyOf(due);
        }

        @Override
        public void markPublished(UUID id, Instant at) {
            log.add("published:" + id);
        }

        @Override
        public void markFailed(UUID id, String error, Instant nextAttemptAt) {
            log.add("failed:" + id);
            nextAttempts.add(nextAttemptAt);
        }

        @Override
        public void markDead(UUID id, String error) {
            log.add("dead:" + id);
        }

        @Override
        public int purgePublishedBefore(Instant cutoff) {
            log.add("purge:" + cutoff);
            return 3;
        }
    };

    private final BillingOutboxDispatcher dispatcher = new BillingOutboxDispatcher(
            store,
            (routingKey, payload) -> {
                if (brokerFailure != null) {
                    throw brokerFailure;
                }
                published.add(routingKey + "|" + payload);
            },
            new ObjectMapper(),
            DIRECT,
            Clock.fixed(NOW, ZoneOffset.UTC),
            50);

    private static BillingOutboxRow row(UUID id, String key, String json, int attempts) {
        return new BillingOutboxRow(id, key, json, attempts);
    }

    @Test
    void publishesEachDueRowInOrderAndMarksItPublished() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        due.add(row(a, "billing.invoice.paid", "{\"invoiceId\":\"in_1\"}", 0));
        due.add(row(b, "billing.entitlement.changed", "{\"status\":\"ACTIVE\"}", 0));

        int count = dispatcher.dispatchBatch();

        assertEquals(2, count);
        assertEquals(50, claimedLimit);
        assertEquals(List.of("billing.invoice.paid|{invoiceId=in_1}",
                "billing.entitlement.changed|{status=ACTIVE}"), published);
        assertEquals(List.of("published:" + a, "published:" + b), log);
    }

    @Test
    void aBrokerFailureSchedulesARetryWithBackoffAndStopsTheBatchToKeepOrder() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        due.add(row(a, "billing.invoice.paid", "{}", 2));
        due.add(row(b, "billing.invoice.paid", "{}", 0));
        brokerFailure = new IllegalStateException("broker down");

        int count = dispatcher.dispatchBatch();

        assertEquals(0, count);
        assertEquals(List.of("failed:" + a), log);
        assertEquals(NOW.plus(Duration.ofSeconds(20)), nextAttempts.get(0));
    }

    @Test
    void theRetryDelayGrowsButNeverPassesFifteenMinutes() {
        due.add(row(UUID.randomUUID(), "billing.invoice.paid", "{}", 30));
        brokerFailure = new IllegalStateException("broker down");

        dispatcher.dispatchBatch();

        assertEquals(NOW.plus(Duration.ofMinutes(15)), nextAttempts.get(0));
    }

    @Test
    void anUnreadablePayloadIsParkedAsDeadAndTheRestKeepsFlowing() {
        UUID bad = UUID.randomUUID();
        UUID good = UUID.randomUUID();
        due.add(row(bad, "billing.invoice.paid", "no es json", 0));
        due.add(row(good, "billing.invoice.paid", "{}", 0));

        int count = dispatcher.dispatchBatch();

        assertEquals(1, count);
        assertEquals(List.of("dead:" + bad, "published:" + good), log);
    }

    @Test
    void anEmptyQueueDoesNothing() {
        assertEquals(0, dispatcher.dispatchBatch());
        assertTrue(log.isEmpty());
    }

    @Test
    void runNeverThrowsEvenIfTheStoreFails() {
        BillingOutboxDispatcher broken = new BillingOutboxDispatcher(
                new BillingOutboxStore() {
                    @Override
                    public List<BillingOutboxRow> claimDue(int limit, Instant now) {
                        throw new IllegalStateException("db down");
                    }

                    @Override
                    public void markPublished(UUID id, Instant at) {
                    }

                    @Override
                    public void markFailed(UUID id, String error, Instant nextAttemptAt) {
                    }

                    @Override
                    public void markDead(UUID id, String error) {
                    }

                    @Override
                    public int purgePublishedBefore(Instant cutoff) {
                        return 0;
                    }
                },
                (k, p) -> { },
                new ObjectMapper(),
                DIRECT,
                Clock.fixed(NOW, ZoneOffset.UTC),
                10);

        org.junit.jupiter.api.Assertions.assertDoesNotThrow(broken::run);
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(broken::purge);
    }

    @Test
    void purgeRemovesPublishedRowsOlderThanAWeek() {
        dispatcher.purge();

        assertEquals(List.of("purge:" + NOW.minus(Duration.ofDays(7))), log);
    }

    @Test
    void convertsAMapPayloadForThePublisher() {
        due.add(row(UUID.randomUUID(), "billing.invoice.paid", "{\"amountPaidCents\":59900}", 0));

        dispatcher.dispatchBatch();

        assertEquals(List.of("billing.invoice.paid|{amountPaidCents=59900}"), published);
        Map<String, Object> unused = Map.of();
        assertTrue(unused.isEmpty());
    }
}
