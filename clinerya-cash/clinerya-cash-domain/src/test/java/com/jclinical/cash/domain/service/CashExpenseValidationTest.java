package com.jclinical.cash.domain.service;

import com.jclinical.cash.domain.model.CashExpense;
import com.jclinical.cash.domain.model.CashSession;
import com.jclinical.cash.domain.model.CashSessionStatus;
import com.jclinical.cash.domain.ports.in.ManageCashExpensesUseCase.RegisterExpenseCommand;
import com.jclinical.cash.domain.ports.out.CashExpenseRepositoryPort;
import com.jclinical.cash.domain.ports.out.CashSessionRepositoryPort;
import com.jclinical.cash.domain.ports.out.CashStaffValidatorPort;
import com.jclinical.cash.domain.ports.out.TicketRepositoryPort;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CashExpenseValidationTest {

    private final CashExpenseRepositoryPort expenseRepository = mock(CashExpenseRepositoryPort.class);
    private final CashSessionRepositoryPort sessionRepository = mock(CashSessionRepositoryPort.class);
    private final TicketRepositoryPort ticketRepository = mock(TicketRepositoryPort.class);
    private final CashStaffValidatorPort staffValidator = mock(CashStaffValidatorPort.class);
    private final DomainEventPublisherPort eventPublisher = mock(DomainEventPublisherPort.class);
    private final StaffPermissionCheckerPort permissionChecker = mock(StaffPermissionCheckerPort.class);
    private final CashExpenseService service = new CashExpenseService(
            expenseRepository, sessionRepository, ticketRepository, staffValidator, eventPublisher, permissionChecker);
    private final UUID clinicId = UUID.randomUUID();
    private final UUID actingUserId = UUID.randomUUID();
    private final UUID staffId = UUID.randomUUID();

    @BeforeEach
    void preparaSesionAbiertaYPermisos() {
        when(permissionChecker.hasPermission(clinicId, actingUserId, StaffPermission.MANAGE_EXPENSES))
                .thenReturn(true);
        when(staffValidator.findActiveStaff(staffId, clinicId))
                .thenReturn(Optional.of(new CashStaffValidatorPort.StaffSnapshot(staffId, "Cajero")));
        when(expenseRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(sessionRepository.findOpenByClinicIdForUpdate(clinicId)).thenReturn(Optional.of(CashSession.builder()
                .id(UUID.randomUUID())
                .clinicId(clinicId)
                .openingAmount(new BigDecimal("999999999999.99"))
                .status(CashSessionStatus.OPEN)
                .build()));
        when(ticketRepository.sumActiveCashAmountBySession(any())).thenReturn(BigDecimal.ZERO);
        when(expenseRepository.sumActiveAmountBySession(any())).thenReturn(BigDecimal.ZERO);
    }

    @Test
    void rechazaMontoQueRebasaElLimiteRazonable() {
        assertGastoRechazado("1E30");
    }

    @Test
    void rechazaMontoConMasDeDosDecimales() {
        assertGastoRechazado("10.001");
    }

    @Test
    void aceptaCerosDecimalesFinalesPeroRechazaTerceraCifraSignificativa() {
        var expense = service.registerExpense(actingUserId, clinicId,
                new RegisterExpenseCommand("Compra de material", new BigDecimal("10.500"), staffId));

        assertEquals(0, new BigDecimal("10.50").compareTo(expense.getAmount()));
        var maximumExpense = service.registerExpense(actingUserId, clinicId,
                new RegisterExpenseCommand("Compra de material", new BigDecimal("999999999999.99"), staffId));
        assertEquals(new BigDecimal("999999999999.99"), maximumExpense.getAmount());
        assertThrows(IllegalArgumentException.class, () -> service.registerExpense(actingUserId, clinicId,
                new RegisterExpenseCommand("Compra de material", new BigDecimal("10.501"), staffId)));
    }

    @Test
    void voidExpenseLocksCashSessionBeforeExpenseRow() {
        UUID expenseId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        CashExpense expense = CashExpense.builder().id(expenseId).clinicId(clinicId).cashSessionId(sessionId)
                .concept("Compra").amount(BigDecimal.TEN).createdByStaffId(staffId)
                .status(com.jclinical.cash.domain.model.CashExpenseStatus.ACTIVE).build();
        when(expenseRepository.findCashSessionIdByIdAndClinicId(expenseId, clinicId)).thenReturn(Optional.of(sessionId));
        when(sessionRepository.findByIdAndClinicIdForUpdate(sessionId, clinicId)).thenReturn(Optional.of(CashSession.builder()
                .id(sessionId).clinicId(clinicId).status(CashSessionStatus.OPEN).build()));
        when(expenseRepository.findByIdAndClinicIdForUpdate(expenseId, clinicId)).thenReturn(Optional.of(expense));

        service.voidExpense(actingUserId, expenseId, clinicId,
                new com.jclinical.cash.domain.ports.in.ManageCashExpensesUseCase.VoidExpenseCommand(staffId, "Duplicado"));

        InOrder order = inOrder(expenseRepository, sessionRepository);
        order.verify(expenseRepository).findCashSessionIdByIdAndClinicId(expenseId, clinicId);
        order.verify(sessionRepository).findByIdAndClinicIdForUpdate(sessionId, clinicId);
        order.verify(expenseRepository).findByIdAndClinicIdForUpdate(expenseId, clinicId);
    }

    @Test
    void separaElMensajeDeTopeDelMensajeDeDecimales() {
        IllegalArgumentException decimalError = assertThrows(IllegalArgumentException.class,
                () -> service.registerExpense(actingUserId, clinicId,
                        new RegisterExpenseCommand("Compra de material", new BigDecimal("10.001"), staffId)));
        IllegalArgumentException limitError = assertThrows(IllegalArgumentException.class,
                () -> service.registerExpense(actingUserId, clinicId,
                        new RegisterExpenseCommand("Compra de material", new BigDecimal("1000000000000.00"), staffId)));

        assertEquals("El monto del egreso no puede tener más de dos decimales.", decimalError.getMessage());
        assertEquals("El monto del egreso no puede exceder 999999999999.99.", limitError.getMessage());
        verify(expenseRepository, never()).save(any());
    }

    @Test
    void rechazaConceptoQueExcedeLaLongitudDeLaColumna() {
        assertThrows(IllegalArgumentException.class, () -> service.registerExpense(actingUserId, clinicId,
                new RegisterExpenseCommand("g".repeat(256), new BigDecimal("10.00"), staffId)));
        verify(expenseRepository, never()).save(any());
    }

    @Test
    void conservaElRechazoDeMontosNoPositivosYConceptosEnBlanco() {
        assertGastoRechazado("0.00");
        assertGastoRechazado("-1.00");
        assertThrows(IllegalArgumentException.class, () -> service.registerExpense(actingUserId, clinicId,
                new RegisterExpenseCommand("   ", new BigDecimal("10.00"), staffId)));
        verify(expenseRepository, never()).save(any());
    }

    private void assertGastoRechazado(String monto) {
        assertThrows(IllegalArgumentException.class, () -> service.registerExpense(actingUserId, clinicId,
                new RegisterExpenseCommand("Compra de material", new BigDecimal(monto), staffId)));
        verify(expenseRepository, never()).save(any());
    }
}
