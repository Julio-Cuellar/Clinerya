package com.jclinical.payments.domain.review;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Renglón de la bitácora de un caso (append-only). {@code actorStaffId} es nulo cuando actúa el
 * sistema. Sin PII: la nota la escribe un administrador y no debe incluir datos personales.
 */
public record CaseLogEntry(
        UUID caseId,
        String action,
        UUID actorStaffId,
        String actorRole,
        String fromStatus,
        String toStatus,
        String note,
        Instant at) {

    public CaseLogEntry {
        Objects.requireNonNull(caseId, "caseId");
        if (action == null || action.isBlank()) {
            throw new IllegalArgumentException("action es obligatoria");
        }
        Objects.requireNonNull(at, "at");
    }

    /** @return renglón de apertura hecho por el sistema. */
    public static CaseLogEntry opened(UUID caseId, ReviewCaseType type, String note, Instant at) {
        return new CaseLogEntry(caseId, "OPENED", null, "SYSTEM", null, ReviewCaseStatus.OPEN.name(),
                note == null ? type.name() : note, at);
    }
}
