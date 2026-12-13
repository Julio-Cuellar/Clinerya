package com.jclinical.cash.infra.config;

import com.jclinical.cash.domain.model.CashExpense;
import com.jclinical.cash.domain.model.CashExpenseStatus;
import com.jclinical.cash.domain.model.CashSession;
import com.jclinical.cash.domain.model.CashSessionStatus;
import com.jclinical.cash.domain.model.PaymentLine;
import com.jclinical.cash.domain.model.PaymentMethod;
import com.jclinical.cash.domain.model.Ticket;
import com.jclinical.cash.domain.model.TicketStatus;
import com.jclinical.cash.domain.model.TicketSource;
import com.jclinical.cash.domain.ports.out.CashAppointmentPort;
import com.jclinical.cash.domain.ports.out.CashBankAccountValidatorPort;
import com.jclinical.cash.domain.ports.out.CashExpenseRepositoryPort;
import com.jclinical.cash.domain.ports.out.CashPatientValidatorPort;
import com.jclinical.cash.domain.ports.out.CashQuotationValidatorPort;
import com.jclinical.cash.domain.ports.out.CashSessionRepositoryPort;
import com.jclinical.cash.domain.ports.out.CashStaffValidatorPort;
import com.jclinical.cash.domain.ports.out.TicketRepositoryPort;
import com.jclinical.cash.infra.adapters.out.persistence.CashExpenseEntity;
import com.jclinical.cash.infra.adapters.out.persistence.CashSessionEntity;
import com.jclinical.cash.infra.adapters.out.persistence.PaymentLineEntity;
import com.jclinical.cash.infra.adapters.out.persistence.TicketEntity;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class CashDomainConfigTest {

    private final CashDomainConfig config = new CashDomainConfig();
    private final LocalDateTime now = LocalDateTime.of(2026, 3, 4, 10, 30);

    @Test
    void createsAllDomainServicesFromTheirPorts() {
        var sessionRepo = mock(CashSessionRepositoryPort.class);
        var ticketRepo = mock(TicketRepositoryPort.class);
        var staff = mock(CashStaffValidatorPort.class);
        var expenseRepo = mock(CashExpenseRepositoryPort.class);
        var patient = mock(CashPatientValidatorPort.class);
        var quotation = mock(CashQuotationValidatorPort.class);
        var bank = mock(CashBankAccountValidatorPort.class);
        var appointments = mock(CashAppointmentPort.class);
        var events = mock(DomainEventPublisherPort.class);
        var permissions = mock(StaffPermissionCheckerPort.class);

        assertNotNull(config.cashSessionService(sessionRepo, ticketRepo, staff, expenseRepo, permissions));
        assertNotNull(config.ticketService(ticketRepo, sessionRepo, patient, quotation, staff, bank, events, permissions));
        assertNotNull(config.pendingAppointmentChargeService(appointments, quotation, ticketRepo, permissions));
        assertNotNull(config.cashExpenseService(expenseRepo, sessionRepo, ticketRepo, staff, events, permissions));
    }

    /**
     * Hay dos beans de {@code RegisterPeyTicketUseCase} (el servicio y su envoltorio transaccional): el manejador de
     * pagos confirmados debe pedir explícitamente el transaccional, o Spring no arranca por ambigüedad (H4).
     */
    @Test
    void theConfirmedPaymentHandlerAsksExplicitlyForTheTransactionalRegistration() throws Exception {
        var method = CashDomainConfig.class.getMethod("handleConfirmedPeyPaymentUseCase",
                com.jclinical.cash.domain.ports.in.RegisterPeyTicketUseCase.class,
                com.jclinical.cash.domain.ports.out.PeyCashAccountPort.class);
        var qualifier = method.getParameters()[0].getAnnotation(org.springframework.beans.factory.annotation.Qualifier.class);

        assertNotNull(qualifier);
        assertEquals("registerPeyTicketUseCase", qualifier.value());
        assertNotNull(CashDomainConfig.class.getMethod("registerPeyTicketUseCase",
                com.jclinical.cash.domain.service.PeyTicketRegistrationService.class));
    }

    @Test
    void mapsSessionFieldsAndNullInputs() {
        var mapper = config.cashSessionMapper();
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));
        var domain = CashSession.builder().id(UUID.randomUUID()).clinicId(UUID.randomUUID())
                .openedAt(now).openingAmount(BigDecimal.TEN).countedCashAmount(BigDecimal.ONE)
                .expectedCashAmount(new BigDecimal("12")).cashDifference(new BigDecimal("-11"))
                .status(CashSessionStatus.CLOSED).build();

        CashSessionEntity entity = mapper.toEntity(domain);

        assertEquals(domain.getExpectedCashAmount(), entity.getExpectedCashAmount());
        assertEquals(domain.getId(), mapper.toDomain(entity).getId());
        assertEquals(CashSessionStatus.CLOSED, mapper.toDomain(entity).getStatus());
    }

    @Test
    void mapsTicketsAndPaymentLinesWithNullCollectionBranches() {
        var mapper = config.ticketMapper();
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));
        var paymentLine = PaymentLine.builder().id(UUID.randomUUID()).method(PaymentMethod.TRANSFER)
                .amount(new BigDecimal("50")).reference("spei").bankAccountId(UUID.randomUUID()).build();
        var ticket = ticket(List.of(paymentLine));
        ticket.setFullyPaid(false);
        ticket.setSource(TicketSource.PEY);
        ticket.setSourceRef(UUID.randomUUID());

        TicketEntity entity = mapper.toEntity(ticket);

        assertFalse(entity.isFullyPaid());
        assertEquals(TicketSource.PEY, entity.getSource());
        assertEquals(ticket.getSourceRef(), entity.getSourceRef());
        assertFalse(mapper.toDomain(entity).isFullyPaid());
        assertEquals(TicketSource.PEY, mapper.toDomain(entity).getSource());
        assertEquals(ticket.getSourceRef(), mapper.toDomain(entity).getSourceRef());
        assertSame(entity, entity.getPaymentLines().getFirst().getTicket());
        assertEquals(paymentLine.getBankAccountId(), mapper.toDomain(entity).getPaymentLines().getFirst().getBankAccountId());
        ticket.setPaymentLines(null);
        assertTrue(mapper.toEntity(ticket).getPaymentLines().isEmpty());
        var entityWithoutPayments = TicketEntity.builder().paymentLines(null).build();
        assertTrue(mapper.toDomain(entityWithoutPayments).getPaymentLines().isEmpty());
        var paymentEntity = PaymentLineEntity.builder().id(paymentLine.getId()).method(PaymentMethod.CASH)
                .amount(BigDecimal.ONE).reference("cash").build();
        var entityWithPayment = TicketEntity.builder().paymentLines(List.of(paymentEntity)).build();
        assertEquals(PaymentMethod.CASH, mapper.toDomain(entityWithPayment).getPaymentLines().getFirst().getMethod());
    }

    @Test
    void mapsCashExpenseFieldsAndNullInputs() {
        var mapper = config.cashExpenseMapper();
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));
        var expense = CashExpense.builder().id(UUID.randomUUID()).clinicId(UUID.randomUUID())
                .cashSessionId(UUID.randomUUID()).concept("Útiles").amount(new BigDecimal("80"))
                .createdAt(now).status(CashExpenseStatus.VOIDED).voidReason("Captura incorrecta").build();

        CashExpenseEntity entity = mapper.toEntity(expense);

        assertEquals(expense.getVoidReason(), entity.getVoidReason());
        assertEquals(expense.getStatus(), mapper.toDomain(entity).getStatus());
    }

    private Ticket ticket(List<PaymentLine> payments) {
        return Ticket.builder().id(UUID.randomUUID()).clinicId(UUID.randomUUID()).cashSessionId(UUID.randomUUID())
                .folio(42).totalAmount(new BigDecimal("50")).concept("Consulta").createdAt(now)
                .status(TicketStatus.ACTIVE).discountAmount(BigDecimal.ZERO).paymentLines(payments).build();
    }
}
