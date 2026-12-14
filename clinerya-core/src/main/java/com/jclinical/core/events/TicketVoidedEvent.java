package com.jclinical.core.events;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** Datos del cobro original necesarios para crear su contra-póliza. */
public record TicketVoidedEvent(
        UUID eventId,
        UUID clinicId,
        UUID ticketId,
        UUID cashSessionId,
        BigDecimal cashAmount,
        BigDecimal nonCashAmount,
        List<PaymentRegisteredEvent.NonCashPaymentLine> nonCashLines,
        boolean fullyPaid,
        LocalDateTime occurredAt
) {}
