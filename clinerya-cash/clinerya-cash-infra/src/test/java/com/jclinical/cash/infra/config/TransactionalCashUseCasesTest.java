package com.jclinical.cash.infra.config;

import com.jclinical.cash.domain.model.CashExpense;
import com.jclinical.cash.domain.model.CashSession;
import com.jclinical.cash.domain.model.Ticket;
import com.jclinical.cash.domain.ports.in.ManageCashExpensesUseCase;
import com.jclinical.cash.domain.ports.in.ManageCashSessionUseCase;
import com.jclinical.cash.domain.ports.in.ManageTicketsUseCase;
import com.jclinical.cash.domain.service.CashExpenseService;
import com.jclinical.cash.domain.service.CashSessionService;
import com.jclinical.cash.domain.service.TicketService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class TransactionalCashUseCasesTest {

    private final UUID actor = UUID.randomUUID();
    private final UUID clinic = UUID.randomUUID();

    @Test
    void delegatesSessionOperations() {
        var service = mock(CashSessionService.class);
        var useCase = new TransactionalCashSessionUseCase(service);
        var open = new ManageCashSessionUseCase.OpenSessionCommand(UUID.randomUUID(), BigDecimal.TEN);
        var close = new ManageCashSessionUseCase.CloseSessionCommand(UUID.randomUUID(), BigDecimal.ONE);
        UUID session = UUID.randomUUID();
        useCase.openSession(actor, clinic, open);
        useCase.closeSession(actor, clinic, close);
        useCase.getCurrentSession(actor, clinic);
        useCase.getSession(actor, session, clinic);
        useCase.listSessions(actor, clinic);
        verify(service).openSession(actor, clinic, open);
        verify(service).closeSession(actor, clinic, close);
        verify(service).getCurrentSession(actor, clinic);
        verify(service).getSession(actor, session, clinic);
        verify(service).listSessions(actor, clinic);
    }

    @Test
    void delegatesExpenseOperations() {
        var service = mock(CashExpenseService.class);
        var useCase = new TransactionalCashExpenseUseCase(service);
        UUID expense = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        var register = new ManageCashExpensesUseCase.RegisterExpenseCommand("Gastos", BigDecimal.TEN, UUID.randomUUID());
        var voidCommand = new ManageCashExpensesUseCase.VoidExpenseCommand(UUID.randomUUID(), "Cancelado");
        useCase.registerExpense(actor, clinic, register);
        useCase.getExpense(actor, expense, clinic);
        useCase.listBySession(actor, session, clinic);
        useCase.voidExpense(actor, expense, clinic, voidCommand);
        verify(service).registerExpense(actor, clinic, register);
        verify(service).getExpense(actor, expense, clinic);
        verify(service).listBySession(actor, session, clinic);
        verify(service).voidExpense(actor, expense, clinic, voidCommand);
    }

    @Test
    void delegatesTicketReadsAndWrites() {
        var service = mock(TicketService.class);
        var useCase = new TransactionalTicketUseCase(service);
        UUID ticket = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        UUID quotation = UUID.randomUUID();
        UUID patient = UUID.randomUUID();
        LocalDateTime from = LocalDateTime.now().minusDays(1);
        LocalDateTime to = from.plusDays(1);
        var register = new ManageTicketsUseCase.RegisterTicketCommand(patient, quotation, "Consulta",
                UUID.randomUUID(), List.of(), BigDecimal.ZERO, null, null);
        var voidCommand = new ManageTicketsUseCase.VoidTicketCommand(UUID.randomUUID(), "Reembolso");
        useCase.registerTicket(actor, clinic, register);
        useCase.getTicket(actor, ticket, clinic);
        useCase.listBySession(actor, session, clinic);
        useCase.listByClinicRange(actor, clinic, from, to);
        useCase.listByQuotation(actor, quotation, clinic);
        useCase.listByPatient(actor, patient, clinic);
        useCase.voidTicket(actor, ticket, clinic, voidCommand);
        useCase.getQuotationBalance(actor, quotation, patient, clinic);
        verify(service).registerTicket(actor, clinic, register);
        verify(service).getTicket(actor, ticket, clinic);
        verify(service).listBySession(actor, session, clinic);
        verify(service).listByClinicRange(actor, clinic, from, to);
        verify(service).listByQuotation(actor, quotation, clinic);
        verify(service).listByPatient(actor, patient, clinic);
        verify(service).voidTicket(actor, ticket, clinic, voidCommand);
        verify(service).getQuotationBalance(actor, quotation, patient, clinic);
    }
}
