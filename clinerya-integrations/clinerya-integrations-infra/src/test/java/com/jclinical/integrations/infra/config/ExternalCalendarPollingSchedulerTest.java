package com.jclinical.integrations.infra.config;

import com.jclinical.agenda.domain.model.Appointment;
import com.jclinical.agenda.domain.model.AppointmentStatus;
import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase;
import com.jclinical.agenda.domain.ports.out.AppointmentRepositoryPort;
import com.jclinical.integrations.domain.model.CalendarCredentials;
import com.jclinical.integrations.domain.ports.out.CalendarCredentialsRepositoryPort;
import com.jclinical.integrations.domain.ports.out.CalendarEventPort;
import com.jclinical.integrations.domain.ports.out.ExternalCalendarEventRepositoryPort;
import com.jclinical.integrations.infra.service.CredentialsTokenRefresher;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.web.reactive.function.client.WebClientRequestException;

import java.io.IOException;
import java.net.URI;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExternalCalendarPollingSchedulerTest {

    private final CalendarCredentialsRepositoryPort credentials = mock(CalendarCredentialsRepositoryPort.class);
    private final CredentialsTokenRefresher tokenRefresher = mock(CredentialsTokenRefresher.class);
    private final CalendarEventPort calendar = mock(CalendarEventPort.class);
    private final ExternalCalendarEventRepositoryPort externalEvents = mock(ExternalCalendarEventRepositoryPort.class);
    private final ManageAppointmentsUseCase appointments = mock(ManageAppointmentsUseCase.class);
    private final AppointmentRepositoryPort appointmentRepository = mock(AppointmentRepositoryPort.class);
    private final ExternalCalendarPollingScheduler scheduler = new ExternalCalendarPollingScheduler(
            credentials, tokenRefresher, calendar, externalEvents, appointments, appointmentRepository);

    @Test
    void clearsInvalidSyncTokenAndSkipsEventProcessing() {
        CalendarCredentials account = credentials(false);
        when(credentials.findAll()).thenReturn(List.of(account));
        when(tokenRefresher.ensureFreshToken(account)).thenReturn(account);
        when(calendar.listEvents(account, "sync-1")).thenReturn(new CalendarEventPort.EventsPage(List.of(), null, true));

        scheduler.pollExternalEvents();

        org.junit.jupiter.api.Assertions.assertNull(account.getCalendarSyncToken());
        verify(credentials).save(account);
        verify(appointments, never()).createAppointment(any(), any());
    }

    @Test
    void importsAndReconcilesEventsWithoutLettingOneBadEventBlockTheBatch() {
        CalendarCredentials account = credentials(false);
        UUID clinicId = account.getClinicId();
        LocalDateTime base = LocalDateTime.now().plusDays(2).withSecond(0).withNano(0);
        Appointment cancelled = appointment("cancelled", AppointmentStatus.SCHEDULED, base, base.plusHours(1));
        Appointment rescheduled = appointment("move", AppointmentStatus.CONFIRMED, base, base.plusHours(1));
        Appointment unchanged = appointment("same", AppointmentStatus.SCHEDULED, base, base.plusHours(1));
        when(credentials.findAll()).thenReturn(List.of(account));
        when(tokenRefresher.ensureFreshToken(account)).thenReturn(account);
        when(calendar.listEvents(account, "sync-1")).thenReturn(new CalendarEventPort.EventsPage(List.of(
                event("cancel", "Cancelación", base, base.plusHours(1), true, false),
                event("move", "Cambio", base.plusHours(2), base.plusHours(3), false, false),
                event("same", "Sin cambio", base, base.plusHours(1), false, false),
                event("own", "Propio", base, base.plusHours(1), false, true),
                event("past", "Pasado", LocalDateTime.now().minusDays(1), LocalDateTime.now(), false, false),
                event("bad", "Inválido", null, null, false, false),
                event("new", "  ", base.plusDays(1), base.plusDays(1).plusHours(1), false, false)
        ), "sync-2", false));
        when(appointmentRepository.findByClinicIdAndExternalCalendarEventId(clinicId, "cancel"))
                .thenReturn(Optional.of(cancelled));
        when(appointmentRepository.findByClinicIdAndExternalCalendarEventId(clinicId, "move"))
                .thenReturn(Optional.of(rescheduled));
        when(appointmentRepository.findByClinicIdAndExternalCalendarEventId(clinicId, "same"))
                .thenReturn(Optional.of(unchanged));
        when(appointmentRepository.findByClinicIdAndExternalCalendarEventId(clinicId, "own"))
                .thenReturn(Optional.empty());
        when(appointmentRepository.findByClinicIdAndExternalCalendarEventId(clinicId, "past"))
                .thenReturn(Optional.empty());
        when(appointmentRepository.findByClinicIdAndExternalCalendarEventId(clinicId, "new"))
                .thenReturn(Optional.empty());
        UUID createdId = UUID.randomUUID();
        when(appointments.createAppointment(eq(clinicId), any(ManageAppointmentsUseCase.CreateAppointmentCommand.class)))
                .thenReturn(Appointment.builder().id(createdId).build());

        scheduler.pollExternalEvents();

        verify(appointments).transitionStatus(cancelled.getId(), clinicId, AppointmentStatus.CANCELLED, null, null);
        verify(appointments).rescheduleAppointment(rescheduled.getId(), clinicId, base.plusHours(2), base.plusHours(3), true);
        verify(appointments, org.mockito.Mockito.times(1)).createAppointment(eq(clinicId), any());
        verify(appointments).attachExternalCalendarEvent(createdId, clinicId, "new");
        verify(appointments, never()).transitionStatus(unchanged.getId(), clinicId, AppointmentStatus.CANCELLED, null, null);
        verify(credentials).save(account);
        org.junit.jupiter.api.Assertions.assertEquals("sync-2", account.getCalendarSyncToken());
    }

    @Test
    void doesNotCancelAppointmentsAlreadyInTerminalStatesAndDoesNotSaveUnchangedTokens() {
        CalendarCredentials account = credentials(true);
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        Appointment noShow = appointment("no-show", AppointmentStatus.NO_SHOW, start, start.plusHours(1));
        when(credentials.findAll()).thenReturn(List.of(account));
        when(tokenRefresher.ensureFreshToken(account)).thenReturn(account);
        when(calendar.listEvents(account, "sync-1")).thenReturn(new CalendarEventPort.EventsPage(
                List.of(event("terminal", "Cancelada", start, start.plusHours(1), true, false)), "sync-1", false));
        when(appointmentRepository.findByClinicIdAndExternalCalendarEventId(account.getClinicId(), "terminal"))
                .thenReturn(Optional.of(noShow));

        scheduler.pollExternalEvents();

        verify(appointments, never()).transitionStatus(any(), any(), any(), any(), any());
        verify(credentials, never()).save(account);
    }

    @Test
    void isolatesNetworkAndUnexpectedErrorsPerCredential() {
        CalendarCredentials offline = credentials(false);
        CalendarCredentials broken = credentials(false);
        when(credentials.findAll()).thenReturn(List.of(offline, broken));
        when(tokenRefresher.ensureFreshToken(offline)).thenThrow(new WebClientRequestException(
                new IOException("offline"), HttpMethod.GET, URI.create("https://calendar.example/events"), HttpHeaders.EMPTY));
        when(tokenRefresher.ensureFreshToken(broken)).thenThrow(new IllegalStateException("invalid credentials"));

        scheduler.pollExternalEvents();

        verify(tokenRefresher).ensureFreshToken(offline);
        verify(tokenRefresher).ensureFreshToken(broken);
    }

    private static CalendarCredentials credentials(boolean importPastEvents) {
        return CalendarCredentials.builder().id(UUID.randomUUID()).clinicId(UUID.randomUUID()).staffId(UUID.randomUUID())
                .calendarSyncToken("sync-1").importPastEvents(importPastEvents).build();
    }

    private static Appointment appointment(String eventId, AppointmentStatus status, LocalDateTime start, LocalDateTime end) {
        return Appointment.builder().id(UUID.randomUUID()).clinicId(UUID.randomUUID()).externalCalendarEventId(eventId)
                .status(status).scheduledStart(start).scheduledEnd(end).build();
    }

    private static CalendarEventPort.ExternalEventSnapshot event(
            String id, String summary, LocalDateTime start, LocalDateTime end, boolean cancelled, boolean own) {
        return new CalendarEventPort.ExternalEventSnapshot(id, summary, null, start, end, cancelled, own);
    }
}
