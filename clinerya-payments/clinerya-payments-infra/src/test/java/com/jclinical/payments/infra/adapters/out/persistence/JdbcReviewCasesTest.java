package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.review.CaseLogEntry;
import com.jclinical.payments.domain.review.CaseOpenResult;
import com.jclinical.payments.domain.review.ReviewCase;
import com.jclinical.payments.domain.review.ReviewCaseStatus;
import com.jclinical.payments.domain.review.ReviewCaseType;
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
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcReviewCasesTest {

    private static final UUID CASE_ID = UUID.fromString("c0000000-0000-0000-0000-000000000001");
    private static final UUID INTENT = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final Instant NOW = Instant.parse("2026-12-14T16:30:00Z");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcReviewCases cases = new JdbcReviewCases(jdbc);

    private static ReviewCase newCase(String transactionId) {
        return ReviewCase.open(CASE_ID, CLINIC, INTENT, transactionId, ReviewCaseType.DUPLICATE, null, NOW);
    }

    @Test
    void aNewCaseIsInsertedWithItsOpeningLogEntry() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);

        CaseOpenResult result = cases.openIfAbsent(newCase("tx_2"),
                CaseLogEntry.opened(CASE_ID, ReviewCaseType.DUPLICATE, null, NOW));

        assertTrue(result.created());
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(sql.capture(), any(Object[].class));
        assertTrue(sql.getAllValues().get(0).contains("INSERT INTO payments.payment_review_cases"));
        assertTrue(sql.getAllValues().get(0).contains("ON CONFLICT DO NOTHING"));
        assertTrue(sql.getAllValues().get(1).contains("INSERT INTO payments.payment_review_case_log"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void anExistingCaseWithATransactionIsFoundByTransactionAndTypeAndNothingElseIsWritten() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
        ReviewCase existing = newCase("tx_2");
        when(jdbc.query(anyString(), any(RowMapper.class), eq("tx_2"), eq("DUPLICATE"))).thenReturn(List.of(existing));

        CaseOpenResult result = cases.openIfAbsent(newCase("tx_2"),
                CaseLogEntry.opened(CASE_ID, ReviewCaseType.DUPLICATE, null, NOW));

        assertFalse(result.created());
        assertEquals(existing, result.reviewCase());
        verify(jdbc, org.mockito.Mockito.times(1)).update(anyString(), any(Object[].class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void anExistingCaseWithoutTransactionIsFoundByIntentAndType() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
        ReviewCase existing = ReviewCase.open(CASE_ID, CLINIC, INTENT, null, ReviewCaseType.FRAUD_TIMEOUT, null, NOW);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(INTENT), eq("FRAUD_TIMEOUT"))).thenReturn(List.of(existing));

        CaseOpenResult result = cases.openIfAbsent(existing,
                CaseLogEntry.opened(CASE_ID, ReviewCaseType.FRAUD_TIMEOUT, null, NOW));

        assertFalse(result.created());
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, atLeastOnce()).query(sql.capture(), any(RowMapper.class), eq(INTENT), eq("FRAUD_TIMEOUT"));
        assertTrue(sql.getValue().contains("transaction_id IS NULL"));
    }

    @Test
    void mapsARowIncludingNullableColumns() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(CASE_ID);
        when(rs.getObject("clinic_id", UUID.class)).thenReturn(CLINIC);
        when(rs.getObject("intent_id", UUID.class)).thenReturn(INTENT);
        when(rs.getString("transaction_id")).thenReturn(null);
        when(rs.getString("case_type")).thenReturn("SLOT_LOST");
        when(rs.getString("status")).thenReturn("OPEN");
        when(rs.getString("accounting_disposition")).thenReturn(null);
        when(rs.getString("note")).thenReturn("n");
        when(rs.getTimestamp("opened_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getTimestamp("resolved_at")).thenReturn(null);
        when(rs.getString("resolution_note")).thenReturn(null);

        ReviewCase mapped = JdbcReviewCases.map(rs);

        assertEquals(ReviewCaseType.SLOT_LOST, mapped.type());
        assertEquals(ReviewCaseStatus.OPEN, mapped.status());
        assertNull(mapped.transactionId());
        assertNull(mapped.disposition());
        assertNull(mapped.resolvedAt());
        assertEquals(NOW, mapped.openedAt());
    }

    @Test
    void lookupsByTransactionDoNotWrite() {
        cases.findByTransaction("tx_2");
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void dispositionAndResolutionAreCompareAndSetsOnTheOpenStatus() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1, 0, 1, 0);

        assertTrue(cases.setDisposition(CASE_ID, com.jclinical.payments.domain.review.AccountingDisposition.REFUND));
        assertFalse(cases.setDisposition(CASE_ID, com.jclinical.payments.domain.review.AccountingDisposition.REFUND));
        assertTrue(cases.resolve(CASE_ID, NOW, "nota de resolucion"));
        assertFalse(cases.resolve(CASE_ID, NOW, "nota de resolucion"));

        List<org.mockito.invocation.Invocation> calls = List.copyOf(org.mockito.Mockito.mockingDetails(jdbc).getInvocations());
        String setSql = calls.get(0).getArguments()[0].toString();
        assertTrue(setSql.contains("SET accounting_disposition = ?"));
        assertTrue(setSql.contains("WHERE id = ? AND status = 'OPEN'"));
        assertEquals("REFUND", calls.get(0).getArguments()[1]);
        String resolveSql = calls.get(2).getArguments()[0].toString();
        assertTrue(resolveSql.contains("SET status = 'RESOLVED', resolved_at = ?, resolution_note = ?"));
        assertTrue(resolveSql.contains("WHERE id = ? AND status = 'OPEN'"));
        assertTrue(resolveSql.contains("(transaction_id IS NULL OR accounting_disposition IS NOT NULL)"));
        assertEquals(Timestamp.from(NOW), calls.get(2).getArguments()[1]);
        assertEquals("nota de resolucion", calls.get(2).getArguments()[2]);
        assertEquals(CASE_ID, calls.get(2).getArguments()[3]);
    }

    @Test
    void appendLogInsertsEveryFieldOfTheEntry() {
        UUID staff = UUID.fromString("70000000-0000-0000-0000-000000000001");

        cases.appendLog(new CaseLogEntry(CASE_ID, "RESOLVED", staff, "ADMIN", "OPEN", "RESOLVED", "nota", NOW));

        Object[] args = org.mockito.Mockito.mockingDetails(jdbc).getInvocations().iterator().next().getArguments();
        assertTrue(args[0].toString().contains("INSERT INTO payments.payment_review_case_log"));
        assertEquals(List.of(CASE_ID, "RESOLVED", staff, "ADMIN", "OPEN", "RESOLVED", "nota", Timestamp.from(NOW)),
                java.util.Arrays.asList(args).subList(1, args.length));
    }

    @Test
    @SuppressWarnings("unchecked")
    void theLogIsReadInInsertionOrderAndOpenCasesAreFilteredByClinic() {
        cases.log(CASE_ID);
        cases.findOpenByClinic(CLINIC, 25);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(CASE_ID));
        assertTrue(sql.getValue().contains("WHERE case_id = ? ORDER BY id"));
        ArgumentCaptor<String> open = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(open.capture(), any(RowMapper.class), eq(CLINIC), eq(25));
        assertTrue(open.getValue().contains("WHERE clinic_id = ? AND status = 'OPEN'"));
        assertTrue(open.getValue().contains("ORDER BY opened_at, id LIMIT ?"));
    }

    @Test
    void mapsALogRow() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("case_id", UUID.class)).thenReturn(CASE_ID);
        when(rs.getString("action")).thenReturn("OPENED");
        when(rs.getObject("actor_staff_id", UUID.class)).thenReturn(null);
        when(rs.getString("actor_role")).thenReturn("SYSTEM");
        when(rs.getString("from_status")).thenReturn(null);
        when(rs.getString("to_status")).thenReturn("OPEN");
        when(rs.getString("note")).thenReturn("DUPLICATE");
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));

        CaseLogEntry entry = JdbcReviewCases.mapLog(rs);

        assertEquals(new CaseLogEntry(CASE_ID, "OPENED", null, "SYSTEM", null, "OPEN", "DUPLICATE", NOW), entry);
    }
}
