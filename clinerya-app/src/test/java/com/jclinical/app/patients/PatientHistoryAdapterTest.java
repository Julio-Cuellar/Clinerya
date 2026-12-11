package com.jclinical.app.patients;

import com.jclinical.agenda.domain.model.Appointment;
import com.jclinical.agenda.domain.ports.out.AppointmentRepositoryPort;
import com.jclinical.cash.domain.model.Ticket;
import com.jclinical.cash.domain.ports.out.TicketRepositoryPort;
import com.jclinical.records.domain.model.ClinicalNote;
import com.jclinical.records.domain.ports.out.ClinicalNoteRepositoryPort;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PatientHistoryAdapterTest {

    private final UUID patientId = UUID.randomUUID();
    private final UUID clinicId = UUID.randomUUID();
    private final AppointmentRepositoryPort appointments = mock(AppointmentRepositoryPort.class);
    private final ClinicalNoteRepositoryPort clinicalNotes = mock(ClinicalNoteRepositoryPort.class);
    private final TicketRepositoryPort tickets = mock(TicketRepositoryPort.class);
    private final PatientHistoryAdapter adapter = new PatientHistoryAdapter(appointments, clinicalNotes, tickets);

    @Test
    void detectsAppointmentsFromClinicScopedRepositoryWithoutUserReadPermission() {
        when(appointments.findByPatientIdAndClinicId(patientId, clinicId))
                .thenReturn(List.of(mock(Appointment.class)));

        assertTrue(adapter.hasHistory(patientId, clinicId));

        verify(appointments).findByPatientIdAndClinicId(patientId, clinicId);
        verifyNoInteractions(clinicalNotes, tickets);
    }

    @Test
    void detectsClinicalNotesFromClinicScopedRepositoryWithoutUserReadPermission() {
        when(appointments.findByPatientIdAndClinicId(patientId, clinicId)).thenReturn(List.of());
        when(clinicalNotes.findByPatientIdAndClinicIdOrderByCreatedAtDesc(patientId, clinicId))
                .thenReturn(List.of(mock(ClinicalNote.class)));

        assertTrue(adapter.hasHistory(patientId, clinicId));

        verify(appointments).findByPatientIdAndClinicId(patientId, clinicId);
        verify(clinicalNotes).findByPatientIdAndClinicIdOrderByCreatedAtDesc(patientId, clinicId);
        verifyNoInteractions(tickets);
    }

    @Test
    void detectsTicketsFromClinicScopedRepositoryWithoutUserReadPermission() {
        when(appointments.findByPatientIdAndClinicId(patientId, clinicId)).thenReturn(List.of());
        when(clinicalNotes.findByPatientIdAndClinicIdOrderByCreatedAtDesc(patientId, clinicId))
                .thenReturn(List.of());
        when(tickets.findByPatientIdAndClinicId(patientId, clinicId)).thenReturn(List.of(mock(Ticket.class)));

        assertTrue(adapter.hasHistory(patientId, clinicId));

        verify(appointments).findByPatientIdAndClinicId(patientId, clinicId);
        verify(clinicalNotes).findByPatientIdAndClinicIdOrderByCreatedAtDesc(patientId, clinicId);
        verify(tickets).findByPatientIdAndClinicId(patientId, clinicId);
    }

    @Test
    void returnsFalseForPatientWithoutHistoryAndChecksEverySourceWithinClinic() {
        when(appointments.findByPatientIdAndClinicId(patientId, clinicId)).thenReturn(List.of());
        when(clinicalNotes.findByPatientIdAndClinicIdOrderByCreatedAtDesc(patientId, clinicId))
                .thenReturn(List.of());
        when(tickets.findByPatientIdAndClinicId(patientId, clinicId)).thenReturn(List.of());

        assertFalse(adapter.hasHistory(patientId, clinicId));

        verify(appointments).findByPatientIdAndClinicId(patientId, clinicId);
        verify(clinicalNotes).findByPatientIdAndClinicIdOrderByCreatedAtDesc(patientId, clinicId);
        verify(tickets).findByPatientIdAndClinicId(patientId, clinicId);
    }
}
