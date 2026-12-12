package com.jclinical.cash.domain.service;

import com.jclinical.cash.domain.model.PaymentMethod;
import com.jclinical.cash.domain.model.Ticket;
import com.jclinical.cash.domain.model.TicketSource;
import com.jclinical.cash.domain.ports.out.PeyTicketPatientLookupPort;
import com.jclinical.cash.domain.ports.out.TicketRepositoryPort;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentRegisteredEvent;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PeyTicketRegistrationServiceTest {
    private final TicketRepositoryPort tickets = mock(TicketRepositoryPort.class);
    private final PeyTicketPatientLookupPort patients = mock(PeyTicketPatientLookupPort.class);
    private final DomainEventPublisherPort events = mock(DomainEventPublisherPort.class);
    private final PeyTicketRegistrationService service = new PeyTicketRegistrationService(tickets, patients, events);
    private final UUID intentId = UUID.randomUUID();
    private final UUID clinicId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final UUID codiAccountId = UUID.randomUUID();

    @Test
    void registersPeyTicketWithoutSessionAndPublishesAdvanceEvent() {
        when(tickets.findBySourceRef(intentId)).thenReturn(Optional.empty());
        when(patients.findPatientIdByIntentId(intentId, clinicId)).thenReturn(Optional.of(patientId));
        when(tickets.nextFolio(clinicId)).thenReturn(42);
        when(tickets.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        Ticket result = service.registerPeyTicket(intentId, clinicId, 12345L, codiAccountId);

        assertEquals(TicketSource.PEY, result.getSource());
        assertEquals(intentId, result.getSourceRef());
        assertEquals(patientId, result.getPatientId());
        assertNull(result.getCashSessionId());
        assertNull(result.getCreatedByStaffId());
        assertFalse(result.isFullyPaid());
        assertEquals(new BigDecimal("123.45"), result.getTotalAmount());
        assertEquals(PaymentMethod.CODI, result.getPaymentLines().get(0).getMethod());
        assertEquals(codiAccountId, result.getPaymentLines().get(0).getBankAccountId());
        verify(events).publish(eq(DomainEventRoutingKeys.PAYMENT_REGISTERED), any(PaymentRegisteredEvent.class));
    }

    @Test
    void replayReturnsExistingTicketWithoutLookingUpOrPublishingAgain() {
        Ticket existing = Ticket.builder().id(UUID.randomUUID()).clinicId(clinicId).source(TicketSource.PEY)
                .sourceRef(intentId).patientId(patientId).totalAmount(new BigDecimal("123.45")).build();
        when(tickets.findBySourceRef(intentId)).thenReturn(Optional.of(existing));

        assertSame(existing, service.registerPeyTicket(intentId, clinicId, 12345L, codiAccountId));

        verifyNoInteractions(patients, events);
        verify(tickets, never()).save(any());
    }

    @Test
    void rejectsInvalidAmountAndMissingPatientWithoutSaving() {
        assertThrows(IllegalArgumentException.class,
                () -> service.registerPeyTicket(intentId, clinicId, 0L, codiAccountId));
        when(tickets.findBySourceRef(intentId)).thenReturn(Optional.empty());
        when(patients.findPatientIdByIntentId(intentId, clinicId)).thenReturn(Optional.empty());
        assertThrows(IllegalArgumentException.class,
                () -> service.registerPeyTicket(intentId, clinicId, 1L, codiAccountId));
        verify(tickets, never()).save(any());
        verifyNoInteractions(events);
    }
}
