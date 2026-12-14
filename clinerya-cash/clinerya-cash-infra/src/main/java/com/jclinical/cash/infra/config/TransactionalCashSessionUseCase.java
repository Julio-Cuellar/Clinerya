package com.jclinical.cash.infra.config;

import com.jclinical.cash.domain.model.CashSession;
import com.jclinical.cash.domain.ports.in.ManageCashSessionUseCase;
import com.jclinical.cash.domain.service.CashSessionService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@Primary
@RequiredArgsConstructor
public class TransactionalCashSessionUseCase implements ManageCashSessionUseCase {

    /** Indice unico parcial (clinic_id) WHERE status = 'OPEN'; ver migracion CLINYA-86. */
    static final String OPEN_SESSION_UNIQUE_INDEX = "ux_cash_sessions_one_open_per_clinic";

    private final CashSessionService cashSessionService;

    @Override
    @Transactional
    public CashSession openSession(UUID actingUserId, UUID clinicId, OpenSessionCommand command) {
        try {
            return cashSessionService.openSession(actingUserId, clinicId, command);
        } catch (DataIntegrityViolationException e) {
            // CLINYA-86: carrera real; la segunda apertura choca con el indice unico parcial. La
            // traduccion no puede hacerse en el repositorio: Spring envuelve ahi las IllegalStateException.
            if (violatesOpenSessionIndex(e)) {
                throw new IllegalStateException(
                        "Ya existe un turno de caja abierto para esta clínica. Ciérralo antes de abrir uno nuevo.", e);
            }
            throw e;
        }
    }

    private static boolean violatesOpenSessionIndex(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && message.contains(OPEN_SESSION_UNIQUE_INDEX)) {
                return true;
            }
        }
        return false;
    }

    @Override
    @Transactional
    public CashSession closeSession(UUID actingUserId, UUID clinicId, CloseSessionCommand command) {
        return cashSessionService.closeSession(actingUserId, clinicId, command);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CashSession> getCurrentSession(UUID actingUserId, UUID clinicId) {
        return cashSessionService.getCurrentSession(actingUserId, clinicId);
    }

    @Override
    @Transactional(readOnly = true)
    public CashSession getSession(UUID actingUserId, UUID sessionId, UUID clinicId) {
        return cashSessionService.getSession(actingUserId, sessionId, clinicId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CashSession> listSessions(UUID actingUserId, UUID clinicId) {
        return cashSessionService.listSessions(actingUserId, clinicId);
    }
}
