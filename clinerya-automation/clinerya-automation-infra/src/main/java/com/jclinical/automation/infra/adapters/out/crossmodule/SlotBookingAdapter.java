package com.jclinical.automation.infra.adapters.out.crossmodule;

import com.jclinical.agenda.domain.model.SlotHold;
import com.jclinical.agenda.domain.ports.in.OnlineBookingUseCase.BookHeldSlotCommand;
import com.jclinical.agenda.domain.ports.in.OnlineBookingUseCase.HoldSlotCommand;
import com.jclinical.agenda.domain.ports.in.OnlineBookingUseCase.SlotUnavailableException;
import com.jclinical.agenda.domain.service.OnlineBookingService;
import com.jclinical.automation.domain.ports.out.AppointmentRequestPort.SlotNoLongerAvailableException;
import com.jclinical.automation.domain.ports.out.SlotBookingPort;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

/**
 * Apartados y citas en la agenda. Recibe el servicio de dominio de la agenda y no su envoltorio
 * transaccional: siempre corre dentro de una transaccion de la automatizacion (que sostiene el
 * bloqueo por medico), y una negativa de la agenda no debe marcarla para rollback, porque la
 * conversacion la maneja ofreciendo otra cosa.
 */
public class SlotBookingAdapter implements SlotBookingPort {

    private final OnlineBookingService onlineBooking;

    public SlotBookingAdapter(OnlineBookingService onlineBooking) {
        this.onlineBooking = onlineBooking;
    }

    @Override
    public HoldInfo hold(UUID clinicId, UUID doctorStaffId, LocalDateTime start, LocalDateTime end, UUID reference, int holdMinutes) {
        try {
            SlotHold hold = onlineBooking.holdSlot(new HoldSlotCommand(clinicId, doctorStaffId, start, end, reference, holdMinutes));
            return new HoldInfo(hold.id(), onlineBooking.expiryOf(hold));
        } catch (SlotUnavailableException unavailable) {
            throw new SlotNoLongerAvailableException(unavailable.getMessage());
        }
    }

    @Override
    public HoldInfo renew(UUID clinicId, UUID holdId, Instant requestedExpiresAt) {
        try {
            SlotHold renewed = onlineBooking.renewHold(clinicId, holdId, requestedExpiresAt);
            return new HoldInfo(renewed.id(), onlineBooking.expiryOf(renewed));
        } catch (SlotUnavailableException unavailable) {
            throw new SlotNoLongerAvailableException(unavailable.getMessage());
        }
    }

    @Override
    public void lockSchedule(UUID clinicId, UUID doctorStaffId) {
        onlineBooking.lockDoctorSchedule(clinicId, doctorStaffId);
    }

    @Override
    public void release(UUID clinicId, UUID holdId) {
        onlineBooking.releaseHold(clinicId, holdId);
    }

    @Override
    public UUID book(UUID clinicId, UUID holdId, UUID patientId, String reason) {
        return book(clinicId, holdId, patientId, reason, null);
    }

    @Override
    public UUID book(UUID clinicId, UUID holdId, UUID patientId, String reason, UUID serviceId) {
        try {
            return onlineBooking.bookHeldSlot(new BookHeldSlotCommand(clinicId, holdId, patientId, reason, serviceId));
        } catch (SlotUnavailableException unavailable) {
            throw new SlotNoLongerAvailableException(unavailable.getMessage());
        }
    }

    @Override
    public Optional<UUID> doctorStaffIdOfUser(UUID clinicId, UUID userId) {
        return onlineBooking.doctorStaffIdOfUser(clinicId, userId);
    }
}
