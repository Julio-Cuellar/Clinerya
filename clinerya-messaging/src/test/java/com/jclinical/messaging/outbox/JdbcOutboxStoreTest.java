package com.jclinical.messaging.outbox;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** El esquema V56 ya admite {@code dead_at} y {@code attempts}: B15 no necesita migracion; el store solo lee {@code attempts}. */
class JdbcOutboxStoreTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcOutboxStore store = new JdbcOutboxStore(jdbc);

    @Test
    @SuppressWarnings("unchecked")
    void claimBatchReadsPendingNonDeadEventsWithTheirAttempts() throws Exception {
        store.claimBatch(1);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<RowMapper<OutboxEvent>> mapper = ArgumentCaptor.forClass(RowMapper.class);
        verify(jdbc).query(sql.capture(), mapper.capture(), eq(1));
        assertTrue(sql.getValue().contains("attempts"));
        assertTrue(sql.getValue().contains("dead_at IS NULL"));
        assertTrue(sql.getValue().contains("FOR UPDATE SKIP LOCKED"));
        assertTrue(sql.getValue().contains("retry-at="));

        ResultSet row = mock(ResultSet.class);
        UUID id = UUID.randomUUID();
        when(row.getObject("id", UUID.class)).thenReturn(id);
        when(row.getString("routing_key")).thenReturn("appointment.scheduled");
        when(row.getString("payload_type")).thenReturn("x.Y");
        when(row.getString("payload")).thenReturn("{}");
        when(row.getTimestamp("created_at")).thenReturn(Timestamp.valueOf(LocalDateTime.of(2026, 12, 12, 10, 0)));
        when(row.getInt("attempts")).thenReturn(4);
        OutboxEvent event = mapper.getValue().mapRow(row, 0);
        assertEquals(4, event.attempts());
        assertEquals(id, event.id());
    }

    @Test
    void markDeadKeepsTheRowAndSetsDeadAt() {
        UUID id = UUID.randomUUID();

        store.markDead(id, "motivo");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), eq("motivo"), eq(id));
        assertTrue(sql.getValue().contains("dead_at"));
        assertTrue(!sql.getValue().toUpperCase().contains("DELETE"));
    }

    @Test
    void markFailedIncrementsAttemptsWithoutDeleting() {
        UUID id = UUID.randomUUID();

        store.markFailed(id, "x");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), eq("x"), eq(id));
        assertTrue(sql.getValue().contains("attempts = attempts + 1"));
    }

    @Test
    void replayByIdResetsAttemptsAndOnlyTouchesDeadRows() {
        UUID id = UUID.randomUUID();
        boolean replayed = store.replayDead(id, LocalDateTime.of(2026, 12, 13, 12, 0));

        assertTrue(!replayed, "JdbcTemplate mock informa que no se actualizó una fila");
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), eq("retry-at=2026-12-13T12:00:00|replay"), eq(id));
        assertTrue(sql.getValue().contains("attempts = 0"));
        assertTrue(sql.getValue().contains("dead_at = NULL"));
        assertTrue(sql.getValue().contains("dead_at IS NOT NULL"));
    }
}
