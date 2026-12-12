package com.jclinical.agenda.infra.adapters.out.onlinebooking;

import com.jclinical.agenda.domain.model.SlotHold;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * E13: las mutaciones del apartado son CAS en el UPDATE (estado esperado en el WHERE) y ningun upsert pisa
 * un apartado existente. No hay PostgreSQL en la prueba: se verifica el SQL emitido y su lectura de filas
 * afectadas; la carrera real se cubre en IT-12.
 */
class JdbcSlotHoldRepositoryTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcSlotHoldRepository repository = new JdbcSlotHoldRepository(jdbc);
    private final UUID holdId = UUID.randomUUID();
    private final UUID clinicId = UUID.randomUUID();

    @Test
    void saveNeverOverwritesAnExistingHold() {
        LocalDateTime now = LocalDateTime.of(2026, 9, 28, 8, 0);
        SlotHold hold = new SlotHold(holdId, clinicId, UUID.randomUUID(), now, now.plusMinutes(30), now.plusHours(1),
                UUID.randomUUID(), SlotHold.Status.ACTIVE, now);

        repository.save(hold);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), any(Object[].class));
        assertTrue(sql.getValue().contains("ON CONFLICT (id) DO NOTHING"), sql.getValue());
        assertFalse(sql.getValue().contains("DO UPDATE"), sql.getValue());
    }

    @Test
    void transitionIsACompareAndSetOnTheExpectedStatus() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1, 0);

        assertTrue(repository.transitionStatus(holdId, clinicId, SlotHold.Status.ACTIVE, SlotHold.Status.RELEASED));
        assertFalse(repository.transitionStatus(holdId, clinicId, SlotHold.Status.ACTIVE, SlotHold.Status.RELEASED));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(sql.capture(), args.capture(), args.capture(), args.capture(), args.capture());
        assertTrue(sql.getAllValues().get(0).contains("WHERE id = ? AND clinic_id = ? AND status = ?"));
        assertEquals("RELEASED", args.getAllValues().get(0));
        assertEquals("ACTIVE", args.getAllValues().get(3));
    }

    @Test
    void extendOnlyTouchesAnActiveHoldThatHasNotExpiredAndNeverShortens() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(java.util.List.of());
        LocalDateTime now = LocalDateTime.of(2026, 9, 28, 8, 0);

        assertTrue(repository.extendActive(holdId, clinicId, now.plusMinutes(30), now).isEmpty());

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), any(Object[].class));
        String statement = sql.getValue();
        assertTrue(statement.contains("GREATEST(expires_at, ?)"), statement);
        assertTrue(statement.contains("status = 'ACTIVE' AND expires_at > ?"), statement);
        assertTrue(statement.contains("RETURNING"), statement);
    }
}
