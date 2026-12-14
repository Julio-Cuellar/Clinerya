package com.jclinical.cash.domain.ports.in;

import com.jclinical.cash.domain.model.Ticket;

import java.util.UUID;

/** System entry point for registering an idempotent PEY advance in Cash. */
public interface RegisterPeyTicketUseCase {
    /**
     * Registers a PEY ticket once per intent. Amount is in integer centavos; conversion to pesos
     * at scale 2 occurs only at this Payments-to-Cash boundary. The ticket has no cash session or
     * staff actor, and its {@code payment.registered} event is written to the Cash outbox in the
     * same transaction. Replays return the existing ticket without publishing another event.
     */
    Ticket registerPeyTicket(UUID intentId, UUID clinicId, long amountCents, UUID cashBankAccountId);
}
