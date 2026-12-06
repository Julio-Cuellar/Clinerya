package com.jclinical.cash.infra.adapters.in.web;

import com.jclinical.cash.domain.model.CashExpense;
import com.jclinical.cash.domain.model.CashExpenseStatus;
import com.jclinical.cash.domain.model.CashSession;
import com.jclinical.cash.domain.model.CashSessionStatus;
import com.jclinical.cash.domain.model.PaymentLine;
import com.jclinical.cash.domain.model.PaymentMethod;
import com.jclinical.cash.domain.model.Ticket;
import com.jclinical.cash.domain.model.TicketStatus;
import com.jclinical.cash.domain.ports.in.ManageCashExpensesUseCase;
import com.jclinical.cash.domain.ports.in.ManageCashSessionUseCase;
import com.jclinical.cash.domain.ports.in.ManagePendingAppointmentChargesUseCase;
import com.jclinical.cash.domain.ports.in.ManageTicketsUseCase;
import com.jclinical.cash.infra.adapters.in.web.dto.CloseCashSessionRequest;
import com.jclinical.cash.infra.adapters.in.web.dto.OpenCashSessionRequest;
import com.jclinical.cash.infra.adapters.in.web.dto.PaymentLineRequest;
import com.jclinical.cash.infra.adapters.in.web.dto.RegisterCashExpenseRequest;
import com.jclinical.cash.infra.adapters.in.web.dto.RegisterTicketRequest;
import com.jclinical.cash.infra.adapters.in.web.dto.VoidCashExpenseRequest;
import com.jclinical.cash.infra.adapters.in.web.dto.VoidTicketRequest;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CashControllersTest {

    private final CurrentUserResolver currentUser = mock(CurrentUserResolver.class);
    private final ManageCashSessionUseCase sessions = mock(ManageCashSessionUseCase.class);
    private final ManageCashExpensesUseCase expenses = mock(ManageCashExpensesUseCase.class);
    private final ManageTicketsUseCase tickets = mock(ManageTicketsUseCase.class);
    private final ManagePendingAppointmentChargesUseCase pending = mock(ManagePendingAppointmentChargesUseCase.class);
    private final CashSessionController sessionController = new CashSessionController(sessions, currentUser);
    private final CashExpenseController expenseController = new CashExpenseController(expenses, currentUser);
    private final TicketController ticketController = new TicketController(tickets, pending, currentUser);
    private final UUID actor = UUID.randomUUID();
    private final UUID clinic = UUID.randomUUID();
    private final UUID sessionId = UUID.randomUUID();
    private final UUID ticketId = UUID.randomUUID();
    private final LocalDateTime now = LocalDateTime.of(2026, 3, 4, 10, 30);

    @Test
    void opensAndClosesSessionWithMappedCommands() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(sessions.openSession(eq(actor), eq(clinic), any())).thenReturn(session());
        var opened = sessionController.openSession(clinic, new OpenCashSessionRequest(UUID.randomUUID(), BigDecimal.TEN));
        assertEquals(201, opened.getStatusCode().value());
        assertEquals(CashSessionStatus.OPEN, opened.getBody().status());
        var openCommand = org.mockito.ArgumentCaptor.forClass(ManageCashSessionUseCase.OpenSessionCommand.class);
        verify(sessions).openSession(eq(actor), eq(clinic), openCommand.capture());
        assertEquals(BigDecimal.TEN, openCommand.getValue().openingAmount());

        when(sessions.closeSession(eq(actor), eq(clinic), any())).thenReturn(session());
        var closed = sessionController.closeSession(clinic,
                new CloseCashSessionRequest(UUID.randomUUID(), new BigDecimal("50")));
        assertEquals(200, closed.getStatusCode().value());
        var closeCommand = org.mockito.ArgumentCaptor.forClass(ManageCashSessionUseCase.CloseSessionCommand.class);
        verify(sessions).closeSession(eq(actor), eq(clinic), closeCommand.capture());
        assertEquals(new BigDecimal("50"), closeCommand.getValue().countedCashAmount());
    }

    @Test
    void getsCurrentSessionWithAndWithoutAnOpenSessionAndListsSessions() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(sessions.getCurrentSession(actor, clinic)).thenReturn(Optional.of(session()));
        assertEquals(200, sessionController.getCurrentSession(clinic).getStatusCode().value());
        when(sessions.getCurrentSession(actor, clinic)).thenReturn(Optional.empty());
        assertEquals(204, sessionController.getCurrentSession(clinic).getStatusCode().value());
        when(sessions.listSessions(actor, clinic)).thenReturn(List.of(session()));
        assertEquals(1, sessionController.listSessions(clinic).getBody().size());
        when(sessions.getSession(actor, sessionId, clinic)).thenReturn(session());
        assertEquals(sessionId, sessionController.getSession(clinic, sessionId).getBody().id());
    }

    @Test
    void registersGetsListsAndVoidsCashExpenses() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(expenses.registerExpense(eq(actor), eq(clinic), any())).thenReturn(expense());
        var registered = expenseController.registerExpense(clinic,
                new RegisterCashExpenseRequest("Papelería", BigDecimal.TEN, UUID.randomUUID()));
        assertEquals(201, registered.getStatusCode().value());
        assertEquals(CashExpenseStatus.ACTIVE, registered.getBody().status());
        var registerCommand = org.mockito.ArgumentCaptor.forClass(ManageCashExpensesUseCase.RegisterExpenseCommand.class);
        verify(expenses).registerExpense(eq(actor), eq(clinic), registerCommand.capture());
        assertEquals("Papelería", registerCommand.getValue().concept());

        UUID expenseId = UUID.randomUUID();
        when(expenses.getExpense(actor, expenseId, clinic)).thenReturn(expense());
        assertEquals("Papelería", expenseController.getExpense(clinic, expenseId).getBody().concept());
        when(expenses.listBySession(actor, sessionId, clinic)).thenReturn(List.of(expense()));
        assertEquals(1, expenseController.listBySession(clinic, sessionId).getBody().size());
        when(expenses.voidExpense(eq(actor), eq(expenseId), eq(clinic), any())).thenReturn(expense());
        expenseController.voidExpense(clinic, expenseId, new VoidCashExpenseRequest(actor, "Duplicado"));
        var voidCommand = org.mockito.ArgumentCaptor.forClass(ManageCashExpensesUseCase.VoidExpenseCommand.class);
        verify(expenses).voidExpense(eq(actor), eq(expenseId), eq(clinic), voidCommand.capture());
        assertEquals("Duplicado", voidCommand.getValue().reason());
    }

    @Test
    void registersTicketWithPaymentsAndSupportsNullPaymentLines() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(tickets.registerTicket(eq(actor), eq(clinic), any())).thenReturn(ticket());
        var payment = new PaymentLineRequest(PaymentMethod.CASH, new BigDecimal("75"), "ref", UUID.randomUUID());
        var request = new RegisterTicketRequest(UUID.randomUUID(), UUID.randomUUID(), "Consulta", UUID.randomUUID(),
                List.of(payment), BigDecimal.ZERO, null, null);
        var response = ticketController.registerTicket(clinic, request);
        assertEquals(201, response.getStatusCode().value());
        assertEquals(PaymentMethod.CASH, response.getBody().paymentLines().getFirst().method());
        var command = org.mockito.ArgumentCaptor.forClass(ManageTicketsUseCase.RegisterTicketCommand.class);
        verify(tickets).registerTicket(eq(actor), eq(clinic), command.capture());
        assertEquals("ref", command.getValue().paymentLines().getFirst().reference());

        when(tickets.registerTicket(eq(actor), eq(clinic), any())).thenReturn(ticketWithNullPayments());
        var nullPaymentsResponse = ticketController.registerTicket(clinic,
                new RegisterTicketRequest(null, null, "Sin pago capturado", null, null, null, null, null));
        assertEquals(List.of(), nullPaymentsResponse.getBody().paymentLines());
    }

    @Test
    void getsAndListsTicketsByRangeSessionQuotationAndPatient() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        UUID quotationId = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        var ticket = ticket();
        when(tickets.getTicket(actor, ticketId, clinic)).thenReturn(ticket);
        assertEquals(ticketId, ticketController.getTicket(clinic, ticketId).getBody().id());
        when(tickets.listByClinicRange(actor, clinic, now, now.plusDays(1))).thenReturn(List.of(ticket));
        assertEquals(1, ticketController.listByClinicRange(clinic, now, now.plusDays(1)).getBody().size());
        when(tickets.listBySession(actor, sessionId, clinic)).thenReturn(List.of(ticket));
        assertEquals(1, ticketController.listBySession(clinic, sessionId).getBody().size());
        when(tickets.listByQuotation(actor, quotationId, clinic)).thenReturn(List.of(ticket));
        assertEquals(1, ticketController.listByQuotation(clinic, quotationId).getBody().size());
        when(tickets.listByPatient(actor, patientId, clinic)).thenReturn(List.of(ticket));
        assertEquals(1, ticketController.listByPatient(clinic, patientId).getBody().size());
    }

    @Test
    void mapsPendingChargesAndVoidsTicket() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(pending.listPendingCharges(actor, clinic)).thenReturn(List.of(
                new ManagePendingAppointmentChargesUseCase.PendingAppointmentCharge(UUID.randomUUID(), UUID.randomUUID(),
                        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Revisión", BigDecimal.TEN, now)));
        var charges = ticketController.listPendingAppointmentCharges(clinic);
        assertEquals("Revisión", charges.getBody().getFirst().concept());
        when(tickets.voidTicket(eq(actor), eq(ticketId), eq(clinic), any())).thenReturn(ticket());
        var voided = ticketController.voidTicket(clinic, ticketId, new VoidTicketRequest(actor, "Reembolso"));
        assertEquals(ticketId, voided.getBody().id());
        var command = org.mockito.ArgumentCaptor.forClass(ManageTicketsUseCase.VoidTicketCommand.class);
        verify(tickets).voidTicket(eq(actor), eq(ticketId), eq(clinic), command.capture());
        assertEquals("Reembolso", command.getValue().reason());
    }

    @Test
    void returnsQuotationBalance() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        UUID quotationId = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        when(tickets.getQuotationBalance(actor, quotationId, patientId, clinic)).thenReturn(
                new ManageTicketsUseCase.QuotationBalance(quotationId, new BigDecimal("100"),
                        new BigDecimal("25"), new BigDecimal("75")));
        var response = ticketController.getQuotationBalance(clinic, quotationId, patientId);
        assertEquals(new BigDecimal("75"), response.getBody().remainingBalance());
    }

    private CashSession session() {
        return CashSession.builder().id(sessionId).clinicId(clinic).openedAt(now).openingAmount(BigDecimal.TEN)
                .expectedCashAmount(new BigDecimal("60")).cashDifference(BigDecimal.ZERO).status(CashSessionStatus.OPEN).build();
    }

    private CashExpense expense() {
        return CashExpense.builder().id(UUID.randomUUID()).clinicId(clinic).cashSessionId(sessionId)
                .concept("Papelería").amount(BigDecimal.TEN).createdAt(now).status(CashExpenseStatus.ACTIVE).build();
    }

    private Ticket ticket() {
        return Ticket.builder().id(ticketId).clinicId(clinic).cashSessionId(sessionId).patientId(UUID.randomUUID())
                .quotationId(UUID.randomUUID()).folio(100).totalAmount(new BigDecimal("75")).concept("Consulta")
                .createdAt(now).status(TicketStatus.ACTIVE).paymentLines(List.of(PaymentLine.builder()
                        .id(UUID.randomUUID()).method(PaymentMethod.CASH).amount(new BigDecimal("75")).reference("ref").build())).build();
    }

    private Ticket ticketWithNullPayments() {
        Ticket value = ticket();
        value.setPaymentLines(null);
        return value;
    }
}
