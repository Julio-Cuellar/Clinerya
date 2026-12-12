package com.jclinical.payments.domain.review;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Casos de revisión y su bitácora ({@code payment_review_cases}, {@code payment_review_case_log}).
 * La unicidad está en la base (I4): un caso por {@code (transaction_id, case_type)} cuando hay
 * transacción, y por {@code (intent_id, case_type)} cuando no la hay.
 */
public interface ReviewCasePort {

    /**
     * Inserta el caso y su renglón de apertura si no existe uno con la misma llave natural
     * ({@code ON CONFLICT DO NOTHING}); si existe, lo devuelve sin escribir nada, aunque ya esté
     * resuelto (un replay nunca reabre un caso).
     */
    CaseOpenResult openIfAbsent(ReviewCase newCase, CaseLogEntry openedEntry);

    Optional<ReviewCase> findById(UUID caseId);

    /** @return los casos de esa transacción (a lo sumo uno por tipo). */
    List<ReviewCase> findByTransaction(String transactionId);

    /**
     * CAS {@code UPDATE … WHERE id = ? AND status = 'OPEN'}: fija la disposición contable.
     *
     * @return {@code true} si actualizó exactamente 1 fila
     */
    boolean setDisposition(UUID caseId, AccountingDisposition disposition);

    /**
     * CAS {@code OPEN → RESOLVED} con fecha UTC y nota. La base rechaza resolver un caso con
     * transacción sin disposición ({@code ck_payment_review_cases_resolved}).
     *
     * @return {@code true} si actualizó exactamente 1 fila
     */
    boolean resolve(UUID caseId, java.time.Instant resolvedAt, String resolutionNote);

    /** Agrega un renglón a la bitácora (append-only). */
    void appendLog(CaseLogEntry entry);

    /** @return la bitácora del caso, de la más antigua a la más reciente. */
    List<CaseLogEntry> log(UUID caseId);

    /** @return casos abiertos de esa clínica (filtro por {@code clinic_id}: IDOR, §9), los más antiguos primero. */
    List<ReviewCase> findOpenByClinic(UUID clinicId, int limit);
}
