package com.jclinical.payments.domain.issuance;

import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrResponse;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistencia de Payments que necesita B6/B6b ({@code payments.payment_intents}, {@code consumed_commands},
 * {@code fraud_reviews}). Toda transicion es compare-and-set: {@code UPDATE … WHERE status = :esperado} verificando
 * filas afectadas (I3); solo quien obtiene {@code true} produce efectos. Ningun metodo toma bloqueos de fila que
 * sobrevivan a la transaccion de quien llama, y ninguno llama a otro modulo ni a Pey.
 */
public interface IssuanceStore {

    /**
     * Reclama el comando: {@code INSERT … ON CONFLICT (command_id) DO NOTHING} con outcome
     * {@link IssuanceOutcomes#PROCESSING}. Debe ejecutarse dentro de la transaccion que despues lo resuelve
     * ({@link #resolveCommand}); si otra transaccion lo esta reclamando, espera a su resultado.
     *
     * @return {@code true} si esta llamada lo inserto; {@code false} si ya estaba consumido
     */
    boolean claimCommand(UUID commandId, UUID requestId);

    /** @return el comando consumido, si existe */
    Optional<ConsumedCommand> findCommand(UUID commandId);

    /** Fija el resultado definitivo del comando reclamado en esta misma transaccion. */
    void resolveCommand(UUID commandId, String outcome, String reason);

    /**
     * Inserta el intent en {@code ASSESSING} con {@code ON CONFLICT DO NOTHING} y clasifica el conflicto (indice de
     * intent vivo, intento unico por solicitud, id, evento origen).
     *
     * @param patientId paciente (solo se guarda en la fila del intent; nunca en eventos ni logs)
     * @param sourceEventId {@code eventId} del evento o comando que origino el intent
     */
    CreateOutcome createIntent(IssuanceIntent intent, UUID patientId, UUID sourceEventId);

    /** @return el intent que creo ese evento/comando, con su estado actual (lectura simple, sin bloqueo) */
    Optional<IssuanceIntent> findBySourceEvent(UUID sourceEventId);

    /**
     * CAS de estado.
     *
     * @param failureReason motivo a guardar en {@code failure_reason}; {@code null} lo deja como esta
     * @return {@code true} si actualizo exactamente 1 fila
     */
    boolean casStatus(UUID intentId, PaymentIntentStatus expected, PaymentIntentStatus next, String failureReason);

    /**
     * CAS {@code ISSUING → ISSUED} que persiste el cobro de Pey ({@code pey_charge_id}, {@code expires_at}), el
     * texto del QR y, si Pey lo entregó, su imagen PNG ({@code qrImagePng} puede ser {@code null}). Son datos
     * sensibles: nunca se loguean.
     */
    boolean markIssued(UUID intentId, String chargeId, Instant expiresAt, String qrPayload, byte[] qrImagePng);

    /** Sin imagen del QR. */
    default boolean markIssued(UUID intentId, String chargeId, Instant expiresAt, String qrPayload) {
        return markIssued(intentId, chargeId, expiresAt, qrPayload, null);
    }

    /**
     * CAS {@code ISSUING → CANCELLED}: Pey creo un cobro que no sirve (su vigencia excede el hold renovado, D-2).
     * Conserva el {@code chargeId} para la conciliacion; {@code reason} va a {@code failure_reason}.
     */
    boolean markCancelledWithCharge(UUID intentId, String chargeId, Instant expiresAt, String qrPayload, String reason);

    /**
     * Si el CAS {@code ISSUING → ISSUED} perdio contra B12 y el intent esta en {@code UNKNOWN}, persiste el cobro
     * sin cambiar el estado (§4, fila ISSUING→UNKNOWN: F-05).
     *
     * @return {@code true} si el intent estaba en {@code UNKNOWN} y se actualizo
     */
    boolean attachChargeToUnknown(UUID intentId, String chargeId, Instant expiresAt, String qrPayload);

    /** Registra la evaluacion PRE_QR en {@code fraud_reviews} (idempotente por {@code request_id}). */
    void recordPreQrReview(UUID intentId, UUID clinicId, UUID requestId, PreQrResponse response);

    // ---------------------------------------------------------------- H3 (emision asincrona)
    // Metodos por defecto para no romper dobles de prueba existentes; JdbcIssuanceStore (frente A) los implementa.

    /** @return el intent por id con su estado actual (lectura simple, sin bloqueo); lo usa el worker de H3 */
    default Optional<IssuanceIntent> findById(UUID intentId) {
        throw new UnsupportedOperationException("H3: lo implementa JdbcIssuanceStore");
    }

    /**
     * CAS {@code UNKNOWN → ISSUED} para una respuesta 201 tardia completa (H3): persiste cobro, texto e imagen del QR.
     * Solo se invoca cuando el recibo durable ya se guardo y las guardas de elegibilidad pasaron.
     *
     * @return {@code true} si el intent estaba en {@code UNKNOWN} y se actualizo exactamente 1 fila
     */
    default boolean markIssuedFromUnknown(UUID intentId, String chargeId, Instant expiresAt, String qrPayload,
                                          byte[] qrImagePng) {
        throw new UnsupportedOperationException("H3: lo implementa JdbcIssuanceStore");
    }
}
