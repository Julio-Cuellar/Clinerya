package com.jclinical.automation.infra.adapters.out.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.model.AppointmentRequest.Status;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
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
 * I3 / I12 / M5: la solicitud cambia de estado solo por compare-and-set en el UPDATE y el barrido de pagos
 * repite su predicado unico dentro del UPDATE (la adopcion de un evento de pago y el barrido compiten por la
 * misma fila: gana exactamente uno). No hay PostgreSQL en la prueba: se verifica el SQL y las filas afectadas.
 */
class JdbcAppointmentRequestPaymentTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 12, 9, 0);
    private static final Instant CUTOFF = Instant.parse("2026-12-12T15:00:00Z");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcAppointmentRequestRepository repository =
            new JdbcAppointmentRequestRepository(jdbc, new ProposedOptionsCodec(new ObjectMapper()));

    @Test
    void saveWritesThePaymentColumnsOnInsertButNeverOverwritesThemOnConflict() {
        repository.save(awaiting());

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), any(Object[].class));
        String statement = sql.getValue();
        assertTrue(statement.contains("valid_until"), statement);
        assertTrue(statement.contains("payment_event_adopted"), statement);
        assertTrue(statement.contains("active_intent_id"), statement);
        assertTrue(statement.contains("active_attempt"), statement);
        assertTrue(statement.contains("deposit_cents"), statement);
        String onConflict = statement.substring(statement.indexOf("ON CONFLICT"));
        assertFalse(onConflict.contains("valid_until"), "el upsert no pisa la cota de pago: solo el CAS la escribe");
        assertFalse(onConflict.contains("payment_event_adopted"), onConflict);
    }

    @Test
    void compareAndSetUpdatesTheRowOnlyFromTheExpectedStatus() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1, 0);
        AppointmentRequest next = awaiting();

        assertTrue(repository.compareAndSet(Status.PENDING, next));
        assertFalse(repository.compareAndSet(Status.PENDING, next), "otra transaccion ya la movio");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(sql.capture(), any(Object[].class));
        String statement = sql.getAllValues().get(0);
        assertTrue(statement.contains("WHERE id = ? AND clinic_id = ? AND status = ?"), statement);
        assertTrue(statement.contains("hold_id = ?"), statement);
        assertTrue(statement.contains("valid_until = ?"), statement);
        assertTrue(statement.contains("active_attempt = ?"), statement);
    }

    @Test
    void compareAndSetPaymentAlsoGuardsTheAttemptAndTheIntentSoOnlyOneEventWins() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1, 0);
        AppointmentRequest next = awaiting();
        UUID intent = UUID.randomUUID();

        assertTrue(repository.compareAndSetPayment(Status.AWAITING_PAYMENT, 2, intent, next));
        assertFalse(repository.compareAndSetPayment(Status.AWAITING_PAYMENT, 2, null, next), "otro evento ya la movio");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(sql.capture(), any(Object[].class));
        String statement = sql.getAllValues().get(0).replaceAll("\\s+", " ");
        assertTrue(statement.contains("WHERE id = ? AND clinic_id = ? AND status = ? AND active_attempt = ? "
                + "AND active_intent_id IS NOT DISTINCT FROM ?"), statement);
        assertTrue(statement.contains("payment_event_adopted = ?") && statement.contains("hold_id = ?"), statement);
    }

    @Test
    void expiringTheSweepableRequestRepeatsTheSinglePredicateOfI12InsideTheUpdate() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1, 0);
        UUID requestId = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();

        assertTrue(repository.expireIfSweepable(requestId, clinicId, CUTOFF));
        assertFalse(repository.expireIfSweepable(requestId, clinicId, CUTOFF), "un evento de pago aplicado la protege");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(sql.capture(), any(Object[].class));
        String statement = sql.getAllValues().get(0).replaceAll("\\s+", " ");
        assertTrue(statement.contains("SET status = 'EXPIRED'"), statement);
        assertTrue(statement.contains("status = 'AWAITING_PAYMENT' AND payment_event_adopted = FALSE AND valid_until < ?"),
                statement);
    }

    @Test
    void theSweepCandidatesAreTheAwaitingPaymentRequestsWithoutAnAdoptedPaymentEvent() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

        assertTrue(repository.findAwaitingPaymentSweepable(CUTOFF).isEmpty());

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object> arg = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), arg.capture());
        String statement = sql.getValue().replaceAll("\\s+", " ");
        assertTrue(statement.contains("status = 'AWAITING_PAYMENT' AND payment_event_adopted = FALSE AND valid_until < ?"),
                statement);
        assertEquals(OffsetDateTime.ofInstant(CUTOFF, ZoneOffset.UTC), arg.getValue());
    }

    private static AppointmentRequest awaiting() {
        return new AppointmentRequest(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Ana",
                "5215512345678", UUID.randomUUID(), "Dra. B", NOW.plusDays(1), NOW.plusDays(1).plusMinutes(30),
                UUID.randomUUID(), Status.PENDING, List.of(), null, null, NOW.minusHours(1), null, null, null)
                .awaitingPayment(UUID.randomUUID(), NOW.plusDays(1), NOW.plusDays(1).plusMinutes(30), 50_000L,
                        Instant.parse("2026-12-12T15:30:00Z"), NOW);
    }
}
