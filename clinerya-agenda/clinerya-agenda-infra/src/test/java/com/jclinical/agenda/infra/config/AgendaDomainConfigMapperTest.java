package com.jclinical.agenda.infra.config;

import com.jclinical.agenda.domain.model.Appointment;
import com.jclinical.agenda.domain.model.AppointmentStatus;
import com.jclinical.agenda.domain.model.ClinicSchedule;
import com.jclinical.agenda.domain.model.RoomBlock;
import com.jclinical.agenda.domain.model.RoomBlockType;
import com.jclinical.agenda.domain.model.WaitingListEntry;
import com.jclinical.agenda.infra.adapters.out.persistence.AppointmentEntity;
import com.jclinical.agenda.infra.adapters.out.persistence.ClinicScheduleEntity;
import com.jclinical.agenda.infra.adapters.out.persistence.RoomBlockEntity;
import com.jclinical.agenda.infra.adapters.out.persistence.WaitingListEntity;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class AgendaDomainConfigMapperTest {
    private final AgendaDomainConfig config = new AgendaDomainConfig();

    @Test
    void appointmentMapperPreservesAppointmentFieldsAndNulls() {
        UUID id = UUID.randomUUID();
        UUID clinic = UUID.randomUUID();
        UUID patient = UUID.randomUUID();
        UUID doctor = UUID.randomUUID();
        UUID room = UUID.randomUUID();
        UUID quotation = UUID.randomUUID();
        UUID item = UUID.randomUUID();
        UUID series = UUID.randomUUID();
        LocalDateTime start = LocalDateTime.of(2026, 1, 2, 10, 0);
        Appointment appointment = Appointment.builder().id(id).clinicId(clinic).patientId(patient)
                .doctorStaffId(doctor).roomId(room).quotationId(quotation).quotationItemId(item)
                .quotationItemIds(List.of(item)).seriesId(series).scheduledStart(start).scheduledEnd(start.plusHours(1))
                .reason("Consulta").notes("Notas").cancellationReason("Cambio")
                .cancelledAt(start.plusMinutes(1)).cancelledByUserId(UUID.randomUUID())
                .status(AppointmentStatus.CONFIRMED).materialsReserved(true).externalCalendarEventId("ext-1")
                .createdAt(start.minusDays(1)).updatedAt(start).build();

        var mapper = config.appointmentMapper();
        AppointmentEntity entity = mapper.toEntity(appointment);
        Appointment restored = mapper.toDomain(entity);

        assertEquals(id, entity.getId());
        assertEquals(clinic, restored.getClinicId());
        assertEquals(patient, restored.getPatientId());
        assertEquals(doctor, restored.getDoctorStaffId());
        assertEquals(room, restored.getRoomId());
        assertEquals(quotation, restored.getQuotationId());
        assertEquals(List.of(item), restored.getQuotationItemIds());
        assertEquals(series, restored.getSeriesId());
        assertEquals(start, restored.getScheduledStart());
        assertEquals(start.plusHours(1), restored.getScheduledEnd());
        assertEquals("Consulta", restored.getReason());
        assertEquals("Notas", restored.getNotes());
        assertEquals("Cambio", restored.getCancellationReason());
        assertEquals(appointment.getCancelledAt(), restored.getCancelledAt());
        assertEquals(appointment.getCancelledByUserId(), restored.getCancelledByUserId());
        assertEquals(AppointmentStatus.CONFIRMED, restored.getStatus());
        assertEquals(true, restored.isMaterialsReserved());
        assertEquals("ext-1", restored.getExternalCalendarEventId());
        assertEquals(appointment.getCreatedAt(), restored.getCreatedAt());
        assertEquals(start, restored.getUpdatedAt());
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));
    }

    @Test
    void clinicScheduleMapperPreservesScheduleFieldsAndNulls() {
        ClinicSchedule schedule = ClinicSchedule.builder().id(UUID.randomUUID()).clinicId(UUID.randomUUID())
                .dayOfWeek(DayOfWeek.WEDNESDAY).open(true).startTime(LocalTime.of(8, 30))
                .endTime(LocalTime.of(17, 45)).build();

        var mapper = config.clinicScheduleMapper();
        ClinicScheduleEntity entity = mapper.toEntity(schedule);
        ClinicSchedule restored = mapper.toDomain(entity);

        assertEquals(schedule.getId(), restored.getId());
        assertEquals(schedule.getClinicId(), restored.getClinicId());
        assertEquals(DayOfWeek.WEDNESDAY, restored.getDayOfWeek());
        assertEquals(true, restored.isOpen());
        assertEquals(LocalTime.of(8, 30), restored.getStartTime());
        assertEquals(LocalTime.of(17, 45), restored.getEndTime());
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));
    }

    @Test
    void roomBlockMapperSupportsEntityDomainAndResponseConversions() {
        LocalDateTime start = LocalDateTime.of(2026, 2, 3, 12, 0);
        RoomBlock block = RoomBlock.builder().id(UUID.randomUUID()).clinicId(UUID.randomUUID()).roomId(UUID.randomUUID())
                .startsAt(start).endsAt(start.plusHours(2)).type(RoomBlockType.MAINTENANCE).reason("Revisión")
                .createdByUserId(UUID.randomUUID()).active(false).createdAt(start.minusDays(1)).updatedAt(start).build();

        var mapper = config.roomBlockMapper();
        RoomBlockEntity entity = mapper.toEntity(block);
        RoomBlock restored = mapper.toDomain(entity);
        var response = mapper.toResponse(restored);

        assertEquals(block.getId(), response.id());
        assertEquals(block.getClinicId(), restored.getClinicId());
        assertEquals(block.getRoomId(), restored.getRoomId());
        assertEquals(start, response.startsAt());
        assertEquals(start.plusHours(2), restored.getEndsAt());
        assertEquals(RoomBlockType.MAINTENANCE, response.type());
        assertEquals("Revisión", response.reason());
        assertEquals(block.getCreatedByUserId(), response.createdByUserId());
        assertEquals(false, restored.isActive());
        assertEquals(block.getCreatedAt(), restored.getCreatedAt());
        assertEquals(start, response.updatedAt());
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));
        assertNull(mapper.toResponse(null));
    }

    @Test
    void waitingListMapperSupportsEntityDomainAndResponseConversions() {
        LocalDateTime now = LocalDateTime.of(2026, 3, 4, 9, 0);
        WaitingListEntry entry = WaitingListEntry.builder().id(UUID.randomUUID()).clinicId(UUID.randomUUID())
                .patientId(UUID.randomUUID()).doctorStaffId(UUID.randomUUID()).roomId(UUID.randomUUID())
                .preferredDateFrom(LocalDate.of(2026, 3, 10)).preferredDateTo(LocalDate.of(2026, 3, 20))
                .preferredTimeRange("MORNING").notes("Urgente").status(WaitingListEntry.Status.NOTIFIED)
                .createdAt(now.minusDays(1)).updatedAt(now).build();

        var mapper = config.waitingListMapper();
        WaitingListEntity entity = mapper.toEntity(entry);
        WaitingListEntry restored = mapper.toDomain(entity);
        var response = mapper.toResponse(restored);

        assertEquals(entry.getId(), response.id());
        assertEquals(entry.getClinicId(), restored.getClinicId());
        assertEquals(entry.getPatientId(), response.patientId());
        assertEquals(entry.getDoctorStaffId(), response.doctorStaffId());
        assertEquals(entry.getRoomId(), restored.getRoomId());
        assertEquals(entry.getPreferredDateFrom(), response.preferredDateFrom());
        assertEquals(entry.getPreferredDateTo(), restored.getPreferredDateTo());
        assertEquals("MORNING", response.preferredTimeRange());
        assertEquals("Urgente", restored.getNotes());
        assertEquals(WaitingListEntry.Status.NOTIFIED, response.status());
        assertEquals(entry.getCreatedAt(), restored.getCreatedAt());
        assertEquals(now, response.updatedAt());
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));
        assertNull(mapper.toResponse(null));
    }
}
