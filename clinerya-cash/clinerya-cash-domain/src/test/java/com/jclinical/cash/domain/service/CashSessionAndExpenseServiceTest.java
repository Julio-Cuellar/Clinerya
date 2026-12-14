package com.jclinical.cash.domain.service;

import com.jclinical.cash.domain.model.CashExpense;
import com.jclinical.cash.domain.model.CashExpenseStatus;
import com.jclinical.cash.domain.model.CashSession;
import com.jclinical.cash.domain.model.CashSessionStatus;
import com.jclinical.cash.domain.model.Ticket;
import com.jclinical.cash.domain.ports.out.CashExpenseRepositoryPort;
import com.jclinical.cash.domain.ports.out.CashSessionRepositoryPort;
import com.jclinical.cash.domain.ports.out.CashStaffValidatorPort;
import com.jclinical.cash.domain.ports.out.TicketRepositoryPort;
import com.jclinical.core.events.CashExpenseRegisteredEvent;
import com.jclinical.core.events.CashExpenseVoidedEvent;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CashSessionAndExpenseServiceTest {

    private final List<String> voidLookupOrder = new ArrayList<>();
    private final InMemoryCashSessionRepository sessionRepository = new InMemoryCashSessionRepository(voidLookupOrder);
    private final InMemoryTicketRepository ticketRepository = new InMemoryTicketRepository();
    private final InMemoryCashExpenseRepository expenseRepository = new InMemoryCashExpenseRepository(voidLookupOrder);
    private final StubStaffValidator staffValidator = new StubStaffValidator();
    private final RecordingPublisher publisher = new RecordingPublisher();

    private final UUID actingUserId = UUID.randomUUID();
    private final UUID unauthorizedUserId = UUID.randomUUID();
    private final StaffPermissionCheckerPort permissionChecker =
            (clinicId, userId, permission) -> actingUserId.equals(userId);

    private final CashSessionService sessionService = new CashSessionService(
            sessionRepository,
            ticketRepository,
            staffValidator,
            expenseRepository,
            permissionChecker);
    private final CashExpenseService expenseService = new CashExpenseService(
            expenseRepository,
            sessionRepository,
            ticketRepository,
            staffValidator,
            publisher,
            permissionChecker);

    @Test
    void opensAndClosesSessionUsingTicketCashAndExpenses() {
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        staffValidator.activeStaffId = staffId;

        CashSession opened = sessionService.openSession(
                actingUserId,
                clinicId,
                new CashSessionService.OpenSessionCommand(staffId, new BigDecimal("100.00")));
        ticketRepository.activeCashBySession = new BigDecimal("250.00");
        expenseRepository.activeAmountBySession = new BigDecimal("40.00");

        CashSession closed = sessionService.closeSession(
                actingUserId,
                clinicId,
                new CashSessionService.CloseSessionCommand(staffId, new BigDecimal("320.00")));

        assertEquals(opened.getId(), closed.getId());
        assertEquals(CashSessionStatus.CLOSED, closed.getStatus());
        assertEquals(new BigDecimal("310.00"), closed.getExpectedCashAmount());
        assertEquals(new BigDecimal("10.00"), closed.getCashDifference());
    }

    @Test
    void readsCurrentSessionByIdAndClinicHistory() {
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        staffValidator.activeStaffId = staffId;
        CashSession opened = sessionService.openSession(actingUserId, clinicId,
                new CashSessionService.OpenSessionCommand(staffId, new BigDecimal("25.00")));

        assertEquals(opened, sessionService.getCurrentSession(actingUserId, clinicId).orElseThrow());
        assertEquals(opened, sessionService.getSession(actingUserId, opened.getId(), clinicId));
        assertEquals(List.of(opened), sessionService.listSessions(actingUserId, clinicId));
        assertThrows(IllegalArgumentException.class, () -> sessionService.getSession(
                actingUserId, UUID.randomUUID(), clinicId));
    }

    @Test
    void rejectsOpeningAndClosingAmountsWithMoreThanTwoDecimals() {
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        staffValidator.activeStaffId = staffId;

        IllegalArgumentException openingError = assertThrows(IllegalArgumentException.class,
                () -> sessionService.openSession(actingUserId, clinicId,
                        new CashSessionService.OpenSessionCommand(staffId, new BigDecimal("0.001"))));
        assertTrue(openingError.getMessage().contains("decimales"));

        CashSession opened = sessionService.openSession(actingUserId, clinicId,
                new CashSessionService.OpenSessionCommand(staffId, new BigDecimal("10.00")));
        assertThrows(IllegalArgumentException.class,
                () -> sessionService.closeSession(actingUserId, clinicId,
                        new CashSessionService.CloseSessionCommand(staffId, new BigDecimal("10.001"))));
        assertEquals(CashSessionStatus.OPEN, opened.getStatus());
    }

    @Test
    void rejectsClosingCountWithMoreThanTwoDecimals() {
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        staffValidator.activeStaffId = staffId;
        sessionService.openSession(actingUserId, clinicId,
                new CashSessionService.OpenSessionCommand(staffId, new BigDecimal("10.00")));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> sessionService.closeSession(actingUserId, clinicId,
                        new CashSessionService.CloseSessionCommand(staffId, new BigDecimal("10.001"))));

        assertTrue(error.getMessage().contains("decimales"));
    }

    @Test
    void acceptsAmountsWithOnlyTrailingZeroDecimalsAndRejectsMeaningfulThirdDecimal() {
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        staffValidator.activeStaffId = staffId;

        CashSession opened = sessionService.openSession(actingUserId, clinicId,
                new CashSessionService.OpenSessionCommand(staffId, new BigDecimal("10.500")));
        assertEquals(new BigDecimal("10.500"), opened.getOpeningAmount());

        CashSession closed = sessionService.closeSession(actingUserId, clinicId,
                new CashSessionService.CloseSessionCommand(staffId, new BigDecimal("10.500")));
        assertEquals(new BigDecimal("10.500"), closed.getCountedCashAmount());

        UUID otherClinic = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> sessionService.openSession(actingUserId, otherClinic,
                new CashSessionService.OpenSessionCommand(staffId, new BigDecimal("10.501"))));

        UUID thirdClinic = UUID.randomUUID();
        sessionService.openSession(actingUserId, thirdClinic,
                new CashSessionService.OpenSessionCommand(staffId, new BigDecimal("10.00")));
        assertThrows(IllegalArgumentException.class, () -> sessionService.closeSession(actingUserId, thirdClinic,
                new CashSessionService.CloseSessionCommand(staffId, new BigDecimal("10.501"))));
    }

    @Test
    void rejectsOpeningAndClosingAmountsAboveSupportedMaximumWithSpecificMessages() {
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        staffValidator.activeStaffId = staffId;

        IllegalArgumentException openingError = assertThrows(IllegalArgumentException.class,
                () -> sessionService.openSession(actingUserId, clinicId,
                        new CashSessionService.OpenSessionCommand(staffId, new BigDecimal("1000000000000.00"))));
        assertEquals("El monto de apertura no puede exceder 999999999999.99.", openingError.getMessage());

        UUID otherClinic = UUID.randomUUID();
        sessionService.openSession(actingUserId, otherClinic,
                new CashSessionService.OpenSessionCommand(staffId, BigDecimal.ZERO));
        IllegalArgumentException closingError = assertThrows(IllegalArgumentException.class,
                () -> sessionService.closeSession(actingUserId, otherClinic,
                        new CashSessionService.CloseSessionCommand(staffId, new BigDecimal("1000000000000.00"))));
        assertEquals("El monto contado no puede exceder 999999999999.99.", closingError.getMessage());

        UUID maxClinic = UUID.randomUUID();
        CashSession maxOpening = sessionService.openSession(actingUserId, maxClinic,
                new CashSessionService.OpenSessionCommand(staffId, new BigDecimal("999999999999.99")));
        assertEquals(new BigDecimal("999999999999.99"), maxOpening.getOpeningAmount());
        CashSession maxClosing = sessionService.closeSession(actingUserId, maxClinic,
                new CashSessionService.CloseSessionCommand(staffId, new BigDecimal("999999999999.99")));
        assertEquals(new BigDecimal("999999999999.99"), maxClosing.getCountedCashAmount());
    }

    @Test
    void rejectsNullAndNegativeOpeningAndClosingAmounts() {
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        staffValidator.activeStaffId = staffId;

        IllegalArgumentException nullOpening = assertThrows(IllegalArgumentException.class,
                () -> sessionService.openSession(actingUserId, clinicId,
                        new CashSessionService.OpenSessionCommand(staffId, null)));
        IllegalArgumentException negativeOpening = assertThrows(IllegalArgumentException.class,
                () -> sessionService.openSession(actingUserId, clinicId,
                        new CashSessionService.OpenSessionCommand(staffId, new BigDecimal("-0.01"))));
        assertEquals("El monto de apertura no puede ser negativo.", nullOpening.getMessage());
        assertEquals("El monto de apertura no puede ser negativo.", negativeOpening.getMessage());

        sessionService.openSession(actingUserId, clinicId,
                new CashSessionService.OpenSessionCommand(staffId, BigDecimal.ZERO));
        IllegalArgumentException nullClosing = assertThrows(IllegalArgumentException.class,
                () -> sessionService.closeSession(actingUserId, clinicId,
                        new CashSessionService.CloseSessionCommand(staffId, null)));
        IllegalArgumentException negativeClosing = assertThrows(IllegalArgumentException.class,
                () -> sessionService.closeSession(actingUserId, clinicId,
                        new CashSessionService.CloseSessionCommand(staffId, new BigDecimal("-0.01"))));
        assertEquals("El monto contado no puede ser negativo.", nullClosing.getMessage());
        assertEquals("El monto contado no puede ser negativo.", negativeClosing.getMessage());
    }

    @Test
    void preventsOpeningSecondSessionForClinic() {
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        staffValidator.activeStaffId = staffId;
        sessionService.openSession(actingUserId, clinicId, new CashSessionService.OpenSessionCommand(staffId, BigDecimal.ZERO));

        CashSessionService.OpenSessionCommand command = new CashSessionService.OpenSessionCommand(staffId, BigDecimal.ZERO);
        assertThrows(IllegalStateException.class,
                () -> sessionService.openSession(actingUserId, clinicId, command));
    }

    @Test
    void rejectsSessionOperationsForInactiveStaff() {
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();

        CashSessionService.OpenSessionCommand command = new CashSessionService.OpenSessionCommand(staffId, BigDecimal.ZERO);
        assertThrows(IllegalArgumentException.class,
                () -> sessionService.openSession(actingUserId, clinicId, command));
    }

    @Test
    void rejectsCashOperationsWithoutPermission() {
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        staffValidator.activeStaffId = staffId;

        CashSessionService.OpenSessionCommand openCommand =
                new CashSessionService.OpenSessionCommand(staffId, BigDecimal.ZERO);
        assertThrows(ClinicAccessDeniedException.class,
                () -> sessionService.openSession(unauthorizedUserId, clinicId, openCommand));
        assertThrows(ClinicAccessDeniedException.class,
                () -> sessionService.listSessions(unauthorizedUserId, clinicId));

        CashExpenseService.RegisterExpenseCommand expenseCommand =
                new CashExpenseService.RegisterExpenseCommand("Gasolina", BigDecimal.ONE, staffId);
        assertThrows(ClinicAccessDeniedException.class,
                () -> expenseService.registerExpense(unauthorizedUserId, clinicId, expenseCommand));
        assertThrows(ClinicAccessDeniedException.class,
                () -> expenseService.registerExpense(null, clinicId, expenseCommand));
    }

    @Test
    void registersCashExpenseAndPublishesDomainEvent() {
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        staffValidator.activeStaffId = staffId;
        sessionService.openSession(actingUserId, clinicId, new CashSessionService.OpenSessionCommand(staffId, new BigDecimal("120.00")));

        CashExpense expense = expenseService.registerExpense(
                actingUserId,
                clinicId,
                new CashExpenseService.RegisterExpenseCommand("Gasolina", new BigDecimal("120.00"), staffId));

        assertEquals(CashExpenseStatus.ACTIVE, expense.getStatus());
        assertEquals(1, publisher.events.size());
        PublishedEvent event = publisher.events.get(0);
        assertEquals(DomainEventRoutingKeys.CASH_EXPENSE_REGISTERED, event.routingKey());
        CashExpenseRegisteredEvent payload = assertInstanceOf(CashExpenseRegisteredEvent.class, event.payload());
        assertEquals(expense.getId(), payload.cashExpenseId());
        assertEquals(new BigDecimal("120.00"), payload.amount());
    }

    @Test
    void voidsExpenseAndPublishesDomainEvent() {
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        staffValidator.activeStaffId = staffId;
        sessionService.openSession(actingUserId, clinicId, new CashSessionService.OpenSessionCommand(staffId, new BigDecimal("120.00")));
        CashExpense expense = expenseService.registerExpense(
                actingUserId,
                clinicId,
                new CashExpenseService.RegisterExpenseCommand("Gasolina", new BigDecimal("120.00"), staffId));

        CashExpense voided = expenseService.voidExpense(
                actingUserId,
                expense.getId(),
                clinicId,
                new CashExpenseService.VoidExpenseCommand(staffId, "Duplicado"));

        assertEquals(CashExpenseStatus.VOIDED, voided.getStatus());
        assertEquals(2, publisher.events.size());
        PublishedEvent event = publisher.events.get(1);
        assertEquals(DomainEventRoutingKeys.CASH_EXPENSE_VOIDED, event.routingKey());
        CashExpenseVoidedEvent payload = assertInstanceOf(CashExpenseVoidedEvent.class, event.payload());
        assertEquals(expense.getId(), payload.cashExpenseId());
        assertEquals("Duplicado", payload.reason());
        assertEquals(UUID.nameUUIDFromBytes(("cash-expense-voided:" + expense.getId())
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)), payload.eventId());
    }

    @Test
    void voidExpenseUsesTheLockedExpenseLookup() {
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        staffValidator.activeStaffId = staffId;
        sessionService.openSession(actingUserId, clinicId,
                new CashSessionService.OpenSessionCommand(staffId, new BigDecimal("10.00")));
        CashExpense expense = expenseService.registerExpense(actingUserId, clinicId,
                new CashExpenseService.RegisterExpenseCommand("Compra", BigDecimal.ONE, staffId));
        voidLookupOrder.clear();

        expenseService.voidExpense(actingUserId, expense.getId(), clinicId,
                new CashExpenseService.VoidExpenseCommand(staffId, "Duplicado"));

        assertEquals(1, expenseRepository.forUpdateLookups);
        assertEquals(List.of("expense-read", "session-lock", "expense-lock"), voidLookupOrder);
    }

    @Test
    void voidsHistoricalExpenseWithoutCashSession() {
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        staffValidator.activeStaffId = staffId;
        CashExpense historical = CashExpense.builder().id(UUID.randomUUID()).clinicId(clinicId)
                .concept("Histórico").amount(BigDecimal.ONE).createdByStaffId(staffId)
                .status(CashExpenseStatus.ACTIVE).build();
        expenseRepository.save(historical);

        CashExpense voided = expenseService.voidExpense(actingUserId, historical.getId(), clinicId,
                new CashExpenseService.VoidExpenseCommand(staffId, "Ajuste histórico"));

        assertEquals(CashExpenseStatus.VOIDED, voided.getStatus());
        assertEquals(List.of("expense-read", "expense-lock"), voidLookupOrder);
    }

    @Test
    void rejectsExpenseAboveExpectedCashAndReadsTheOpenSessionForUpdate() {
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        staffValidator.activeStaffId = staffId;
        sessionService.openSession(actingUserId, clinicId,
                new CashSessionService.OpenSessionCommand(staffId, new BigDecimal("100.00")));
        ticketRepository.activeCashBySession = new BigDecimal("50.00");
        expenseRepository.activeAmountBySession = new BigDecimal("20.00");

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> expenseService.registerExpense(actingUserId, clinicId,
                        new CashExpenseService.RegisterExpenseCommand("Compra", new BigDecimal("130.01"), staffId)));

        assertEquals("El egreso excede el efectivo disponible en el turno.", error.getMessage());
        assertEquals(1, sessionRepository.forUpdateLookups);
    }

    @Test
    void allowsExpenseEqualToExpectedCash() {
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        staffValidator.activeStaffId = staffId;
        sessionService.openSession(actingUserId, clinicId,
                new CashSessionService.OpenSessionCommand(staffId, new BigDecimal("10.00")));

        CashExpense expense = expenseService.registerExpense(actingUserId, clinicId,
                new CashExpenseService.RegisterExpenseCommand("Compra", new BigDecimal("10.00"), staffId));

        assertEquals(new BigDecimal("10.00"), expense.getAmount());
    }

    private static final class InMemoryCashSessionRepository implements CashSessionRepositoryPort {
        private final List<CashSession> sessions = new ArrayList<>();
        private final List<String> voidLookupOrder;
        private int forUpdateLookups;

        private InMemoryCashSessionRepository(List<String> voidLookupOrder) {
            this.voidLookupOrder = voidLookupOrder;
        }

        @Override
        public CashSession save(CashSession session) {
            sessions.removeIf(existing -> existing.getId().equals(session.getId()));
            sessions.add(session);
            return session;
        }

        @Override
        public Optional<CashSession> findOpenByClinicId(UUID clinicId) {
            return sessions.stream()
                    .filter(session -> clinicId.equals(session.getClinicId()))
                    .filter(session -> session.getStatus() == CashSessionStatus.OPEN)
                    .findFirst();
        }

        @Override
        public Optional<CashSession> findOpenByClinicIdForUpdate(UUID clinicId) {
            forUpdateLookups++;
            return findOpenByClinicId(clinicId);
        }

        @Override
        public Optional<CashSession> findByIdAndClinicId(UUID sessionId, UUID clinicId) {
            return sessions.stream()
                    .filter(session -> sessionId.equals(session.getId()) && clinicId.equals(session.getClinicId()))
                    .findFirst();
        }

        @Override
        public Optional<CashSession> findByIdAndClinicIdForUpdate(UUID sessionId, UUID clinicId) {
            voidLookupOrder.add("session-lock");
            return findByIdAndClinicId(sessionId, clinicId);
        }

        @Override
        public List<CashSession> findByClinicId(UUID clinicId) {
            return sessions.stream().filter(session -> clinicId.equals(session.getClinicId())).toList();
        }
    }

    private static final class InMemoryCashExpenseRepository implements CashExpenseRepositoryPort {
        private final List<CashExpense> expenses = new ArrayList<>();
        private final List<String> voidLookupOrder;
        private BigDecimal activeAmountBySession = BigDecimal.ZERO;
        private int forUpdateLookups;

        private InMemoryCashExpenseRepository(List<String> voidLookupOrder) {
            this.voidLookupOrder = voidLookupOrder;
        }

        @Override
        public CashExpense save(CashExpense expense) {
            expenses.removeIf(existing -> existing.getId().equals(expense.getId()));
            expenses.add(expense);
            return expense;
        }

        @Override
        public Optional<CashExpense> findByIdAndClinicId(UUID expenseId, UUID clinicId) {
            voidLookupOrder.add("expense-read");
            return expenses.stream()
                    .filter(expense -> expenseId.equals(expense.getId()) && clinicId.equals(expense.getClinicId()))
                    .findFirst();
        }

        @Override
        public Optional<UUID> findCashSessionIdByIdAndClinicId(UUID expenseId, UUID clinicId) {
            voidLookupOrder.add("expense-read");
            return expenses.stream()
                    .filter(expense -> expenseId.equals(expense.getId()) && clinicId.equals(expense.getClinicId()))
                    .map(CashExpense::getCashSessionId)
                    .filter(sessionId -> sessionId != null)
                    .findFirst();
        }

        @Override
        public Optional<CashExpense> findByIdAndClinicIdForUpdate(UUID expenseId, UUID clinicId) {
            forUpdateLookups++;
            voidLookupOrder.add("expense-lock");
            return expenses.stream()
                    .filter(expense -> expenseId.equals(expense.getId()) && clinicId.equals(expense.getClinicId()))
                    .findFirst();
        }

        @Override
        public List<CashExpense> findByCashSessionId(UUID cashSessionId, UUID clinicId) {
            return expenses.stream()
                    .filter(expense -> cashSessionId.equals(expense.getCashSessionId()) && clinicId.equals(expense.getClinicId()))
                    .toList();
        }

        @Override
        public BigDecimal sumActiveAmountBySession(UUID cashSessionId) {
            return activeAmountBySession;
        }
    }

    private static final class InMemoryTicketRepository implements TicketRepositoryPort {
        private BigDecimal activeCashBySession = BigDecimal.ZERO;

        @Override
        public Ticket save(Ticket ticket) {
            return ticket;
        }

        @Override
        public Optional<Ticket> findBySourceRef(UUID sourceRef) {
            return Optional.empty();
        }

        @Override
        public Optional<Ticket> findByIdAndClinicId(UUID ticketId, UUID clinicId) {
            return Optional.empty();
        }

        @Override
        public Optional<UUID> findCashSessionIdByIdAndClinicId(UUID ticketId, UUID clinicId) {
            return Optional.empty();
        }

        @Override
        public Optional<Ticket> findByIdAndClinicIdForUpdate(UUID ticketId, UUID clinicId) {
            return findByIdAndClinicId(ticketId, clinicId);
        }

        @Override
        public List<Ticket> findByCashSessionId(UUID cashSessionId, UUID clinicId) {
            return List.of();
        }

        @Override
        public List<Ticket> findByClinicIdAndRange(UUID clinicId, LocalDateTime from, LocalDateTime to) {
            return List.of();
        }

        @Override
        public List<Ticket> findByQuotationIdAndClinicId(UUID quotationId, UUID clinicId) {
            return List.of();
        }

        @Override
        public List<Ticket> findByPatientIdAndClinicId(UUID patientId, UUID clinicId) {
            return List.of();
        }

        @Override
        public BigDecimal sumActiveCashAmountBySession(UUID cashSessionId) {
            return activeCashBySession;
        }

        @Override
        public BigDecimal sumActiveAmountByQuotation(UUID quotationId, UUID clinicId) {
            return BigDecimal.ZERO;
        }

        @Override
        public Integer nextFolio(UUID clinicId) {
            return 1;
        }
    }

    private static final class StubStaffValidator implements CashStaffValidatorPort {
        private UUID activeStaffId;

        @Override
        public Optional<StaffSnapshot> findActiveStaff(UUID staffId, UUID clinicId) {
            if (staffId != null && staffId.equals(activeStaffId)) {
                return Optional.of(new StaffSnapshot(staffId, "Cajero"));
            }
            return Optional.empty();
        }
    }

    private static final class RecordingPublisher implements DomainEventPublisherPort {
        private final List<PublishedEvent> events = new ArrayList<>();

        @Override
        public void publish(String routingKey, Object payload) {
            events.add(new PublishedEvent(routingKey, payload));
        }
    }

    private record PublishedEvent(String routingKey, Object payload) {
    }
}
