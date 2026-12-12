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
}
