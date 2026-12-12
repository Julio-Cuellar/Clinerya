package com.jclinical.payments.infra.adapters.out.crossmodule;

import com.jclinical.agenda.domain.model.SlotHold;
import com.jclinical.agenda.domain.ports.in.OnlineBookingUseCase;
import com.jclinical.agenda.domain.ports.in.OnlineBookingUseCase.SlotUnavailableException;
import com.jclinical.payments.domain.issuance.HoldRenewalPort.HoldRenewal;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * D-2/I12: el puerto de salida de Payments hacia Agenda. La renovacion es la barrera autoritativa de caducidad: una
 * negativa de negocio de Agenda es un resultado (no se emite a Pey); un error tecnico se propaga.
 */
class AgendaHoldRenewalAdapterTest {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID HOLD = UUID.fromString("60000000-0000-0000-0000-000000000001");
    private static final Instant REQUESTED = Instant.parse("2026-12-14T16:25:00Z");

    private final OnlineBookingUseCase booking = mock(OnlineBookingUseCase.class);
    private final AgendaHoldRenewalAdapter adapter = new AgendaHoldRenewalAdapter(booking);

    private static SlotHold hold() {
        LocalDateTime start = LocalDateTime.of(2026, 12, 20, 10, 0);
        return new SlotHold(HOLD, CLINIC, UUID.randomUUID(), start, start.plusMinutes(30), start.minusDays(1),
                UUID.randomUUID(), SlotHold.Status.ACTIVE, start.minusDays(2));
    }

    @Test
    void aRenewedHoldReturnsItsUtcExpiryFromAgendaTheZoneConversionStaysInAgenda() {
        SlotHold renewed = hold();
        Instant expiry = Instant.parse("2026-12-14T16:30:00Z");
        when(booking.renewHold(CLINIC, HOLD, REQUESTED)).thenReturn(renewed);
        when(booking.expiryOf(renewed)).thenReturn(expiry);

        HoldRenewal result = adapter.renew(CLINIC, HOLD, REQUESTED);

        assertEquals(new HoldRenewal.Renewed(expiry), result);
        verify(booking).renewHold(CLINIC, HOLD, REQUESTED);
    }

    @Test
    void aBusinessRefusalFromAgendaIsARejectionNotAnError() {
        when(booking.renewHold(CLINIC, HOLD, REQUESTED)).thenThrow(new SlotUnavailableException("El cupo apartado ya venció o fue liberado."));

        HoldRenewal result = adapter.renew(CLINIC, HOLD, REQUESTED);

        assertInstanceOf(HoldRenewal.Rejected.class, result);
    }

    @Test
    void aTechnicalFailurePropagates() {
        when(booking.renewHold(CLINIC, HOLD, REQUESTED)).thenThrow(new IllegalStateException("base de datos"));

        assertThrows(IllegalStateException.class, () -> adapter.renew(CLINIC, HOLD, REQUESTED));
    }
}
