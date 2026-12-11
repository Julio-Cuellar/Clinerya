package com.jclinical.agenda.domain.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static com.jclinical.agenda.domain.model.AppointmentStatus.CANCELLED;
import static com.jclinical.agenda.domain.model.AppointmentStatus.COMPLETED;
import static com.jclinical.agenda.domain.model.AppointmentStatus.CONFIRMED;
import static com.jclinical.agenda.domain.model.AppointmentStatus.NO_SHOW;
import static com.jclinical.agenda.domain.model.AppointmentStatus.SCHEDULED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CLINYA-90: la prueba de ruptura marco una cita SCHEDULED como COMPLETED sin pasar por CONFIRMED.
 * Matriz completa (5 x 5) de transiciones: el flujo valido es
 * SCHEDULED -> CONFIRMED -> COMPLETED y de cualquier estado vivo se puede cancelar o marcar
 * "No asistio"; COMPLETED, CANCELLED y NO_SHOW son terminales y repetir el estado tampoco es valido.
 */
class AppointmentStatusTransitionMatrixTest {

    private static final Map<AppointmentStatus, Set<AppointmentStatus>> ALLOWED = Map.of(
            SCHEDULED, Set.of(CONFIRMED, CANCELLED, NO_SHOW),
            CONFIRMED, Set.of(COMPLETED, CANCELLED, NO_SHOW),
            COMPLETED, Set.of(),
            CANCELLED, Set.of(),
            NO_SHOW, Set.of());

    static Stream<Arguments> everyPair() {
        return Stream.of(AppointmentStatus.values()).flatMap(from -> Stream.of(AppointmentStatus.values())
                .map(to -> Arguments.of(from, to, ALLOWED.get(from).contains(to))));
    }

    @ParameterizedTest(name = "{0} -> {1}: permitida = {2}")
    @MethodSource("everyPair")
    void transitionMatrix(AppointmentStatus from, AppointmentStatus to, boolean allowed) {
        Appointment appointment = Appointment.builder().status(from).build();

        if (allowed) {
            appointment.transitionTo(to);
            assertEquals(to, appointment.getStatus());
        } else {
            assertThrows(IllegalStateException.class, () -> appointment.transitionTo(to),
                    from + " -> " + to + " debe rechazarse");
            assertEquals(from, appointment.getStatus(), "una transicion rechazada no cambia el estado");
        }
    }

    @Test
    void completingAScheduledAppointmentExplainsThatItMustBeConfirmedFirst() {
        Appointment appointment = Appointment.builder().status(SCHEDULED).build();

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> appointment.transitionTo(COMPLETED));

        assertTrue(error.getMessage().contains("Programada") && error.getMessage().contains("Completada"), error.getMessage());
        assertTrue(error.getMessage().contains("Confirmada"), "debe indicar el paso valido: " + error.getMessage());
    }

    @Test
    void cancellingFollowsTheSameTable() {
        Appointment attended = Appointment.builder().status(COMPLETED).build();
        Appointment open = Appointment.builder().status(CONFIRMED).build();

        assertThrows(IllegalStateException.class, () -> attended.cancel("motivo", null));
        open.cancel("motivo", null);

        assertEquals(CANCELLED, open.getStatus());
        assertEquals("motivo", open.getCancellationReason());
    }
}
