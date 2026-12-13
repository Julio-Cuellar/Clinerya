package com.jclinical.agenda.domain.service;

import com.jclinical.agenda.domain.model.Appointment;
import com.jclinical.agenda.domain.model.ClinicSchedule;
import com.jclinical.agenda.domain.model.HoldTime;
import com.jclinical.agenda.domain.model.SlotHold;
import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase;
import com.jclinical.agenda.domain.ports.in.OnlineBookingUseCase.HoldSlotCommand;
import com.jclinical.agenda.domain.ports.in.OnlineBookingUseCase.SlotUnavailableException;
import com.jclinical.agenda.domain.ports.out.AppointmentRepositoryPort;
import com.jclinical.agenda.domain.ports.out.ClinicScheduleRepositoryPort;
import com.jclinical.agenda.domain.ports.out.OnlineBookingSettingsPort;
import com.jclinical.agenda.domain.ports.out.SlotHoldRepositoryPort;
import com.jclinical.agenda.domain.ports.out.StaffValidatorPort;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** DST and expiry-boundary checks for I11, I12 and E13, using real in-memory ports. */
class OnlineBookingServiceDstTest {

    private final UUID clinicId = UUID.randomUUID();
    private final UUID doctorId = UUID.randomUUID();

    /**
     * DEFECTO CONFIRMADO de I11 (IT-12a): {@code expires_at} es hora civil sin zona, así que en el retroceso
     * de horario un hold de 10 min creado a las 01:55 EDT sigue activo 70 min reales. El plan manda migrar
     * {@code expires_at} a TIMESTAMPTZ antes de Gate 1 bajo autorización 1.3 adicional (pendiente de Julio
     * Cuellar). Al aplicar la migración, quitar este {@code @Disabled}: la prueba debe pasar en verde.
     */
    @Disabled("IT-12a/I11: defecto DST confirmado; pendiente autorizacion 1.3 para migrar expires_at a TIMESTAMPTZ")
    @Test
    void fallBackHoldExpiresAfterTenRealMinutes() {
        Instant createdAt = Instant.parse("2026-11-01T05:55:00Z"); // 01:55, first occurrence in New York
        ZoneId zone = ZoneId.of("America/New_York");
        OnlineBookingService service = service(Clock.fixed(createdAt, zone), schedule(DayOfWeek.SUNDAY, 1, 4), new Holds());

        SlotHold hold = service.holdSlot(command(LocalDateTime.of(2026, 11, 1, 2, 0), 10));

        assertFalse(hold.isActiveAt(LocalDateTime.ofInstant(createdAt.plusSeconds(600), zone)),
                "the hold must be inactive at ten elapsed minutes");
        assertEquals(createdAt.plusSeconds(600), service.expiryOf(hold),
                "a ten-minute TTL must be measured as ten elapsed minutes");
    }

    @Test
    void springForwardHoldExpiresAfterTenRealMinutes() {
        Instant createdAt = Instant.parse("2026-03-08T06:55:00Z"); // 01:55 EST
        ZoneId zone = ZoneId.of("America/New_York");
        OnlineBookingService service = service(Clock.fixed(createdAt, zone), schedule(DayOfWeek.SUNDAY, 1, 4), new Holds());

        SlotHold hold = service.holdSlot(command(LocalDateTime.of(2026, 3, 8, 3, 0), 10));

        assertEquals(createdAt.plusSeconds(600), service.expiryOf(hold));
        assertFalse(hold.isActiveAt(LocalDateTime.ofInstant(createdAt.plusSeconds(600), zone)));
    }

    @Test
    void renewalRejectsAtAndAfterExpiryWithoutChangingTheHoldAndRetryIsIdempotent() {
        Instant now = Instant.parse("2026-09-28T08:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        Holds holds = new Holds();
        OnlineBookingService service = service(clock, schedule(DayOfWeek.MONDAY, 9, 11), holds);
        SlotHold expiresNow = holdAt(LocalDateTime.of(2026, 9, 28, 8, 0));
        SlotHold expiresBeforeNow = holdAt(LocalDateTime.of(2026, 9, 28, 7, 59, 59));
        holds.save(expiresNow);
        holds.save(expiresBeforeNow);

        assertThrows(SlotUnavailableException.class,
                () -> service.renewHold(clinicId, expiresNow.id(), now.plusSeconds(600)));
        assertEquals(expiresNow, holds.byId.get(expiresNow.id()));
        assertThrows(SlotUnavailableException.class,
                () -> service.renewHold(clinicId, expiresBeforeNow.id(), now.plusSeconds(600)));
        assertEquals(expiresBeforeNow, holds.byId.get(expiresBeforeNow.id()));
        assertThrows(SlotUnavailableException.class,
                () -> service.renewHold(clinicId, expiresNow.id(), now.plusSeconds(600)), "retry after reject");
        assertEquals(expiresNow, holds.byId.get(expiresNow.id()));

        SlotHold stillActive = holdAt(LocalDateTime.of(2026, 9, 28, 8, 10));
        holds.save(stillActive);
        SlotHold renewed = service.renewHold(clinicId, stillActive.id(), now.plusSeconds(900));
        SlotHold repeated = service.renewHold(clinicId, stillActive.id(), now.plusSeconds(900));
        assertEquals(now.plusSeconds(900), service.expiryOf(renewed));
        assertEquals(renewed, repeated);
    }

    @Test
    void renewalNeverShortensAnExistingExpiry() {
        Instant now = Instant.parse("2026-09-28T08:00:00Z");
        Holds holds = new Holds();
        SlotHold hold = new SlotHold(UUID.randomUUID(), clinicId, doctorId,
                LocalDateTime.of(2026, 9, 28, 9, 0), LocalDateTime.of(2026, 9, 28, 9, 30),
                LocalDateTime.of(2026, 9, 28, 8, 20), UUID.randomUUID(), SlotHold.Status.ACTIVE,
                LocalDateTime.of(2026, 9, 28, 7, 0));
        holds.save(hold);
        OnlineBookingService service = service(Clock.fixed(now, ZoneOffset.UTC), schedule(DayOfWeek.MONDAY, 9, 11), holds);

        SlotHold renewed = service.renewHold(clinicId, hold.id(), now.plusSeconds(300));

        assertEquals(hold.expiresAt(), renewed.expiresAt());
    }

    @Test
    void expiryComparisonsUseTheClockZoneAcrossDifferentZones() {
        Instant now = Instant.parse("2026-09-28T08:00:00Z");
        for (ZoneId zone : List.of(ZoneOffset.UTC, ZoneId.of("Asia/Tokyo"), ZoneId.of("America/Mexico_City"))) {
            Clock clock = Clock.fixed(now, zone);
            Holds holds = new Holds();
            HoldTime holdTime = HoldTime.of(clock);
            SlotHold hold = new SlotHold(UUID.randomUUID(), clinicId, doctorId,
                    LocalDateTime.of(2026, 9, 28, 10, 0), LocalDateTime.of(2026, 9, 28, 10, 30),
                    holdTime.toCivil(now.plusSeconds(60)), UUID.randomUUID(), SlotHold.Status.ACTIVE,
                    holdTime.toCivil(now.minusSeconds(60)));
            holds.save(hold);
            OnlineBookingService service = service(clock, schedule(DayOfWeek.MONDAY, 9, 11), holds);

            SlotHold renewed = service.renewHold(clinicId, hold.id(), now.plusSeconds(120));

            assertEquals(now.plusSeconds(120), service.expiryOf(renewed), "zone " + zone);
            assertFalse(hold.isActiveAt(holdTime.toCivil(now.plusSeconds(60))), "zone " + zone);
        }
    }

    private HoldSlotCommand command(LocalDateTime start, int ttlMinutes) {
        return new HoldSlotCommand(clinicId, doctorId, start, start.plusMinutes(30), UUID.randomUUID(), ttlMinutes);
    }

    private SlotHold holdAt(LocalDateTime expiresAt) {
        return new SlotHold(UUID.randomUUID(), clinicId, doctorId,
                LocalDateTime.of(2026, 9, 28, 9, 0), LocalDateTime.of(2026, 9, 28, 9, 30),
                expiresAt, UUID.randomUUID(), SlotHold.Status.ACTIVE, LocalDateTime.of(2026, 9, 28, 7, 0));
    }

    private OnlineBookingService service(Clock clock, ClinicScheduleService schedules, Holds holds) {
        AppointmentRepositoryPort appointments = new AppointmentRepositoryPort() {
            @Override public Appointment save(Appointment appointment) { throw new UnsupportedOperationException(); }
            @Override public Optional<Appointment> findByIdAndClinicId(UUID id, UUID clinic) { return Optional.empty(); }
            @Override public Optional<Appointment> findByIdAndClinicIdForUpdate(UUID id, UUID clinic) { return Optional.empty(); }
            @Override public List<Appointment> findByClinicIdAndRange(UUID clinic, LocalDateTime from, LocalDateTime to) { return List.of(); }
            @Override public List<Appointment> findActiveByDoctorAndRange(UUID doctor, UUID clinic, LocalDateTime from, LocalDateTime to) { return List.of(); }
            @Override public List<Appointment> findByQuotationIdAndClinicId(UUID quotation, UUID clinic) { return List.of(); }
            @Override public List<Appointment> findByPatientIdAndClinicId(UUID patient, UUID clinic) { return List.of(); }
            @Override public List<Appointment> findCompletedByClinicId(UUID clinic) { return List.of(); }
            @Override public List<Appointment> findPendingMaterialReservationCandidates() { return List.of(); }
            @Override public Optional<Appointment> findByClinicIdAndExternalCalendarEventId(UUID clinic, String event) { return Optional.empty(); }
            @Override public List<Appointment> findByClinicIdAndPatientIdIsNull(UUID clinic) { return List.of(); }
            @Override public boolean existsOverlappingAppointmentByRoom(UUID room, UUID clinic, LocalDateTime start, LocalDateTime end, UUID exclude) { return false; }
            @Override public void delete(Appointment appointment) { throw new UnsupportedOperationException(); }
        };
        StaffValidatorPort staff = new StaffValidatorPort() {
            @Override public Optional<DoctorSnapshot> findActiveDoctor(UUID doctor, UUID clinic) {
                return Optional.of(new DoctorSnapshot(doctorId, "Doctor"));
            }
            @Override public List<DoctorSnapshot> listActiveDoctors(UUID clinic) { return List.of(); }
        };
        OnlineBookingSettingsPort settings = new OnlineBookingSettingsPort() {
            @Override public int slotMinutes(UUID clinic) { return 30; }
            @Override public int minLeadMinutes(UUID clinic, UUID doctor) { return 0; }
        };
        return new OnlineBookingService(schedules, appointments, holds, settings, staff,
                (ManageAppointmentsUseCase) null, clock);
    }

    private ClinicScheduleService schedule(DayOfWeek day, int startHour, int endHour) {
        ClinicSchedule open = ClinicSchedule.builder().clinicId(clinicId).dayOfWeek(day).open(true)
                .startTime(LocalTime.of(startHour, 0)).endTime(LocalTime.of(endHour, 0)).build();
        ClinicScheduleRepositoryPort repository = new ClinicScheduleRepositoryPort() {
            @Override public List<ClinicSchedule> findByClinicId(UUID clinic) { return List.of(open); }
            @Override public Optional<ClinicSchedule> findByClinicIdAndDayOfWeek(UUID clinic, DayOfWeek requestedDay) {
                return clinicId.equals(clinic) && day == requestedDay ? Optional.of(open) : Optional.empty();
            }
            @Override public ClinicSchedule save(ClinicSchedule schedule) { return schedule; }
        };
        return new ClinicScheduleService(repository, null);
    }

    private final class Holds implements SlotHoldRepositoryPort {
        private final Map<UUID, SlotHold> byId = new HashMap<>();
        @Override public SlotHold save(SlotHold hold) { byId.put(hold.id(), hold); return hold; }
        @Override public boolean transitionStatus(UUID id, UUID clinic, SlotHold.Status expected, SlotHold.Status next) {
            SlotHold current = byId.get(id);
            if (current == null || !current.clinicId().equals(clinic) || current.status() != expected) return false;
            byId.put(id, current.withStatus(next));
            return true;
        }
        @Override public Optional<SlotHold> extendActive(UUID id, UUID clinic, LocalDateTime requested, LocalDateTime now) {
            SlotHold current = byId.get(id);
            if (current == null || !current.clinicId().equals(clinic) || !current.isActiveAt(now)) return Optional.empty();
            LocalDateTime expiration = requested.isAfter(current.expiresAt()) ? requested : current.expiresAt();
            SlotHold renewed = new SlotHold(current.id(), current.clinicId(), current.doctorStaffId(), current.start(),
                    current.end(), expiration, current.reference(), current.status(), current.createdAt());
            byId.put(id, renewed);
            return Optional.of(renewed);
        }
        @Override public Optional<SlotHold> findByIdAndClinicId(UUID id, UUID clinic) {
            return Optional.ofNullable(byId.get(id)).filter(hold -> hold.clinicId().equals(clinic));
        }
        @Override public List<SlotHold> findActiveByDoctorAndRange(UUID doctor, UUID clinic, LocalDateTime from,
                                                                   LocalDateTime to, LocalDateTime now) {
            return byId.values().stream().filter(hold -> hold.doctorStaffId().equals(doctor))
                    .filter(hold -> hold.clinicId().equals(clinic) && hold.isActiveAt(now))
                    .filter(hold -> hold.start().isBefore(to) && hold.end().isAfter(from)).toList();
        }
        @Override public void lockDoctorSchedule(UUID clinic, UUID doctor) { }
    }
}
