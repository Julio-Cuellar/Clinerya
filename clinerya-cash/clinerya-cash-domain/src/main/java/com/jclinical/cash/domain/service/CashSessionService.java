package com.jclinical.cash.domain.service;

import com.jclinical.cash.domain.model.CashSession;
import com.jclinical.cash.domain.model.CashSessionStatus;
import com.jclinical.cash.domain.ports.in.ManageCashSessionUseCase;
import com.jclinical.cash.domain.ports.out.CashExpenseRepositoryPort;
import com.jclinical.cash.domain.ports.out.CashSessionRepositoryPort;
import com.jclinical.cash.domain.ports.out.CashStaffValidatorPort;
import com.jclinical.cash.domain.ports.out.TicketRepositoryPort;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public class CashSessionService implements ManageCashSessionUseCase {

    private static final BigDecimal MAX_CASH_AMOUNT = new BigDecimal("999999999999.99");

    private final CashSessionRepositoryPort cashSessionRepository;
    private final TicketRepositoryPort ticketRepository;
    private final CashStaffValidatorPort staffValidator;
    private final CashExpenseRepositoryPort expenseRepository;
    private final StaffPermissionCheckerPort permissionChecker;

    public CashSessionService(
            CashSessionRepositoryPort cashSessionRepository,
            TicketRepositoryPort ticketRepository,
            CashStaffValidatorPort staffValidator,
            CashExpenseRepositoryPort expenseRepository,
            StaffPermissionCheckerPort permissionChecker) {
        this.cashSessionRepository = cashSessionRepository;
        this.ticketRepository = ticketRepository;
        this.staffValidator = staffValidator;
        this.expenseRepository = expenseRepository;
        this.permissionChecker = permissionChecker;
    }

    @Override
    public CashSession openSession(UUID actingUserId, UUID clinicId, OpenSessionCommand command) {
        requirePermission(clinicId, actingUserId, StaffPermission.MANAGE_CASH_CUTS,
                "No tienes permiso para abrir turnos de caja en esta clinica.");
        if (command.openingAmount() == null || command.openingAmount().signum() < 0) {
            throw new IllegalArgumentException("El monto de apertura no puede ser negativo.");
        }
        if (command.openingAmount().stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("El monto de apertura no puede tener más de dos decimales.");
        }
        if (command.openingAmount().compareTo(MAX_CASH_AMOUNT) > 0) {
            throw new IllegalArgumentException("El monto de apertura no puede exceder 999999999999.99.");
        }

        staffValidator.findActiveStaff(command.openedByStaffId(), clinicId)
                .orElseThrow(() -> new IllegalArgumentException("El empleado indicado no existe o no está activo en esta clínica."));

        if (cashSessionRepository.findOpenByClinicId(clinicId).isPresent()) {
            throw new IllegalStateException(
                    "Ya existe un turno de caja abierto para esta clínica. Ciérralo antes de abrir uno nuevo.");
        }

        CashSession session = CashSession.builder()
                .id(UUID.randomUUID())
                .clinicId(clinicId)
                .openedByStaffId(command.openedByStaffId())
                .openedAt(LocalDateTime.now())
                .openingAmount(command.openingAmount())
                .status(CashSessionStatus.OPEN)
                .build();

        return cashSessionRepository.save(session);
    }

    @Override
    public CashSession closeSession(UUID actingUserId, UUID clinicId, CloseSessionCommand command) {
        requirePermission(clinicId, actingUserId, StaffPermission.MANAGE_CASH_CUTS,
                "No tienes permiso para cerrar turnos de caja en esta clinica.");
        CashSession session = cashSessionRepository.findOpenByClinicIdForUpdate(clinicId)
                .orElseThrow(() -> new IllegalStateException("No hay un turno de caja abierto para cerrar."));

        staffValidator.findActiveStaff(command.closedByStaffId(), clinicId)
                .orElseThrow(() -> new IllegalArgumentException("El empleado indicado no existe o no está activo en esta clínica."));

        if (command.countedCashAmount() == null || command.countedCashAmount().signum() < 0) {
            throw new IllegalArgumentException("El monto contado no puede ser negativo.");
        }
        if (command.countedCashAmount().stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("El monto contado no puede tener más de dos decimales.");
        }
        if (command.countedCashAmount().compareTo(MAX_CASH_AMOUNT) > 0) {
            throw new IllegalArgumentException("El monto contado no puede exceder 999999999999.99.");
        }

        BigDecimal expectedCashAmount = session.getOpeningAmount()
                .add(ticketRepository.sumActiveCashAmountBySession(session.getId()))
                .subtract(expenseRepository.sumActiveAmountBySession(session.getId()));

        session.close(command.countedCashAmount(), expectedCashAmount, command.closedByStaffId());

        return cashSessionRepository.save(session);
    }

    @Override
    public Optional<CashSession> getCurrentSession(UUID actingUserId, UUID clinicId) {
        requireCashRead(clinicId, actingUserId);
        return cashSessionRepository.findOpenByClinicId(clinicId);
    }

    @Override
    public CashSession getSession(UUID actingUserId, UUID sessionId, UUID clinicId) {
        requireCashRead(clinicId, actingUserId);
        return cashSessionRepository.findByIdAndClinicId(sessionId, clinicId)
                .orElseThrow(() -> new IllegalArgumentException("El turno de caja no existe en esta clínica."));
    }

    @Override
    public List<CashSession> listSessions(UUID actingUserId, UUID clinicId) {
        requireCashRead(clinicId, actingUserId);
        return cashSessionRepository.findByClinicId(clinicId);
    }

    private void requireCashRead(UUID clinicId, UUID actingUserId) {
        requirePermission(clinicId, actingUserId, StaffPermission.VIEW_CASH,
                "No tienes permiso para consultar la caja de esta clinica.");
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
