package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.refund.PaymentRefund;
import com.jclinical.payments.domain.refund.RefundHistoryEntry;
import com.jclinical.payments.domain.refund.RefundStatus;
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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcPaymentRefundsTest {

    private static final UUID ID = UUID.fromString("d0000000-0000-0000-0000-000000000001");
    private static final UUID ACTOR = UUID.fromString("70000000-0000-0000-0000-000000000001");
    private static final Instant NOW = Instant.parse("2026-12-14T16:30:00Z");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcPaymentRefunds refunds = new JdbcPaymentRefunds(jdbc);

    @Test
    @SuppressWarnings("unchecked")
    void lockTransactionReadsTheLedgerRowWithForUpdate() {
        refunds.lockTransaction("tx_1");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq("tx_1"));
        assertTrue(sql.getValue().contains("FROM payments.payment_transactions"));
        assertTrue(sql.getValue().endsWith("FOR UPDATE") || sql.getValue().trim().endsWith("FOR UPDATE"));
    }

    @Test
    void sumActiveRefundsExcludesFailedOnesAndDefaultsToZero() {
        when(jdbc.queryForObject(anyString(), eq(Long.class), eq("tx_1"))).thenReturn(null, 7_000L);

        assertEquals(0L, refunds.sumActiveRefunds("tx_1"));
        assertEquals(7_000L, refunds.sumActiveRefunds("tx_1"));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2)).queryForObject(sql.capture(), eq(Long.class), eq("tx_1"));
        assertTrue(sql.getValue().contains("status <> 'FAILED'"));
    }

    @Test
    void insertWritesTheRefundAndItsFirstHistoryRow() {
        PaymentRefund refund = new PaymentRefund(ID, "k1", "tx_1", 5_000, "MXN", NOW, null, ACTOR, RefundStatus.REQUESTED);

        refunds.insert(refund, new RefundHistoryEntry(ID, RefundStatus.REQUESTED, ACTOR, "REGISTERED", NOW));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(sql.capture(), any(Object[].class));
        assertTrue(sql.getAllValues().get(0).contains("INSERT INTO payments.payment_refunds"));
        assertTrue(sql.getAllValues().get(1).contains("INSERT INTO payments.payment_refund_history"));
    }

    @Test
    void compareAndSetStatusIsGuardedByTheExpectedStatus() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1, 0);

        assertTrue(refunds.compareAndSetStatus(ID, RefundStatus.REQUESTED, RefundStatus.COMPLETED, "ref-1"));
        assertFalse(refunds.compareAndSetStatus(ID, RefundStatus.REQUESTED, RefundStatus.COMPLETED, "ref-1"));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(sql.capture(), any(Object[].class));
        assertTrue(sql.getValue().contains("WHERE refund_id = ? AND status = ?"));
        assertTrue(sql.getValue().contains("COALESCE(?, external_reference)"));
    }

    @Test
    void mapsARefundRow() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("refund_id", UUID.class)).thenReturn(ID);
        when(rs.getString("idempotency_key")).thenReturn("k1");
        when(rs.getString("transaction_id")).thenReturn("tx_1");
        when(rs.getLong("amount_cents")).thenReturn(5_000L);
        when(rs.getString("currency")).thenReturn("MXN");
        when(rs.getTimestamp("refunded_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getString("external_reference")).thenReturn(null);
        when(rs.getObject("actor_staff_id", UUID.class)).thenReturn(ACTOR);
        when(rs.getString("status")).thenReturn("FAILED");

        PaymentRefund refund = JdbcPaymentRefunds.map(rs);

        assertEquals(new PaymentRefund(ID, "k1", "tx_1", 5_000, "MXN", NOW, null, ACTOR, RefundStatus.FAILED), refund);
    }

    @Test
    void overRefundedQuerySumsOnlyActiveRefundsAgainstTheLedgerAmount() {
        when(jdbc.queryForList(anyString(), eq(String.class))).thenReturn(List.of("tx_1"));

        assertEquals(List.of("tx_1"), refunds.findOverRefundedTransactionIds());

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForList(sql.capture(), eq(String.class));
        assertTrue(sql.getValue().contains("r.status <> 'FAILED'"));
        assertTrue(sql.getValue().contains("> t.amount_cents"));
    }
}
