package com.jclinical.agenda.domain.service;

import com.jclinical.agenda.domain.model.Appointment;
import com.jclinical.agenda.domain.model.AppointmentStatus;
import com.jclinical.agenda.domain.model.SlotHold;
import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase;
import com.jclinical.agenda.domain.ports.in.OnlineBookingUseCase.BookHeldSlotCommand;
import com.jclinical.agenda.domain.ports.in.OnlineBookingUseCase.SlotUnavailableException;
import com.jclinical.agenda.domain.ports.out.AppointmentRepositoryPort;
import com.jclinical.agenda.domain.ports.out.StaffValidatorPort;
import com.jclinical.agenda.domain.service.OnlineBookingServiceTest.FakeSettings;
import com.jclinical.agenda.domain.service.OnlineBookingServiceTest.InMemoryHolds;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * E13 / I12: renovar un apartado es un CAS desde ACTIVE bajo el bloqueo del medico; nunca acorta, nunca
 * revive un apartado vencido, liberado o consumido, y exige que el horario siga libre. Liberar y agendar
 * usan el mismo bloqueo y el mismo CAS (ningun upsert ciego pisa el estado).
 */
class OnlineBookingRenewHoldTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 28, 8, 0);
    private static final LocalDateTime START = NOW.plusHours(2);
    private static final Instant NOW_INSTANT = NOW.toInstant(ZoneOffset.UTC);

    private final UUID clinicId = UUID.randomUUID();
    private final UUID doctorId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();

    private final InMemoryHolds holds = new InMemoryHolds();
    private final AppointmentRepositoryPort appointmentRepository = mock(AppointmentRepositoryPort.class);
    private final ManageAppointmentsUseCase appointmentCreator = mock(ManageAppointmentsUseCase.class);

    private OnlineBookingService service;

    @BeforeEach
    void setUp() {
        service = new OnlineBookingService(mock(ClinicScheduleService.class), appointmentRepository, holds,
                new FakeSettings(), mock(StaffValidatorPort.class), appointmentCreator,
                Clock.fixed(NOW_INSTANT, ZoneOffset.UTC));
    }

    // ---- renewHold --------------------------------------------------------------------------

    @Test
    void renewsAnActiveHoldUnderTheDoctorLockAndReturnsTheExpiryAsAnInstant() {
        SlotHold hold = holds.save(hold(NOW.plusMinutes(5), SlotHold.Status.ACTIVE));
        Instant requested = NOW_INSTANT.plusSeconds(60 * 60);

        SlotHold renewed = service.renewHold(clinicId, hold.id(), requested);

        assertEquals(NOW.plusHours(1), renewed.expiresAt());
        assertEquals(List.of(doctorId), holds.lockedDoctors);
        assertEquals(renewed, holds.byId.get(hold.id()));
        assertEquals(requested, service.expiryOf(renewed));
    }

    @Test
    void extendsWhenTheRequestedExpiryIsLater() {
        SlotHold hold = holds.save(hold(NOW.plusMinutes(10), SlotHold.Status.ACTIVE));

        SlotHold renewed = service.renewHold(clinicId, hold.id(), NOW_INSTANT.plusSeconds(30 * 60));

        assertEquals(NOW.plusMinutes(30), renewed.expiresAt());
        assertEquals(NOW.plusMinutes(30).toInstant(ZoneOffset.UTC), service.expiryOf(renewed));
    }

    @Test
    void neverShortensAHoldThatLastsLonger() {
        SlotHold hold = holds.save(hold(NOW.plusHours(20), SlotHold.Status.ACTIVE));

        SlotHold renewed = service.renewHold(clinicId, hold.id(), NOW_INSTANT.plusSeconds(30 * 60));

        assertEquals(NOW.plusHours(20), renewed.expiresAt());
        assertEquals(NOW.plusHours(20), holds.byId.get(hold.id()).expiresAt());
    }

    @Test
    void anExpiredHoldIsNotRenewedEvenIfItIsStillMarkedActive() {
        SlotHold expired = holds.save(hold(NOW.minusSeconds(1), SlotHold.Status.ACTIVE));

        assertThrows(SlotUnavailableException.class,
                () -> service.renewHold(clinicId, expired.id(), NOW_INSTANT.plusSeconds(1800)));
        assertEquals(NOW.minusSeconds(1), holds.byId.get(expired.id()).expiresAt());
    }

    @Test
    void aHoldThatExpiresExactlyNowIsRejected() {
        SlotHold boundary = holds.save(hold(NOW, SlotHold.Status.ACTIVE));

        assertThrows(SlotUnavailableException.class,
                () -> service.renewHold(clinicId, boundary.id(), NOW_INSTANT.plusSeconds(1800)));
    }

    @Test
    void releasedAndConsumedHoldsAreNeverRevived() {
        SlotHold released = holds.save(hold(NOW.plusHours(1), SlotHold.Status.RELEASED));
        SlotHold consumed = holds.save(hold(NOW.plusHours(1), SlotHold.Status.CONSUMED));

        assertThrows(SlotUnavailableException.class,
                () -> service.renewHold(clinicId, released.id(), NOW_INSTANT.plusSeconds(1800)));
        assertThrows(SlotUnavailableException.class,
                () -> service.renewHold(clinicId, consumed.id(), NOW_INSTANT.plusSeconds(1800)));
        assertEquals(SlotHold.Status.RELEASED, holds.byId.get(released.id()).status());
        assertEquals(SlotHold.Status.CONSUMED, holds.byId.get(consumed.id()).status());
    }

    @Test
    void anUnknownHoldOrOneFromAnotherClinicIsRejected() {
        SlotHold hold = holds.save(hold(NOW.plusHours(1), SlotHold.Status.ACTIVE));

        assertThrows(SlotUnavailableException.class,
                () -> service.renewHold(clinicId, UUID.randomUUID(), NOW_INSTANT.plusSeconds(1800)));
        assertThrows(SlotUnavailableException.class,
                () -> service.renewHold(UUID.randomUUID(), hold.id(), NOW_INSTANT.plusSeconds(1800)));
    }

    @Test
    void losingTheCompareAndSetRaceRejectsTheRenewal() {
        SlotHold hold = holds.save(hold(NOW.plusMinutes(10), SlotHold.Status.ACTIVE));
        holds.loseNextCas = true;

        assertThrows(SlotUnavailableException.class,
                () -> service.renewHold(clinicId, hold.id(), NOW_INSTANT.plusSeconds(1800)));
        assertEquals(NOW.plusMinutes(10), holds.byId.get(hold.id()).expiresAt());
    }

    @Test
    void theSlotMustStillBeFreeUnderTheDoctorLock() {
        SlotHold hold = holds.save(hold(NOW.plusMinutes(10), SlotHold.Status.ACTIVE));
        when(appointmentRepository.findActiveByDoctorAndRange(eq(doctorId), eq(clinicId), any(), any()))
                .thenReturn(List.of(Appointment.builder().id(UUID.randomUUID()).clinicId(clinicId).doctorStaffId(doctorId)
                        .scheduledStart(START).scheduledEnd(START.plusMinutes(30)).status(AppointmentStatus.SCHEDULED).build()));

        assertThrows(SlotUnavailableException.class,
                () -> service.renewHold(clinicId, hold.id(), NOW_INSTANT.plusSeconds(1800)));
        assertEquals(NOW.plusMinutes(10), holds.byId.get(hold.id()).expiresAt());
    }

    @Test
    void anotherActiveHoldOnTheSameSlotBlocksTheRenewalButTheHoldItselfDoesNot() {
        SlotHold hold = holds.save(hold(NOW.plusMinutes(10), SlotHold.Status.ACTIVE));
        SlotHold other = holds.save(hold(NOW.plusHours(5), SlotHold.Status.ACTIVE));

        assertThrows(SlotUnavailableException.class,
                () -> service.renewHold(clinicId, hold.id(), NOW_INSTANT.plusSeconds(1800)));

        holds.byId.remove(other.id());
        assertEquals(NOW.plusMinutes(30), service.renewHold(clinicId, hold.id(), NOW_INSTANT.plusSeconds(1800)).expiresAt());
    }

    // ---- las demas mutaciones del apartado: mismo bloqueo, mismo CAS -------------------------

    @Test
    void releasingTakesTheDoctorLockAndMovesOnlyActiveHolds() {
        SlotHold active = holds.save(hold(NOW.plusHours(1), SlotHold.Status.ACTIVE));
        SlotHold consumed = holds.save(hold(NOW.plusHours(1), SlotHold.Status.CONSUMED));

        service.releaseHold(clinicId, active.id());
        service.releaseHold(clinicId, consumed.id());

        assertEquals(SlotHold.Status.RELEASED, holds.byId.get(active.id()).status());
        assertEquals(SlotHold.Status.CONSUMED, holds.byId.get(consumed.id()).status(), "un consumido no se libera");
        assertEquals(List.of(doctorId, doctorId), holds.lockedDoctors);
    }

    @Test
    void releasingDoesNotOverwriteAHoldThatChangedMeanwhile() {
        SlotHold active = holds.save(hold(NOW.plusHours(1), SlotHold.Status.ACTIVE));
        holds.loseNextCas = true;

        service.releaseHold(clinicId, active.id());

        assertEquals(SlotHold.Status.ACTIVE, holds.byId.get(active.id()).status());
    }

    @Test
    void bookingLosesCleanlyWhenTheHoldWasTakenByAnotherTransaction() {
        SlotHold active = holds.save(hold(NOW.plusHours(1), SlotHold.Status.ACTIVE));
        holds.loseNextCas = true;

        assertThrows(SlotUnavailableException.class,
                () -> service.bookHeldSlot(new BookHeldSlotCommand(clinicId, active.id(), patientId, null)));
        verify(appointmentCreator, never()).createAppointment(any(), any(), any());
        assertEquals(SlotHold.Status.ACTIVE, holds.byId.get(active.id()).status());
    }

    @Test
    void callersOutsideTheAgendaCanTakeTheDoctorLockFirstToRespectTheGlobalLockOrder() {
        service.lockDoctorSchedule(clinicId, doctorId);

        assertEquals(List.of(doctorId), holds.lockedDoctors);
    }

    private SlotHold hold(LocalDateTime expiresAt, SlotHold.Status status) {
        return new SlotHold(UUID.randomUUID(), clinicId, doctorId, START, START.plusMinutes(30), expiresAt,
                UUID.randomUUID(), status, NOW.minusHours(1));
    }
}
