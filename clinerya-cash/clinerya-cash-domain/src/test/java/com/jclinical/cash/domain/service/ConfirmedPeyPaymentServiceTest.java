package com.jclinical.cash.domain.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jclinical.cash.domain.ports.in.RegisterPeyTicketUseCase;
import com.jclinical.cash.domain.ports.out.PeyCashAccountPort;
import com.jclinical.core.events.PaymentCodiConfirmedEvent;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ConfirmedPeyPaymentServiceTest {

    private final RegisterPeyTicketUseCase register = mock(RegisterPeyTicketUseCase.class);
    private final PeyCashAccountPort accounts = mock(PeyCashAccountPort.class);
    private final ConfirmedPeyPaymentService service = new ConfirmedPeyPaymentService(register, accounts);

    private final UUID clinic = UUID.randomUUID();
    private final UUID intent = UUID.randomUUID();
    private final UUID account = UUID.randomUUID();

    private PaymentCodiConfirmedEvent event(long cents) {
        return new PaymentCodiConfirmedEvent(UUID.randomUUID(), clinic, UUID.randomUUID(), intent, 1, cents,
                Instant.parse("2026-12-12T20:00:00Z"), Instant.parse("2026-12-12T20:00:01Z"));
    }

    @Test
    void aConfirmedPaymentRegistersTheAdvanceInTheClinicsCodiBankAccount() {
        when(accounts.findCashBankAccountId(clinic)).thenReturn(Optional.of(account));

        service.onConfirmed(event(15_050L));

        verify(register).registerPeyTicket(intent, clinic, 15_050L, account);
    }

    @Test
    void aClinicWithoutAPeyBankAccountFailsLoudlyInsteadOfSilentlyDroppingTheMoney() {
        when(accounts.findCashBankAccountId(clinic)).thenReturn(Optional.empty());

        assertThrows(IllegalStateException.class, () -> service.onConfirmed(event(15_050L)));

        verify(register, never()).registerPeyTicket(any(), any(), anyLong(), any());
    }

    @Test
    void theEventIsReplayableBecauseTheRegistrationIsIdempotentPerIntent() {
        when(accounts.findCashBankAccountId(clinic)).thenReturn(Optional.of(account));

        service.onConfirmed(event(15_050L));
        service.onConfirmed(event(15_050L));

        verify(register, org.mockito.Mockito.times(2)).registerPeyTicket(intent, clinic, 15_050L, account);
    }
}
