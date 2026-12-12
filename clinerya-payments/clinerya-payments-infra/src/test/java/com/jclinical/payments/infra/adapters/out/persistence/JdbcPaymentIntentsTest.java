package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.intent.IntentSnapshot;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcPaymentIntentsTest {

    private static final UUID ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final Instant EXPIRES = Instant.parse("2026-12-14T16:00:00Z");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcPaymentIntents intents = new JdbcPaymentIntents(jdbc);

    @Test
    @SuppressWarnings("unchecked")
    void lockAndFindLocksTheIntentRowAndResolvesThePrimaryFromTheLedgerFirst() {
        intents.lockAndFind(ID);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(ID));
        String text = sql.getValue();
        assertTrue(text.contains("FOR UPDATE OF i"));
        assertTrue(text.contains("COALESCE((SELECT t.transaction_id FROM payments.payment_transactions t"));
        assertTrue(text.contains("t.transaction_class = 'PRIMARY'"));
        assertTrue(text.contains("i.pey_transaction_id"));
    }

    @Test
    void compareAndSetIsAnUpdateGuardedByTheExpectedStatusAndReportsAffectedRows() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1, 0);

        assertTrue(intents.compareAndSetStatus(ID, PaymentIntentStatus.EXPIRED, PaymentIntentStatus.REVIEW_REQUIRED));
        assertFalse(intents.compareAndSetStatus(ID, PaymentIntentStatus.EXPIRED, PaymentIntentStatus.REVIEW_REQUIRED));

        List<Object> call = java.util.Arrays.asList(
                mockingDetails(jdbc).getInvocations().iterator().next().getArguments());
        String sql = call.get(0).toString();
        assertTrue(sql.contains("SET status = ?"));
        assertTrue(sql.contains("WHERE id = ? AND status = ?"));
        assertTrue(sql.contains("version = version + 1"));
        assertEquals(List.of("REVIEW_REQUIRED", ID, "EXPIRED"), call.subList(1, call.size()));
    }

    @Test
    void mapsARowWithNullableColumns() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(ID);
        when(rs.getObject("clinic_id", UUID.class)).thenReturn(UUID.randomUUID());
        when(rs.getObject("appointment_request_id", UUID.class)).thenReturn(UUID.randomUUID());
        when(rs.getInt("attempt_number")).thenReturn(2);
        when(rs.getObject("hold_id", UUID.class)).thenReturn(null);
        when(rs.getString("status")).thenReturn("EXPIRED");
        when(rs.getString("pey_charge_id")).thenReturn("chg_1");
        when(rs.getLong("amount_cents")).thenReturn(15_000L);
        when(rs.getString("currency")).thenReturn("MXN");
        when(rs.getTimestamp("expires_at")).thenReturn(Timestamp.from(EXPIRES));
        when(rs.getString("primary_transaction_id")).thenReturn("tx_1");
        when(rs.getObject("paid_amount_cents", Long.class)).thenReturn(null);
        when(rs.getTimestamp("paid_at")).thenReturn(null);
        when(rs.getString("failure_reason")).thenReturn(null);

        IntentSnapshot snapshot = JdbcPaymentIntents.map(rs);

        assertEquals(PaymentIntentStatus.EXPIRED, snapshot.status());
        assertEquals(2, snapshot.attemptNumber());
        assertEquals(EXPIRES, snapshot.expiresAt());
        assertEquals("tx_1", snapshot.primaryTransactionId());
        assertNull(snapshot.holdId());
        assertNull(snapshot.paidAt());
        assertTrue(snapshot.hasRecordedPayment());
    }

    @Test
    void theOverrideIsACompareAndSetFromReviewRequiredGuardedByASettledPaymentInTheWhereClause() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1, 0);

        assertTrue(intents.overrideReviewToPaid(ID));
        assertFalse(intents.overrideReviewToPaid(ID));

        List<Object> call = java.util.Arrays.asList(
                mockingDetails(jdbc).getInvocations().iterator().next().getArguments());
        String sql = call.get(0).toString();
        assertTrue(sql.contains("SET status = 'PAID'"));
        assertTrue(sql.contains("i.status = 'REVIEW_REQUIRED'"));
        assertTrue(sql.contains("p.transaction_class = 'PRIMARY'"));
        assertTrue(sql.contains("p.transaction_id IS NOT NULL OR (i.paid_at IS NOT NULL AND i.paid_amount_cents IS NOT NULL)"));
        assertTrue(sql.contains("paid_amount_cents = COALESCE(i.paid_amount_cents, p.amount_cents)"));
        assertTrue(sql.contains("paid_at = COALESCE(i.paid_at, p.paid_at)"));
        assertTrue(sql.contains("version = i.version + 1"));
        assertEquals(List.of(ID), call.subList(1, call.size()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void intentsInReviewWithoutAnyCaseAreListedOldestFirstWithTheBatchLimit() {
        intents.findReviewRequiredWithoutCase(50);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(50));
        String text = sql.getValue();
        assertTrue(text.contains("i.status = 'REVIEW_REQUIRED'"));
        assertTrue(text.contains("NOT EXISTS (SELECT 1 FROM payments.payment_review_cases c WHERE c.intent_id = i.id)"));
        assertTrue(text.contains("ORDER BY i.updated_at, i.id"));
        assertTrue(text.contains("LIMIT ?"));
        assertFalse(text.contains("FOR UPDATE"), "se bloquea cada intent al abrir su caso, no todo el lote");
    }
}
