package com.jclinical.cash.infra.config;

import com.jclinical.cash.domain.model.Ticket;
import com.jclinical.cash.domain.ports.in.RegisterPeyTicketUseCase;
import com.jclinical.cash.domain.service.PeyTicketRegistrationService;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Keeps ticket persistence and the Cash outbox event in one local transaction. */
@RequiredArgsConstructor
public class TransactionalPeyTicketUseCase implements RegisterPeyTicketUseCase {
    private final PeyTicketRegistrationService service;

    @Override
    @Transactional
    public Ticket registerPeyTicket(UUID intentId, UUID clinicId, long amountCents, UUID cashBankAccountId) {
        return service.registerPeyTicket(intentId, clinicId, amountCents, cashBankAccountId);
    }
}
