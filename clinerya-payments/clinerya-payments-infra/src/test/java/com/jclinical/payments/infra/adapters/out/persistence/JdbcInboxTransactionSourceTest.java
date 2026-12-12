package com.jclinical.payments.infra.adapters.out.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.ledger.InboxTransaction;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcInboxTransactionSourceTest {

    private static final UUID INTENT = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcInboxTransactionSource source =
            new JdbcInboxTransactionSource(jdbc, new ObjectMapper(), Set.of("codi.qr.payment_received", "codi.pn.payment_received"));

    private ResultSet row(String body, Long amount) throws SQLException {
        return row(body, amount, "codi.qr.payment_received");
    }

    private ResultSet row(String body, Long amount, String eventType) throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("event_type")).thenReturn(eventType);
        when(rs.getString("webhook_id")).thenReturn("w1");
        when(rs.getString("status")).thenReturn("PROCESSED");
        when(rs.getString("transaction_id")).thenReturn("tx_1");
        when(rs.getObject("intent_id", UUID.class)).thenReturn(INTENT);
        when(rs.getString("charge_id")).thenReturn("chg_1");
        when(rs.getObject("paid_amount_cents", Long.class)).thenReturn(amount);
        when(rs.getString("raw_body")).thenReturn(body);
        return rs;
    }

    @Test
    void readsDatePaidInUnixSecondsAndAssumesMxnForCodiEvents() throws SQLException {
        InboxTransaction tx = source.map(row("{\"datePaid\":1790724818,\"amount\":150}", 15_000L));

        assertEquals(Instant.ofEpochSecond(1_790_724_818L), tx.paidAt());
        assertEquals("MXN", tx.currency());
        assertEquals(15_000L, tx.amountCents());
        assertEquals(INTENT, tx.intentId());
    }

    @Test
    void whatTheBodyDoesNotSayStaysNullInsteadOfBeingInvented() throws SQLException {
        for (String body : new String[]{"{}", "not json", "{\"datePaid\":\"ayer\"}", "{\"datePaid\":1.5}", "{\"datePaid\":-1}", null}) {
            assertNull(source.map(row(body, 1L)).paidAt(), String.valueOf(body));
        }
    }

    @Test
    void currencyIsNotInventedForEventsThatAreNotCodi() throws SQLException {
        assertNull(source.map(row("{\"datePaid\":1790724818}", 1L, "otro.evento")).currency());
        assertNull(source.map(row("{}", 1L, null)).currency());
    }

    @Test
    @SuppressWarnings("unchecked")
    void queriesOnlyNonDuplicateSettledRowsNotYetInTheLedgerOldestFirst() {
        source.pending(500);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), any(Object[].class));
        String text = sql.getValue();
        assertTrue(text.contains("b.status <> 'DUPLICATE'"));
        assertTrue(text.contains("NOT EXISTS (SELECT 1 FROM payments.payment_transactions"));
        assertTrue(text.contains("b.event_type IN"));
        assertTrue(text.contains("ORDER BY b.received_at, b.webhook_id"));
        assertTrue(text.contains("LIMIT ?"));
    }
}
