package com.jclinical.app.patients;

import com.jclinical.agenda.domain.model.Appointment;
import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase;
import com.jclinical.cash.domain.model.Ticket;
import com.jclinical.cash.domain.ports.in.ManageTicketsUseCase;
import com.jclinical.records.domain.model.ClinicalNote;
import com.jclinical.records.domain.ports.in.ManageClinicalNoteUseCase;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PatientHistoryAdapterTest {

    private final UUID patientId = UUID.randomUUID();
    private final UUID clinicId = UUID.randomUUID();
    private final UUID actingUserId = UUID.randomUUID();
    private final ManageAppointmentsUseCase appointments = mock(ManageAppointmentsUseCase.class);
    private final ManageClinicalNoteUseCase clinicalNotes = mock(ManageClinicalNoteUseCase.class);
    private final ManageTicketsUseCase tickets = mock(ManageTicketsUseCase.class);
    private final CurrentUserResolver currentUserResolver = mock(CurrentUserResolver.class);
    private final PatientHistoryAdapter adapter = new PatientHistoryAdapter(
            appointments, clinicalNotes, tickets, currentUserResolver);

    @Test
    void reportsHistoryWhenPatientHasAppointmentsUsingActingUser() {
        when(currentUserResolver.getCurrentUserId()).thenReturn(actingUserId);
        when(appointments.listByPatient(actingUserId, patientId, clinicId)).thenReturn(List.of(mock(Appointment.class)));

        assertTrue(adapter.hasHistory(patientId, clinicId));

        verify(appointments).listByPatient(actingUserId, patientId, clinicId);
    }

    @Test
    void reportsHistoryWhenPatientHasClinicalNotesUsingActingUser() {
        when(currentUserResolver.getCurrentUserId()).thenReturn(actingUserId);
        when(appointments.listByPatient(actingUserId, patientId, clinicId)).thenReturn(List.of());
        when(clinicalNotes.getClinicalNotesByPatient(patientId, clinicId, actingUserId))
                .thenReturn(List.of(mock(ClinicalNote.class)));

        assertTrue(adapter.hasHistory(patientId, clinicId));

        verify(appointments).listByPatient(actingUserId, patientId, clinicId);
        verify(clinicalNotes).getClinicalNotesByPatient(patientId, clinicId, actingUserId);
    }

    @Test
    void reportsHistoryWhenPatientHasTicketsUsingActingUser() {
        when(currentUserResolver.getCurrentUserId()).thenReturn(actingUserId);
        when(appointments.listByPatient(actingUserId, patientId, clinicId)).thenReturn(List.of());
        when(clinicalNotes.getClinicalNotesByPatient(patientId, clinicId, actingUserId)).thenReturn(List.of());
        when(tickets.listByPatient(actingUserId, patientId, clinicId)).thenReturn(List.of(mock(Ticket.class)));

        assertTrue(adapter.hasHistory(patientId, clinicId));

        verify(appointments).listByPatient(actingUserId, patientId, clinicId);
        verify(clinicalNotes).getClinicalNotesByPatient(patientId, clinicId, actingUserId);
        verify(tickets).listByPatient(actingUserId, patientId, clinicId);
    }

    @Test
    void reportsNoHistoryAfterCheckingAllThreeSources() {
        when(currentUserResolver.getCurrentUserId()).thenReturn(actingUserId);
        when(appointments.listByPatient(actingUserId, patientId, clinicId)).thenReturn(List.of());
        when(clinicalNotes.getClinicalNotesByPatient(patientId, clinicId, actingUserId)).thenReturn(List.of());
        when(tickets.listByPatient(actingUserId, patientId, clinicId)).thenReturn(List.of());

        assertFalse(adapter.hasHistory(patientId, clinicId));

        verify(appointments).listByPatient(actingUserId, patientId, clinicId);
        verify(clinicalNotes).getClinicalNotesByPatient(patientId, clinicId, actingUserId);
        verify(tickets).listByPatient(actingUserId, patientId, clinicId);
    }
}
