package com.jclinical.integrations.infra.service;

import com.jclinical.agenda.domain.model.Appointment;
import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase;
import com.jclinical.integrations.domain.model.CalendarCredentials;
import com.jclinical.integrations.domain.model.CalendarEventDraft;
import com.jclinical.integrations.domain.ports.out.CalendarCredentialsRepositoryPort;
import com.jclinical.integrations.domain.ports.out.CalendarEventPort;
import com.jclinical.patients.domain.model.Patient;
import com.jclinical.patients.domain.ports.in.GetPatientUseCase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CalendarSyncOrchestratorTest {

    @Mock CalendarCredentialsRepositoryPort credentialsRepository;
    @Mock CredentialsTokenRefresher tokenRefresher;
    @Mock CalendarEventPort calendarEvents;
    @Mock ManageAppointmentsUseCase appointments;
    @Mock GetPatientUseCase patients;

    private CalendarSyncOrchestrator orchestrator;
    private UUID clinicId;
    private UUID staffId;
    private UUID appointmentId;
    private UUID patientId;
    private CalendarCredentials credentials;

    @BeforeEach
    void setUp() {
        orchestrator = new CalendarSyncOrchestrator(credentialsRepository, tokenRefresher, calendarEvents, appointments, patients);
        clinicId = UUID.randomUUID();
        staffId = UUID.randomUUID();
        appointmentId = UUID.randomUUID();
        patientId = UUID.randomUUID();
        credentials = CalendarCredentials.builder().clinicId(clinicId).staffId(staffId).accessToken("access").build();
    }

    @Test
    void createsCalendarEventWithPatientNameAndLinksReturnedEventId() {
        LocalDateTime start = LocalDateTime.now();
        LocalDateTime end = start.plusHours(1);
        Appointment appointment = appointment(null);
        when(credentialsRepository.findByClinicIdAndStaffId(clinicId, staffId)).thenReturn(Optional.of(credentials));
        when(tokenRefresher.ensureFreshToken(credentials)).thenReturn(credentials);
        when(appointments.getAppointment(appointmentId, clinicId)).thenReturn(appointment);
        when(patients.getPatientById(patientId)).thenReturn(Optional.of(Patient.builder()
                .firstName("Ana").lastNamePaterno("López").build()));
        when(calendarEvents.createEvent(any(), any())).thenReturn("google-id");

        orchestrator.onAppointmentScheduled(clinicId, appointmentId, staffId, start, end);

        ArgumentCaptor<CalendarEventDraft> draft = ArgumentCaptor.forClass(CalendarEventDraft.class);
        verify(calendarEvents).createEvent(org.mockito.ArgumentMatchers.eq(credentials), draft.capture());
        assertEquals("Cita médica - Ana López", draft.getValue().summary());
        assertEquals("Limpieza", draft.getValue().description());
        assertEquals(start, draft.getValue().start());
        assertEquals(end, draft.getValue().end());
        assertEquals(appointmentId, draft.getValue().appointmentId());
        verify(appointments).attachExternalCalendarEvent(appointmentId, clinicId, "google-id");
    }

    @Test
    void skipsAppointmentLookupWithoutCredentialsAndUsesDefaultSummaryWhenPatientMissing() {
        LocalDateTime start = LocalDateTime.now();
        when(credentialsRepository.findByClinicIdAndStaffId(clinicId, staffId)).thenReturn(Optional.empty());
        orchestrator.onAppointmentScheduled(clinicId, appointmentId, staffId, start, start.plusMinutes(30));
        verify(appointments, never()).getAppointment(any(), any());
        verify(calendarEvents, never()).createEvent(any(), any());

        Appointment appointment = appointment(null);
        when(credentialsRepository.findByClinicIdAndStaffId(clinicId, staffId)).thenReturn(Optional.of(credentials));
        when(tokenRefresher.ensureFreshToken(credentials)).thenReturn(credentials);
        when(appointments.getAppointment(appointmentId, clinicId)).thenReturn(appointment);
        when(patients.getPatientById(patientId)).thenReturn(Optional.empty());
        when(calendarEvents.createEvent(any(), any())).thenReturn(null);
        orchestrator.onAppointmentScheduled(clinicId, appointmentId, staffId, start, start.plusMinutes(30));
        ArgumentCaptor<CalendarEventDraft> draft = ArgumentCaptor.forClass(CalendarEventDraft.class);
        verify(calendarEvents).createEvent(org.mockito.ArgumentMatchers.eq(credentials), draft.capture());
        assertEquals("Cita médica", draft.getValue().summary());
        verify(appointments, never()).attachExternalCalendarEvent(org.mockito.ArgumentMatchers.eq(appointmentId),
                org.mockito.ArgumentMatchers.eq(clinicId), any());
    }

    @Test
    void updatesOrDeletesExistingEventOnlyWhenItIsLinkedAndCredentialsExist() {
        Appointment unlinked = appointment(null);
        LocalDateTime start = LocalDateTime.now();
        when(appointments.getAppointment(appointmentId, clinicId)).thenReturn(unlinked);
        orchestrator.onAppointmentRescheduled(clinicId, appointmentId, start, start.plusHours(2));
        verify(credentialsRepository, never()).findByClinicIdAndStaffId(any(), any());

        Appointment linked = appointment("google-existing");
        when(appointments.getAppointment(appointmentId, clinicId)).thenReturn(linked);
        when(credentialsRepository.findByClinicIdAndStaffId(clinicId, staffId)).thenReturn(Optional.of(credentials), Optional.empty());
        when(tokenRefresher.ensureFreshToken(credentials)).thenReturn(credentials);
        when(patients.getPatientById(patientId)).thenReturn(Optional.empty());
        orchestrator.onAppointmentRescheduled(clinicId, appointmentId, start, start.plusHours(2));
        verify(calendarEvents).updateEvent(org.mockito.ArgumentMatchers.eq(credentials),
                org.mockito.ArgumentMatchers.eq("google-existing"), any(CalendarEventDraft.class));

        orchestrator.onAppointmentCancelled(clinicId, appointmentId);
        verify(calendarEvents, never()).deleteEvent(any(), any());
        when(credentialsRepository.findByClinicIdAndStaffId(clinicId, staffId)).thenReturn(Optional.of(credentials));
        orchestrator.onAppointmentCancelled(clinicId, appointmentId);
        verify(calendarEvents).deleteEvent(credentials, "google-existing");
    }

    @Test
    void deletedAppointmentsDeleteByEventIdWithoutFetchingAppointment() {
        when(credentialsRepository.findByClinicIdAndStaffId(clinicId, staffId)).thenReturn(Optional.of(credentials));
        when(tokenRefresher.ensureFreshToken(credentials)).thenReturn(credentials);
        orchestrator.onAppointmentDeleted(clinicId, staffId, null);
        orchestrator.onAppointmentDeleted(clinicId, staffId, "deleted-event");
        verify(calendarEvents).deleteEvent(credentials, "deleted-event");
        verify(appointments, never()).getAppointment(any(), any());
    }

    private Appointment appointment(String externalId) {
        return Appointment.builder().id(appointmentId).clinicId(clinicId).doctorStaffId(staffId).patientId(patientId)
                .reason("Limpieza").externalCalendarEventId(externalId).build();
    }
}
