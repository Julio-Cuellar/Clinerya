package com.jclinical.cash.domain.service;

import com.jclinical.cash.domain.model.PaymentLine;
import com.jclinical.cash.domain.model.PaymentMethod;
import com.jclinical.cash.domain.model.Ticket;
import com.jclinical.cash.domain.model.TicketSource;
import com.jclinical.cash.domain.model.TicketStatus;
import com.jclinical.cash.domain.ports.in.RegisterPeyTicketUseCase;
import com.jclinical.cash.domain.ports.out.PeyTicketPatientLookupPort;
import com.jclinical.cash.domain.ports.out.TicketRepositoryPort;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentRegisteredEvent;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** Creates PEY sourced cash tickets through a route independent of the open-register workflow. */
public class PeyTicketRegistrationService implements RegisterPeyTicketUseCase {
    private static final long MAX_AMOUNT_CENTS = 99_999_999_999_999L;
    private final TicketRepositoryPort ticketRepository;
    private final PeyTicketPatientLookupPort patientLookup;
    private final DomainEventPublisherPort eventPublisher;

    public PeyTicketRegistrationService(TicketRepositoryPort ticketRepository,
                                        PeyTicketPatientLookupPort patientLookup,
                                        DomainEventPublisherPort eventPublisher) {
        this.ticketRepository = ticketRepository;
        this.patientLookup = patientLookup;
        this.eventPublisher = eventPublisher;
    }

    @Override
    public Ticket registerPeyTicket(UUID intentId, UUID clinicId, long amountCents, UUID cashBankAccountId) {
        if (intentId == null || clinicId == null || cashBankAccountId == null) {
            throw new IllegalArgumentException("La referencia del pago no es válida.");
        }
        if (amountCents <= 0 || amountCents > MAX_AMOUNT_CENTS) {
            throw new IllegalArgumentException("El monto del pago no es válido.");
        }
        var existing = ticketRepository.findBySourceRef(intentId);
        if (existing.isPresent()) {
            return existing.get();
        }

        UUID patientId = patientLookup.findPatientIdByIntentId(intentId, clinicId)
                .orElseThrow(() -> new IllegalArgumentException("No se encontró el paciente del pago."));
        BigDecimal amount = BigDecimal.valueOf(amountCents, 2);
        LocalDateTime occurredAt = LocalDateTime.now();
        Ticket ticket = Ticket.builder()
                .id(UUID.randomUUID())
                .clinicId(clinicId)
                .source(TicketSource.PEY)
                .sourceRef(intentId)
                .cashSessionId(null)
                .patientId(patientId)
                .quotationId(null)
                .folio(ticketRepository.nextFolio(clinicId))
                .totalAmount(amount)
                .concept("Anticipo de cita")
                .createdByStaffId(null)
                .createdAt(occurredAt)
                .status(TicketStatus.ACTIVE)
                .discountAmount(BigDecimal.ZERO)
                .fullyPaid(false)
                .paymentLines(List.of(PaymentLine.builder()
                        .id(UUID.randomUUID())
                        .method(PaymentMethod.CODI)
                        .amount(amount)
                        .reference(intentId.toString())
                        .bankAccountId(cashBankAccountId)
                        .build()))
                .build();
        Ticket saved = ticketRepository.save(ticket);

        PaymentRegisteredEvent event = new PaymentRegisteredEvent(
                UUID.randomUUID(), clinicId, null, saved.getId(), null, null,
                BigDecimal.ZERO, amount,
                List.of(new PaymentRegisteredEvent.NonCashPaymentLine(
                        cashBankAccountId, amount, PaymentMethod.CODI.name(), intentId.toString())),
                false, occurredAt);
        eventPublisher.publish(DomainEventRoutingKeys.PAYMENT_REGISTERED, event);
        return saved;
    }
}
