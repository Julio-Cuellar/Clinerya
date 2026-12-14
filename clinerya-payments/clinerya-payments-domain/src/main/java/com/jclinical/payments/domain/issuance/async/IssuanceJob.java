package com.jclinical.payments.domain.issuance.async;

import com.jclinical.payments.domain.issuance.IssuanceKind;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Fila de trabajo de emision con el <b>snapshot inmutable del comando</b> (sin telefono, nombre ni QR). El worker
 * reconstruye el {@code IssuanceCommand} solo con estos campos, aunque Automation cambie o desaparezca la solicitud.
 *
 * @param intentId PK e id del intent
 * @param commandId {@code eventId} del evento/comando origen
 * @param commandValidUntil cota de pago original del hold (UTC); jamas se modifica
 * @param acceptanceDeadline ultimo instante para empezar preflight/renovacion: {@code commandValidUntil - startMargin}
 * @param patientHmac pseudonimo del paciente (correlacion de antifraude, sin PII cruda)
 * @param patientHmacKid id de la llave del pseudonimo
 */
public record IssuanceJob(UUID intentId, IssuanceKind kind, UUID commandId, UUID clinicId, UUID requestId, UUID holdId,
                          UUID doctorStaffId, int attemptNumber, long amountCents, Instant commandValidUntil,
                          Instant acceptanceDeadline, String channel, int maxReissues, String patientHmac,
                          String patientHmacKid, Instant createdAt) {

    public IssuanceJob {
        Objects.requireNonNull(intentId, "intentId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(commandId, "commandId");
        Objects.requireNonNull(clinicId, "clinicId");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(holdId, "holdId");
        Objects.requireNonNull(doctorStaffId, "doctorStaffId");
        Objects.requireNonNull(commandValidUntil, "commandValidUntil");
        Objects.requireNonNull(acceptanceDeadline, "acceptanceDeadline");
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(patientHmac, "patientHmac");
        Objects.requireNonNull(patientHmacKid, "patientHmacKid");
        Objects.requireNonNull(createdAt, "createdAt");
        if (attemptNumber < 1) {
            throw new IllegalArgumentException("attemptNumber debe ser al menos 1");
        }
        if (amountCents <= 0) {
            throw new IllegalArgumentException("amountCents debe ser positivo (centavos)");
        }
    }
}
