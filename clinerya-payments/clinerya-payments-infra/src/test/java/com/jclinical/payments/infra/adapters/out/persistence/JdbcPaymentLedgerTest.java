package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.ledger.LedgerAppendResult;
import com.jclinical.payments.domain.ledger.LedgerImmutableFieldMismatchException;
import com.jclinical.payments.domain.ledger.LedgerSource;
import com.jclinical.payments.domain.ledger.PaymentTransaction;
import com.jclinical.payments.domain.ledger.TransactionClass;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcPaymentLedgerTest {

    private static final UUID INTENT = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final Instant PAID_AT = Instant.parse("2026-12-14T15:00:00Z");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcPaymentLedger ledger = new JdbcPaymentLedger(jdbc);

    private static PaymentTransaction tx(long amount, TransactionClass cls) {
        return new PaymentTransaction("tx_1", INTENT, CLINIC, "chg_1", amount, "MXN", PAID_AT, cls, LedgerSource.WEBHOOK);
    }

    @SuppressWarnings("unchecked")
    private void existingRow(PaymentTransaction row) {
        when(jdbc.query(anyString(), any(RowMapper.class), eq("tx_1"))).thenReturn(List.of(row));
    }

    @Test
    void aNewTransactionIsInsertedWithOnConflictDoNothingAndReportsAppended() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);

        assertEquals(LedgerAppendResult.APPENDED, ledger.append(tx(15_000, TransactionClass.PRIMARY)));

        List<Object> call = java.util.Arrays.asList(
                mockingDetails(jdbc).getInvocations().iterator().next().getArguments());
        assertTrue(call.get(0).toString().contains("INSERT INTO payments.payment_transactions"));
        assertTrue(call.get(0).toString().contains("ON CONFLICT DO NOTHING"));
        assertEquals(List.of("tx_1", INTENT, CLINIC, "chg_1", 15_000L, "MXN", Timestamp.from(PAID_AT), "PRIMARY", "WEBHOOK"),
                call.subList(1, call.size()));
    }

    @Test
    void anIdenticalExistingRowIsAlreadyRecordedEvenWithAnotherClass() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
        existingRow(tx(15_000, TransactionClass.DUPLICATE));

        assertEquals(LedgerAppendResult.ALREADY_RECORDED, ledger.append(tx(15_000, TransactionClass.PRIMARY)));
    }

    @Test
    void anExistingRowWithDifferentImmutableFieldsFailsExplicitly() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
        existingRow(tx(15_000, TransactionClass.PRIMARY));

        LedgerImmutableFieldMismatchException error = assertThrows(LedgerImmutableFieldMismatchException.class,
                () -> ledger.append(tx(15_001, TransactionClass.PRIMARY)));
        assertEquals(List.of("amountCents"), error.fields());
    }

    @Test
    @SuppressWarnings("unchecked")
    void whenNothingWasInsertedAndTheTransactionIsAbsentThePrimaryIndexWon() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
        when(jdbc.query(anyString(), any(RowMapper.class), eq("tx_1"))).thenReturn(List.of());

        assertEquals(LedgerAppendResult.PRIMARY_TAKEN, ledger.append(tx(15_000, TransactionClass.PRIMARY)));
    }

    @Test
    void theLedgerNeverIssuesUpdateOrDeleteStatements() {
        for (String sql : JdbcPaymentLedger.statements()) {
            String upper = sql.toUpperCase();
            assertFalse(upper.contains("UPDATE ") && !upper.contains("FOR UPDATE"), sql);
            assertFalse(upper.contains("DELETE "), sql);
            assertFalse(upper.contains("TRUNCATE"), sql);
        }
    }

    @Test
    void mapsARowIntoATransaction() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("transaction_id")).thenReturn("tx_1");
        when(rs.getObject("intent_id", UUID.class)).thenReturn(INTENT);
        when(rs.getObject("clinic_id", UUID.class)).thenReturn(CLINIC);
        when(rs.getString("charge_id")).thenReturn("chg_1");
        when(rs.getLong("amount_cents")).thenReturn(15_000L);
        when(rs.getString("currency")).thenReturn("MXN");
        when(rs.getTimestamp("paid_at")).thenReturn(Timestamp.from(PAID_AT));
        when(rs.getString("transaction_class")).thenReturn("LATE");
        when(rs.getString("source")).thenReturn("BACKFILL_INTENT");

        assertEquals(new PaymentTransaction("tx_1", INTENT, CLINIC, "chg_1", 15_000, "MXN", PAID_AT,
                TransactionClass.LATE, LedgerSource.BACKFILL_INTENT), JdbcPaymentLedger.map(rs));
    }

    @Test
    @SuppressWarnings("unchecked")
    void findPrimaryAndFindByIntentFilterByIntent() {
        ledger.findPrimary(INTENT);
        ledger.findByIntent(INTENT);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2)).query(sql.capture(), any(RowMapper.class), eq(INTENT));
        assertTrue(sql.getAllValues().get(0).contains("transaction_class = 'PRIMARY'"));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }
}
