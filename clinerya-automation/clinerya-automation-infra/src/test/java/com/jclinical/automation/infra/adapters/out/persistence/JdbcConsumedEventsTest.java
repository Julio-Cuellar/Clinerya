package com.jclinical.automation.infra.adapters.out.persistence;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** I6: el inbox {@code automation.consumed_events} se escribe con ON CONFLICT DO NOTHING; solo la primera vez aplica. */
class JdbcConsumedEventsTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcConsumedEvents inbox = new JdbcConsumedEvents(jdbc);

    @Test
    void theFirstInsertIsNewAndTheConflictIsAReplay() {
        UUID eventId = UUID.randomUUID();
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1, 0);

        assertTrue(inbox.markConsumed(eventId));
        assertFalse(inbox.markConsumed(eventId));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(sql.capture(), any(Object[].class));
        String statement = sql.getValue().replaceAll("\\s+", " ");
        assertTrue(statement.contains("INSERT INTO automation.consumed_events"), statement);
        assertTrue(statement.contains("ON CONFLICT (event_id) DO NOTHING"), statement);
    }
}
