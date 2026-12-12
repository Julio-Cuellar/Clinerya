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
            new JdbcInboxTransactionSource(jdbc, new ObjectMapper(), Set.of("payment.completed"));

    private ResultSet row(String body, Long amount) throws SQLException {
        ResultSet rs = mock(ResultSet.class);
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
    void readsPaidAtAndCurrencyFromTheProvisionalPathsOfTheBody() throws SQLException {
        InboxTransaction tx = source.map(row("{\"data\":{\"paidAt\":\"2026-12-14T15:00:00Z\",\"currency\":\"MXN\"}}", 15_000L));

        assertEquals(Instant.parse("2026-12-14T15:00:00Z"), tx.paidAt());
        assertEquals("MXN", tx.currency());
        assertEquals(15_000L, tx.amountCents());
        assertEquals(INTENT, tx.intentId());
    }

    @Test
    void whatTheBodyDoesNotSayStaysNullInsteadOfBeingInvented() throws SQLException {
        for (String body : new String[]{"{}", "not json", "{\"data\":{\"paidAt\":\"ayer\",\"currency\":\"pesos\"}}", null}) {
            InboxTransaction tx = source.map(row(body, 1L));
            assertNull(tx.paidAt(), String.valueOf(body));
            assertNull(tx.currency(), String.valueOf(body));
        }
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
