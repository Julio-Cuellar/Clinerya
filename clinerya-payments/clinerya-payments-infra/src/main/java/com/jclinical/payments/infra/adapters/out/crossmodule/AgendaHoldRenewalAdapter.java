package com.jclinical.payments.infra.adapters.out.crossmodule;

import com.jclinical.agenda.domain.model.SlotHold;
import com.jclinical.agenda.domain.ports.in.OnlineBookingUseCase;
import com.jclinical.agenda.domain.ports.in.OnlineBookingUseCase.SlotUnavailableException;
import com.jclinical.payments.domain.issuance.HoldRenewalPort;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Puerto de salida de Payments hacia Agenda (D-2, I12): renueva el hold antes de emitir el QR. Usa solo la API publica
 * de Agenda ({@link OnlineBookingUseCase#renewHold}), que corre en su propia transaccion corta; este adaptador no abre
 * ni participa en ninguna transaccion de Payments (§6.1).
 * <p>
 * La conversion entre la zona de la clinica y UTC la hace Agenda ({@link OnlineBookingUseCase#expiryOf}); aqui todo
 * son instantes UTC. Una negativa de negocio de Agenda ({@link SlotUnavailableException}) es un resultado
 * ({@link HoldRenewal.Rejected}); cualquier otro error tecnico se propaga y el servicio lo trata como fallo de
 * renovacion sin emitir a Pey.
 */
public class AgendaHoldRenewalAdapter implements HoldRenewalPort {

    private final OnlineBookingUseCase booking;

    public AgendaHoldRenewalAdapter(OnlineBookingUseCase booking) {
        this.booking = Objects.requireNonNull(booking, "booking");
    }

    @Override
    public HoldRenewal renew(UUID clinicId, UUID holdId, Instant requestedExpiresAt) {
        try {
            SlotHold renewed = booking.renewHold(clinicId, holdId, requestedExpiresAt);
            return new HoldRenewal.Renewed(booking.expiryOf(renewed));
        } catch (SlotUnavailableException refused) {
            return new HoldRenewal.Rejected(refused.getMessage());
        }
    }
}
