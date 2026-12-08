package com.jclinical.integrations.infra.service;

import com.jclinical.agenda.domain.model.Appointment;
import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase;
import com.jclinical.core.events.AppointmentCancelledEvent;
import com.jclinical.core.events.AppointmentDeletedEvent;
import com.jclinical.core.events.AppointmentRescheduledEvent;
import com.jclinical.core.events.AppointmentScheduledEvent;
import com.jclinical.integrations.domain.model.ExternalCalendarEvent;
import com.jclinical.integrations.domain.model.ExternalEventStatus;
import com.jclinical.integrations.domain.ports.in.ManageExternalCalendarEventsUseCase;
import com.jclinical.integrations.domain.ports.out.ExternalCalendarEventRepositoryPort;
import com.jclinical.integrations.infra.adapters.in.messaging.GoogleCalendarSyncListener;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExternalCalendarEventHandlingTest {

    @Mock CalendarSyncOrchestrator syncOrchestrator;
    @Mock ExternalCalendarEventRepositoryPort eventRepository;
    @Mock ManageExternalCalendarEventsUseCase externalEvents;
    @Mock ManageAppointmentsUseCase appointments;

    @Test
    void listenerForwardsAllAppointmentEventTypesToSyncOrchestrator() {
        GoogleCalendarSyncListener listener = new GoogleCalendarSyncListener(syncOrchestrator);
        UUID clinicId = UUID.randomUUID();
        UUID appointmentId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        LocalDateTime start = LocalDateTime.now();
        LocalDateTime end = start.plusHours(1);
        listener.onAppointmentScheduled(new AppointmentScheduledEvent(eventId, clinicId, appointmentId, staffId, start, end, start,
                null, null, null, null, null));
        listener.onAppointmentRescheduled(new AppointmentRescheduledEvent(eventId, clinicId, appointmentId, start, end, start,
                null, null, null, null));
        listener.onAppointmentCancelled(new AppointmentCancelledEvent(eventId, clinicId, appointmentId, start,
                null, null, null, null));
        listener.onAppointmentDeleted(new AppointmentDeletedEvent(eventId, clinicId, appointmentId, staffId, "google-1", start));

        verify(syncOrchestrator).onAppointmentScheduled(clinicId, appointmentId, staffId, start, end);
        verify(syncOrchestrator).onAppointmentRescheduled(clinicId, appointmentId, start, end);
        verify(syncOrchestrator).onAppointmentCancelled(clinicId, appointmentId);
        verify(syncOrchestrator).onAppointmentDeleted(clinicId, staffId, "google-1");
    }

    @Test
    void linksPendingExternalEventAndCreatesAppointmentBeforeMarkingAndAttaching() {
        ExternalEventLinkingOrchestrator orchestrator = new ExternalEventLinkingOrchestrator(eventRepository, externalEvents, appointments);
        UUID clinicId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        UUID appointmentId = UUID.randomUUID();
        LocalDateTime start = LocalDateTime.now();
        ExternalCalendarEvent event = ExternalCalendarEvent.builder().id(eventId).clinicId(clinicId).staffId(staffId)
                .googleEventId("google-evt").summary(" Google consultation ").startTime(start).endTime(start.plusHours(1))
                .status(ExternalEventStatus.PENDING_REVIEW).build();
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(event));
        when(appointments.createAppointment(org.mockito.ArgumentMatchers.eq(clinicId),
                org.mockito.ArgumentMatchers.any(ManageAppointmentsUseCase.CreateAppointmentCommand.class)))
                .thenReturn(Appointment.builder().id(appointmentId).build());

        orchestrator.linkEventToPatient(clinicId, actorId, eventId, patientId, "  ");

        ArgumentCaptor<ManageAppointmentsUseCase.CreateAppointmentCommand> command =
                ArgumentCaptor.forClass(ManageAppointmentsUseCase.CreateAppointmentCommand.class);
        verify(appointments).createAppointment(org.mockito.ArgumentMatchers.eq(clinicId), command.capture());
        assertEquals(patientId, command.getValue().patientId());
        assertEquals(staffId, command.getValue().doctorStaffId());
        assertEquals(" Google consultation ", command.getValue().reason());
        assertEquals(start, command.getValue().scheduledStart());
        verify(externalEvents).markAsLinked(clinicId, actorId, eventId, appointmentId);
        verify(appointments).attachExternalCalendarEvent(appointmentId, clinicId, "google-evt");
    }

    @Test
    void rejectsUnknownWrongClinicAndAlreadyProcessedEventsBeforeCreatingAppointment() {
        ExternalEventLinkingOrchestrator orchestrator = new ExternalEventLinkingOrchestrator(eventRepository, externalEvents, appointments);
        UUID clinicId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        when(eventRepository.findById(eventId)).thenReturn(Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> orchestrator.linkEventToPatient(clinicId, UUID.randomUUID(), eventId, patientId, null));
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(ExternalCalendarEvent.builder()
                .clinicId(UUID.randomUUID()).status(ExternalEventStatus.PENDING_REVIEW).build()));
        assertThrows(IllegalArgumentException.class, () -> orchestrator.linkEventToPatient(clinicId, UUID.randomUUID(), eventId, patientId, null));
        when(eventRepository.findById(eventId)).thenReturn(Optional.of(ExternalCalendarEvent.builder()
                .clinicId(clinicId).status(ExternalEventStatus.LINKED).build()));
        assertThrows(IllegalStateException.class, () -> orchestrator.linkEventToPatient(clinicId, UUID.randomUUID(), eventId, patientId, null));
    }
}
