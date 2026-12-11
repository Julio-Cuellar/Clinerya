package com.jclinical.cash.infra.adapters.out.persistence;

import com.jclinical.cash.domain.model.CashSession;
import com.jclinical.cash.domain.model.CashSessionStatus;
import com.jclinical.cash.domain.ports.out.CashSessionRepositoryPort;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class SqlCashSessionRepository implements CashSessionRepositoryPort {

    /** Indice unico parcial (clinic_id) WHERE status = 'OPEN'; ver migracion CLINYA-86. */
    static final String OPEN_SESSION_UNIQUE_INDEX = "ux_cash_sessions_one_open_per_clinic";

    private final SpringDataCashSessionRepository springRepository;
    private final CashSessionMapper mapper;

    @Override
    public CashSession save(CashSession session) {
        CashSessionEntity entity = mapper.toEntity(session);
        CashSessionEntity saved;
        try {
            saved = springRepository.save(entity);
            // Se vuelca aqui para que la violacion del indice unico salte dentro del adaptador
            // y no al confirmar la transaccion, ya fuera del alcance de esta traduccion.
            springRepository.flush();
        } catch (DataIntegrityViolationException e) {
            if (violatesOpenSessionIndex(e)) {
                throw new IllegalStateException(
                        "Ya existe un turno de caja abierto para esta clínica. Ciérralo antes de abrir uno nuevo.", e);
            }
            throw e;
        }
        return mapper.toDomain(saved);
    }

    @Override
    public Optional<CashSession> findOpenByClinicId(UUID clinicId) {
        return springRepository.findByClinicIdAndStatus(clinicId, CashSessionStatus.OPEN).map(mapper::toDomain);
    }

    @Override
    public Optional<CashSession> findOpenByClinicIdForUpdate(UUID clinicId) {
        return springRepository.findByClinicIdAndStatusForUpdate(clinicId, CashSessionStatus.OPEN).map(mapper::toDomain);
    }

    @Override
    public Optional<CashSession> findByIdAndClinicId(UUID sessionId, UUID clinicId) {
        return springRepository.findByIdAndClinicId(sessionId, clinicId).map(mapper::toDomain);
    }

    @Override
    public List<CashSession> findByClinicId(UUID clinicId) {
        return springRepository.findByClinicIdOrderByOpenedAtDesc(clinicId).stream().map(mapper::toDomain).toList();
    }

    private static boolean violatesOpenSessionIndex(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && message.contains(OPEN_SESSION_UNIQUE_INDEX)) {
                return true;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return false;
    }
}
