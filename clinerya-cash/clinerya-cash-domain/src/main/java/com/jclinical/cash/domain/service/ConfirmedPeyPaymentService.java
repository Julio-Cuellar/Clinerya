package com.jclinical.cash.domain.service;

import com.jclinical.cash.domain.ports.in.HandleConfirmedPeyPaymentUseCase;
import com.jclinical.cash.domain.ports.in.RegisterPeyTicketUseCase;
import com.jclinical.cash.domain.ports.out.PeyCashAccountPort;
import com.jclinical.core.events.PaymentCodiConfirmedEvent;

/**
 * Convierte un pago confirmado por Pey en el ticket PEY del anticipo (H4). Si la clínica no tiene cuenta
 * bancaria de Pey configurada falla de forma explícita: el mensaje reintenta y termina en la DLQ, donde es
 * visible; nunca se descarta el cobro en silencio.
 */
public class ConfirmedPeyPaymentService implements HandleConfirmedPeyPaymentUseCase {

    private final RegisterPeyTicketUseCase registerPeyTicket;
    private final PeyCashAccountPort accounts;

    public ConfirmedPeyPaymentService(RegisterPeyTicketUseCase registerPeyTicket, PeyCashAccountPort accounts) {
        this.registerPeyTicket = registerPeyTicket;
        this.accounts = accounts;
    }

    @Override
    public void onConfirmed(PaymentCodiConfirmedEvent event) {
        var account = accounts.findCashBankAccountId(event.clinicId()).orElseThrow(() -> new IllegalStateException(
                "La clínica no tiene una cuenta bancaria de Pey activa para registrar el anticipo."));
        registerPeyTicket.registerPeyTicket(event.intentId(), event.clinicId(), event.amountCents(), account);
    }
}
