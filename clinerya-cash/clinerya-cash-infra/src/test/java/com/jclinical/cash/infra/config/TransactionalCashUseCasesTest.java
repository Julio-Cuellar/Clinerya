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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

class TransactionalCashUseCasesTest {

    private final UUID actor = UUID.randomUUID();
    private final UUID clinic = UUID.randomUUID();

    @Test
    void keepsTicketAndExpenseVoidsInsideTransactionsForTheirRowLocks() throws NoSuchMethodException {
        assertNotNull(TransactionalCashExpenseUseCase.class
                .getMethod("voidExpense", UUID.class, UUID.class, UUID.class,
                        ManageCashExpensesUseCase.VoidExpenseCommand.class)
                .getAnnotation(Transactional.class));
        assertNotNull(TransactionalTicketUseCase.class
                .getMethod("voidTicket", UUID.class, UUID.class, UUID.class,
                        ManageTicketsUseCase.VoidTicketCommand.class)
                .getAnnotation(Transactional.class));
    }

    // CLINYA-86: Spring envuelve las IllegalStateException lanzadas dentro de un @Repository como
    // InvalidDataAccessApiUsageException (500). La traduccion al error de negocio debe vivir aqui,
    // en el caso de uso transaccional, que ve la DataIntegrityViolationException original.
    @Test
    void traduceLaViolacionDelIndiceDeTurnoAbiertoAlErrorDeNegocio() {
        var service = mock(CashSessionService.class);
        var useCase = new TransactionalCashSessionUseCase(service);
        var open = new ManageCashSessionUseCase.OpenSessionCommand(UUID.randomUUID(), BigDecimal.TEN);
        when(service.openSession(actor, clinic, open)).thenThrow(new DataIntegrityViolationException(
                "could not execute statement",
                new SQLException("ERROR: duplicate key value violates unique constraint "
                        + "\"ux_cash_sessions_one_open_per_clinic\"", "23505")));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> useCase.openSession(actor, clinic, open));

        assertEquals("Ya existe un turno de caja abierto para esta clínica. Ciérralo antes de abrir uno nuevo.",
                error.getMessage());
    }

    @Test
    void noTraduceOtrasViolacionesDeIntegridadComoTurnoAbierto() {
        var service = mock(CashSessionService.class);
        var useCase = new TransactionalCashSessionUseCase(service);
        var open = new ManageCashSessionUseCase.OpenSessionCommand(UUID.randomUUID(), BigDecimal.TEN);
        var otra = new DataIntegrityViolationException("null value",
                new SQLException("ERROR: null value in column \"clinic_id\" violates not-null constraint", "23502"));
        when(service.openSession(actor, clinic, open)).thenThrow(otra);

        var error = assertThrows(DataIntegrityViolationException.class,
                () -> useCase.openSession(actor, clinic, open));

        assertSame(otra, error);
    }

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
