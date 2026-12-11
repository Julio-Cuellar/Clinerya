package com.jclinical.cash.domain.service;

import com.jclinical.cash.domain.model.CashExpense;
import com.jclinical.cash.domain.model.CashExpenseStatus;
import com.jclinical.cash.domain.model.CashSession;
import com.jclinical.cash.domain.ports.in.ManageCashExpensesUseCase;
import com.jclinical.cash.domain.ports.out.CashExpenseRepositoryPort;
import com.jclinical.cash.domain.ports.out.CashSessionRepositoryPort;
import com.jclinical.cash.domain.ports.out.CashStaffValidatorPort;
import com.jclinical.cash.domain.ports.out.TicketRepositoryPort;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.CashExpenseRegisteredEvent;
import com.jclinical.core.events.CashExpenseVoidedEvent;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

public class CashExpenseService implements ManageCashExpensesUseCase {

    private static final BigDecimal MAX_EXPENSE_AMOUNT = new BigDecimal("999999999999.99");
    private static final int MAX_CONCEPT_LENGTH = 255;

    private final CashExpenseRepositoryPort expenseRepository;
    private final CashSessionRepositoryPort cashSessionRepository;
    private final TicketRepositoryPort ticketRepository;
    private final CashStaffValidatorPort staffValidator;
    private final DomainEventPublisherPort eventPublisher;
    private final StaffPermissionCheckerPort permissionChecker;

    public CashExpenseService(
            CashExpenseRepositoryPort expenseRepository,
            CashSessionRepositoryPort cashSessionRepository,
            TicketRepositoryPort ticketRepository,
            CashStaffValidatorPort staffValidator,
            DomainEventPublisherPort eventPublisher,
            StaffPermissionCheckerPort permissionChecker) {
        this.expenseRepository = expenseRepository;
        this.cashSessionRepository = cashSessionRepository;
        this.ticketRepository = ticketRepository;
        this.staffValidator = staffValidator;
        this.eventPublisher = eventPublisher;
        this.permissionChecker = permissionChecker;
    }

    @Override
    public CashExpense registerExpense(UUID actingUserId, UUID clinicId, RegisterExpenseCommand command) {
        requirePermission(clinicId, actingUserId, StaffPermission.MANAGE_EXPENSES,
                "No tienes permiso para registrar egresos de caja en esta clínica.");
        staffValidator.findActiveStaff(command.createdByStaffId(), clinicId)
                .orElseThrow(() -> new IllegalArgumentException("El empleado indicado no existe o no está activo en esta clínica."));

        if (command.concept() == null || command.concept().isBlank()) {
            throw new IllegalArgumentException("El concepto del egreso es obligatorio.");
        }
        if (command.concept().length() > MAX_CONCEPT_LENGTH) {
            throw new IllegalArgumentException("El concepto del egreso no puede exceder 255 caracteres.");
        }

        if (command.amount() == null || command.amount().signum() <= 0) {
            throw new IllegalArgumentException("El monto del egreso debe ser mayor a cero.");
        }
        if (command.amount().stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("El monto del egreso no puede tener más de dos decimales.");
        }
        if (command.amount().compareTo(MAX_EXPENSE_AMOUNT) > 0) {
            throw new IllegalArgumentException("El monto del egreso no puede exceder 999999999999.99.");
        }

        CashSession session = cashSessionRepository.findOpenByClinicIdForUpdate(clinicId)
                .orElseThrow(() -> new IllegalStateException("No hay una caja abierta. Abre un turno antes de registrar egresos."));

        BigDecimal expectedCashAmount = session.getOpeningAmount()
                .add(ticketRepository.sumActiveCashAmountBySession(session.getId()))
                .subtract(expenseRepository.sumActiveAmountBySession(session.getId()));
        if (command.amount().compareTo(expectedCashAmount) > 0) {
            throw new IllegalArgumentException("El egreso excede el efectivo disponible en el turno.");
        }

        CashExpense expense = CashExpense.builder()
                .id(UUID.randomUUID())
                .clinicId(clinicId)
                .cashSessionId(session.getId())
                .concept(command.concept())
                .amount(command.amount())
                .createdByStaffId(command.createdByStaffId())
                .createdAt(LocalDateTime.now())
                .status(CashExpenseStatus.ACTIVE)
                .build();

        CashExpense saved = expenseRepository.save(expense);

        eventPublisher.publish(DomainEventRoutingKeys.CASH_EXPENSE_REGISTERED, new CashExpenseRegisteredEvent(
                UUID.randomUUID(),
                clinicId,
                saved.getId(),
                saved.getCashSessionId(),
                saved.getConcept(),
                saved.getAmount(),
                LocalDateTime.now()
        ));

        return saved;
    }

    @Override
    public CashExpense getExpense(UUID actingUserId, UUID expenseId, UUID clinicId) {
        requirePermission(clinicId, actingUserId, StaffPermission.VIEW_CASH,
                "No tienes permiso para consultar la caja de esta clínica.");
        return expenseRepository.findByIdAndClinicId(expenseId, clinicId)
                .orElseThrow(() -> new IllegalArgumentException("El egreso no existe en esta clínica."));
    }

    @Override
    public List<CashExpense> listBySession(UUID actingUserId, UUID cashSessionId, UUID clinicId) {
        requirePermission(clinicId, actingUserId, StaffPermission.VIEW_CASH,
                "No tienes permiso para consultar la caja de esta clínica.");
        return expenseRepository.findByCashSessionId(cashSessionId, clinicId);
    }

    @Override
    public CashExpense voidExpense(UUID actingUserId, UUID expenseId, UUID clinicId, VoidExpenseCommand command) {
        requirePermission(clinicId, actingUserId, StaffPermission.MANAGE_EXPENSES,
                "No tienes permiso para cancelar egresos de caja en esta clínica.");
        expenseRepository.findCashSessionIdByIdAndClinicId(expenseId, clinicId)
                .ifPresent(sessionId -> cashSessionRepository.findByIdAndClinicIdForUpdate(sessionId, clinicId));
        CashExpense expense = expenseRepository.findByIdAndClinicIdForUpdate(expenseId, clinicId)
                .orElseThrow(() -> new IllegalArgumentException("El egreso no existe en esta clínica."));

        staffValidator.findActiveStaff(command.staffId(), clinicId)
                .orElseThrow(() -> new IllegalArgumentException("El empleado indicado no existe o no está activo en esta clínica."));

        expense.voidExpense(command.staffId(), command.reason());
        CashExpense saved = expenseRepository.save(expense);

        eventPublisher.publish(DomainEventRoutingKeys.CASH_EXPENSE_VOIDED, new CashExpenseVoidedEvent(
                UUID.nameUUIDFromBytes(("cash-expense-voided:" + saved.getId()).getBytes(StandardCharsets.UTF_8)),
                clinicId,
                saved.getId(),
                saved.getCashSessionId(),
                saved.getAmount(),
                command.reason(),
                LocalDateTime.now()
        ));

        return saved;
    }

    private void requirePermission(UUID clinicId, UUID actingUserId, StaffPermission permission, String deniedMessage) {
        if (actingUserId == null) {
            throw new ClinicAccessDeniedException("Usuario no autenticado.");
        }
        if (!permissionChecker.hasPermission(clinicId, actingUserId, permission)) {
            throw new ClinicAccessDeniedException(deniedMessage);
        }
    }
}
