package com.jclinical.billing.infra.adapters.out.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.jclinical.core.events.BillingInvoicePaidEvent;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class BillingOutboxJdbcTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    @Test
    void enqueueStoresTheEventAsJsonWithItsRoutingKey() {
        JdbcBillingOutbox outbox = new JdbcBillingOutbox(jdbc, new ObjectMapper().registerModule(new JavaTimeModule()));
        BillingInvoicePaidEvent event = new BillingInvoicePaidEvent("stripe-invoice:in_1", UUID.randomUUID(), "sub_1",
                "in_1", "PRO", 59_900L, "mxn", Instant.parse("2026-12-08T10:00:00Z"));

        outbox.enqueue("billing.invoice.paid", event);

        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).update(contains("INSERT INTO billing.event_outbox"), args.capture(), args.capture(), args.capture());
        List<Object> values = args.getAllValues();
        assertEquals("billing.invoice.paid", values.get(1));
        String json = (String) values.get(2);
        org.junit.jupiter.api.Assertions.assertTrue(json.contains("\"invoiceId\":\"in_1\""));
        org.junit.jupiter.api.Assertions.assertTrue(json.contains("\"amountPaidCents\":59900"));
    }

    @Test
    void anEventThatCannotBeSerializedFailsTheTransactionInsteadOfBeingLost() {
        JdbcBillingOutbox outbox = new JdbcBillingOutbox(jdbc, new ObjectMapper());

        assertThrows(IllegalStateException.class, () -> outbox.enqueue("billing.invoice.paid", new Object()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void claimDueLocksTheRowsSkippingTheOnesAnotherNodeHolds() {
        JdbcBillingOutboxStore store = new JdbcBillingOutboxStore(jdbc);
        BillingOutboxRow row = new BillingOutboxRow(UUID.randomUUID(), "billing.invoice.paid", "{}", 0);
        when(jdbc.query(contains("FOR UPDATE SKIP LOCKED"), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of(row));

        assertEquals(List.of(row), store.claimDue(10, Instant.now()));
    }

    @Test
    void markingUpdatesTheRowState() {
        JdbcBillingOutboxStore store = new JdbcBillingOutboxStore(jdbc);
        UUID id = UUID.randomUUID();

        store.markPublished(id, Instant.now());
        store.markFailed(id, "x".repeat(900), Instant.now());
        store.markDead(id, "malformado");

        verify(jdbc).update(contains("published_at"), any(Object[].class));
        verify(jdbc).update(contains("attempts = attempts + 1"), any(Object[].class));
        verify(jdbc).update(contains("dead_at"), any(Object[].class));
    }

    @Test
    void purgeDeletesOnlyPublishedRowsBeforeTheCutoff() {
        JdbcBillingOutboxStore store = new JdbcBillingOutboxStore(jdbc);
        when(jdbc.update(contains("published_at < ?"), any(Object[].class))).thenReturn(4);

        assertEquals(4, store.purgePublishedBefore(Instant.now()));
    }
}
