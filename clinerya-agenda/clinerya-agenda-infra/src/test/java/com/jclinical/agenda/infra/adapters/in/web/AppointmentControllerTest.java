package com.jclinical.agenda.infra.adapters.in.web;

import com.jclinical.agenda.domain.model.Appointment;
import com.jclinical.agenda.domain.model.AppointmentStatus;
import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase;
import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase.CreateAppointmentCommand;
import com.jclinical.agenda.domain.ports.out.StaffValidatorPort.DoctorSnapshot;
import com.jclinical.agenda.infra.adapters.in.web.dto.AssignPatientRequest;
import com.jclinical.agenda.infra.adapters.in.web.dto.CreateAppointmentRequest;
import com.jclinical.agenda.infra.adapters.in.web.dto.CreateAppointmentSeriesRequest;
import com.jclinical.agenda.infra.adapters.in.web.dto.RescheduleAppointmentRequest;
import com.jclinical.agenda.infra.adapters.in.web.dto.TransitionAppointmentStatusRequest;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AppointmentControllerTest {

    @Mock ManageAppointmentsUseCase appointments;
    @Mock CurrentUserResolver currentUser;
    @InjectMocks AppointmentController controller;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();
    private final UUID appointmentId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final LocalDateTime start = LocalDateTime.of(2026, 4, 8, 9, 0);
    private final LocalDateTime end = start.plusMinutes(30);
    private Appointment appointment;

    @BeforeEach
    void setUp() {
        appointment = Appointment.builder()
                .id(appointmentId).clinicId(clinicId).patientId(patientId)
                .scheduledStart(start).scheduledEnd(end).reason("checkup")
                .status(AppointmentStatus.SCHEDULED).materialsReserved(true).build();
        when(currentUser.getCurrentUserId()).thenReturn(actorId);
    }

    @Test
    void createsAppointmentAndMapsItsResponse() {
        var request = new CreateAppointmentRequest(patientId, null, null, null, null,
                List.of(), start, end, "checkup", "notes", null);
        when(appointments.createAppointment(eq(actorId), eq(clinicId), any(CreateAppointmentCommand.class)))
                .thenReturn(appointment);

        var response = controller.createAppointment(clinicId, request);

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertEquals(appointmentId, response.getBody().id());
        assertEquals(clinicId, response.getBody().clinicId());
        assertEquals(start, response.getBody().scheduledStart());
        assertEquals(AppointmentStatus.SCHEDULED, response.getBody().status());
        assertEquals(List.of(), response.getBody().quotationItemIds());
        assertEquals(true, response.getBody().materialsReserved());
        var command = ArgumentCaptor.forClass(CreateAppointmentCommand.class);
        verify(appointments).createAppointment(eq(actorId), eq(clinicId), command.capture());
        assertEquals("notes", command.getValue().notes());
    }

    @Test
    void createsSeriesAndMapsEveryAppointment() {
        when(appointments.createAppointmentSeries(eq(actorId), eq(clinicId), any())).thenReturn(List.of(appointment));
        var request = new CreateAppointmentSeriesRequest(patientId, null, null, null, null,
                List.of(), start, end, ManageAppointmentsUseCase.RecurrenceFrequency.WEEKLY, 2, "checkup", null);

        var response = controller.createAppointmentSeries(clinicId, request);

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertEquals(List.of(appointmentId), response.getBody().stream().map(item -> item.id()).toList());
    }

    @Test
    void listsAndGetsAppointmentsUsingCurrentActor() {
        when(appointments.listByClinicRange(eq(actorId), eq(clinicId), eq(start), eq(end))).thenReturn(List.of(appointment));
        when(appointments.getAppointment(appointmentId, clinicId)).thenReturn(appointment);
        when(appointments.listByQuotation(eq(actorId), any(), eq(clinicId))).thenReturn(List.of(appointment));
        when(appointments.listByPatient(eq(actorId), eq(patientId), eq(clinicId))).thenReturn(List.of(appointment));
        when(appointments.listWithoutPatient(actorId, clinicId)).thenReturn(List.of(appointment));

        assertEquals(appointmentId, controller.listAppointments(clinicId, start, end).getBody().getFirst().id());
        assertEquals(appointmentId, controller.getAppointment(clinicId, appointmentId).getBody().id());
        assertEquals(1, controller.listByQuotation(clinicId, UUID.randomUUID()).getBody().size());
        assertEquals(1, controller.listByPatient(clinicId, patientId).getBody().size());
        assertEquals(1, controller.listWithoutPatient(clinicId).getBody().size());
        verify(appointments).listByClinicRange(actorId, clinicId, start, end);
        verify(appointments).listWithoutPatient(actorId, clinicId);
    }

    @Test
    void reschedulesTransitionsAssignsAndDeletesAppointment() {
        when(appointments.rescheduleAppointment(eq(actorId), eq(appointmentId), eq(clinicId), eq(start), eq(end), eq(false)))
                .thenReturn(appointment);
        when(appointments.transitionStatus(eq(actorId), eq(appointmentId), eq(clinicId), eq(AppointmentStatus.CONFIRMED), eq(""), eq(null)))
                .thenReturn(appointment);
        when(appointments.assignPatient(actorId, appointmentId, clinicId, patientId)).thenReturn(appointment);

        assertSame(appointmentId, controller.reschedule(clinicId, appointmentId,
                new RescheduleAppointmentRequest(start, end)).getBody().id());
        assertSame(appointmentId, controller.transitionStatus(clinicId, appointmentId,
                new TransitionAppointmentStatusRequest(AppointmentStatus.CONFIRMED, "")).getBody().id());
        assertSame(appointmentId, controller.assignPatient(clinicId, appointmentId,
                new AssignPatientRequest(patientId)).getBody().id());
        assertEquals(HttpStatus.NO_CONTENT, controller.deleteAppointment(clinicId, appointmentId).getStatusCode());
        verify(appointments).deleteAppointment(actorId, appointmentId, clinicId);
    }

    @Test
    void mapsDoctorsToPublicResponse() {
        var staffId = UUID.randomUUID();
        when(appointments.listDoctors(actorId, clinicId)).thenReturn(List.of(new DoctorSnapshot(staffId, "Dr. Ada")));

        var response = controller.listDoctors(clinicId);

        assertFalse(response.getBody().isEmpty());
        assertEquals(staffId, response.getBody().getFirst().staffId());
        assertEquals("Dr. Ada", response.getBody().getFirst().fullName());
    }
}
